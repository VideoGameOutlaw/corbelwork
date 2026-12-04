package corbelwork.cli;

import corbelwork.cons.AllDifferent;
import corbelwork.cons.Linear;
import corbelwork.core.IntVar;
import corbelwork.model.Examples;
import corbelwork.model.Model;
import corbelwork.search.Search;

/**
 * Records runs for the browser page's tests: the page's TypeScript port must reproduce these solution counts, first
 * solutions, node and failure counts with the same deterministic heuristic (smallest domain first, ties to the lowest
 * index, smallest value first, binary x = v / x != v branching, no restarts).
 */
public final class Record {
    private Record() {
    }

    /** The page's small scheduling puzzle: six unit jobs on one machine in slots 0..5. */
    public static final int[][] SCHED_PRECEDENCES = {{0, 2}, {1, 3}, {2, 4}, {3, 5}};
    public static final int[][] SCHED_PENALTY = {
        {0, 1, 2, 3, 4, 5}, {0, 0, 1, 2, 3, 4}, {3, 2, 0, 0, 1, 2}, {2, 1, 0, 1, 2, 3}, {5, 4, 3, 1, 0, 0}, {4, 3, 2, 1, 0, 0}};
    public static final int SCHED_BUDGET = 4;

    /**
     * Variables in creation order: s[0..5] in 0..5, then pen[0..5] in 0..5. Constraints: alldifferent(s), s[a] + 1 <= s[b]
     * for each precedence, pen[i] = SCHED_PENALTY[i][s[i]] (element), sum(pen) <= SCHED_BUDGET. Decisions: s.
     */
    public static Examples.Built schedule(AllDifferent.Level level) {
        Model m = new Model();
        IntVar[] s = m.intVars("s", 6, 0, 5);
        IntVar[] pen = m.intVars("pen", 6, 0, 5);
        m.allDifferent(s, level);
        for (int[] p : SCHED_PRECEDENCES) m.lessEq(s[p[0]], 1, s[p[1]]);
        for (int i = 0; i < 6; i++) m.element(s[i], SCHED_PENALTY[i], pen[i]);
        int[] ones = {1, 1, 1, 1, 1, 1};
        m.linear(ones, pen, Linear.Op.LE, SCHED_BUDGET);
        return new Examples.Built(m, s, null, false);
    }

    /** A moderate puzzle (solved by propagation plus a little search) for the page. */
    public static final String SUDOKU_EASY = "53..7....6..195....98....6.8...6...34..8.3..17...2...6.6....28....419..5....8..79";

    /** A 17-clue puzzle (the fewest clues a proper Sudoku can have) that needs real search. */
    public static final String SUDOKU_17 = ".......1.4.........2...........5.4.7..8...3....1.9....3..4..2...5.1........8.6...";

    static String run(String name, Examples.Built b, String level) {
        Search.Options o = new Search.Options();
        o.varSel = Search.VarSel.FIRST_FAIL;
        o.valSel = Search.ValSel.MIN;
        o.solutionLimit = 0;
        long[] count = {0};
        int[][] first = {null};
        IntVar[] d = b.decision();
        Search s = new Search(b.model().solver, d, o);
        s.onSolution(v -> {
            if (count[0]++ == 0) {
                first[0] = new int[d.length];
                for (int i = 0; i < d.length; i++) first[0][i] = v[d[i].id];
            }
        });
        s.solve();
        StringBuilder f = new StringBuilder("[");
        if (first[0] != null) for (int i = 0; i < first[0].length; i++) f.append(i == 0 ? "" : ",").append(first[0][i]);
        f.append(']');
        return "    {\"puzzle\": \"" + name + "\", \"level\": \"" + level + "\", \"solutions\": " + count[0] + ", \"nodes\": " + s.nodes
            + ", \"fails\": " + s.fails + ", \"first\": " + (first[0] == null ? "null" : f) + "}";
    }

    public static String json() {
        StringBuilder out = new StringBuilder("{\n  \"heuristic\": \"first-fail, lowest index on ties, min value, x = v then x != v\",\n  \"runs\": [\n");
        java.util.List<String> rows = new java.util.ArrayList<>();
        for (AllDifferent.Level l : AllDifferent.Level.values()) {
            String lv = l.name().toLowerCase(java.util.Locale.ROOT);
            for (int n = 4; n <= 10; n++) rows.add(run("queens-" + n, Examples.queens(n, l), lv));
            rows.add(run("sudoku-easy", Examples.sudoku(SUDOKU_EASY, l), lv));
            rows.add(run("sudoku-hard", Examples.sudoku(Examples.SUDOKU_HARD, l), lv));
            rows.add(run("sudoku-17", Examples.sudoku(SUDOKU_17, l), lv));
            rows.add(run("schedule", schedule(l), lv));
        }
        out.append(String.join(",\n", rows)).append("\n  ]\n}\n");
        return out.toString();
    }
}
