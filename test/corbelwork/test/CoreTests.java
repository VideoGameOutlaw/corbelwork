package corbelwork.test;

import static corbelwork.test.Tests.check;
import static corbelwork.test.Tests.eq;
import static corbelwork.test.Tests.test;

import corbelwork.core.Contradiction;
import corbelwork.core.IntVar;
import corbelwork.core.Solver;
import corbelwork.search.Luby;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/** The trail, domains and the Luby sequence. */
final class CoreTests {
    private CoreTests() {
    }

    static String snapshot(List<IntVar> vars) {
        StringBuilder b = new StringBuilder();
        for (IntVar x : vars) b.append(x.min()).append(':').append(x.max()).append(':').append(x.size()).append(Arrays.toString(x.values())).append(';');
        return b.toString();
    }

    static void register() {
        test("luby: first 31 terms", () -> {
            long[] want = {1, 1, 2, 1, 1, 2, 4, 1, 1, 2, 1, 1, 2, 4, 8, 1, 1, 2, 1, 1, 2, 4, 1, 1, 2, 1, 1, 2, 4, 8, 16};
            for (int i = 0; i < want.length; i++) eq(want[i], Luby.term(i + 1), "luby(" + (i + 1) + ")");
        });

        test("domain: next, prev and size agree with a plain set", () -> {
            SplittableRandom r = new SplittableRandom(7);
            for (int round = 0; round < 200; round++) {
                Solver s = new Solver();
                int lo = r.nextInt(-70, 10), hi = lo + r.nextInt(1, 150);
                IntVar x = s.intVar("x", lo, hi);
                java.util.TreeSet<Integer> ref = new java.util.TreeSet<>();
                for (int v = lo; v <= hi; v++) ref.add(v);
                s.trail().push();
                for (int k = 0; k < 40 && ref.size() > 1; k++) {
                    int op = r.nextInt(3), v = r.nextInt(lo - 2, hi + 3);
                    try {
                        if (op == 0) {
                            x.remove(v);
                            ref.remove(v);
                        } else if (op == 1) {
                            if (v > ref.last()) continue;
                            x.updateMin(v);
                            ref.removeIf(w -> w < v);
                        } else {
                            if (v < ref.first()) continue;
                            x.updateMax(v);
                            ref.removeIf(w -> w > v);
                        }
                    } catch (Contradiction c) {
                        check(ref.size() <= 1, "unexpected wipe-out");
                        break;
                    }
                    eq(ref.size(), x.size(), "size");
                    eq(ref.first(), x.min(), "min");
                    eq(ref.last(), x.max(), "max");
                    int probe = r.nextInt(lo - 2, hi + 3);
                    Integer nx = ref.higher(probe), pv = ref.lower(probe);
                    eq(nx == null ? Integer.MAX_VALUE : nx, x.next(probe), "next(" + probe + ")");
                    eq(pv == null ? Integer.MIN_VALUE : pv, x.prev(probe), "prev(" + probe + ")");
                }
            }
        });

        test("trail: random changes and backtracks restore every earlier state exactly", () -> {
            SplittableRandom r = new SplittableRandom(11);
            for (int round = 0; round < 100; round++) {
                Solver s = new Solver();
                for (int i = 0; i < 4; i++) s.intVar("x" + i, r.nextInt(-5, 0), r.nextInt(3, 80));
                List<IntVar> vars = s.vars();
                List<String> saved = new ArrayList<>();
                for (int step = 0; step < 300; step++) {
                    int op = r.nextInt(10);
                    if (op < 3) {
                        saved.add(snapshot(vars));
                        s.trail().push();
                    } else if (op < 5 && !saved.isEmpty()) {
                        s.trail().pop();
                        eq(saved.remove(saved.size() - 1), snapshot(vars), "state after pop in round " + round);
                    } else if (s.trail().level() > 0) {
                        IntVar x = vars.get(r.nextInt(vars.size()));
                        if (x.size() <= 2) continue;
                        int v = r.nextInt(x.min(), x.max() + 1);
                        int kind = r.nextInt(3);
                        if (kind == 0 && v != x.min() && v != x.max()) x.remove(v);
                        else if (kind == 1 && v < x.max()) x.updateMin(v);
                        else if (kind == 2 && v > x.min()) x.updateMax(v);
                    }
                }
                while (!saved.isEmpty()) {
                    s.trail().pop();
                    eq(saved.remove(saved.size() - 1), snapshot(vars), "state after final pops");
                }
            }
        });
    }
}
