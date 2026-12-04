package corbelwork.search;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Consumer;

/**
 * Depth-first search with binary branching (x = v, then x != v; or x <= m, then x > m), run iteratively over the trail.
 * Variable heuristics: input order, smallest domain, dom/wdeg (Boussemart et al. 2004) and impact (Refalo 2004). Restarts
 * follow the Luby sequence times a failure scale; heuristic weights and impacts survive restarts. Optimisation is
 * branch and bound: each solution tightens a bound on the objective that is re-imposed at every node.
 */
public final class Search {
    public enum VarSel { INPUT, FIRST_FAIL, DOM_WDEG, IMPACT }
    public enum ValSel { MIN, MAX, MID, RANDOM, SPLIT }
    public enum Status { COMPLETE, LIMIT, STOPPED }

    /** Search settings. All randomness comes from the seed. */
    public static final class Options {
        public VarSel varSel = VarSel.DOM_WDEG;
        public ValSel valSel = ValSel.MIN;
        public long seed = 1;
        /** 0 for no restarts; otherwise run i allows lubyScale * luby(i) failures. */
        public int lubyScale = 0;
        public long failLimit = Long.MAX_VALUE;
        public long nodeLimit = Long.MAX_VALUE;
        public long timeLimitMillis = 0;
        /** Stop after this many solutions (satisfaction); 0 means all. */
        public long solutionLimit = 1;

        public Options copy() {
            Options o = new Options();
            o.varSel = varSel;
            o.valSel = valSel;
            o.seed = seed;
            o.lubyScale = lubyScale;
            o.failLimit = failLimit;
            o.nodeLimit = nodeLimit;
            o.timeLimitMillis = timeLimitMillis;
            o.solutionLimit = solutionLimit;
            return o;
        }
    }

    private final Solver solver;
    private final IntVar[] decision;
    private final Options opt;
    private final SplittableRandom rnd;
    private final double[] wdeg;
    private final double[][] impact;
    private final int[] impactBase;
    // objective
    private IntVar objective;
    private boolean maximize;
    private boolean hasBound;
    private long bound;
    // decision stack
    private int[] dVar = new int[64], dVal = new int[64];
    private boolean[] dSplit = new boolean[64];
    private int depth;
    // statistics
    public long nodes, fails, solutions, restarts;
    private long deadline;
    private Status status;
    private int[] best;
    private Consumer<int[]> onSolution = s -> { };

    public Search(Solver solver, IntVar[] decision, Options opt) {
        this.solver = solver;
        this.decision = decision.clone();
        this.opt = opt;
        this.rnd = new SplittableRandom(opt.seed);
        this.wdeg = new double[solver.propagators().size()];
        java.util.Arrays.fill(wdeg, 1);
        this.impact = new double[decision.length][];
        this.impactBase = new int[decision.length];
        for (int i = 0; i < decision.length; i++) {
            IntVar x = decision[i];
            impactBase[i] = x.min();
            impact[i] = x.hasHoles() ? new double[x.max() - x.min() + 1] : null;
        }
    }

    public Search minimize(IntVar obj) {
        objective = obj;
        maximize = false;
        return this;
    }

    public Search maximize(IntVar obj) {
        objective = obj;
        maximize = true;
        return this;
    }

    public Search onSolution(Consumer<int[]> c) {
        onSolution = c;
        return this;
    }

    /** Imposes an outside bound on the objective (used by LNS and the portfolio to share incumbents). */
    public void setBound(long b) {
        if (!hasBound || (maximize ? b > bound : b < bound)) {
            bound = b;
            hasBound = true;
        }
    }

    public int[] best() {
        return best;
    }

    public boolean hasBound() {
        return hasBound;
    }

    public long bound() {
        return bound;
    }

    public Options options() {
        return opt;
    }

    public Status status() {
        return status;
    }

    /** Runs the search from the current trail level, returning to it afterwards. */
    public Status solve() {
        deadline = opt.timeLimitMillis > 0 ? System.currentTimeMillis() + opt.timeLimitMillis : Long.MAX_VALUE;
        int root = solver.trail().level();
        long run = 1;
        while (true) {
            long budget = opt.lubyScale > 0 && (objective != null || opt.solutionLimit == 1) ? opt.lubyScale * Luby.term(run) : Long.MAX_VALUE;
            Status st = explore(root, budget);
            solver.trail().popTo(root);
            if (st != Status.LIMIT || !restartable() || budget == Long.MAX_VALUE) {
                status = st;
                return st;
            }
            restarts++;
            run++;
        }
    }

    private boolean restartable() {
        return fails < opt.failLimit && nodes < opt.nodeLimit && System.currentTimeMillis() < deadline;
    }

    private boolean propagate() {
        try {
            if (hasBound && objective != null) {
                if (maximize) objective.updateMin((int) Math.min(bound + 1, Integer.MAX_VALUE));
                else objective.updateMax((int) Math.max(bound - 1, Integer.MIN_VALUE));
            }
        } catch (Contradiction c) {
            solver.clearLastFailure();
            return false;
        }
        boolean ok = solver.propagate();
        if (!ok && solver.lastFailure() != null) wdeg[solver.lastFailure().id] += 1;
        return ok;
    }

