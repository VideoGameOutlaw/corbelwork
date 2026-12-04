package corbelwork.cons;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;

/** Reified constraints and boolean clauses. Booleans are 0/1 integer variables. */
public final class Logic {
    private Logic() {
    }

    /** b <=> (sum(a x) <= c). Once b is fixed it filters the inequality or its negation, sum(a x) >= c + 1. */
    public static final class ReifLe extends Propagator {
        private final IntVar b;
        private final IntVar[] x;
        private final int[] a;
        private final long c;

        public ReifLe(Solver s, IntVar b, int[] a, IntVar[] x, long c) {
            super(s, withB(b, x), Propagator.LINEAR, false);
            Linear.checkRange(a, x, c);
            this.b = b;
            this.x = x.clone();
            this.a = a.clone();
            this.c = c;
            watchAll(IntVar.BOUND);
        }

        @Override
        public void propagate() {
            b.updateMin(0);
            b.updateMax(1);
            if (b.isFixed()) {
                if (b.value() == 1) {
                    while (Linear.filterLe(a, x, c)) { }
                } else {
                    while (Linear.filterGe(a, x, c + 1)) { }
                }
                return;
            }
            if (Linear.maxOf(a, x) <= c) b.instantiate(1);
            else if (Linear.minOf(a, x) > c) b.instantiate(0);
        }
    }

    /** b <=> (x = v), or b <=> (x != v) when negated. */
    public static final class ReifEq extends Propagator {
        private final IntVar b, x;
        private final int v;
        private final boolean negated;

        public ReifEq(Solver s, IntVar b, IntVar x, int v, boolean negated) {
            super(s, new IntVar[] {b, x}, Propagator.UNARY, true);
            this.b = b;
            this.x = x;
            this.v = v;
            this.negated = negated;
            watchAll(IntVar.REMOVE);
        }

        @Override
        public void propagate() {
            b.updateMin(0);
            b.updateMax(1);
            int eq = negated ? 0 : 1;
            if (b.isFixed()) {
                if (b.value() == eq) x.instantiate(v);
                else x.remove(v);
                setPassive();
            } else if (!x.contains(v)) {
                b.instantiate(1 - eq);
                setPassive();
            } else if (x.isFixed()) {
                b.instantiate(eq);
                setPassive();
            }
        }
    }

    /** At least one of pos[i] = 1 or neg[j] = 0 (unit propagation). */
    public static final class Clause extends Propagator {
        private final IntVar[] pos, neg;

        public Clause(Solver s, IntVar[] pos, IntVar[] neg) {
            super(s, concat(pos, neg), Propagator.UNARY, true);
            this.pos = pos.clone();
            this.neg = neg.clone();
            watchAll(IntVar.INST);
        }

        @Override
        public void propagate() {
            IntVar unit = null;
            int unitValue = 0, open = 0;
            for (IntVar v : vars) {
                v.updateMin(0);
                v.updateMax(1);
            }
            for (IntVar p : pos) {
                if (p.isFixed()) {
                    if (p.value() == 1) {
                        setPassive();
                        return;
                    }
                } else {
                    open++;
                    unit = p;
                    unitValue = 1;
                }
            }
            for (IntVar q : neg) {
                if (q.isFixed()) {
                    if (q.value() == 0) {
                        setPassive();
                        return;
                    }
                } else {
                    open++;
                    unit = q;
                    unitValue = 0;
                }
            }
            if (open == 0) throw Contradiction.fail();
            if (open == 1) {
                unit.instantiate(unitValue);
                setPassive();
            }
        }
    }

    private static IntVar[] withB(IntVar b, IntVar[] x) {
        IntVar[] r = new IntVar[x.length + 1];
        r[0] = b;
        System.arraycopy(x, 0, r, 1, x.length);
        return r;
    }

    private static IntVar[] concat(IntVar[] a, IntVar[] b) {
        IntVar[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }
}
