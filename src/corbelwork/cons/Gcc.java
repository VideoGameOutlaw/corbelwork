package corbelwork.cons;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;

/**
 * Global cardinality, closed form: every variable takes one of values[k], and values[k] is taken between lo[k] and hi[k]
 * times. Filtering counts, for each value, the variables fixed to it and the variables that could take it: too many
 * fixed or too few possible fails; a value at its upper count is removed from the other variables; a value whose possible
 * count equals its lower count is assigned to all of them. This is weaker than Régin's flow-based algorithm (1996): it is
 * sound and decides every fixed assignment, but it can miss values that no flow supports.
 */
public final class Gcc extends Propagator {
    private final int[] values, lo, hi;

    public Gcc(Solver s, IntVar[] x, int[] values, int[] lo, int[] hi) {
        super(s, x, Propagator.QUADRATIC, false);
        if (lo.length != values.length || hi.length != values.length) throw new IllegalArgumentException("global_cardinality: values, low and high need equal lengths");
        int[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        for (int k = 1; k < sorted.length; k++) {
            if (sorted[k] == sorted[k - 1]) throw new IllegalArgumentException("global_cardinality: value " + sorted[k] + " is listed twice");
        }
        this.values = values.clone();
        this.lo = lo.clone();
        this.hi = hi.clone();
        watchAll(IntVar.REMOVE);
    }

    private int indexOf(int v) {
        for (int k = 0; k < values.length; k++) if (values[k] == v) return k;
        return -1;
    }

    @Override
    public void propagate() {
        for (IntVar x : vars) {
            for (int v = x.min(); v != Integer.MAX_VALUE; v = x.next(v)) if (indexOf(v) < 0) x.remove(v);
        }
        long sumHi = 0, sumLo = 0;
        for (int k = 0; k < values.length; k++) {
            sumHi += hi[k];
            sumLo += lo[k];
        }
        if (sumHi < vars.length || sumLo > vars.length) throw Contradiction.fail();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int k = 0; k < values.length; k++) {
                int v = values[k], fixed = 0, possible = 0;
                for (IntVar x : vars) {
                    if (x.contains(v)) {
                        possible++;
                        if (x.isFixed()) fixed++;
                    }
                }
                if (fixed > hi[k] || possible < lo[k]) throw Contradiction.fail();
                if (fixed == hi[k] && possible > fixed) {
                    for (IntVar x : vars) if (!x.isFixed() && x.remove(v)) changed = true;
                }
                if (possible == lo[k] && possible > fixed) {
                    for (IntVar x : vars) if (x.contains(v) && x.instantiate(v)) changed = true;
                }
            }
        }
    }
}
