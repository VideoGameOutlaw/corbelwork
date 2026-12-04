package corbelwork.test;

import corbelwork.cons.AllDifferent;
import corbelwork.cons.Linear;
import corbelwork.core.IntVar;
import corbelwork.model.Model;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Random small CSPs: a description (domains and constraints drawn from every type) that can be built into a fresh
 * {@link Model} at any alldifferent strength, and enumerated by brute force through the model's checkers.
 */
final class RandomCsp {
    static final String[] KINDS = {"linear", "linear_ne", "alldifferent", "element", "table", "gcc", "cumulative", "circuit",
        "subcircuit", "lex", "reif_le", "reif_eq", "clause"};

    final int[][] domains;
    final List<Object[]> cons = new ArrayList<>();

    RandomCsp(long seed, int nVars, int nCons, String only) {
        SplittableRandom r = new SplittableRandom(seed);
        domains = new int[nVars][];
        for (int i = 0; i < nVars; i++) domains[i] = randomDomain(r, -1, 4, 2 + r.nextInt(4));
        for (int k = 0; k < nCons; k++) {
            String kind = only != null ? only : KINDS[r.nextInt(KINDS.length)];
            cons.add(randomConstraint(r, kind, nVars));
        }
    }

    static int[] randomDomain(SplittableRandom r, int lo, int hi, int size) {
        List<Integer> all = new ArrayList<>();
        for (int v = lo; v <= hi; v++) all.add(v);
        java.util.TreeSet<Integer> pick = new java.util.TreeSet<>();
        while (pick.size() < Math.min(size, all.size())) pick.add(all.get(r.nextInt(all.size())));
        return pick.stream().mapToInt(Integer::intValue).toArray();
    }

