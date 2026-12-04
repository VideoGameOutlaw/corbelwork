package corbelwork.model;

import corbelwork.cons.AllDifferent;
import corbelwork.cons.Linear;
import corbelwork.core.IntVar;
import java.util.SplittableRandom;

/** Example models built with the Java API. Each returns the model with its decision variables and objective. */
public final class Examples {
    private Examples() {
    }

    /** A built model: decision variables in branching order, and an objective (or null). */
    public record Built(Model model, IntVar[] decision, IntVar objective, boolean maximize) {
    }

    /** N-queens: q[i] is the column of the queen in row i; columns and both diagonals all differ. */
    public static Built queens(int n, AllDifferent.Level level) {
        Model m = new Model();
        IntVar[] q = m.intVars("q", n, 0, n - 1);
        IntVar[] d1 = new IntVar[n], d2 = new IntVar[n];
        for (int i = 0; i < n; i++) {
            d1[i] = m.intVar("u[" + i + "]", i, n - 1 + i);
            d2[i] = m.intVar("v[" + i + "]", -i, n - 1 - i);
            m.linear(new int[] {1, -1}, new IntVar[] {q[i], d1[i]}, Linear.Op.EQ, -i);
            m.linear(new int[] {1, -1}, new IntVar[] {q[i], d2[i]}, Linear.Op.EQ, i);
        }
        m.allDifferent(q, level);
        m.allDifferent(d1, level);
        m.allDifferent(d2, level);
        return new Built(m, q, null, false);
    }

    /** Arto Inkala's 2012 puzzle; it has exactly one solution. */
    public static final String SUDOKU_HARD = "8..........36......7..9.2...5...7.......457.....1...3...1....68..85...1..9....4..";

    /** Sudoku from an 81-character string (digits, '.' or '0' for blanks). */
    public static Built sudoku(String grid, AllDifferent.Level level) {
        Model m = new Model();
        IntVar[] c = new IntVar[81];
        for (int i = 0; i < 81; i++) {
            char ch = grid.charAt(i);
            c[i] = ch >= '1' && ch <= '9' ? m.intVar("c[" + i + "]", ch - '0', ch - '0') : m.intVar("c[" + i + "]", 1, 9);
        }
        for (int r = 0; r < 9; r++) {
            IntVar[] row = new IntVar[9], col = new IntVar[9], box = new IntVar[9];
            for (int k = 0; k < 9; k++) {
                row[k] = c[r * 9 + k];
                col[k] = c[k * 9 + r];
                box[k] = c[(r / 3 * 3 + k / 3) * 9 + r % 3 * 3 + k % 3];
            }
            m.allDifferent(row, level);
            m.allDifferent(col, level);
            m.allDifferent(box, level);
        }
        return new Built(m, c, null, false);
    }

