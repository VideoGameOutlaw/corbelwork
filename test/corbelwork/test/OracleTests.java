package corbelwork.test;

import static corbelwork.test.Tests.eq;
import static corbelwork.test.Tests.test;

import corbelwork.cons.AllDifferent;
import corbelwork.model.Model;
import corbelwork.search.Search;
import java.util.TreeSet;

/** The solver against brute-force enumeration on random small CSPs with every constraint type. */
final class OracleTests {
    private OracleTests() {
    }

    static TreeSet<String> solveAll(Model m, int n, Search.Options o, boolean reversed) {
        TreeSet<String> out = new TreeSet<>();
        o.solutionLimit = 0;
        corbelwork.core.IntVar[] dec = m.vars().toArray(new corbelwork.core.IntVar[0]);
        // reversed order decides reified booleans and clause literals last instead of first, and so on
        if (reversed) java.util.Collections.reverse(java.util.Arrays.asList(dec));
        Search s = new Search(m.solver, dec, o);
        s.onSolution(v -> {
            if (!out.add(java.util.Arrays.toString(java.util.Arrays.copyOf(v, n)))) throw new AssertionError("solution found twice");
        });
        s.solve();
        return out;
    }

    static int sat, unsat;

    static void compare(long seeds, int nVars, int nCons, String only) {
        Search.VarSel[] vs = Search.VarSel.values();
        Search.ValSel[] ls = {Search.ValSel.MIN, Search.ValSel.MAX, Search.ValSel.MID, Search.ValSel.RANDOM, Search.ValSel.SPLIT};
        for (long seed = 1; seed <= seeds; seed++) {
            RandomCsp csp = new RandomCsp(seed * 7919 + nVars, nVars, nCons, only);
            TreeSet<String> want = RandomCsp.bruteForce(csp.build(AllDifferent.Level.VALUE), csp.domains);
            if (want.isEmpty()) unsat++;
            else sat++;
            for (AllDifferent.Level level : AllDifferent.Level.values()) {
                Search.Options o = new Search.Options();
                o.varSel = vs[(int) ((seed + level.ordinal()) % vs.length)];
                o.valSel = ls[(int) ((seed * 3 + level.ordinal()) % ls.length)];
                o.seed = seed;
                TreeSet<String> got = solveAll(csp.build(level), nVars, o, (seed & 2) == 2);
                eq(want, got, "solutions of random CSP seed " + seed + " (" + (only == null ? "mixed" : only) + ", " + level + ", " + o.varSel + "/" + o.valSel + ")");
            }
        }
    }

    /** The best objective sum(c x) over every assignment the checkers accept, or null if none does. */
    static Long bruteOptimum(Model m, int[][] doms, int[] c, boolean maximize) {
        int n = doms.length;
        int[] idx = new int[n], val = new int[m.vars().size()];
        Long best = null;
        while (true) {
            long obj = 0;
            for (int i = 0; i < n; i++) {
                val[i] = doms[i][idx[i]];
                obj += (long) c[i] * val[i];
            }
            if (m.satisfied(val) && (best == null || (maximize ? obj > best : obj < best))) best = obj;
            int i = n - 1;
            while (i >= 0 && idx[i] == doms[i].length - 1) idx[i--] = 0;
            if (i < 0) break;
            idx[i]++;
        }
        return best;
    }

    /** Builds the CSP plus obj = sum(c x); returns the decision variables followed by obj. */
    static corbelwork.core.IntVar[] withObjective(Model m, int[] c) {
        int n = c.length;
        corbelwork.core.IntVar[] all = java.util.Arrays.copyOf(m.vars().toArray(new corbelwork.core.IntVar[0]), n + 1);
        all[n] = m.intVar("obj", -1000, 1000);
        int[] a = java.util.Arrays.copyOf(c, n + 1);
        a[n] = -1;
        m.linear(a, all, corbelwork.cons.Linear.Op.EQ, 0);
        return all;
    }

