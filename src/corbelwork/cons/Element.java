package corbelwork.cons;

import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;

/**
 * z = table[x] for a constant array (x counts from 0), domain consistent: an index stays only if its entry is still a
 * value of z, and a value of z stays only if some remaining index holds it.
 */
public final class Element extends Propagator {
    private final int[] table;
    private final IntVar x, z;

    public Element(Solver s, IntVar x, int[] table, IntVar z) {
        super(s, new IntVar[] {x, z}, Propagator.LINEAR, true);
        this.table = table.clone();
        this.x = x;
        this.z = z;
        watchAll(IntVar.REMOVE);
    }

    @Override
    public void propagate() {
        x.updateMin(0);
        x.updateMax(table.length - 1);
        for (int i = x.min(); i != Integer.MAX_VALUE; i = x.next(i)) {
            if (!z.contains(table[i])) x.remove(i);
        }
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int i = x.min(); i != Integer.MAX_VALUE; i = x.next(i)) {
            lo = Math.min(lo, table[i]);
            hi = Math.max(hi, table[i]);
        }
        z.updateMin(lo);
        z.updateMax(hi);
        if (z.hasHoles()) {
            for (int v = z.min(); v != Integer.MAX_VALUE; v = z.next(v)) {
                boolean found = false;
                for (int i = x.min(); i != Integer.MAX_VALUE && !found; i = x.next(i)) found = table[i] == v;
                if (!found) z.remove(v);
            }
        }
        if (x.isFixed()) setPassive();
    }
}
