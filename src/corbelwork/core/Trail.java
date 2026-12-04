package corbelwork.core;

import corbelwork.Plant;

/**
 * The trail: every change to backtrackable state first records (owner, slot, old value) here. Opening a level remembers
 * the trail height; closing it undoes the entries above that height, newest first, so a slot changed twice in one level
 * ends with the value it had when the level opened. Nothing is ever copied wholesale.
 */
public final class Trail {
    /** State that can be put back by the trail. */
    public interface Trailed {
        void restore(int slot, long old);
    }

    private Trailed[] owner = new Trailed[1024];
    private int[] slot = new int[1024];
    private long[] old = new long[1024];
    private int top;
    private int[] marks = new int[64];
    private int level;
    private final boolean wrongOrder = Plant.on("trail-order");

    public void save(Trailed who, int s, long value) {
        if (level == 0) return;
        if (top == owner.length) {
            int n = top * 2;
            owner = java.util.Arrays.copyOf(owner, n);
            slot = java.util.Arrays.copyOf(slot, n);
            old = java.util.Arrays.copyOf(old, n);
        }
        owner[top] = who;
        slot[top] = s;
        old[top] = value;
        top++;
    }

    /** Opens a new level. */
    public void push() {
        if (level == marks.length) marks = java.util.Arrays.copyOf(marks, level * 2);
        marks[level++] = top;
    }

    /** Closes the newest level and restores everything changed since it opened. */
    public void pop() {
        int m = marks[--level];
        if (wrongOrder) {
            for (int i = m; i < top; i++) owner[i].restore(slot[i], old[i]);
        } else {
            for (int i = top - 1; i >= m; i--) owner[i].restore(slot[i], old[i]);
        }
        for (int i = m; i < top; i++) owner[i] = null;
        top = m;
    }

    public void popTo(int targetLevel) {
        while (level > targetLevel) pop();
    }

    public int level() {
        return level;
    }

    public int size() {
        return top;
    }
}
