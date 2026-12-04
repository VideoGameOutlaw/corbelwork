package corbelwork.test;

import static corbelwork.test.Tests.check;
import static corbelwork.test.Tests.test;

import corbelwork.cons.AllDifferent;
import corbelwork.cons.Linear;
import corbelwork.core.IntVar;
import corbelwork.model.Model;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.TreeSet;

/**
 * Each propagator alone, checked by brute force over its own constraint: it must never remove a value that some solution
 * uses (soundness), must fail only when there is no solution, and must reach the consistency it claims: domain
 * consistency leaves only supported values; bounds(Z) consistency leaves both bounds of every variable supported when
 * every other variable ranges over its whole interval.
 */
final class PropagatorTests {
    private PropagatorTests() {
    }

    enum Claim { NONE, DOMAIN, BOUNDS }

    interface Poster {
        void post(Model m, IntVar[] x, SplittableRandom r);
    }

    static List<TreeSet<Integer>> supports(Model m, int[][] doms) {
        List<TreeSet<Integer>> sup = new ArrayList<>();
        for (int i = 0; i < doms.length; i++) sup.add(new TreeSet<>());
        int n = doms.length;
        int[] idx = new int[n], val = new int[m.vars().size()];
        while (true) {
            for (int i = 0; i < n; i++) val[i] = doms[i][idx[i]];
            if (m.satisfied(val)) for (int i = 0; i < n; i++) sup.get(i).add(val[i]);
            int i = n - 1;
            while (i >= 0 && idx[i] == doms[i].length - 1) idx[i--] = 0;
            if (i < 0) break;
            idx[i]++;
        }
        return sup;
    }

    static void run(String what, long seeds, int nVars, int lo, int hi, Claim claim, Poster poster) {
        for (long seed = 1; seed <= seeds; seed++) {
            SplittableRandom r = new SplittableRandom(seed * 104729 + what.hashCode());
            int[][] doms = new int[nVars][];
            for (int i = 0; i < nVars; i++) doms[i] = RandomCsp.randomDomain(r, lo, hi, 2 + r.nextInt(hi - lo));
            Model m = new Model();
            IntVar[] x = new IntVar[nVars];
            for (int i = 0; i < nVars; i++) x[i] = m.intVar("x" + i, doms[i]);
            poster.post(m, x, r);
            List<TreeSet<Integer>> sup = supports(m, doms);
            boolean any = !sup.get(0).isEmpty();
            String where = what + " seed " + seed + " domains " + Arrays.deepToString(doms);
            boolean ok = m.solver.propagate();
            if (!ok) {
                check(!any, "failed although solutions exist: " + where);
                continue;
            }
            for (int i = 0; i < nVars; i++) {
                for (int v : sup.get(i)) check(x[i].contains(v), "removed supported value " + v + " of x" + i + ": " + where + " now " + Arrays.toString(x[i].values()));
            }
            if (claim == Claim.DOMAIN) {
                check(any, "no solution but propagation did not fail: " + where);
                for (int i = 0; i < nVars; i++) {
                    for (int v : x[i].values()) check(sup.get(i).contains(v), "kept unsupported value " + v + " of x" + i + ": " + where);
                }
            }
            if (claim == Claim.BOUNDS) {
                int[][] box = new int[nVars][];
                for (int i = 0; i < nVars; i++) {
                    box[i] = new int[x[i].max() - x[i].min() + 1];
                    for (int k = 0; k < box[i].length; k++) box[i][k] = x[i].min() + k;
                }
                List<TreeSet<Integer>> rel = supports(m, box);
                for (int i = 0; i < nVars; i++) {
                    check(rel.get(i).contains(x[i].min()) && rel.get(i).contains(x[i].max()),
                        "bound of x" + i + " " + x[i].min() + ".." + x[i].max() + " has no interval support: " + where);
                }
            }
        }
    }

    static int[] coefs(SplittableRandom r, int n, boolean unit) {
        int[] a = new int[n];
        for (int i = 0; i < n; i++) {
            a[i] = unit ? (r.nextBoolean() ? 1 : -1) : r.nextInt(-4, 5);
            if (a[i] == 0) a[i] = 2;
        }
        return a;
    }