    static void optimise(long seeds) {
        Search.VarSel[] vs = Search.VarSel.values();
        Search.ValSel[] ls = Search.ValSel.values();
        int proved = 0, none = 0;
        for (long seed = 1; seed <= seeds; seed++) {
            int nVars = 5;
            RandomCsp csp = new RandomCsp(seed * 104723 + 11, nVars, 3, null);
            java.util.SplittableRandom r = new java.util.SplittableRandom(seed);
            int[] c = new int[nVars];
            for (int i = 0; i < nVars; i++) c[i] = r.nextInt(-3, 4);
            boolean max = r.nextBoolean();
            Long want = bruteOptimum(csp.build(AllDifferent.Level.VALUE), csp.domains, c, max);
            if (want == null) none++;
            String where = "seed " + seed + (max ? " maximize " : " minimize ") + java.util.Arrays.toString(c);
            AllDifferent.Level level = AllDifferent.Level.values()[(int) (seed % 3)];
            // branch and bound, with and without restarts
            Model m = csp.build(level);
            corbelwork.core.IntVar[] x = withObjective(m, c);
            corbelwork.core.IntVar obj = x[nVars];
            Search.Options o = new Search.Options();
            o.varSel = vs[(int) (seed % vs.length)];
            o.valSel = ls[(int) ((seed / 4) % ls.length)];
            o.lubyScale = seed % 3 == 0 ? 2 : 0;
            o.seed = seed;
            Search s = new Search(m.solver, java.util.Arrays.copyOf(x, nVars), o);
            if (max) s.maximize(obj);
            else s.minimize(obj);
            eq(Search.Status.COMPLETE, s.solve(), "branch and bound finishes: " + where);
            if (want == null) eq(null, s.best(), "no solution: " + where);
            else {
                eq(want, (long) s.best()[obj.id], "branch and bound optimum: " + where);
                Tests.check(m.satisfied(s.best()), "optimal assignment satisfies every checker: " + where);
                proved++;
            }
            // the portfolio proves the same optimum
            Model mp = csp.build(level);
            corbelwork.core.IntVar[] xp = withObjective(mp, c);
            corbelwork.search.Portfolio p = new corbelwork.search.Portfolio();
            Tests.check(p.run(mp.solver, java.util.Arrays.copyOf(xp, nVars), xp[nVars], max, corbelwork.search.Portfolio.defaults(seed), 1_000_000),
                "portfolio finishes: " + where);
            eq(want, p.best() == null ? null : (long) p.best()[xp[nVars].id], "portfolio optimum: " + where);
            // LNS finds valid solutions and never claims better than the optimum
            Model ml = csp.build(level);
            corbelwork.core.IntVar[] xl = withObjective(ml, c);
            corbelwork.search.Lns lns = new corbelwork.search.Lns();
            Search.Options lo = new Search.Options();
            lo.seed = seed;
            int[] got = lns.run(ml.solver, java.util.Arrays.copyOf(xl, nVars), xl[nVars], max, lo, 20, 50, 10);
            if (want == null) eq(null, got, "LNS finds nothing: " + where);
            else if (got != null) {
                long g = got[xl[nVars].id];
                Tests.check(ml.satisfied(got), "LNS solution satisfies every checker: " + where);
                eq(g, lns.bestObjective(), "LNS reports its incumbent's objective: " + where);
                Tests.check(max ? g <= want : g >= want, "LNS objective " + g + " is not better than the optimum " + want + ": " + where);
            }
        }
        Tests.check(proved > seeds / 4 && none > seeds / 20, "both feasible (" + proved + ") and infeasible (" + none + ") instances occur");
    }

    static void register() {
        for (String kind : RandomCsp.KINDS) {
            test("oracle: " + kind + " alone, 120 random CSPs, every alldifferent level and heuristic", () -> compare(120, 4, 2, kind));
        }
        test("oracle: 400 random CSPs mixing every constraint type", () -> compare(400, 5, 4, null));
        test("oracle: 150 larger random CSPs with six variables", () -> compare(150, 6, 5, null));
        test("oracle: 300 random CSPs with two constraints, a quarter or more each satisfiable and unsatisfiable", () -> {
            sat = 0;
            unsat = 0;
            // the mixed runs above are mostly unsatisfiable; with two constraints per model both kinds are common
            compare(300, 5, 2, null);
            Tests.check(sat >= 75 && unsat >= 75, "random CSPs: " + sat + " satisfiable, " + unsat + " unsatisfiable");
        });
        test("oracle: optimisation of random objectives, branch and bound and portfolio equal brute force, LNS never better", () -> optimise(400));
    }
}
