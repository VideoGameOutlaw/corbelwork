package corbelwork.cons;

import corbelwork.Plant;
import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;
import java.util.Arrays;

/**
 * Domain-consistent alldifferent (Régin 1994). A maximum matching between variables and values is kept (and repaired
 * by augmenting paths); if it does not cover every variable the constraint fails. By Berge's theorem an edge (x, v)
 * belongs to some maximum matching exactly when it is matched, lies on an even alternating cycle, or lies on an even
 * alternating path starting at a free value. Orient matched edges value to variable and the others variable to value,
 * add a sink with an edge from every free value and an edge to every matched value: then both cases become "x and v are
 * in the same strongly connected component", found here with Tarjan's algorithm. Every other edge is removed.
 * <p>
 * Value nodes are the distinct values of the initial domains, so a few far-apart values cost no more than a few close
 * ones. Both the augmenting-path search and Tarjan's algorithm use explicit stacks, so large constraints cannot overflow
 * the call stack. Variables without a bitset (initial range wider than {@link IntVar#BITSET_LIMIT}) cannot lose interior
 * values; {@link AllDifferent#post} gives such constraints the bounds propagator instead.
 */
public final class AllDifferentDomain extends Propagator {
    /** At most this many distinct values; {@link AllDifferent#post} falls back to bounds consistency above it. */
    public static final int VALUE_LIMIT = 1 << 22;
    private final int n, m;
    /** Value index i stands for base + i when dense, else for vals[i] (sorted). */
    private final boolean dense;
    private final int base;
    private final int[] vals;
    private final int[] matchOfVar;
    private final int[] matchOfVal;
    private final int[] visitMark;
    private int stamp;
    // augmenting-path scratch: the variables on the path, the value each one tried last, whether its free scan is done
    private final int[] augVar, augCur;
    private final boolean[] augScanned;
    // Tarjan scratch; node ids: variables 0..n-1, values n..n+m-1, sink n+m
    private final int[] index, low, comp, stack, iterPos, callStack;
    private final boolean[] onStack;
    private static final boolean MERGE = Plant.on("scc-merge");

    public AllDifferentDomain(Solver s, IntVar[] x) {
        super(s, x, Propagator.CUBIC, true);
        n = x.length;
        int[] u = distinctValues(x);
        if (u == null) throw new IllegalArgumentException("domain alldifferent needs bitset domains with at most " + VALUE_LIMIT + " distinct values");
        m = u.length;
        long span = m == 0 ? 0 : (long) u[m - 1] - u[0] + 1;
        dense = span == m;
        base = m == 0 ? 0 : u[0];
        vals = dense ? null : u;
        matchOfVar = new int[n];
        Arrays.fill(matchOfVar, -1);
        matchOfVal = new int[m];
        Arrays.fill(matchOfVal, -1);
        visitMark = new int[m];
        augVar = new int[n + 1];
        augCur = new int[n + 1];
        augScanned = new boolean[n + 1];
        int nodes = n + m + 1;
        index = new int[nodes];
        low = new int[nodes];
        comp = new int[nodes];
        stack = new int[nodes];
        iterPos = new int[nodes];
        callStack = new int[nodes];
        onStack = new boolean[nodes];
        watchAll(IntVar.REMOVE);
    }

    /** The sorted distinct values of the domains, or null if a variable has no bitset or there are too many. */
    static int[] distinctValues(IntVar[] x) {
        long total = 0;
        for (IntVar v : x) {
            if (!v.hasHoles()) return null;
            total += v.size();
        }
        if (total == 0) return new int[0];
        if (total > VALUE_LIMIT * 4L) {
            // many variables: count distinct values without materialising every copy
            java.util.BitSet seen = new java.util.BitSet();
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (IntVar v : x) {
                lo = Math.min(lo, v.min());
                hi = Math.max(hi, v.max());
            }
            if ((long) hi - lo + 1 > Integer.MAX_VALUE) return null;
            for (IntVar v : x) for (int w = v.min(); w != Integer.MAX_VALUE; w = v.next(w)) seen.set(w - lo);
            if (seen.cardinality() > VALUE_LIMIT) return null;
            int[] r = new int[seen.cardinality()];
            int k = 0;
            for (int b = seen.nextSetBit(0); b >= 0; b = seen.nextSetBit(b + 1)) r[k++] = b + lo;
            return r;
        }
        int[] all = new int[(int) total];
        int k = 0;
        for (IntVar v : x) for (int w = v.min(); w != Integer.MAX_VALUE; w = v.next(w)) all[k++] = w;
        Arrays.sort(all, 0, k);
        int d = 0;
        for (int i = 0; i < k; i++) if (d == 0 || all[i] != all[d - 1]) all[d++] = all[i];
        if (d > VALUE_LIMIT) return null;
        return Arrays.copyOf(all, d);
    }

    private int valIndex(int v) {
        return dense ? v - base : Arrays.binarySearch(vals, v);
    }

