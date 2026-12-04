package corbelwork.test;

import static corbelwork.test.Tests.check;
import static corbelwork.test.Tests.eq;
import static corbelwork.test.Tests.test;

import corbelwork.cons.AllDifferent;
import corbelwork.model.Examples;
import corbelwork.search.Lns;
import corbelwork.search.Portfolio;
import corbelwork.search.Search;
import java.util.List;

/** Known answers: solution counts, optima, and determinism of the heuristics, LNS and the portfolio. */
final class ModelTests {
    private ModelTests() {
    }

    static long count(Examples.Built b, Search.Options o) {
        o.solutionLimit = 0;
        long[] n = {0};
        Search s = new Search(b.model().solver, b.decision(), o);
        s.onSolution(v -> {
            check(b.model().satisfied(v), "solution violates a checker");
            n[0]++;
        });
        s.solve();
        return n[0];
    }

    static Search optimise(Examples.Built b, Search.Options o) {
        Search s = new Search(b.model().solver, b.decision(), o);
        if (b.maximize()) s.maximize(b.objective());
        else s.minimize(b.objective());
        s.onSolution(v -> check(b.model().satisfied(v), "solution violates a checker"));
        s.solve();
        return s;
    }

    static Search.Options opts(Search.VarSel v) {
        Search.Options o = new Search.Options();
        o.varSel = v;
        return o;
    }

