package corbelwork.cons;

import corbelwork.Plant;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;
import corbelwork.core.Trail;

/**
 * A positive table constraint with compact-table (Demeulenaere, Hartert, Lecoutre, Perez, Perron, Régin, Schaus 2016).
 * The tuples still valid form a reversible sparse bitset: its non-zero words are listed at the front of an index
 * permutation, so operations touch only live words and a word that drops to zero is swapped out of the live prefix.
 * For each (variable, value) a precomputed bitset marks the tuples holding that value. Propagation first intersects the
 * live tuples with the union of supports of each variable whose domain shrank (reset-based update), then removes each
 * value whose supports no longer meet the live tuples, checking a cached residue word before scanning. Domain consistent.
 */
public final class Table extends Propagator implements Trail.Trailed {
    private final int[][] tuples;
    private final long[] words;
    private final int[] index;
    private int limit;
    private final long[] mask;
    private final long[][][] supports;
    private final int[][] residues;
    private final int[] offsets;
    private final StoredInts lastSize;
    private static final boolean WRONG_WORD = Plant.on("ct-wrong-word");

    public Table(Solver s, IntVar[] x, int[][] tuples) {
        super(s, x, Propagator.QUADRATIC, true);
        this.tuples = tuples;
        int nw = Math.max(1, (tuples.length + 63) >>> 6);
        words = new long[nw];
        for (int t = 0; t < tuples.length; t++) words[t >>> 6] |= 1L << (t & 63);
        index = new int[nw];
        for (int i = 0; i < nw; i++) index[i] = i;
        limit = nw - 1;
        mask = new long[nw];
        supports = new long[x.length][][];
        residues = new int[x.length][];
        offsets = new int[x.length];
        for (int i = 0; i < x.length; i++) {
            offsets[i] = x[i].min();
            int width = x[i].max() - x[i].min() + 1;
            supports[i] = new long[width][];
            residues[i] = new int[width];
            for (int[] tp : tuples) {
                int v = tp[i];
                if (!x[i].contains(v)) continue;
                int k = v - offsets[i];
                if (supports[i][k] == null) supports[i][k] = new long[nw];
            }
        }
        for (int t = 0; t < tuples.length; t++) {
            boolean valid = true;
            for (int i = 0; i < x.length; i++) valid &= x[i].contains(tuples[t][i]);
            for (int i = 0; i < x.length && valid; i++) supports[i][tuples[t][i] - offsets[i]][t >>> 6] |= 1L << (t & 63);
        }
        lastSize = new StoredInts(s.trail(), x.length);
        for (int i = 0; i < x.length; i++) lastSize.set(i, -1);
        watchAll(IntVar.REMOVE);
    }

    @Override
    public void restore(int slot, long old) {
        if (slot < 0) limit = (int) old;
        else words[slot] = old;
    }

    private long[] sup(int i, int v) {
        int k = v - offsets[i];
        if (k < 0 || k >= supports[i].length) return null;
        return supports[i][k];
    }

    private void clearMask() {
        for (int i = 0; i <= limit; i++) mask[index[i]] = 0;
    }

    private void addToMask(long[] m) {
        for (int i = 0; i <= limit; i++) {
            int off = index[i];
            mask[off] |= m[off];
        }
    }

    private void intersectWithMask() {
        for (int i = limit; i >= 0; i--) {
            int off = index[i];
            long w = words[off] & (WRONG_WORD ? mask[i] : mask[off]);
            if (w != words[off]) {
                solver.trail().save(this, off, words[off]);
                words[off] = w;
                if (w == 0) {
                    index[i] = index[limit];
                    index[limit] = off;
                    solver.trail().save(this, -1, limit);
                    limit--;
                }
            }
        }
    }

    private int intersectIndex(long[] m) {
        for (int i = 0; i <= limit; i++) {
            int off = index[i];
            if ((words[off] & m[off]) != 0) return off;
        }
        return -1;
    }

    @Override
    public void propagate() {
        for (int i = 0; i < vars.length; i++) {
            IntVar x = vars[i];
            if (x.size() == lastSize.get(i)) continue;
            clearMask();
            for (int v = x.min(); v != Integer.MAX_VALUE; v = x.next(v)) {
                long[] m = sup(i, v);
                if (m != null) addToMask(m);
            }
            intersectWithMask();
            if (limit < 0) throw corbelwork.core.Contradiction.fail();
        }
        for (int i = 0; i < vars.length; i++) {
            IntVar x = vars[i];
            for (int v = x.min(); v != Integer.MAX_VALUE; v = x.next(v)) {
                long[] m = sup(i, v);
                if (m == null) {
                    x.remove(v);
                    continue;
                }
                int k = v - offsets[i];
                int r = residues[i][k];
                if ((words[r] & m[r]) != 0) continue;
                int found = intersectIndex(m);
                if (found >= 0) residues[i][k] = found;
                else x.remove(v);
            }
            lastSize.set(i, x.size());
        }
    }

    /** The number of tuples still valid (for statistics). */
    public int liveTuples() {
        int c = 0;
        for (int i = 0; i <= limit; i++) c += Long.bitCount(words[index[i]]);
        return c;
    }
}
