package corbelwork.cli;

import corbelwork.cons.AllDifferent;
import corbelwork.model.Examples;
import corbelwork.search.Lns;
import corbelwork.search.Portfolio;
import corbelwork.search.Search;
import java.util.Locale;

/** Benchmarks on the built-in examples. Wall-clock numbers depend on the machine; node and failure counts do not. */
final class Bench {
    private Bench() {
    }

    private static void row(String name, String level, Search s, Examples.Built b, long nanos, String result) {
        double sec = nanos / 1e9;
        long props = b.model().solver.propagations();
        System.out.printf(Locale.ROOT, "%-28s %-7s %10d %10d %12d %8.3f %11.0f %11.0f  %s%n", name, level, s.nodes, s.fails, props, sec,
            s.nodes / Math.max(sec, 1e-9), props / Math.max(sec, 1e-9), result);
    }

    private static Search run(Examples.Built b, Search.Options o, boolean count) {
        o.solutionLimit = count ? 0 : 1;
        Search s = new Search(b.model().solver, b.decision(), o);
        if (b.objective() != null) s.minimize(b.objective());
        s.solve();
        return s;
    }

    private static Search.Options ff() {
        Search.Options o = new Search.Options();
        o.varSel = Search.VarSel.FIRST_FAIL;
        return o;
    }

    static void run(boolean quick) {
        // warm up the JIT on a small search so the first timed row is not mostly interpreter time
        for (int i = 0; i < 3; i++) run(Examples.queens(8, AllDifferent.Level.DOMAIN), ff(), true);
        System.out.printf(Locale.ROOT, "%-28s %-7s %10s %10s %12s %8s %11s %11s  %s%n", "problem", "level", "nodes", "fails", "propagations",
            "seconds", "nodes/s", "props/s", "result");
        int qn = quick ? 10 : 12;
        for (AllDifferent.Level l : AllDifferent.Level.values()) {
            Examples.Built b = Examples.queens(qn, l);
            long t = System.nanoTime();
            final long[] n = {0};
            Search.Options o = ff();
            o.solutionLimit = 0;
            Search s = new Search(b.model().solver, b.decision(), o).onSolution(v -> n[0]++);
            s.solve();
            row("queens " + qn + ", all solutions", lv(l), s, b, System.nanoTime() - t, n[0] + " solutions");
        }
        for (AllDifferent.Level l : AllDifferent.Level.values()) {
            Examples.Built b = Examples.sudoku(Examples.SUDOKU_HARD, l);
            long t = System.nanoTime();
            Search s = run(b, ff(), true);
            row("sudoku (Inkala 2012)", lv(l), s, b, System.nanoTime() - t, s.solutions + " solution");
        }
        int qcpOrder = quick ? 15 : 25, seeds = quick ? 2 : 5;
        for (AllDifferent.Level l : AllDifferent.Level.values()) {
            long nodes = 0, fails = 0, props = 0, solved = 0, t = System.nanoTime();
            for (int seed = 1; seed <= seeds; seed++) {
                Examples.Built b = Examples.quasigroup(qcpOrder, 42, seed, l);
                Search.Options o = new Search.Options();
                o.varSel = Search.VarSel.DOM_WDEG;
                o.failLimit = 200_000;
                Search s = run(b, o, false);
                nodes += s.nodes;
                fails += s.fails;
                props += b.model().solver.propagations();
                if (s.best() != null) solved++;
            }
            double sec = (System.nanoTime() - t) / 1e9;
            System.out.printf(Locale.ROOT, "%-28s %-7s %10d %10d %12d %8.3f %11.0f %11.0f  %d of %d solved (200k-failure limit each)%n",
                "quasigroup " + qcpOrder + ", 42% holes", lv(l), nodes, fails, props, sec, nodes / Math.max(sec, 1e-9), props / Math.max(sec, 1e-9),
                solved, seeds);
        }
        {
            Examples.Built b = Examples.magicSquare(4, true);
            long t = System.nanoTime();
            Search s = run(b, ff(), true);
            row("magic 4x4 up to symmetry", "domain", s, b, System.nanoTime() - t, s.solutions + " squares");
        }
        {
            Examples.Built b = Examples.jobShop(Examples.FT06);
            Search.Options o = new Search.Options();
            o.lubyScale = 100;
            long t = System.nanoTime();
            Search s = run(b, o, false);
            row("ft06 branch and bound", "-", s, b, System.nanoTime() - t, "makespan " + s.best()[b.objective().id] + (s.status() == Search.Status.COMPLETE ? ", proved" : ""));
        }
        {
            Examples.Built b = Examples.jobShop(Examples.FT06);
            Lns lns = new Lns();
            Search.Options o = new Search.Options();
            o.seed = 3;
            long t = System.nanoTime();
            lns.run(b.model().solver, b.decision(), b.objective(), false, o, 200, 60, 100);
            double sec = (System.nanoTime() - t) / 1e9;
            System.out.printf(Locale.ROOT, "%-28s %-7s %10d %10d %12d %8.3f %11.0f %11.0f  makespan %d after %d iterations (not a proof)%n", "ft06 LNS", "-",
                lns.nodes, lns.fails, b.model().solver.propagations(), sec, lns.nodes / Math.max(sec, 1e-9),
                b.model().solver.propagations() / Math.max(sec, 1e-9), lns.bestObjective(), lns.iterations);
        }
        {
            Examples.Built b = Examples.jobShop(Examples.FT06);
            Portfolio p = new Portfolio();
            long t = System.nanoTime();
            boolean done = p.run(b.model().solver, b.decision(), b.objective(), false, Portfolio.defaults(1), Long.MAX_VALUE / 4);
            double sec = (System.nanoTime() - t) / 1e9;
            System.out.printf(Locale.ROOT, "%-28s %-7s %10d %10d %12d %8.3f %11.0f %11.0f  makespan %d%s%n", "ft06 portfolio", "-", p.nodes, p.fails,
                b.model().solver.propagations(), sec, p.nodes / Math.max(sec, 1e-9), b.model().solver.propagations() / Math.max(sec, 1e-9),
                p.best()[b.objective().id], done ? ", proved" : "");
        }
        int cities = quick ? 9 : 11;
        {
            Examples.Built b = Examples.tsp(Examples.tspDistances(cities, 1));
            long t = System.nanoTime();
            Search s = run(b, new Search.Options(), false);
            row("tsp " + cities + " cities (circuit)", "domain", s, b, System.nanoTime() - t,
                "length " + s.best()[b.objective().id] + (s.status() == Search.Status.COMPLETE ? ", proved" : ""));
        }
    }

    private static String lv(AllDifferent.Level l) {
        return l.name().toLowerCase(Locale.ROOT);
    }
}
