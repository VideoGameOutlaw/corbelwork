package corbelwork.core;

import java.util.Arrays;

/**
 * An integer variable. Its domain is the interval [min, max] and, when the initial range is at most
 * {@link #BITSET_LIMIT} values wide, a bitset of the values still present inside it. Wider variables keep only the
 * interval: removing an interior value does nothing, and search splits them instead of enumerating. Every change is
 * recorded on the trail and announced to the solver as an event.
 */
public final class IntVar implements Trail.Trailed {
    public static final int BITSET_LIMIT = 1 << 16;
    /**
     * The smallest and largest value a domain may hold. Integer.MIN_VALUE and Integer.MAX_VALUE themselves are reserved:
     * {@link #prev} and {@link #next} return them to mean "no such value".
     */
    public static final int MIN_VALUE = Integer.MIN_VALUE + 1, MAX_VALUE = Integer.MAX_VALUE - 1;
    /** Event bits: any change, a bound changed, the variable became fixed. */
    public static final int REMOVE = 1, BOUND = 2, INST = 4;

    private final Solver solver;
    private final Trail trail;
    public final int id;
    public final String name;
    private int min, max, size;
    private final int offset;
    private final long[] bits;
    Propagator[] watchers = new Propagator[2];
    int[] watchMask = new int[2];
    int watchCount;