    static void register() {
        test("propagator: linear <= and >= are sound and bounds(Z) consistent", () -> run("linear-ineq", 400, 3, -4, 5, Claim.BOUNDS,
            (m, x, r) -> m.linear(coefs(r, 3, false), x, r.nextBoolean() ? Linear.Op.LE : Linear.Op.GE, r.nextInt(-8, 9))));
        test("propagator: linear = with unit coefficients is bounds(Z) consistent", () -> run("linear-eq", 400, 3, -4, 5, Claim.BOUNDS,
            (m, x, r) -> m.linear(coefs(r, 3, true), x, Linear.Op.EQ, r.nextInt(-5, 6))));
        test("propagator: linear = with any coefficients is sound", () -> run("linear-eq-any", 400, 3, -4, 5, Claim.NONE,
            (m, x, r) -> m.linear(coefs(r, 3, false), x, Linear.Op.EQ, r.nextInt(-8, 9))));
        test("propagator: linear != is domain consistent", () -> run("linear-ne", 300, 3, -3, 3, Claim.DOMAIN,
            (m, x, r) -> m.linearNe(coefs(r, 2, false), new IntVar[] {x[0], x[1]}, r.nextInt(-4, 5))));
        test("propagator: domain alldifferent removes every unsupported value", () -> run("alldiff-domain", 500, 5, 0, 5, Claim.DOMAIN,
            (m, x, r) -> m.allDifferent(x, AllDifferent.Level.DOMAIN)));
        test("propagator: bounds alldifferent is bounds(Z) consistent", () -> run("alldiff-bounds", 500, 5, 0, 5, Claim.BOUNDS,
            (m, x, r) -> m.allDifferent(x, AllDifferent.Level.BOUNDS)));
        test("propagator: element is domain consistent", () -> run("element", 300, 2, -1, 6, Claim.DOMAIN, (m, x, r) -> {
            int[] t = new int[2 + r.nextInt(6)];
            for (int i = 0; i < t.length; i++) t[i] = r.nextInt(-1, 7);
            m.element(x[0], t, x[1]);
        }));
        test("propagator: compact-table is domain consistent on multi-word tables", () -> run("table", 300, 3, -1, 6, Claim.DOMAIN, (m, x, r) -> {
            List<int[]> tuples = new ArrayList<>();
            int keep = 20 + r.nextInt(70);
            for (int a = -1; a <= 6; a++) for (int b = -1; b <= 6; b++) for (int c = -1; c <= 6; c++) if (r.nextInt(100) < keep) tuples.add(new int[] {a, b, c});
            m.table(x, tuples.toArray(new int[0][]));
        }));
        test("propagator: gcc is sound", () -> run("gcc", 300, 4, 0, 3, Claim.NONE, (m, x, r) -> {
            int[] lo = new int[4], hi = new int[4];
            for (int i = 0; i < 4; i++) {
                lo[i] = r.nextInt(2);
                hi[i] = lo[i] + r.nextInt(3);
            }
            m.gcc(x, new int[] {0, 1, 2, 3}, lo, hi);
        }));
        test("propagator: cumulative with edge-finding is sound", () -> run("cumulative", 1500, 4, 0, 6, Claim.NONE, (m, x, r) -> {
            int[] d = new int[4], c = new int[4];
            for (int i = 0; i < 4; i++) {
                d[i] = 1 + r.nextInt(3);
                c[i] = 1 + r.nextInt(2);
            }
            m.cumulative(x, d, c, 1 + r.nextInt(2));
        }));
        test("propagator: circuit and subcircuit are sound", () -> run("circuit", 400, 4, 0, 3, Claim.NONE, (m, x, r) -> {
            if (r.nextBoolean()) m.circuit(x, 0);
            else m.subcircuit(x, 0);
        }));
        test("propagator: lex is sound", () -> run("lex", 400, 4, 0, 3, Claim.NONE,
            (m, x, r) -> m.lex(new IntVar[] {x[0], x[1]}, new IntVar[] {x[2], x[3]}, r.nextBoolean())));
        test("propagator: reified linear and reified equality are sound; clauses are domain consistent", () -> {
            run("reif-le", 300, 3, -1, 3, Claim.NONE, (m, x, r) -> m.reifLe(x[0], coefs(r, 2, false), new IntVar[] {x[1], x[2]}, r.nextInt(-3, 4)));
            run("reif-eq", 300, 2, -1, 3, Claim.DOMAIN, (m, x, r) -> m.reifEq(x[0], x[1], r.nextInt(-1, 4), r.nextBoolean()));
            run("clause", 300, 3, 0, 1, Claim.DOMAIN, (m, x, r) -> m.clause(new IntVar[] {x[0], x[1]}, new IntVar[] {x[2]}));
        });
    }
}
