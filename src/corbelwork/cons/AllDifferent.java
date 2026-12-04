package corbelwork.cons;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;
import java.util.Arrays;

/**
 * alldifferent at three strengths. {@link Value} removes a fixed variable's value from the others (forward checking).
 * {@link Bounds} is the O(n log n) Hall-interval algorithm of López-Ortiz, Quimper, Tromp and van Beek (2003), which
 * reaches bounds(Z) consistency. Domain consistency (Régin 1994) is in {@link AllDifferentDomain}.
 */
public final class AllDifferent {
    public enum Level { VALUE, BOUNDS, DOMAIN }

    private AllDifferent() {
    }

    /**
     * Posts alldifferent at the given level; BOUNDS and DOMAIN also post the cheap value propagator first. DOMAIN falls
     * back to BOUNDS when a variable keeps only bounds (initial range wider than {@link IntVar#BITSET_LIMIT}) or the
     * domains hold more than {@link AllDifferentDomain#VALUE_LIMIT} distinct values.
     */
    public static void post(Solver s, IntVar[] x, Level level) {
        s.post(new Value(s, x));
        if (level == Level.DOMAIN && AllDifferentDomain.distinctValues(x) == null) level = Level.BOUNDS;
        if (level == Level.BOUNDS) s.post(new Bounds(s, x));
        if (level == Level.DOMAIN) s.post(new AllDifferentDomain(s, x));
    }

    /** Forward checking: each fixed value is removed from every other variable. */
    public static final class Value extends Propagator {
        public Value(Solver s, IntVar[] x) {
            super(s, x, Propagator.UNARY, false);
            watchAll(IntVar.INST);
        }

        @Override
        public void propagate() {
            boolean again = true;
            while (again) {
                again = false;
                for (int i = 0; i < vars.length; i++) {
                    if (!vars[i].isFixed()) continue;
                    int v = vars[i].value();
                    for (int j = 0; j < vars.length; j++) {
                        if (j == i) continue;
                        if (vars[j].isFixed() && vars[j].value() == v) throw Contradiction.fail();
                        if (vars[j].remove(v) && vars[j].isFixed()) again = true;
                    }
                }
            }
        }
    }

    /** López-Ortiz et al. 2003: sort by bounds, then sweep with union-find style path compression over Hall intervals. */
    public static final class Bounds extends Propagator {
        private final int n;
        // bounds and interval widths are longs: hi = max + 1 and the sentinels min - 2 and last + 2 must not wrap around
        // for domains at the ends of the int range
        private final long[] lo, hi, bounds, d;
        private final int[] minRank, maxRank;
        private final Integer[] minSorted, maxSorted;
        private final int[] t, h;
        private int nb;

        public Bounds(Solver s, IntVar[] x) {
            super(s, x, Propagator.LINEAR, true);
            n = x.length;
            lo = new long[n];
            hi = new long[n];
            minRank = new int[n];
            maxRank = new int[n];
            minSorted = new Integer[n];
            maxSorted = new Integer[n];
            bounds = new long[2 * n + 2];
            t = new int[2 * n + 2];
            d = new long[2 * n + 2];
            h = new int[2 * n + 2];
            watchAll(IntVar.BOUND);
        }

        @Override
        public void propagate() {
            if (n == 0) return;
            boolean changed = true;
            while (changed) {
                for (int i = 0; i < n; i++) {
                    lo[i] = vars[i].min();
                    hi[i] = (long) vars[i].max() + 1;
                }
                sort();
                filterLower();
                filterUpper();
                changed = false;
                for (int i = 0; i < n; i++) {
                    if (lo[i] > vars[i].max() || hi[i] - 1 < vars[i].min()) throw Contradiction.fail();
                    changed |= vars[i].updateMin((int) lo[i]);
                    changed |= vars[i].updateMax((int) (hi[i] - 1));
                }
            }
        }

        private void sort() {
            for (int i = 0; i < n; i++) {
                minSorted[i] = i;
                maxSorted[i] = i;
            }
            Arrays.sort(minSorted, (p, q) -> Long.compare(lo[p], lo[q]));
            Arrays.sort(maxSorted, (p, q) -> Long.compare(hi[p], hi[q]));
            long min = lo[minSorted[0]], max = hi[maxSorted[0]];
            long last = min - 2;
            nb = 0;
            bounds[0] = last;
            int i = 0, j = 0;
            while (true) {
                if (i < n && min <= max) {
                    if (min != last) bounds[++nb] = last = min;
                    minRank[minSorted[i]] = nb;
                    if (++i < n) min = lo[minSorted[i]];
                } else {
                    if (max != last) bounds[++nb] = last = max;
                    maxRank[maxSorted[j]] = nb;
                    if (++j == n) break;
                    max = hi[maxSorted[j]];
                }
            }
            bounds[nb + 1] = bounds[nb] + 2;
        }

        private static int pathMax(int[] a, int i) {
            while (a[i] > i) i = a[i];
            return i;
        }

        private static int pathMin(int[] a, int i) {
            while (a[i] < i) i = a[i];
            return i;
        }

        private static void pathSet(int[] a, int start, int end, int to) {
            int l = start;
            while (l != end) {
                int k = l;
                l = a[k];
                a[k] = to;
            }
        }

        private void filterLower() {
            for (int i = 1; i <= nb + 1; i++) {
                t[i] = h[i] = i - 1;
                d[i] = bounds[i] - bounds[i - 1];
            }
            for (int i = 0; i < n; i++) {
                int v = maxSorted[i];
                int x = minRank[v], y = maxRank[v];
                int z = pathMax(t, x + 1);
                int j = t[z];
                if (--d[z] == 0) {
                    t[z] = z + 1;
                    z = pathMax(t, t[z]);
                    t[z] = j;
                }
                pathSet(t, x + 1, z, z);
                if (d[z] < bounds[z] - bounds[y]) throw Contradiction.fail();
                if (h[x] > x) {
                    int w = pathMax(h, h[x]);
                    lo[v] = bounds[w];
                    pathSet(h, x, w, w);
                }
                if (d[z] == bounds[z] - bounds[y]) {
                    pathSet(h, h[y], j - 1, y);
                    h[y] = j - 1;
                }
            }
        }

        private void filterUpper() {
            for (int i = 0; i <= nb; i++) {
                t[i] = h[i] = i + 1;
                d[i] = bounds[i + 1] - bounds[i];
            }
            for (int i = n - 1; i >= 0; i--) {
                int v = minSorted[i];
                int x = maxRank[v], y = minRank[v];
                int z = pathMin(t, x - 1);
                int j = t[z];
                if (--d[z] == 0) {
                    t[z] = z - 1;
                    z = pathMin(t, t[z]);
                    t[z] = j;
                }
                pathSet(t, x - 1, z, z);
                if (d[z] < bounds[y] - bounds[z]) throw Contradiction.fail();
                if (h[x] < x) {
                    int w = pathMin(h, h[x]);
                    hi[v] = bounds[w];
                    pathSet(h, x, w, w);
                }
                if (d[z] == bounds[y] - bounds[z]) {
                    pathSet(h, h[y], j + 1, y);
                    h[y] = j + 1;
                }
            }
        }
    }
}