    static void register() {
        test("queens: 4, 6, 8 have 2, 4, 92 solutions at every alldifferent level", () -> {
            int[][] want = {{4, 2}, {6, 4}, {8, 92}};
            for (int[] w : want) {
                for (AllDifferent.Level l : AllDifferent.Level.values()) {
                    eq((long) w[1], count(Examples.queens(w[0], l), opts(Search.VarSel.FIRST_FAIL)), "queens " + w[0] + " " + l);
                }
            }
        });
        test("queens: 10 has 724 solutions with dom/wdeg and with impact", () -> {
            eq(724L, count(Examples.queens(10, AllDifferent.Level.DOMAIN), opts(Search.VarSel.DOM_WDEG)), "dom/wdeg");
            eq(724L, count(Examples.queens(10, AllDifferent.Level.BOUNDS), opts(Search.VarSel.IMPACT)), "impact");
        });
        test("sudoku: the hard puzzle has exactly one solution, at every level", () -> {
            for (AllDifferent.Level l : AllDifferent.Level.values()) {
                Examples.Built b = Examples.sudoku(Examples.SUDOKU_HARD, l);
                eq(1L, count(b, opts(Search.VarSel.FIRST_FAIL)), "solutions " + l);
            }
            Examples.Built b = Examples.sudoku(Examples.SUDOKU_HARD, AllDifferent.Level.DOMAIN);
            Search s = new Search(b.model().solver, b.decision(), opts(Search.VarSel.FIRST_FAIL));
            s.solve();
            StringBuilder row = new StringBuilder();
            for (int i = 0; i < 9; i++) row.append(s.best()[i]);
            eq("812753649", row.toString(), "first row");
        });
        test("magic squares: order 3 has 8, one up to symmetry", () -> {
            eq(8L, count(Examples.magicSquare(3, false), opts(Search.VarSel.FIRST_FAIL)), "all");
            eq(1L, count(Examples.magicSquare(3, true), opts(Search.VarSel.FIRST_FAIL)), "up to symmetry");
        });
        test("magic squares: order 4 has 880 up to rotation and reflection", () -> {
            eq(880L, count(Examples.magicSquare(4, true), opts(Search.VarSel.FIRST_FAIL)), "order 4");
        });
        test("colouring: Petersen needs 3 colours, Grötzsch needs 4", () -> {
            Search a = optimise(Examples.colouring(10, Examples.petersen()), opts(Search.VarSel.DOM_WDEG));
            eq(3, a.best()[Examples.colouring(10, Examples.petersen()).objective().id], "Petersen");
            eq(Search.Status.COMPLETE, a.status(), "Petersen proved");
            Examples.Built g = Examples.colouring(11, Examples.grotzsch());
            Search b = optimise(g, opts(Search.VarSel.DOM_WDEG));
            eq(4, b.best()[g.objective().id], "Grötzsch");
        });
        test("job shop: ft06 optimum is 55, proved by branch and bound", () -> {
            Examples.Built b = Examples.jobShop(Examples.FT06);
            Search.Options o = opts(Search.VarSel.DOM_WDEG);
            o.lubyScale = 100;
            Search s = optimise(b, o);
            eq(Search.Status.COMPLETE, s.status(), "search finished");
            eq(55, s.best()[b.objective().id], "makespan");
        });
        test("job shop: LNS on ft06 finds a valid schedule no better than 55 and reaches 55", () -> {
            Examples.Built b = Examples.jobShop(Examples.FT06);
            Lns lns = new Lns();
            Search.Options o = opts(Search.VarSel.DOM_WDEG);
            o.seed = 3;
            int[] best = lns.run(b.model().solver, b.decision(), b.objective(), false, o, 200, 60, 100);
            check(b.model().satisfied(best), "LNS schedule is valid");
            eq(55L, lns.bestObjective(), "LNS makespan");
        });
        test("tsp: circuit + element optimum equals brute force over all tours (8 cities, 3 instances)", () -> {
            for (long seed = 1; seed <= 3; seed++) {
                int[][] d = Examples.tspDistances(8, seed);
                Examples.Built b = Examples.tsp(d);
                Search s = optimise(b, opts(Search.VarSel.DOM_WDEG));
                eq(Search.Status.COMPLETE, s.status(), "finished");
                eq(bruteTsp(d), s.best()[b.objective().id], "tour length seed " + seed);
            }
        });
        test("car sequencing: the CSPLib example has a valid sequence", () -> {
            Examples.Built b = Examples.carSequencing();
            Search s = new Search(b.model().solver, b.decision(), opts(Search.VarSel.DOM_WDEG));
            s.solve();
            check(s.best() != null && b.model().satisfied(s.best()), "valid sequence");
        });
        test("nurses: the toy roster needs at most two nights per nurse", () -> {
            Examples.Built b = Examples.nurses();
            Search s = optimise(b, opts(Search.VarSel.DOM_WDEG));
            eq(Search.Status.COMPLETE, s.status(), "proved");
            eq(2, s.best()[b.objective().id], "most nights");
        });
        test("determinism: same seed, same nodes and answer; portfolio too", () -> {
            for (Search.VarSel v : Search.VarSel.values()) {
                long[] nodes = new long[2];
                for (int k = 0; k < 2; k++) {
                    Examples.Built b = Examples.quasigroup(12, 45, 5, AllDifferent.Level.BOUNDS);
                    Search.Options o = opts(v);
                    o.valSel = Search.ValSel.RANDOM;
                    o.lubyScale = 20;
                    o.seed = 9;
                    Search s = new Search(b.model().solver, b.decision(), o);
                    s.solve();
                    check(s.best() != null && b.model().satisfied(s.best()), "quasigroup solved");
                    nodes[k] = s.nodes;
                }
                eq(nodes[0], nodes[1], "nodes with " + v);
            }
            long[] pf = new long[2];
            for (int k = 0; k < 2; k++) {
                Examples.Built b = Examples.jobShop(Examples.FT06);
                Portfolio p = new Portfolio();
                boolean done = p.run(b.model().solver, b.decision(), b.objective(), false, Portfolio.defaults(4), 1_000_000);
                check(done, "portfolio finished");
                eq(55, p.best()[b.objective().id], "portfolio makespan");
                pf[k] = p.nodes;
            }
            eq(pf[0], pf[1], "portfolio nodes");
        });
    }

    static int bruteTsp(int[][] d) {
        int n = d.length;
        int[] p = new int[n - 1];
        for (int i = 0; i < n - 1; i++) p[i] = i + 1;
        int best = Integer.MAX_VALUE;
        List<int[]> perms = new java.util.ArrayList<>();
        permute(p, 0, perms);
        for (int[] q : perms) {
            int len = d[0][q[0]] + d[q[n - 2]][0];
            for (int i = 0; i + 1 < n - 1; i++) len += d[q[i]][q[i + 1]];
            best = Math.min(best, len);
        }
        return best;
    }

    static void permute(int[] a, int k, List<int[]> out) {
        if (k == a.length) {
            out.add(a.clone());
            return;
        }
        for (int i = k; i < a.length; i++) {
            int t = a[k];
            a[k] = a[i];
            a[i] = t;
            permute(a, k + 1, out);
            a[i] = a[k];
            a[k] = t;
        }
    }
}