    static int[] scope(SplittableRandom r, int nVars, int k) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < nVars; i++) idx.add(i);
        int[] s = new int[Math.min(k, nVars)];
        for (int i = 0; i < s.length; i++) s[i] = idx.remove(r.nextInt(idx.size()));
        return s;
    }

    static Object[] randomConstraint(SplittableRandom r, String kind, int n) {
        switch (kind) {
            case "linear", "linear_ne" -> {
                int[] sc = scope(r, n, 1 + r.nextInt(3));
                int[] a = new int[sc.length];
                for (int i = 0; i < a.length; i++) {
                    a[i] = r.nextInt(-3, 4);
                    if (a[i] == 0) a[i] = 1;
                }
                return new Object[] {kind, sc, a, r.nextInt(3), r.nextInt(-4, 7)};
            }
            case "alldifferent" -> {
                return new Object[] {kind, scope(r, n, 2 + r.nextInt(3))};
            }
            case "element" -> {
                int[] sc = scope(r, n, 2);
                int[] t = new int[3 + r.nextInt(3)];
                for (int i = 0; i < t.length; i++) t[i] = r.nextInt(-1, 5);
                return new Object[] {kind, sc, t};
            }
            case "table" -> {
                int[] sc = scope(r, n, 2 + r.nextInt(2));
                List<int[]> tuples = new ArrayList<>();
                int[] t = new int[sc.length];
                java.util.Arrays.fill(t, -1);
                int keep = 30 + r.nextInt(60);
                while (true) {
                    if (r.nextInt(100) < keep) tuples.add(t.clone());
                    int i = sc.length - 1;
                    while (i >= 0 && t[i] == 5) t[i--] = -1;
                    if (i < 0) break;
                    t[i]++;
                }
                return new Object[] {kind, sc, tuples.toArray(new int[0][])};
            }
            case "gcc" -> {
                int[] sc = scope(r, n, 2 + r.nextInt(3));
                int[] vals = {-1, 0, 1, 2, 3, 4};
                int[] lo = new int[6], hi = new int[6];
                for (int i = 0; i < 6; i++) {
                    lo[i] = r.nextInt(4) == 0 ? 1 : 0;
                    hi[i] = lo[i] + r.nextInt(3);
                }
                return new Object[] {kind, sc, vals, lo, hi};
            }
            case "cumulative" -> {
                int[] sc = scope(r, n, 2 + r.nextInt(3));
                int[] d = new int[sc.length], c = new int[sc.length];
                for (int i = 0; i < sc.length; i++) {
                    d[i] = r.nextInt(4);
                    c[i] = 1 + r.nextInt(2);
                }
                return new Object[] {kind, sc, d, c, 1 + r.nextInt(3)};
            }
            case "circuit", "subcircuit" -> {
                return new Object[] {kind, scope(r, n, 2 + r.nextInt(4))};
            }
            case "lex" -> {
                // usually equal lengths; one time in three the second array is one shorter or longer
                int len = 1 + r.nextInt(2), other = len + (r.nextInt(3) == 0 ? (r.nextBoolean() ? 1 : -1) : 0);
                return new Object[] {kind, scope(r, n, len), scope(r, n, other), r.nextBoolean()};
            }
            case "reif_le" -> {
                int[] sc = scope(r, n, 2 + r.nextInt(2));
                int[] a = new int[sc.length - 1];
                for (int i = 0; i < a.length; i++) a[i] = r.nextInt(-2, 3) | 1;
                return new Object[] {kind, sc, a, r.nextInt(-3, 6)};
            }
            case "reif_eq" -> {
                return new Object[] {kind, scope(r, n, 2), r.nextInt(-1, 5), r.nextBoolean()};
            }
            case "clause" -> {
                int[] sc = scope(r, n, 1 + r.nextInt(3));
                return new Object[] {kind, sc, r.nextInt(sc.length + 1)};
            }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    Model build(AllDifferent.Level level) {
        Model m = new Model();
        IntVar[] x = new IntVar[domains.length];
        for (int i = 0; i < x.length; i++) x[i] = m.intVar("x" + i, domains[i]);
        for (Object[] c : cons) post(m, x, c, level);
        return m;
    }

    static IntVar[] pick(IntVar[] x, int[] sc) {
        IntVar[] r = new IntVar[sc.length];
        for (int i = 0; i < sc.length; i++) r[i] = x[sc[i]];
        return r;
    }

    static void post(Model m, IntVar[] x, Object[] c, AllDifferent.Level level) {
        int[] sc = (int[]) c[1];
        IntVar[] v = pick(x, sc);
        switch ((String) c[0]) {
            case "linear" -> m.linear((int[]) c[2], v, Linear.Op.values()[(Integer) c[3]], (Integer) c[4]);
            case "linear_ne" -> m.linearNe((int[]) c[2], v, (Integer) c[4]);
            case "alldifferent" -> m.allDifferent(v, level);
            case "element" -> m.element(v[0], (int[]) c[2], v[1]);
            case "table" -> m.table(v, (int[][]) c[2]);
            case "gcc" -> m.gcc(v, (int[]) c[2], (int[]) c[3], (int[]) c[4]);
            case "cumulative" -> m.cumulative(v, (int[]) c[2], (int[]) c[3], (Integer) c[4]);
            case "circuit" -> m.circuit(v, -1);
            case "subcircuit" -> m.subcircuit(v, -1);
            case "lex" -> m.lex(v, pick(x, (int[]) c[2]), (Boolean) c[3]);
            case "reif_le" -> m.reifLe(v[0], (int[]) c[2], java.util.Arrays.copyOfRange(v, 1, v.length), (Integer) c[3]);
            case "reif_eq" -> m.reifEq(v[0], v[1], (Integer) c[2], (Boolean) c[3]);
            case "clause" -> {
                int np = (Integer) c[2];
                m.clause(java.util.Arrays.copyOfRange(v, 0, np), java.util.Arrays.copyOfRange(v, np, v.length));
            }
            default -> throw new IllegalArgumentException((String) c[0]);
        }
    }

    /** Every assignment from the original domains that satisfies all checkers, as sorted strings. */
    static java.util.TreeSet<String> bruteForce(Model m, int[][] domains) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        int n = domains.length;
        int[] idx = new int[n], val = new int[m.vars().size()];
        while (true) {
            for (int i = 0; i < n; i++) val[i] = domains[i][idx[i]];
            if (m.satisfied(val)) out.add(java.util.Arrays.toString(java.util.Arrays.copyOf(val, n)));
            int i = n - 1;
            while (i >= 0 && idx[i] == domains[i].length - 1) idx[i--] = 0;
            if (i < 0) break;
            idx[i]++;
        }
        return out;
    }
}