    IntVar(Solver solver, int id, String name, int lo, int hi, int[] values) {
        this.solver = solver;
        this.trail = solver.trail();
        this.id = id;
        this.name = name;
        if (values != null) {
            int[] v = values.clone();
            Arrays.sort(v);
            if (v.length == 0) throw new IllegalArgumentException("empty domain for " + name);
            lo = v[0];
            hi = v[v.length - 1];
        }
        if (lo > hi) throw new IllegalArgumentException("empty domain for " + name);
        if (lo < MIN_VALUE || hi > MAX_VALUE) {
            throw new IllegalArgumentException("domain of " + name + " must lie within " + MIN_VALUE + ".." + MAX_VALUE);
        }
        this.offset = lo;
        this.min = lo;
        this.max = hi;
        long width = (long) hi - lo + 1;
        if (width <= BITSET_LIMIT) {
            bits = new long[(int) ((width + 63) >>> 6)];
            if (values == null) {
                for (int i = 0; i < width; i++) bits[i >>> 6] |= 1L << (i & 63);
                size = (int) width;
            } else {
                for (int x : values) bits[(x - lo) >>> 6] |= 1L << ((x - lo) & 63);
                for (long w : bits) size += Long.bitCount(w);
            }
        } else {
            if (values != null) throw new IllegalArgumentException("value list too wide for " + name);
            bits = null;
            size = width > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) width;
        }
    }

    public int min() {
        return min;
    }

    public int max() {
        return max;
    }

    public int size() {
        return size;
    }

    public boolean isFixed() {
        return min == max;
    }

    /** The value of a fixed variable. */
    public int value() {
        if (min != max) throw new IllegalStateException(name + " is not fixed");
        return min;
    }

    public boolean hasHoles() {
        return bits != null;
    }

    public boolean contains(int v) {
        if (v < min || v > max) return false;
        if (bits == null) return true;
        int i = v - offset;
        return (bits[i >>> 6] & (1L << (i & 63))) != 0;
    }

    /** The smallest value in the domain greater than v, or Integer.MAX_VALUE. */
    public int next(int v) {
        if (v >= max) return Integer.MAX_VALUE;
        if (v < min) return min;
        if (bits == null) return v + 1;
        int i = v + 1 - offset;
        int w = i >>> 6;
        long word = bits[w] & (-1L << (i & 63));
        while (word == 0) {
            if (++w >= bits.length) return Integer.MAX_VALUE;
            word = bits[w];
        }
        int r = (w << 6) + Long.numberOfTrailingZeros(word) + offset;
        return r > max ? Integer.MAX_VALUE : r;
    }

    /** The largest value in the domain smaller than v, or Integer.MIN_VALUE. */
    public int prev(int v) {
        if (v <= min) return Integer.MIN_VALUE;
        if (v > max) return max;
        if (bits == null) return v - 1;
        int i = v - 1 - offset;
        int w = i >>> 6;
        long word = bits[w] & (-1L >>> (63 - (i & 63)));
        while (word == 0) {
            if (--w < 0) return Integer.MIN_VALUE;
            word = bits[w];
        }
        int r = (w << 6) + 63 - Long.numberOfLeadingZeros(word) + offset;
        return r < min ? Integer.MIN_VALUE : r;
    }

    /** The domain as a sorted array (for small domains; tests and display). */
    public int[] values() {
        int[] out = new int[Math.min(size, 1 << 20)];
        int k = 0;
        for (int v = min; v != Integer.MAX_VALUE && k < out.length; v = next(v)) out[k++] = v;
        return out;
    }

    private static final int SLOT_MIN = -1, SLOT_MAX = -2, SLOT_SIZE = -3;

    @Override
    public void restore(int slot, long old) {
        switch (slot) {
            case SLOT_MIN -> min = (int) old;
            case SLOT_MAX -> max = (int) old;
            case SLOT_SIZE -> size = (int) old;
            default -> bits[slot] = old;
        }
    }

    private void setMin(int v) {
        trail.save(this, SLOT_MIN, min);
        min = v;
    }

    private void setMax(int v) {
        trail.save(this, SLOT_MAX, max);
        max = v;
    }

    private void setSize(int v) {
        trail.save(this, SLOT_SIZE, size);
        size = v;
    }

    /** The size of an interval domain, capped at Integer.MAX_VALUE. */
    private static int width(int lo, int hi) {
        return (int) Math.min(Integer.MAX_VALUE, (long) hi - lo + 1);
    }

    private int countBetween(int a, int b) {
        int c = 0;
        for (int v = a; v <= b && v != Integer.MAX_VALUE; v = next(v)) if (contains(v)) c++;
        return c;
    }

    /** Raises the lower bound to the first domain value at least v. Returns whether the domain changed. */
    public boolean updateMin(int v) {
        if (v <= min) return false;
        if (v > max) throw Contradiction.fail();
        int nv = contains(v) ? v : next(v);
        if (nv == Integer.MAX_VALUE || nv > max) throw Contradiction.fail();
        setSize(bits == null ? width(nv, max) : size - countBetween(min, nv - 1));
        setMin(nv);
        solver.changed(this, REMOVE | BOUND | (min == max ? INST : 0));
        return true;
    }

    /** Lowers the upper bound to the last domain value at most v. Returns whether the domain changed. */
    public boolean updateMax(int v) {
        if (v >= max) return false;
        if (v < min) throw Contradiction.fail();
        int nv = contains(v) ? v : prev(v);
        if (nv == Integer.MIN_VALUE || nv < min) throw Contradiction.fail();
        setSize(bits == null ? width(min, nv) : size - countBetween(nv + 1, max));
        setMax(nv);
        solver.changed(this, REMOVE | BOUND | (min == max ? INST : 0));
        return true;
    }

    /** Removes v. Interval-only variables ignore interior values. Returns whether the domain changed. */
    public boolean remove(int v) {
        if (!contains(v)) return false;
        if (min == max) throw Contradiction.fail();
        if (v == min) return updateMin(v + 1);
        if (v == max) return updateMax(v - 1);
        if (bits == null) return false;
        int i = v - offset;
        trail.save(this, i >>> 6, bits[i >>> 6]);
        bits[i >>> 6] &= ~(1L << (i & 63));
        setSize(size - 1);
        solver.changed(this, REMOVE);
        return true;
    }

    /** Fixes the variable to v. */
    public boolean instantiate(int v) {
        if (!contains(v)) throw Contradiction.fail();
        if (min == max) return false;
        setSize(1);
        setMin(v);
        setMax(v);
        solver.changed(this, REMOVE | BOUND | INST);
        return true;
    }

    void watch(Propagator p, int mask) {
        for (int i = 0; i < watchCount; i++) {
            if (watchers[i] == p) {
                watchMask[i] |= mask;
                return;
            }
        }
        if (watchCount == watchers.length) {
            watchers = Arrays.copyOf(watchers, watchCount * 2);
            watchMask = Arrays.copyOf(watchMask, watchCount * 2);
        }
        watchers[watchCount] = p;
        watchMask[watchCount++] = mask;
    }

    /** The propagators watching this variable (for dom/wdeg). */
    public Propagator[] watchers() {
        return Arrays.copyOf(watchers, watchCount);
    }

    @Override
    public String toString() {
        if (min == max) return name + "=" + min;
        if (bits == null || size == max - min + 1) return name + "∈" + min + ".." + max;
        return name + "∈" + Arrays.toString(values());
    }
}
