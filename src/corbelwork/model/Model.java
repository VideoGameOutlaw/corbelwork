package corbelwork.model;

import corbelwork.cons.AllDifferent;
import corbelwork.cons.Circuit;
import corbelwork.cons.Cumulative;
import corbelwork.cons.Element;
import corbelwork.cons.Gcc;
import corbelwork.cons.Lex;
import corbelwork.cons.Linear;
import corbelwork.cons.Logic;
import corbelwork.cons.Table;
import corbelwork.core.IntVar;
import corbelwork.core.Solver;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * The modelling API. Each constraint posted here installs its propagators and also records a plain checker: a predicate
 * over the values of its scope, written straight from the definition. The checkers are what the brute-force oracle and
 * the tests compare the propagators against, and what {@link #satisfied} uses to verify a solution independently.
 */
public final class Model {
    /** A posted constraint: its kind, its scope and its definition as a predicate over the scope's values. */
    public record Constraint(String kind, IntVar[] scope, Predicate<int[]> ok) {
        public boolean holds(int[] valuesById) {
            int[] v = new int[scope.length];
            for (int i = 0; i < scope.length; i++) v[i] = valuesById[scope[i].id];
            return ok.test(v);
        }
    }

    public final Solver solver = new Solver();
    private final List<Constraint> constraints = new ArrayList<>();
    private boolean edgeFinding = true;

    public IntVar intVar(String name, int lo, int hi) {
        return solver.intVar(name, lo, hi);
    }

    public IntVar intVar(String name, int[] values) {
        return solver.intVar(name, values);
    }

    public IntVar boolVar(String name) {
        return solver.intVar(name, 0, 1);
    }

    public IntVar[] intVars(String prefix, int n, int lo, int hi) {
        IntVar[] r = new IntVar[n];
        for (int i = 0; i < n; i++) r[i] = intVar(prefix + "[" + i + "]", lo, hi);
        return r;
    }

    public IntVar constant(int v) {
        return intVar(Integer.toString(v), v, v);
    }

    public List<Constraint> constraints() {
        return Collections.unmodifiableList(constraints);
    }

    public List<IntVar> vars() {
        return solver.vars();
    }

    /** Turns cumulative edge-finding off for later posts (for comparisons). */
    public void setEdgeFinding(boolean on) {
        edgeFinding = on;
    }

    private void record(String kind, IntVar[] scope, Predicate<int[]> ok) {
        constraints.add(new Constraint(kind, scope.clone(), ok));
    }

    /** Whether a full assignment (values indexed by variable id) satisfies every recorded constraint. */
    public boolean satisfied(int[] valuesById) {
        for (Constraint c : constraints) if (!c.holds(valuesById)) return false;
        return true;
    }

    /** Number of posted constraints of each kind, sorted by kind. */
    public Map<String, Integer> kinds() {
        Map<String, Integer> m = new TreeMap<>();
        for (Constraint c : constraints) m.merge(c.kind(), 1, Integer::sum);
        return m;
    }

    private static long dot(int[] a, int[] v, int from) {
        long s = 0;
        for (int i = 0; i < a.length; i++) s += (long) a[i] * v[from + i];
        return s;
    }

    public void linear(int[] a, IntVar[] x, Linear.Op op, long c) {
        solver.post(new Linear(solver, a, x, op, c));
        record("linear", x, v -> switch (op) {
            case LE -> dot(a, v, 0) <= c;
            case EQ -> dot(a, v, 0) == c;
            case GE -> dot(a, v, 0) >= c;
        });
    }

    public void linearNe(int[] a, IntVar[] x, long c) {
        solver.post(new Linear.NotEqual(solver, a, x, c));
        record("linear_ne", x, v -> dot(a, v, 0) != c);
    }

    /** x + k != y. */
    public void notEqual(IntVar x, IntVar y, int k) {
        linearNe(new int[] {1, -1}, new IntVar[] {x, y}, -k);
    }

    /** x + k <= y. */
    public void lessEq(IntVar x, int k, IntVar y) {
        linear(new int[] {1, -1}, new IntVar[] {x, y}, Linear.Op.LE, -k);
    }

    public void allDifferent(IntVar[] x, AllDifferent.Level level) {
        AllDifferent.post(solver, x, level);
        record("alldifferent", x, v -> {
            for (int i = 0; i < v.length; i++) for (int j = i + 1; j < v.length; j++) if (v[i] == v[j]) return false;
            return true;
        });
    }

    /** z = table[x], x counted from 0. */
    public void element(IntVar x, int[] table, IntVar z) {
        solver.post(new Element(solver, x, table, z));
        int[] t = table.clone();
        record("element", new IntVar[] {x, z}, v -> v[0] >= 0 && v[0] < t.length && t[v[0]] == v[1]);
    }

    public void table(IntVar[] x, int[][] tuples) {
        int[][] t = new int[tuples.length][];
        for (int i = 0; i < t.length; i++) t[i] = tuples[i].clone();
        solver.post(new Table(solver, x, t));
        record("table", x, v -> {
            for (int[] tp : t) if (java.util.Arrays.equals(tp, v)) return true;
            return false;
        });
    }

    public void gcc(IntVar[] x, int[] values, int[] lo, int[] hi) {
        solver.post(new Gcc(solver, x, values, lo, hi));
        int[] vals = values.clone(), l = lo.clone(), h = hi.clone();
        record("gcc", x, v -> {
            for (int k = 0; k < vals.length; k++) {
                int c = 0;
                for (int y : v) if (y == vals[k]) c++;
                if (c < l[k] || c > h[k]) return false;
            }
            for (int y : v) {
                boolean in = false;
                for (int w : vals) in |= w == y;
                if (!in) return false;
            }
            return true;
        });
    }

    public void cumulative(IntVar[] start, int[] dur, int[] dem, int cap) {
        solver.post(new Cumulative(solver, start, dur, dem, cap, edgeFinding));
        int[] d = dur.clone(), c = dem.clone();
        record("cumulative", start, v -> {
            for (int i = 0; i < v.length; i++) {
                long use = 0;
                for (int j = 0; j < v.length; j++) if (d[j] > 0 && v[j] <= v[i] && v[i] < (long) v[j] + d[j]) use += c[j];
                if (use > cap) return false;
            }
            return true;
        });
    }

    /** succ[i] = offset + j means j follows i; one cycle through every node. */
    public void circuit(IntVar[] succ, int offset) {
        Circuit.post(solver, succ, offset, false);
        record("circuit", succ, v -> circuitOk(v, offset, false));
    }

    /** As circuit, but nodes with succ[i] = offset + i are left out. */
    public void subcircuit(IntVar[] succ, int offset) {
        Circuit.post(solver, succ, offset, true);
        record("subcircuit", succ, v -> circuitOk(v, offset, true));
    }

    static boolean circuitOk(int[] v, int offset, boolean sub) {
        int n = v.length, inside = 0, first = -1;
        boolean[] hit = new boolean[n];
        for (int i = 0; i < n; i++) {
            int s = v[i] - offset;
            if (s < 0 || s >= n || hit[s]) return false;
            hit[s] = true;
            if (s != i) {
                inside++;
                if (first < 0) first = i;
            } else if (!sub && n > 1) return false;
        }
        if (n == 1) return true;
        if (inside == 0) return sub;
        int len = 0, j = first;
        do {
            j = v[j] - offset;
            len++;
        } while (j != first && len <= n);
        return len == inside;
    }

    /**
     * x lexicographically at most y (strict: below y). Arrays of different lengths compare as in MiniZinc: on the common
     * prefix, and if that is equal the shorter array is the smaller.
     */
    public void lex(IntVar[] x, IntVar[] y, boolean strict) {
        int n = Math.min(x.length, y.length), nx = x.length, ny = y.length;
        // equal prefixes decide by length: x shorter is below y, x longer is above it
        boolean prefixStrict = nx == ny ? strict : nx > ny;
        solver.post(new Lex(solver, java.util.Arrays.copyOf(x, n), java.util.Arrays.copyOf(y, n), prefixStrict));
        IntVar[] scope = new IntVar[nx + ny];
        System.arraycopy(x, 0, scope, 0, nx);
        System.arraycopy(y, 0, scope, nx, ny);
        record(strict ? "lex_lt" : "lex_le", scope, v -> {
            for (int i = 0; i < n; i++) {
                if (v[i] < v[nx + i]) return true;
                if (v[i] > v[nx + i]) return false;
            }
            return nx < ny || (nx == ny && !strict);
        });
    }

    /** b <=> (sum(a x) <= c). */
    public void reifLe(IntVar b, int[] a, IntVar[] x, long c) {
        solver.post(new Logic.ReifLe(solver, b, a, x, c));
        IntVar[] scope = new IntVar[x.length + 1];
        scope[0] = b;
        System.arraycopy(x, 0, scope, 1, x.length);
        record("reif_le", scope, v -> (v[0] == 1) == (dot(a, v, 1) <= c) && (v[0] == 0 || v[0] == 1));
    }

    /** b <=> (x = value), or b <=> (x != value). */
    public void reifEq(IntVar b, IntVar x, int value, boolean negated) {
        solver.post(new Logic.ReifEq(solver, b, x, value, negated));
        record("reif_eq", new IntVar[] {b, x}, v -> (v[0] == 0 || v[0] == 1) && ((v[0] == 1) == ((v[1] == value) != negated)));
    }

    public void clause(IntVar[] pos, IntVar[] neg) {
        solver.post(new Logic.Clause(solver, pos, neg));
        IntVar[] scope = new IntVar[pos.length + neg.length];
        System.arraycopy(pos, 0, scope, 0, pos.length);
        System.arraycopy(neg, 0, scope, pos.length, neg.length);
        int np = pos.length;
        record("clause", scope, v -> {
            for (int i = 0; i < v.length; i++) {
                if (v[i] < 0 || v[i] > 1) return false;
            }
            for (int i = 0; i < v.length; i++) if (i < np ? v[i] == 1 : v[i] == 0) return true;
            return false;
        });
    }
}
