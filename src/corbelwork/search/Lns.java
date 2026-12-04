package corbelwork.search;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Solver;
import java.util.SplittableRandom;

/**
 * Large neighbourhood search (Shaw 1998) for minimisation or maximisation. After a first solution, each iteration fixes
 * a random part of the decision variables to their values in the incumbent, then runs a failure-limited branch and bound
 * over the rest with the incumbent's objective as the bound. Improvements become the new incumbent. Every choice comes
 * from the seed, and limits are counted in failures, so a run is reproducible.
 */
public final class Lns {
    public long nodes, fails, iterations, improvements;
    private int[] best;
    private long bestObj;

    /**
     * Runs LNS; returns the best solution found (values by variable id) or null if none. A positive
     * base.timeLimitMillis bounds the whole run, not each iteration.
     */
    public int[] run(Solver solver, IntVar[] decision, IntVar obj, boolean maximize, Search.Options base, int maxIterations, int freePercent, long failsPerIteration) {
        SplittableRandom rnd = new SplittableRandom(base.seed);
        long deadline = base.timeLimitMillis > 0 ? System.currentTimeMillis() + base.timeLimitMillis : Long.MAX_VALUE;
        Search.Options first = base.copy();
        first.solutionLimit = 1;
        Search s0 = new Search(solver, decision, first);
        s0.solve();
        nodes += s0.nodes;
        fails += s0.fails;
        best = s0.best();
        if (best == null) return null;
        bestObj = best[obj.id];
        for (int it = 0; it < maxIterations; it++) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) break;
            iterations++;
            solver.trail().push();
            boolean ok = true;
            try {
                for (IntVar x : decision) {
                    int roll = rnd.nextInt(100);
                    if (roll >= freePercent) x.instantiate(best[x.id]);
                }
            } catch (Contradiction c) {
                ok = false;
            }
            if (ok) {
                Search.Options o = base.copy();
                o.failLimit = failsPerIteration;
                o.lubyScale = 0;
                o.seed = rnd.nextLong();
                o.timeLimitMillis = deadline == Long.MAX_VALUE ? 0 : left;
                Search s = new Search(solver, decision, o);
                if (maximize) s.maximize(obj);
                else s.minimize(obj);
                s.setBound(bestObj);
                s.solve();
                nodes += s.nodes;
                fails += s.fails;
                if (s.best() != null) {
                    best = s.best();
                    bestObj = best[obj.id];
                    improvements++;
                }
            }
            solver.trail().pop();
        }
        return best;
    }

    public long bestObjective() {
        return bestObj;
    }
}