    /**
     * Quasigroup completion: a Latin square of order n built as (i + j) mod n, shuffled by seeded row, column and symbol
     * permutations, with about holePercent of its cells blanked. Always completable.
     */
    public static Built quasigroup(int n, int holePercent, long seed, AllDifferent.Level level) {
        SplittableRandom r = new SplittableRandom(seed);
        int[] pr = perm(n, r), pc = perm(n, r), ps = perm(n, r);
        Model m = new Model();
        IntVar[][] g = new IntVar[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int v = ps[(pr[i] + pc[j]) % n];
                int roll = r.nextInt(100);
                g[i][j] = roll < holePercent ? m.intVar("g[" + i + "," + j + "]", 0, n - 1) : m.intVar("g[" + i + "," + j + "]", v, v);
            }
        }
        IntVar[] all = new IntVar[n * n];
        for (int i = 0; i < n; i++) {
            IntVar[] col = new IntVar[n];
            for (int j = 0; j < n; j++) {
                col[j] = g[j][i];
                all[i * n + j] = g[i][j];
            }
            m.allDifferent(g[i], level);
            m.allDifferent(col, level);
        }
        return new Built(m, all, null, false);
    }

    private static int[] perm(int n, SplittableRandom r) {
        int[] p = new int[n];
        for (int i = 0; i < n; i++) p[i] = i;
        for (int i = n - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int t = p[i];
            p[i] = p[j];
            p[j] = t;
        }
        return p;
    }

    /** Magic square of order n; with breakSymmetry the eight rotations and reflections are reduced to one. */
    public static Built magicSquare(int n, boolean breakSymmetry) {
        Model m = new Model();
        int nn = n * n, s = n * (nn + 1) / 2;
        IntVar[] x = m.intVars("m", nn, 1, nn);
        m.allDifferent(x, AllDifferent.Level.DOMAIN);
        int[] ones = new int[n];
        java.util.Arrays.fill(ones, 1);
        IntVar[] d1 = new IntVar[n], d2 = new IntVar[n];
        for (int i = 0; i < n; i++) {
            IntVar[] row = new IntVar[n], col = new IntVar[n];
            for (int j = 0; j < n; j++) {
                row[j] = x[i * n + j];
                col[j] = x[j * n + i];
            }
            m.linear(ones, row, Linear.Op.EQ, s);
            m.linear(ones, col, Linear.Op.EQ, s);
            d1[i] = x[i * n + i];
            d2[i] = x[i * n + n - 1 - i];
        }
        m.linear(ones, d1, Linear.Op.EQ, s);
        m.linear(ones, d2, Linear.Op.EQ, s);
        if (breakSymmetry) {
            IntVar a = x[0], b = x[n - 1], c = x[nn - n], d = x[nn - 1];
            m.lex(new IntVar[] {a}, new IntVar[] {b}, true);
            m.lex(new IntVar[] {a}, new IntVar[] {c}, true);
            m.lex(new IntVar[] {a}, new IntVar[] {d}, true);
            m.lex(new IntVar[] {b}, new IntVar[] {c}, true);
        }
        return new Built(m, x, null, false);
    }

    /** Graph colouring minimising the number of colours; edges as pairs of vertex numbers. */
    public static Built colouring(int vertices, int[][] edges) {
        Model m = new Model();
        IntVar[] c = m.intVars("c", vertices, 0, vertices - 1);
        for (int[] e : edges) m.notEqual(c[e[0]], c[e[1]], 0);
        IntVar k = m.intVar("colours", 1, vertices);
        for (IntVar ci : c) m.lessEq(ci, 1, k);
        if (vertices > 0) m.linear(new int[] {1}, new IntVar[] {c[0]}, Linear.Op.EQ, 0);
        return new Built(m, c, k, false);
    }

    /** The Petersen graph: chromatic number 3. */
    public static int[][] petersen() {
        int[][] e = new int[15][];
        for (int i = 0; i < 5; i++) {
            e[i] = new int[] {i, (i + 1) % 5};
            e[5 + i] = new int[] {i, 5 + i};
            e[10 + i] = new int[] {5 + i, 5 + (i + 2) % 5};
        }
        return e;
    }

    /** The Grötzsch graph (Mycielski graph of the 5-cycle): 11 vertices, triangle-free, chromatic number 4. */
    public static int[][] grotzsch() {
        int[][] e = new int[20][];
        int k = 0;
        for (int i = 0; i < 5; i++) e[k++] = new int[] {i, (i + 1) % 5};
        for (int i = 0; i < 5; i++) {
            e[k++] = new int[] {5 + i, (i + 1) % 5};
            e[k++] = new int[] {5 + i, (i + 4) % 5};
        }
        for (int i = 0; i < 5; i++) e[k++] = new int[] {10, 5 + i};
        return e;
    }

    /** Fisher and Thompson's 6x6 job shop (ft06): per job, (machine, duration) in order. Optimal makespan 55. */
    public static final int[][] FT06 = {
        {2, 1, 0, 3, 1, 6, 3, 7, 5, 3, 4, 6},
        {1, 8, 2, 5, 4, 10, 5, 10, 0, 10, 3, 4},
        {2, 5, 3, 4, 5, 8, 0, 9, 1, 1, 4, 7},
        {1, 5, 0, 5, 2, 5, 3, 3, 4, 8, 5, 9},
        {2, 9, 1, 3, 4, 5, 5, 4, 0, 3, 3, 1},
        {1, 3, 3, 3, 5, 9, 0, 10, 4, 4, 2, 1}};

    /**
     * Job shop: start times, job precedences, and on each machine a disjunctive resource (cumulative of capacity 1 with
     * edge-finding) plus one reified ordering boolean per pair of operations. Search branches on the booleans; once all are
     * fixed, the earliest starts form an optimal schedule for that ordering.
     */
    public static Built jobShop(int[][] jobs) {
        Model m = new Model();
        int nj = jobs.length, no = jobs[0].length / 2, horizon = 0;
        for (int[] j : jobs) for (int k = 0; k < no; k++) horizon += j[2 * k + 1];
        IntVar[][] s = new IntVar[nj][no];
        for (int j = 0; j < nj; j++) for (int k = 0; k < no; k++) s[j][k] = m.intVar("s[" + j + "," + k + "]", 0, horizon);
        IntVar span = m.intVar("makespan", 0, horizon);
        for (int j = 0; j < nj; j++) {
            for (int k = 0; k + 1 < no; k++) m.lessEq(s[j][k], jobs[j][2 * k + 1], s[j][k + 1]);
            m.lessEq(s[j][no - 1], jobs[j][2 * no - 1], span);
        }
        java.util.List<IntVar> bools = new java.util.ArrayList<>();
        int machines = 0;
        for (int[] j : jobs) for (int k = 0; k < no; k++) machines = Math.max(machines, j[2 * k] + 1);
        for (int mc = 0; mc < machines; mc++) {
            java.util.List<int[]> ops = new java.util.ArrayList<>();
            for (int j = 0; j < nj; j++) for (int k = 0; k < no; k++) if (jobs[j][2 * k] == mc) ops.add(new int[] {j, k});
            IntVar[] st = new IntVar[ops.size()];
            int[] du = new int[ops.size()], one = new int[ops.size()];
            for (int i = 0; i < ops.size(); i++) {
                int[] o = ops.get(i);
                st[i] = s[o[0]][o[1]];
                du[i] = jobs[o[0]][2 * o[1] + 1];
                one[i] = 1;
            }
            m.cumulative(st, du, one, 1);
            for (int a = 0; a < st.length; a++) {
                for (int b = a + 1; b < st.length; b++) {
                    IntVar ab = m.boolVar("b[" + mc + "," + a + "," + b + "]");
                    IntVar ba = m.boolVar("b[" + mc + "," + b + "," + a + "]");
                    m.reifLe(ab, new int[] {1, -1}, new IntVar[] {st[a], st[b]}, -du[a]);
                    m.reifLe(ba, new int[] {1, -1}, new IntVar[] {st[b], st[a]}, -du[b]);
                    m.clause(new IntVar[] {ab, ba}, new IntVar[0]);
                    bools.add(ab);
                }
            }
        }
        return new Built(m, bools.toArray(new IntVar[0]), span, false);
    }

    /**
     * Car sequencing, the example instance of CSPLib problem 1 (Dincbas, Simonis and Van Hentenryck 1988): ten cars in six
     * classes, five options, each option k allowed on at most p of every q consecutive cars.
     */
    public static Built carSequencing() {
        int[] demand = {1, 1, 2, 2, 2, 2};
        int[] p = {1, 2, 1, 2, 1}, q = {2, 3, 3, 5, 5};
        int[][] options = {{1, 0, 1, 1, 0}, {0, 0, 0, 1, 0}, {0, 1, 0, 0, 1}, {0, 1, 0, 1, 0}, {1, 0, 1, 0, 0}, {1, 1, 0, 0, 0}};
        int cars = 10, classes = demand.length;
        Model m = new Model();
        IntVar[] slot = m.intVars("class", cars, 0, classes - 1);
        int[] vals = new int[classes];
        for (int c = 0; c < classes; c++) vals[c] = c;
        m.gcc(slot, vals, demand, demand);
        for (int k = 0; k < p.length; k++) {
            int[] has = new int[classes];
            for (int c = 0; c < classes; c++) has[c] = options[c][k];
            IntVar[] o = new IntVar[cars];
            for (int i = 0; i < cars; i++) {
                o[i] = m.boolVar("opt[" + k + "," + i + "]");
                m.element(slot[i], has, o[i]);
            }
            for (int i = 0; i + q[k] <= cars; i++) {
                IntVar[] w = java.util.Arrays.copyOfRange(o, i, i + q[k]);
                int[] ones = new int[q[k]];
                java.util.Arrays.fill(ones, 1);
                m.linear(ones, w, Linear.Op.LE, p[k]);
            }
        }
        return new Built(m, slot, null, false);
    }

    /**
     * A toy nurse roster: four nurses over seven days, shifts 0 off, 1 day, 2 night. Every day needs exactly one night
     * nurse and one or two day nurses; nobody works a day shift right after a night (a table of allowed consecutive
     * pairs); everyone has at least two days off. Minimises the most nights any one nurse works: seven nights over four
     * nurses need at least two, and two is reachable.
     */
    public static Built nurses() {
        int nurses = 4, days = 7;
        Model m = new Model();
        IntVar[][] x = new IntVar[nurses][days];
        IntVar[] flat = new IntVar[nurses * days];
        for (int i = 0; i < nurses; i++) for (int d = 0; d < days; d++) flat[i * days + d] = x[i][d] = m.intVar("shift[" + i + "," + d + "]", 0, 2);
        int[][] pairs = {{0, 0}, {0, 1}, {0, 2}, {1, 0}, {1, 1}, {1, 2}, {2, 0}, {2, 2}};
        for (int d = 0; d < days; d++) {
            IntVar[] col = new IntVar[nurses];
            for (int i = 0; i < nurses; i++) col[i] = x[i][d];
            m.gcc(col, new int[] {0, 1, 2}, new int[] {0, 1, 1}, new int[] {nurses, 2, 1});
        }
        IntVar most = m.intVar("most_nights", 0, days);
        int[] ones = new int[days];
        java.util.Arrays.fill(ones, 1);
        for (int i = 0; i < nurses; i++) {
            IntVar[] off = new IntVar[days];
            IntVar[] night = new IntVar[days + 1];
            for (int d = 0; d < days; d++) {
                if (d + 1 < days) m.table(new IntVar[] {x[i][d], x[i][d + 1]}, pairs);
                off[d] = m.boolVar("off[" + i + "," + d + "]");
                m.reifEq(off[d], x[i][d], 0, false);
                night[d] = m.boolVar("night[" + i + "," + d + "]");
                m.reifEq(night[d], x[i][d], 2, false);
            }
            m.linear(ones, off, Linear.Op.GE, 2);
            night[days] = most;
            int[] coef = new int[days + 1];
            java.util.Arrays.fill(coef, 1);
            coef[days] = -1;
            m.linear(coef, night, Linear.Op.LE, 0);
        }
        return new Built(m, flat, most, false);
    }

    /** Points for a small travelling-salesman instance: n seeded points on a 100 x 100 grid, Manhattan distances. */
    public static int[][] tspDistances(int n, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        int[] px = new int[n], py = new int[n];
        for (int i = 0; i < n; i++) {
            px[i] = r.nextInt(100);
            py[i] = r.nextInt(100);
        }
        int[][] d = new int[n][n];
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) d[i][j] = Math.abs(px[i] - px[j]) + Math.abs(py[i] - py[j]);
        return d;
    }

    /** TSP with circuit: succ[i] is the city after i, cost[i] = dist[i][succ[i]] by element, minimise the total. */
    public static Built tsp(int[][] dist) {
        int n = dist.length;
        Model m = new Model();
        IntVar[] succ = m.intVars("succ", n, 0, n - 1);
        m.circuit(succ, 0);
        IntVar[] cost = new IntVar[n + 1];
        int total = 0;
        for (int i = 0; i < n; i++) {
            int mx = 0;
            for (int v : dist[i]) mx = Math.max(mx, v);
            total += mx;
            cost[i] = m.intVar("cost[" + i + "]", 0, mx);
            m.element(succ[i], dist[i], cost[i]);
        }
        IntVar len = m.intVar("length", 0, total);
        cost[n] = len;
        int[] coef = new int[n + 1];
        java.util.Arrays.fill(coef, 1);
        coef[n] = -1;
        m.linear(coef, cost, Linear.Op.EQ, 0);
        return new Built(m, succ, len, false);
    }
}
