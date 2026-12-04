package corbelwork.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The constraint store: variables, propagators, the trail and the propagation queue. {@link #propagate()} runs queued
 * propagators, cheapest priority first and first-in first-out within a priority, until none is queued (a fixpoint) or
 * one fails.
 */
public final class Solver {
    private final Trail trail = new Trail();
    private final List<IntVar> vars = new ArrayList<>();
    private final List<Propagator> props = new ArrayList<>();
    private final Ring[] queues = new Ring[] {new Ring(), new Ring(), new Ring(), new Ring()};
    private Propagator current;
    private Propagator lastFailure;
    private long propagations;
    private long failures;

    public Trail trail() {
        return trail;
    }

    public IntVar intVar(String name, int lo, int hi) {
        IntVar x = new IntVar(this, vars.size(), name, lo, hi, null);
        vars.add(x);
        return x;
    }

    public IntVar intVar(String name, int[] values) {
        IntVar x = new IntVar(this, vars.size(), name, 0, 0, values);
        vars.add(x);
        return x;
    }

    /** Adds a propagator and queues it for its first run. */
    public <P extends Propagator> P post(P p) {
        p.id = props.size();
        props.add(p);
        enqueue(p);
        return p;
    }

    public List<IntVar> vars() {
        return Collections.unmodifiableList(vars);
    }

    public List<Propagator> propagators() {
        return Collections.unmodifiableList(props);
    }

    void changed(IntVar x, int event) {
        for (int i = 0; i < x.watchCount; i++) {
            Propagator p = x.watchers[i];
            if ((x.watchMask[i] & event) == 0) continue;
            if (p == current && p.idempotent) continue;
            enqueue(p);
        }
    }

    private void enqueue(Propagator p) {
        if (p.queued || p.isPassive()) return;
        p.queued = true;
        queues[p.priority].add(p);
    }

    /** Runs propagators to a fixpoint. Returns false on failure; the queue is then empty and the state must be backtracked. */
    public boolean propagate() {
        try {
            while (true) {
                Propagator p = null;
                for (Ring q : queues) {
                    if (!q.isEmpty()) {
                        p = q.poll();
                        break;
                    }
                }
                if (p == null) return true;
                p.queued = false;
                if (p.isPassive()) continue;
                current = p;
                propagations++;
                p.propagate();
                current = null;
            }
        } catch (Contradiction c) {
            lastFailure = current;
            current = null;
            failures++;
            for (Ring q : queues) {
                while (!q.isEmpty()) q.poll().queued = false;
            }
            return false;
        }
    }

    /** The propagator that failed most recently, or null when a decision itself emptied a domain. */
    public Propagator lastFailure() {
        return lastFailure;
    }

    public void clearLastFailure() {
        lastFailure = null;
    }

    public long propagations() {
        return propagations;
    }

    public long failures() {
        return failures;
    }

    /** A growable first-in first-out queue of propagators. */
    private static final class Ring {
        private Propagator[] a = new Propagator[16];
        private int head, tail, n;

        boolean isEmpty() {
            return n == 0;
        }

        void add(Propagator p) {
            if (n == a.length) {
                Propagator[] b = new Propagator[a.length * 2];
                for (int i = 0; i < n; i++) b[i] = a[(head + i) % a.length];
                a = b;
                head = 0;
                tail = n;
            }
            a[tail] = p;
            tail = (tail + 1) % a.length;
            n++;
        }

        Propagator poll() {
            Propagator p = a[head];
            a[head] = null;
            head = (head + 1) % a.length;
            n--;
            return p;
        }
    }
}
