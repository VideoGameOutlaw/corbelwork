package corbelwork.core;

/**
 * A filtering algorithm for one constraint. It watches some variables for some events, is queued at its priority when
 * one of them fires, and when run removes values that cannot appear in any solution of its constraint (or throws
 * {@link Contradiction}). A propagator that declares itself idempotent reaches its own fixpoint in one call, so events it
 * causes do not queue it again.
 */
public abstract class Propagator {
    /** Priorities: cheap propagators run before expensive ones. */
    public static final int UNARY = 0, LINEAR = 1, QUADRATIC = 2, CUBIC = 3;

    protected final Solver solver;
    public final IntVar[] vars;
    public final int priority;
    public final boolean idempotent;
    public int id = -1;
    boolean queued;
    /** Set by a propagator whose constraint is satisfied by every remaining assignment: it is never queued again on this branch. */
    private final StoredBool passive;

    protected Propagator(Solver solver, IntVar[] vars, int priority, boolean idempotent) {
        this.solver = solver;
        this.vars = vars;
        this.priority = priority;
        this.idempotent = idempotent;
        this.passive = new StoredBool(solver.trail());
    }

    /** Subscribes this propagator to the given events of each of its variables. */
    protected void watchAll(int mask) {
        for (IntVar x : vars) x.watch(this, mask);
    }

    protected void setPassive() {
        passive.set(true);
    }

    public boolean isPassive() {
        return passive.get();
    }

    public abstract void propagate();

    /** A short name for statistics and the search heuristics. */
    public String kind() {
        return getClass().getSimpleName();
    }

    /** A backtrackable boolean. */
    public static final class StoredBool implements Trail.Trailed {
        private final Trail trail;
        private boolean value;

        public StoredBool(Trail trail) {
            this.trail = trail;
        }

        public boolean get() {
            return value;
        }

        public void set(boolean v) {
            if (v == value) return;
            trail.save(this, 0, value ? 1 : 0);
            value = v;
        }

        @Override
        public void restore(int slot, long old) {
            value = old != 0;
        }
    }

    /** A backtrackable int array. */
    public static final class StoredInts implements Trail.Trailed {
        private final Trail trail;
        private final int[] a;

        public StoredInts(Trail trail, int n) {
            this.trail = trail;
            this.a = new int[n];
        }

        public int get(int i) {
            return a[i];
        }

        public void set(int i, int v) {
            if (a[i] == v) return;
            trail.save(this, i, a[i]);
            a[i] = v;
        }

        @Override
        public void restore(int slot, long old) {
            a[slot] = (int) old;
        }
    }
}
