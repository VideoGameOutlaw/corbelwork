package corbelwork.cons;

import corbelwork.Plant;
import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;

/**
 * sum(a[i] * x[i]) {<=, =, >=} c with bounds consistency. For "<=" each term's bound is tightened so that it plus the
 * smallest contribution of every other term stays within c; "=" does that in both directions and repeats until nothing
 * changes, so the propagator is idempotent. For a single inequality this is bounds(Z) consistency; for an equality with
 * coefficients other than 1 and -1 it is bounds(R) consistency.
 */
public final class Linear extends Propagator {
    public enum Op { LE, EQ, GE }

    final int[] a;
    final long c;
    final Op op;

    public Linear(Solver s, int[] a, IntVar[] x, Op op, long c) {
        super(s, x, Propagator.LINEAR, true);
        checkRange(a, x, c);
        if (op == Op.GE) {
            int[] b = new int[a.length];
            for (int i = 0; i < a.length; i++) b[i] = -a[i];
            this.a = b;
            this.c = -c;
            this.op = Op.LE;
        } else {
            this.a = a.clone();
            this.c = c;
            this.op = op;
        }
        watchAll(IntVar.BOUND);
    }

    /** Sums, bounds and slacks are computed in longs; they cannot overflow while |c| + sum |a_i| max|x_i| < 2^62. */
    static final long MAGNITUDE_LIMIT = 1L << 62;

    /**
     * Rejects a linear expression whose value could leave the range where the long arithmetic above is exact, and a
     * coefficient of Integer.MIN_VALUE, which cannot be negated.
     */
    public static void checkRange(int[] a, IntVar[] x, long c) {
        if (a.length != x.length) throw new IllegalArgumentException("linear: " + a.length + " coefficients for " + x.length + " variables");
        java.math.BigInteger m = java.math.BigInteger.valueOf(c).abs();
        for (int i = 0; i < a.length; i++) {
            if (a[i] == Integer.MIN_VALUE) throw new IllegalArgumentException("linear: coefficient " + a[i] + " is out of range");
            long big = Math.max(Math.abs((long) x[i].min()), Math.abs((long) x[i].max()));
            m = m.add(java.math.BigInteger.valueOf(Math.abs((long) a[i])).multiply(java.math.BigInteger.valueOf(big)));
        }
        if (m.compareTo(java.math.BigInteger.valueOf(MAGNITUDE_LIMIT)) >= 0) {
            throw new IllegalArgumentException("linear: |constant| + sum |coefficient| * max |value| is " + m + ", at least 2^62");
        }
    }

    static final boolean TRUNC = Plant.on("linear-trunc");

    static long floorDiv(long n, long d) {
        return TRUNC ? n / d : Math.floorDiv(n, d);
    }

    static long ceilDiv(long n, long d) {
        return TRUNC ? n / d : -Math.floorDiv(-n, d);
    }

    static long minOf(int[] a, IntVar[] x) {
        long s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] > 0 ? (long) a[i] * x[i].min() : (long) a[i] * x[i].max();
        return s;
    }

    static long maxOf(int[] a, IntVar[] x) {
        long s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] > 0 ? (long) a[i] * x[i].max() : (long) a[i] * x[i].min();
        return s;
    }

    /** Filters sum(a x) <= c once. Returns whether any bound moved. */
    static boolean filterLe(int[] a, IntVar[] x, long c) {
        long sMin = minOf(a, x);
        if (sMin > c) throw Contradiction.fail();
        boolean changed = false;
        for (int i = 0; i < a.length; i++) {
            if (a[i] == 0) continue;
            long own = a[i] > 0 ? (long) a[i] * x[i].min() : (long) a[i] * x[i].max();
            long slack = c - (sMin - own);
            if (a[i] > 0) {
                long ub = floorDiv(slack, a[i]);
                if (ub < x[i].max()) changed |= x[i].updateMax((int) Math.max(ub, Integer.MIN_VALUE));
            } else {
                long lb = ceilDiv(slack, a[i]);
                if (lb > x[i].min()) changed |= x[i].updateMin((int) Math.min(lb, Integer.MAX_VALUE));
            }
            long nOwn = a[i] > 0 ? (long) a[i] * x[i].min() : (long) a[i] * x[i].max();
            sMin += nOwn - own;
        }
        return changed;
    }

    /** Filters sum(a x) >= c once. */
    static boolean filterGe(int[] a, IntVar[] x, long c) {
        long sMax = maxOf(a, x);
        if (sMax < c) throw Contradiction.fail();
        boolean changed = false;
        for (int i = 0; i < a.length; i++) {
            if (a[i] == 0) continue;
            long own = a[i] > 0 ? (long) a[i] * x[i].max() : (long) a[i] * x[i].min();
            long need = c - (sMax - own);
            if (a[i] > 0) {
                long lb = ceilDiv(need, a[i]);
                if (lb > x[i].min()) changed |= x[i].updateMin((int) Math.min(lb, Integer.MAX_VALUE));
            } else {
                long ub = floorDiv(need, a[i]);
                if (ub < x[i].max()) changed |= x[i].updateMax((int) Math.max(ub, Integer.MIN_VALUE));
            }
            long nOwn = a[i] > 0 ? (long) a[i] * x[i].max() : (long) a[i] * x[i].min();
            sMax += nOwn - own;
        }
        return changed;
    }

    @Override
    public void propagate() {
        boolean changed = true;
        while (changed) {
            changed = filterLe(a, vars, c);
            if (op == Op.EQ) changed |= filterGe(a, vars, c);
        }
        if (maxOf(a, vars) <= c && (op == Op.LE || minOf(a, vars) >= c)) setPassive();
    }

    /** sum(a x) != c: once every term but one is fixed, the value that would make the sum equal c is removed. */
    public static final class NotEqual extends Propagator {
        private final int[] a;
        private final long c;

        public NotEqual(Solver s, int[] a, IntVar[] x, long c) {
            super(s, x, Propagator.LINEAR, true);
            checkRange(a, x, c);
            this.a = a.clone();
            this.c = c;
            watchAll(IntVar.INST);
        }

        @Override
        public void propagate() {
            int free = -1;
            long sum = 0;
            for (int i = 0; i < a.length; i++) {
                if (vars[i].isFixed()) sum += (long) a[i] * vars[i].value();
                else if (a[i] != 0) {
                    if (free >= 0) return;
                    free = i;
                }
            }
            if (free < 0) {
                if (sum == c) throw Contradiction.fail();
                setPassive();
                return;
            }
            long rest = c - sum;
            if (rest % a[free] == 0) {
                long v = rest / a[free];
                if (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) vars[free].remove((int) v);
            }
            setPassive();
        }
    }
}
