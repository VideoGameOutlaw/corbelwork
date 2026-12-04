package corbelwork.cons;

import corbelwork.Plant;
import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;
import java.util.Arrays;

/**
 * Cumulative: tasks with start variables, fixed durations and fixed demands never use more than the capacity at any
 * time. Two filters run to a common fixpoint.
 * <p>
 * Time-tabling: a task whose latest start is before its earliest end surely runs in [lst, ect) (its compulsory part).
 * The profile of compulsory parts is built by a sweep; an overload fails, and each task is pushed past every profile
 * segment it cannot share (and, mirrored, pulled before them).
 * <p>
 * Edge-finding, the O(n^3) task-interval form of the rule in Vilím 2009: for each window [est_j, lct_k], Omega is the
 * tasks inside it. If Omega's energy exceeds capacity times width, fail. A task i outside Omega must end after all of
 * Omega when e(Omega) + e(i) > C (lct(Omega) - min(est(Omega), est(i))); then i cannot start before
 * est + ceil(rest / c_i) with rest = e(Omega) - (C - c_i)(lct - est). The same runs on mirrored time for latest starts.
 */
public final class Cumulative extends Propagator {
    private final int[] dur, dem;
    private final int cap;
    private final int n;
    private final long[] est, lct, newEst;
    private final boolean edgeFinding;
    private static final boolean NON_STRICT = Plant.on("ef-non-strict");

    public Cumulative(Solver s, IntVar[] start, int[] dur, int[] dem, int cap, boolean edgeFinding) {
        super(s, start, Propagator.CUBIC, false);
        if (dur.length != start.length || dem.length != start.length) throw new IllegalArgumentException("cumulative: durations and demands need one entry per task");
        if (cap < 0) throw new IllegalArgumentException("cumulative: negative capacity");
        for (int i = 0; i < start.length; i++) {
            if (dur[i] < 0 || dem[i] < 0) throw new IllegalArgumentException("cumulative: negative duration or demand");
        }
        this.dur = dur.clone();
        this.dem = dem.clone();
        this.cap = cap;
        this.n = start.length;
        this.edgeFinding = edgeFinding;
        est = new long[n];
        lct = new long[n];
        newEst = new long[n];
        watchAll(IntVar.BOUND);
    }

    @Override
    public void propagate() {
        for (int i = 0; i < n; i++) if (dem[i] > cap && dur[i] > 0) throw Contradiction.fail();
        boolean changed = true;
        while (changed) {
            changed = timeTable();
            if (edgeFinding) {
                changed |= edgeFind(false);
                changed |= edgeFind(true);
            }
        }
    }

    private boolean timeTable() {
        // events of compulsory parts
        long[] times = new long[2 * n];
        int k = 0;
        for (int i = 0; i < n; i++) {
            long lst = vars[i].max(), ect = (long) vars[i].min() + dur[i];
            if (lst < ect && dem[i] > 0) {
                times[k++] = lst;
                times[k++] = ect;
            }
        }
        if (k == 0) return false;
        long[] t = Arrays.copyOf(times, k);
        Arrays.sort(t);
        int segs = 0;
        long[] segStart = new long[k], segEnd = new long[k];
        long[] height = new long[k];
        for (int a = 0; a + 1 < k; a++) {
            if (t[a] == t[a + 1]) continue;
            segStart[segs] = t[a];
            segEnd[segs] = t[a + 1];
            long h = 0;
            for (int i = 0; i < n; i++) {
                long lst = vars[i].max(), ect = (long) vars[i].min() + dur[i];
                if (lst < ect && lst <= t[a] && t[a + 1] <= ect) h += dem[i];
            }
            if (h > cap) throw Contradiction.fail();
            height[segs++] = h;
        }
        boolean changed = false;
        for (int i = 0; i < n; i++) {
            if (dur[i] == 0 || dem[i] == 0 || vars[i].isFixed()) continue;
            long lst = vars[i].max(), ect = (long) vars[i].min() + dur[i];
            boolean hasPart = lst < ect;
            // push the earliest start forward
            long s = vars[i].min();
            for (int g = 0; g < segs; g++) {
                if (segEnd[g] <= s) continue;
                if (segStart[g] >= s + dur[i]) break;
                long h = height[g] - (hasPart && lst <= segStart[g] && segEnd[g] <= ect ? dem[i] : 0);
                if (h + dem[i] > cap) s = segEnd[g];
            }
            if (s > vars[i].min()) changed |= vars[i].updateMin((int) Math.min(s, Integer.MAX_VALUE));
            // pull the latest start back
            long e = (long) vars[i].max() + dur[i];
            for (int g = segs - 1; g >= 0; g--) {
                if (segStart[g] >= e) continue;
                if (segEnd[g] <= e - dur[i]) break;
                long h = height[g] - (hasPart && lst <= segStart[g] && segEnd[g] <= ect ? dem[i] : 0);
                if (h + dem[i] > cap) e = segStart[g];
            }
            if (e - dur[i] < vars[i].max()) changed |= vars[i].updateMax((int) Math.max(e - dur[i], Integer.MIN_VALUE));
        }
        return changed;
    }

    /** Edge-finding on earliest starts; mirrored=true works on negated time and so tightens latest starts. */
    private boolean edgeFind(boolean mirrored) {
        for (int i = 0; i < n; i++) {
            long s = vars[i].min(), l = (long) vars[i].max() + dur[i];
            if (mirrored) {
                est[i] = -l;
                lct[i] = -s;
            } else {
                est[i] = s;
                lct[i] = l;
            }
            newEst[i] = est[i];
        }
        for (int j = 0; j < n; j++) {
            for (int k = 0; k < n; k++) {
                long lo = est[j], hi = lct[k];
                if (lo >= hi) continue;
                long energy = 0;
                for (int t = 0; t < n; t++) if (est[t] >= lo && lct[t] <= hi) energy += (long) dur[t] * dem[t];
                if (energy == 0) continue;
                if (energy > (long) cap * (hi - lo)) throw Contradiction.fail();
                for (int i = 0; i < n; i++) {
                    if (est[i] >= lo && lct[i] <= hi) continue;
                    if (dur[i] == 0 || dem[i] == 0) continue;
                    long ei = (long) dur[i] * dem[i];
                    long room = (long) cap * (hi - Math.min(lo, est[i]));
                    boolean detected = NON_STRICT ? energy + ei >= room : energy + ei > room;
                    if (!detected) continue;
                    long rest = energy - (long) (cap - dem[i]) * (hi - lo);
                    if (rest <= 0) continue;
                    long bound = lo + (rest + dem[i] - 1) / dem[i];
                    if (bound > newEst[i]) newEst[i] = bound;
                }
            }
        }
        boolean changed = false;
        for (int i = 0; i < n; i++) {
            if (newEst[i] <= est[i]) continue;
            if (mirrored) changed |= vars[i].updateMax((int) Math.max(-newEst[i] - dur[i], Integer.MIN_VALUE));
            else changed |= vars[i].updateMin((int) Math.min(newEst[i], Integer.MAX_VALUE));
        }
        return changed;
    }
}