    private Status explore(int root, long failBudget) {
        long failStart = fails;
        solver.trail().push();
        depth = 0;
        boolean ok = propagate();
        while (true) {
            if (ok) {
                int xi = selectVar();
                if (xi < 0) {
                    solutions++;
                    recordSolution();
                    if (objective == null && opt.solutionLimit > 0 && solutions >= opt.solutionLimit) return Status.STOPPED;
                    if (objective != null) setBound(best[objective.id]);
                    ok = false;
                } else {
                    if (nodes >= opt.nodeLimit || ((nodes & 255) == 0 && System.currentTimeMillis() >= deadline)) return Status.LIMIT;
                    nodes++;
                    IntVar x = decision[xi];
                    boolean split = !x.hasHoles() || opt.valSel == ValSel.SPLIT;
                    int v = split ? x.min() + (int) (((long) x.max() - x.min()) / 2) : selectValue(xi);
                    pushDecision(xi, v, split);
                    double before = opt.varSel == VarSel.IMPACT ? logSpace() : 0;
                    solver.trail().push();
                    try {
                        if (split) x.updateMax(v);
                        else x.instantiate(v);
                        ok = propagate();
                    } catch (Contradiction c) {
                        ok = false;
                    }
                    if (opt.varSel == VarSel.IMPACT && !split) recordImpact(xi, v, ok ? 1 - StrictMath.exp(logSpace() - before) : 1);
                    continue;
                }
            } else {
                fails++;
            }
            // backtrack
            while (!ok) {
                if (depth == 0) return Status.COMPLETE;
                if (fails - failStart >= failBudget || fails >= opt.failLimit) return Status.LIMIT;
                depth--;
                solver.trail().pop();
                IntVar x = decision[dVar[depth]];
                try {
                    if (dSplit[depth]) x.updateMin(dVal[depth] + 1);
                    else x.remove(dVal[depth]);
                    ok = propagate();
                } catch (Contradiction c) {
                    ok = false;
                }
                if (!ok) fails++;
            }
        }
    }

    private void pushDecision(int xi, int v, boolean split) {
        if (depth == dVar.length) {
            dVar = java.util.Arrays.copyOf(dVar, depth * 2);
            dVal = java.util.Arrays.copyOf(dVal, depth * 2);
            dSplit = java.util.Arrays.copyOf(dSplit, depth * 2);
        }
        dVar[depth] = xi;
        dVal[depth] = v;
        dSplit[depth] = split;
        depth++;
    }

    private void recordSolution() {
        List<IntVar> all = solver.vars();
        int[] s = new int[all.size()];
        for (int i = 0; i < s.length; i++) {
            IntVar x = all.get(i);
            s[i] = x.isFixed() ? x.value() : x.min();
        }
        best = s;
        onSolution.accept(s);
    }

    private double logSpace() {
        double s = 0;
        for (IntVar x : decision) s += StrictMath.log(x.size());
        return s;
    }

    private void recordImpact(int xi, int v, double value) {
        if (impact[xi] == null) return;
        int k = v - impactBase[xi];
        double old = impact[xi][k];
        impact[xi][k] = old == 0 ? value : (old * 3 + value) / 4;
    }

    private int selectVar() {
        int bestI = -1;
        double bestScore = 0;
        for (int i = 0; i < decision.length; i++) {
            IntVar x = decision[i];
            if (x.isFixed()) continue;
            if (opt.varSel == VarSel.INPUT) return i;
            double score;
            switch (opt.varSel) {
                case FIRST_FAIL -> score = x.size();
                case DOM_WDEG -> {
                    double w = 0;
                    for (Propagator p : x.watchers()) {
                        if (p.isPassive()) continue;
                        int free = 0;
                        for (IntVar y : p.vars) if (!y.isFixed() && ++free >= 2) break;
                        if (free >= 2) w += wdeg[p.id];
                    }
                    score = x.size() / Math.max(w, 1e-9);
                }
                default -> {
                    // impact: prefer the variable whose values are expected to shrink the space most
                    double s = 0;
                    if (impact[i] == null) s = x.size();
                    else for (int v = x.min(); v != Integer.MAX_VALUE; v = x.next(v)) s += 1 - impact[i][v - impactBase[i]];
                    score = s;
                }
            }
            if (bestI < 0 || score < bestScore) {
                bestI = i;
                bestScore = score;
            }
        }
        return bestI;
    }

    private int selectValue(int xi) {
        IntVar x = decision[xi];
        switch (opt.valSel) {
            case MAX:
                return x.max();
            case MID: {
                int mid = x.min() + (x.max() - x.min()) / 2;
                int up = x.contains(mid) ? mid : x.next(mid);
                return up == Integer.MAX_VALUE ? x.max() : up;
            }
            case RANDOM: {
                int k = rnd.nextInt(x.size());
                int v = x.min();
                for (int i = 0; i < k; i++) v = x.next(v);
                return v;
            }
            default:
                if (opt.varSel == VarSel.IMPACT && impact[xi] != null) {
                    int bestV = x.min();
                    double bestImp = Double.MAX_VALUE;
                    for (int v = x.min(); v != Integer.MAX_VALUE; v = x.next(v)) {
                        double imp = impact[xi][v - impactBase[xi]];
                        if (imp < bestImp) {
                            bestImp = imp;
                            bestV = v;
                        }
                    }
                    return bestV;
                }
                return x.min();
        }
    }
}
