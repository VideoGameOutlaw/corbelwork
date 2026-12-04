package corbelwork.search;

import corbelwork.core.IntVar;
import corbelwork.core.Solver;
import java.util.ArrayList;
import java.util.List;

/**
 * A deterministic portfolio: several search configurations take turns on one store, each turn allowing a doubling
 * number of failures. Each configuration keeps its own heuristic state between turns. Objective bounds are shared, so a
 * solution found by one configuration prunes the others. It ends when a configuration finishes its search (proving the
 * answer) or, for satisfaction, finds a solution. No threads: the interleaving, and therefore the answer and the
 * statistics, depend only on the seed.
 */
public final class Portfolio {
    public long nodes, fails;
    public String winner = "";
    /** A wall-clock limit for the whole run in milliseconds (0: none); the run then ends unproved. */
    public long timeLimitMillis;
    private int[] best;

    public static List<Search.Options> defaults(long seed) {
        List<Search.Options> l = new ArrayList<>();
        Search.Options a = new Search.Options();
        a.varSel = Search.VarSel.DOM_WDEG;
        a.lubyScale = 64;
        a.seed = seed;
        Search.Options b = new Search.Options();
        b.varSel = Search.VarSel.IMPACT;
        b.lubyScale = 64;
        b.seed = seed + 1;
        Search.Options c = new Search.Options();
        c.varSel = Search.VarSel.FIRST_FAIL;
        c.seed = seed + 2;
        Search.Options d = new Search.Options();
        d.varSel = Search.VarSel.DOM_WDEG;
        d.valSel = Search.ValSel.RANDOM;
        d.lubyScale = 32;
        d.seed = seed + 3;
        l.add(a);
        l.add(b);
        l.add(c);
        l.add(d);
        return l;
    }

    /** Returns true if the search space was exhausted (so the best solution is optimal, or none exists). */
    public boolean run(Solver solver, IntVar[] decision, IntVar obj, boolean maximize, List<Search.Options> configs, long maxFails) {
        List<Search> searches = new ArrayList<>();
        for (Search.Options o : configs) {
            Search s = new Search(solver, decision, o.copy());
            if (obj != null) {
                if (maximize) s.maximize(obj);
                else s.minimize(obj);
            }
            searches.add(s);
        }
        long budget = 100;
        long deadline = timeLimitMillis > 0 ? System.currentTimeMillis() + timeLimitMillis : Long.MAX_VALUE;
        while (fails < maxFails) {
            for (int k = 0; k < searches.size(); k++) {
                Search s = searches.get(k);
                Search.Options o = optionsOf(s);
                if (deadline != Long.MAX_VALUE) {
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0) return false;
                    o.timeLimitMillis = left;
                }
                if (best != null && obj != null) s.setBound(best[obj.id]);
                long f0 = s.fails, n0 = s.nodes;
                o.failLimit = s.fails + budget;
                Search.Status st = s.solve();
                fails += s.fails - f0;
                nodes += s.nodes - n0;
                if (s.best() != null && (best == null || obj == null || better(s.best()[obj.id], best[obj.id], maximize))) {
                    best = s.best();
                    winner = configs.get(k).varSel + "/" + configs.get(k).valSel;
                }
                if (st == Search.Status.COMPLETE) return true;
                if (obj == null && best != null) return false;
            }
            budget *= 2;
        }
        return false;
    }

    private static boolean better(long a, long b, boolean maximize) {
        return maximize ? a > b : a < b;
    }

    private static Search.Options optionsOf(Search s) {
        return s.options();
    }

    public int[] best() {
        return best;
    }
}
