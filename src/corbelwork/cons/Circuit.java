package corbelwork.cons;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.core.Solver;

/**
 * circuit and subcircuit over successor variables (succ[i] = offset + j means node j follows node i). Posting also
 * posts a domain-consistent alldifferent. This propagator forbids subtours: it follows every chain of fixed successors
 * from its first node to its last, and when the chain is shorter than the whole tour it removes the edge that would
 * close it. For subcircuit, succ[i] = i means node i is left out; a chain may close only if no node outside it is forced
 * into the circuit, and once a cycle closes every other node is left out.
 */
public final class Circuit extends Propagator {
    private final int n, offset;
    private final boolean sub;
    private final boolean[] hasPred, seen, inChain;

    public static void post(Solver s, IntVar[] succ, int offset, boolean sub) {
        AllDifferent.post(s, succ, AllDifferent.Level.DOMAIN);
        s.post(new Circuit(s, succ, offset, sub));
    }

    private Circuit(Solver s, IntVar[] succ, int offset, boolean sub) {
        super(s, succ, Propagator.LINEAR, false);
        this.n = succ.length;
        this.offset = offset;
        this.sub = sub;
        hasPred = new boolean[n];
        seen = new boolean[n];
        inChain = new boolean[n];
        watchAll(IntVar.INST);
    }

    private int succ(int i) {
        return vars[i].value() - offset;
    }

    private boolean loop(int i) {
        return vars[i].isFixed() && succ(i) == i;
    }

    @Override
    public void propagate() {
        for (int i = 0; i < n; i++) {
            vars[i].updateMin(offset);
            vars[i].updateMax(offset + n - 1);
            // a circuit through one node is that node alone (as in MiniZinc); otherwise no node follows itself
            if (!sub && n > 1) vars[i].remove(offset + i);
        }
        java.util.Arrays.fill(hasPred, false);
        java.util.Arrays.fill(seen, false);
        for (int i = 0; i < n; i++) if (vars[i].isFixed() && !loop(i)) hasPred[succ(i)] = true;
        for (int start = 0; start < n; start++) {
            if (hasPred[start] || loop(start) || !vars[start].isFixed()) continue;
            java.util.Arrays.fill(inChain, false);
            int len = 1, end = start;
            inChain[start] = true;
            seen[start] = true;
            while (vars[end].isFixed()) {
                end = succ(end);
                inChain[end] = true;
                seen[end] = true;
                if (++len > n) throw Contradiction.fail();
            }
            if (sub) {
                boolean outsideForced = false;
                for (int j = 0; j < n && !outsideForced; j++) if (!inChain[j] && !vars[j].contains(offset + j)) outsideForced = true;
                if (outsideForced) vars[end].remove(offset + start);
            } else if (len < n) {
                vars[end].remove(offset + start);
            }
        }
        // cycles made only of fixed nodes
        for (int i = 0; i < n; i++) {
            if (seen[i] || loop(i) || !vars[i].isFixed()) continue;
            int len = 0, j = i;
            boolean closed = true;
            java.util.Arrays.fill(inChain, false);
            while (true) {
                if (!vars[j].isFixed()) {
                    closed = false;
                    break;
                }
                seen[j] = true;
                inChain[j] = true;
                len++;
                j = succ(j);
                if (j == i) break;
                if (seen[j]) {
                    closed = false;
                    break;
                }
            }
            if (!closed) continue;
            if (!sub) {
                if (len < n) throw Contradiction.fail();
            } else {
                for (int k = 0; k < n; k++) if (!inChain[k]) vars[k].instantiate(offset + k);
            }
        }
    }
}
