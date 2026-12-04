package corbelwork.cons;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;

/**
 * x lexicographically at most (or strictly below) y, for symmetry breaking. Skips the prefix where both sides are fixed
 * and equal, then enforces x[a] <= y[a] at the first position a that is not; when that forces x[a] = y[a] it moves on to
 * the next position. Sound and decides every fixed assignment, but weaker than the GAC algorithm of Frisch et al. (2002),
 * which also looks ahead past position a.
 */
public final class Lex extends Propagator {
    private final IntVar[] x, y;
    private final boolean strict;

    public Lex(Solver s, IntVar[] x, IntVar[] y, boolean strict) {
        super(s, concat(x, y), Propagator.LINEAR, false);
        if (x.length != y.length) throw new IllegalArgumentException("lex needs equal lengths");
        this.x = x.clone();
        this.y = y.clone();
        this.strict = strict;
        watchAll(IntVar.BOUND);
    }

    private static IntVar[] concat(IntVar[] a, IntVar[] b) {
        IntVar[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    @Override
    public void propagate() {
        int a = 0;
        while (true) {
            while (a < x.length && x[a].isFixed() && y[a].isFixed() && x[a].value() == y[a].value()) a++;
            if (a == x.length) {
                if (strict) throw Contradiction.fail();
                setPassive();
                return;
            }
            x[a].updateMax(y[a].max());
            y[a].updateMin(x[a].min());
            if (x[a].max() < y[a].min()) {
                setPassive();
                return;
            }
            if (x[a].min() == y[a].max()) {
                // x[a] <= y[a] with min x = max y leaves only equality at this position
                x[a].instantiate(x[a].min());
                y[a].instantiate(y[a].max());
                continue;
            }
            if (a == x.length - 1 && strict) {
                // the last position must be strictly smaller
                x[a].updateMax(y[a].max() - 1);
                y[a].updateMin(x[a].min() + 1);
            }
            return;
        }
    }
}