    @Override
    public void propagate() {
        if (n == 0) return;
        // keep the old matching where still valid
        for (int i = 0; i < n; i++) {
            int v = matchOfVar[i];
            if (v >= 0 && !vars[i].contains(dense ? v + base : vals[v])) {
                matchOfVar[i] = -1;
                matchOfVal[v] = -1;
            }
        }
        for (int i = 0; i < n; i++) {
            if (matchOfVar[i] < 0) {
                stamp++;
                if (!augment(i)) throw Contradiction.fail();
            }
        }
        tarjan();
        for (int i = 0; i < n; i++) {
            IntVar x = vars[i];
            if (x.isFixed()) continue;
            for (int v = x.min(); v != Integer.MAX_VALUE; v = x.next(v)) {
                int val = valIndex(v);
                if (matchOfVar[i] == val) continue;
                if (comp[i] != comp[n + val]) {
                    x.remove(v);
                }
            }
        }
    }

    /**
     * Kuhn's augmenting-path search from the unmatched variable root, depth first with an explicit stack: each variable
     * on the path first looks for a free value, then tries the values not yet visited in this search in increasing order,
     * moving on to the variable matched to each. When a free value is found the path is flipped.
     */
    private boolean augment(int root) {
        augVar[0] = root;
        augCur[0] = Integer.MIN_VALUE;
        augScanned[0] = false;
        int sp = 1;
        while (sp > 0) {
            int top = sp - 1;
            IntVar x = vars[augVar[top]];
            if (!augScanned[top]) {
                augScanned[top] = true;
                for (int v = x.min(); v != Integer.MAX_VALUE; v = x.next(v)) {
                    int val = valIndex(v);
                    if (matchOfVal[val] < 0) {
                        // flip: the top variable takes the free value, each earlier one the value it went through
                        int take = val;
                        for (int k = top; k >= 0; k--) {
                            int var = augVar[k];
                            int prev = matchOfVar[var];
                            matchOfVar[var] = take;
                            matchOfVal[take] = var;
                            take = prev;
                        }
                        return true;
                    }
                }
            }
            int v = augCur[top] == Integer.MIN_VALUE ? x.min() : x.next(augCur[top]);
            while (v != Integer.MAX_VALUE && visitMark[valIndex(v)] == stamp) v = x.next(v);
            if (v == Integer.MAX_VALUE) {
                sp--;
                continue;
            }
            augCur[top] = v;
            int val = valIndex(v);
            visitMark[val] = stamp;
            augVar[sp] = matchOfVal[val];
            augCur[sp] = Integer.MIN_VALUE;
            augScanned[sp] = false;
            sp++;
        }
        return false;
    }

    /**
     * The next successor of a node in the oriented residual graph, or -1 when exhausted. iterPos holds the cursor: the
     * last value returned for a variable, a 0/1 flag for a value, the next value index for the sink.
     */
    private int nextSuccessor(int node) {
        int sink = n + m;
        if (node < n) {
            IntVar x = vars[node];
            int v = iterPos[node] == Integer.MIN_VALUE ? x.min() : x.next(iterPos[node]);
            if (v != Integer.MAX_VALUE && valIndex(v) == matchOfVar[node]) v = x.next(v);
            if (v == Integer.MAX_VALUE) {
                iterPos[node] = Integer.MAX_VALUE - 1;
                return -1;
            }
            iterPos[node] = v;
            return n + valIndex(v);
        }
        if (node < sink) {
            if (iterPos[node]++ > 0) return -1;
            int val = node - n;
            return matchOfVal[val] >= 0 ? matchOfVal[val] : sink;
        }
        while (iterPos[node] < m) {
            int val = iterPos[node]++;
            if (matchOfVal[val] >= 0) return n + val;
        }
        return -1;
    }

    private void resetCursor(int node) {
        iterPos[node] = node < n ? Integer.MIN_VALUE : 0;
    }

    private void tarjan() {
        int nodes = n + m + 1;
        Arrays.fill(index, 0, nodes, -1);
        Arrays.fill(onStack, 0, nodes, false);
        int counter = 0, sp = 0, comps = 0;
        for (int root = 0; root < nodes; root++) {
            if (index[root] >= 0) continue;
            int csp = 0;
            callStack[csp++] = root;
            index[root] = low[root] = counter++;
            stack[sp++] = root;
            onStack[root] = true;
            resetCursor(root);
            while (csp > 0) {
                int u = callStack[csp - 1];
                int w = nextSuccessor(u);
                if (w >= 0) {
                    if (index[w] < 0) {
                        index[w] = low[w] = counter++;
                        stack[sp++] = w;
                        onStack[w] = true;
                        resetCursor(w);
                        callStack[csp++] = w;
                    } else if (onStack[w]) {
                        low[u] = Math.min(low[u], index[w]);
                    }
                    continue;
                }
                csp--;
                if (csp > 0) {
                    int parent = callStack[csp - 1];
                    low[parent] = Math.min(low[parent], low[u]);
                }
                if (low[u] == index[u]) {
                    int id = MERGE && comps == 1 ? 0 : comps;
                    int w2;
                    do {
                        w2 = stack[--sp];
                        onStack[w2] = false;
                        comp[w2] = id;
                    } while (w2 != u);
                    comps++;
                }
            }
        }
    }
}
