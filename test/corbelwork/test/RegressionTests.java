package corbelwork.test;

import static corbelwork.test.Tests.check;
import static corbelwork.test.Tests.eq;
import static corbelwork.test.Tests.test;

import corbelwork.cons.AllDifferent;
import corbelwork.cons.AllDifferentDomain;
import corbelwork.cons.Linear;
import corbelwork.cons.Table;
import corbelwork.core.IntVar;
import corbelwork.core.Solver;
import corbelwork.model.Model;
import corbelwork.search.Lns;
import corbelwork.search.Portfolio;
import corbelwork.search.Search;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.TreeSet;

/** Inputs at the edges of the int range, unusual constraint arguments and limits that once broke the solver. */
final class RegressionTests {
    private RegressionTests() {
    }

    static void throwsIae(Runnable r, String what) {
        try {
            r.run();
        } catch (IllegalArgumentException e) {
            return;
        }
        throw new AssertionError(what + " was accepted");
    }

    /** Propagates once and compares with brute force over the given domains: sound, fails only without solutions. */
    static void againstBrute(Model m, IntVar[] x, int[][] doms, boolean domainConsistent, String where) {
        List<TreeSet<Integer>> sup = PropagatorTests.supports(m, doms);
        boolean any = !sup.get(0).isEmpty();
        if (!m.solver.propagate()) {
            check(!any, "failed although solutions exist: " + where);
            return;
        }
        for (int i = 0; i < x.length; i++) {
            for (int v : sup.get(i)) check(x[i].contains(v), "removed supported value " + v + " of x" + i + ": " + where);
            if (domainConsistent) for (int v : x[i].values()) check(sup.get(i).contains(v), "kept unsupported value " + v + " of x" + i + ": " + where);
        }
        if (domainConsistent) check(any, "no solution but no failure: " + where);
    }

    static int[] subset(SplittableRandom r, int[] pool) {
        TreeSet<Integer> s = new TreeSet<>();
        int k = 1 + r.nextInt(pool.length);
        while (s.size() < k) s.add(pool[r.nextInt(pool.length)]);
        return s.stream().mapToInt(Integer::intValue).toArray();
    }

    static TreeSet<String> allSolutions(Model m, IntVar[] x) {
        TreeSet<String> out = new TreeSet<>();
        Search.Options o = new Search.Options();
        o.solutionLimit = 0;
        Search s = new Search(m.solver, x, o);
        s.onSolution(v -> {
            int[] w = new int[x.length];
            for (int i = 0; i < x.length; i++) w[i] = v[x[i].id];
            out.add(Arrays.toString(w));
        });
        s.solve();
        return out;
    }

    static TreeSet<String> brute(Model m, int[][] doms) {
        TreeSet<String> out = new TreeSet<>();
        int n = doms.length;
        int[] idx = new int[n], val = new int[m.vars().size()];
        while (true) {
            for (int i = 0; i < n; i++) val[i] = doms[i][idx[i]];
            if (m.satisfied(val)) out.add(Arrays.toString(Arrays.copyOf(val, n)));
            int i = n - 1;
            while (i >= 0 && idx[i] == doms[i].length - 1) idx[i--] = 0;
            if (i < 0) break;
            idx[i]++;
        }
        return out;
    }

    static void register() {
        test("regression: Integer.MIN_VALUE and MAX_VALUE are not domain values; the extremes that remain work", () -> {
            Solver s = new Solver();
            throwsIae(() -> s.intVar("a", Integer.MIN_VALUE, 0), "a domain holding Integer.MIN_VALUE");
            throwsIae(() -> s.intVar("b", 0, Integer.MAX_VALUE), "a domain holding Integer.MAX_VALUE");
            throwsIae(() -> s.intVar("c", new int[] {1, Integer.MAX_VALUE}), "a value list holding Integer.MAX_VALUE");
            IntVar x = s.intVar("x", IntVar.MAX_VALUE - 1, IntVar.MAX_VALUE);
            s.post(new Table(s, new IntVar[] {x}, new int[][] {{IntVar.MAX_VALUE}}));
            check(s.propagate(), "table on the largest value must not fail");
            eq(IntVar.MAX_VALUE, x.min(), "x fixed to the largest value");
            IntVar y = s.intVar("y", IntVar.MIN_VALUE, 5);
            y.updateMax(IntVar.MIN_VALUE);
            check(y.isFixed() && y.value() == IntVar.MIN_VALUE, "updateMax to the smallest value fixes y");
        });
        test("regression: interval domains spanning the int range keep exact sizes", () -> {
            Solver s = new Solver();
            IntVar x = s.intVar("x", IntVar.MIN_VALUE, IntVar.MAX_VALUE);
            eq(Integer.MAX_VALUE, x.size(), "capped size");
            x.updateMin(IntVar.MAX_VALUE - 2);
            eq(3, x.size(), "size after raising the lower bound");
            eq("[2147483644, 2147483645, 2147483646]", Arrays.toString(x.values()), "values");
            IntVar y = s.intVar("y", IntVar.MIN_VALUE, IntVar.MAX_VALUE);
            y.updateMax(IntVar.MIN_VALUE + 1);
            eq(2, y.size(), "size after lowering the upper bound");
        });
        test("regression: bounds alldifferent at both ends of the int range", () -> {
            for (int base : new int[] {IntVar.MIN_VALUE, -2, IntVar.MAX_VALUE - 3}) {
                for (long seed = 1; seed <= 200; seed++) {
                    SplittableRandom r = new SplittableRandom(seed);
                    int n = 2 + r.nextInt(3);
                    int[][] doms = new int[n][];
                    Model m = new Model();
                    IntVar[] x = new IntVar[n];
                    for (int i = 0; i < n; i++) {
                        int lo = base + r.nextInt(4), hi = lo + r.nextInt(base + 3 - lo + 1);
                        doms[i] = new int[hi - lo + 1];
                        for (int k = 0; k < doms[i].length; k++) doms[i][k] = lo + k;
                        x[i] = m.intVar("x" + i, lo, hi);
                    }
                    m.solver.post(new AllDifferent.Bounds(m.solver, x));
                    m.allDifferent(x, AllDifferent.Level.VALUE);
                    // on interval domains bounds(Z) consistency is domain consistency
                    againstBrute(m, x, doms, true, "base " + base + " seed " + seed + " " + Arrays.deepToString(doms));
                }
            }
        });
        test("regression: linear sums that could overflow are rejected; huge coefficients solve exactly", () -> {
            Model m = new Model();
            IntVar[] x = new IntVar[10];
            int[] a = new int[10];
            for (int i = 0; i < 10; i++) {
                x[i] = m.intVar("x" + i, 1 << 30, (1 << 30) + 1);
                a[i] = 1_000_000_000;
            }
            throwsIae(() -> m.linear(a, x, Linear.Op.LE, 0), "a sum of ten 10^9 * 2^30 terms");
            throwsIae(() -> m.linearNe(a, x, 0), "the same sum in !=");
            throwsIae(() -> m.reifLe(m.boolVar("b"), a, x, 0), "the same sum reified");
            throwsIae(() -> m.linear(new int[] {Integer.MIN_VALUE}, new IntVar[] {m.intVar("y", 0, 3)}, Linear.Op.GE, -1), "coefficient Integer.MIN_VALUE");
            int[] coefPool = {1_000_000_000, -1_000_000_000, 999_999_937, -999_999_937, 1, -1, 2};
            // each domain is up to three neighbours of one of these (a value list may span at most 65,536)
            int[] valPool = {IntVar.MIN_VALUE, -1_000_000_007, -1, 999_999_999, IntVar.MAX_VALUE - 2};
            int accepted = 0;
            for (long seed = 1; seed <= 600; seed++) {
                SplittableRandom r = new SplittableRandom(seed * 31);
                int n = 1 + r.nextInt(2);
                int[][] doms = new int[n][];
                int[] c = new int[n];
                Model mm = new Model();
                IntVar[] y = new IntVar[n];
                long k = 0;
                for (int i = 0; i < n; i++) {
                    int centre = valPool[r.nextInt(valPool.length)];
                    doms[i] = subset(r, new int[] {centre, centre + 1, centre + 2});
                    y[i] = mm.intVar("y" + i, doms[i]);
                    c[i] = coefPool[r.nextInt(coefPool.length)];
                    // pick constants close to real sums so the constraint bites
                    k += (long) c[i] * doms[i][r.nextInt(doms[i].length)];
                }
                k += r.nextInt(-2, 3);
                int op = r.nextInt(4);
                long kk = k;
                Runnable post = () -> {
                    if (op == 3) mm.linearNe(c, y, kk);
                    else mm.linear(c, y, Linear.Op.values()[op], kk);
                };
                try {
                    post.run();
                } catch (IllegalArgumentException e) {
                    continue;
                }
                accepted++;
                eq(brute(mm, doms), allSolutions(mm, y), "solutions of " + Arrays.toString(c) + " op " + op + " " + kk + " over " + Arrays.deepToString(doms));
            }
            check(accepted > 300, "most of the huge-coefficient instances are in range (" + accepted + ")");
        });
        test("regression: domain alldifferent on far-apart values, wide variables and a 20000-variable chain", () -> {
            int[] pool = {-30000, -7, 0, 5, 20000, 35000};
            for (long seed = 1; seed <= 300; seed++) {
                SplittableRandom r = new SplittableRandom(seed);
                int n = 2 + r.nextInt(4);
                int[][] doms = new int[n][];
                Model m = new Model();
                IntVar[] x = new IntVar[n];
                for (int i = 0; i < n; i++) {
                    doms[i] = subset(r, pool);
                    x[i] = m.intVar("x" + i, doms[i]);
                }
                m.allDifferent(x, AllDifferent.Level.DOMAIN);
                againstBrute(m, x, doms, true, "seed " + seed + " " + Arrays.deepToString(doms));
            }
            Model w = new Model();
            IntVar big = w.intVar("big", IntVar.MIN_VALUE, IntVar.MAX_VALUE);
            IntVar b0 = w.intVar("b0", 0, 1), b1 = w.intVar("b1", 0, 1);
            w.allDifferent(new IntVar[] {big, b0, b1}, AllDifferent.Level.DOMAIN);
            check(w.solver.propagate(), "a variable over the whole int range with domain alldifferent propagates");
            Model w2 = new Model();
            IntVar wide = w2.intVar("wide", 0, 100_000);
            w2.allDifferent(new IntVar[] {wide, w2.intVar("c0", 0, 1), w2.intVar("c1", 0, 1)}, AllDifferent.Level.DOMAIN);
            check(w2.solver.propagate() && wide.min() == 2, "the Hall interval {0, 1} moves the wide variable's lower bound to 2");
            // a matching repair whose augmenting path runs through every variable, on a small call stack
            Throwable[] err = new Throwable[1];
            boolean[] ok = new boolean[1];
            Thread t = new Thread(null, () -> {
                try {
                    int n = 20000;
                    Solver s = new Solver();
                    IntVar[] x = new IntVar[n];
                    for (int j = 0; j < n - 1; j++) x[j] = s.intVar("x" + j, j, j + 1);
                    x[n - 1] = s.intVar("x" + (n - 1), 0, 0);
                    s.post(new AllDifferentDomain(s, x));
                    ok[0] = s.propagate() && x[0].isFixed() && x[0].value() == 1 && x[n - 2].value() == n - 1;
                } catch (Throwable e) {
                    err[0] = e;
                }
            }, "small-stack", 256 * 1024);
            t.start();
            t.join();
            check(err[0] == null, "chain threw " + err[0]);
            check(ok[0], "the chain's unique matching is found and fixed");
        });
        test("regression: cumulative tasks ending past Integer.MAX_VALUE; negative inputs rejected", () -> {
            Model m = new Model();
            IntVar s1 = m.intVar("s1", IntVar.MAX_VALUE - 5, IntVar.MAX_VALUE), s2 = m.intVar("s2", IntVar.MAX_VALUE - 5, IntVar.MAX_VALUE);
            m.cumulative(new IntVar[] {s1, s2}, new int[] {10, 10}, new int[] {1, 1}, 1);
            int[] v = new int[m.vars().size()];
            v[s1.id] = IntVar.MAX_VALUE - 5;
            v[s2.id] = IntVar.MAX_VALUE;
            check(!m.satisfied(v), "the checker sees the overlap");
            eq(0, allSolutions(m, new IntVar[] {s1, s2}).size(), "no schedule fits");
            Model n = new Model();
            IntVar[] x = n.intVars("x", 2, 0, 5);
            throwsIae(() -> n.cumulative(x, new int[] {-1, 2}, new int[] {1, 1}, 1), "a negative duration");
            throwsIae(() -> n.cumulative(x, new int[] {1, 2}, new int[] {1, -1}, 1), "a negative demand");
            throwsIae(() -> n.cumulative(x, new int[] {1}, new int[] {1, 1}, 1), "durations of the wrong length");
            throwsIae(() -> n.cumulative(x, new int[] {1, 1}, new int[] {1, 1}, -1), "a negative capacity");
        });
        test("regression: gcc rejects a value listed twice and arrays of different lengths", () -> {
            Model m = new Model();
            IntVar[] x = m.intVars("x", 2, 1, 1);
            throwsIae(() -> m.gcc(x, new int[] {1, 1}, new int[] {2, 2}, new int[] {2, 2}), "value 1 twice");
            throwsIae(() -> m.gcc(x, new int[] {1, 2}, new int[] {0}, new int[] {2, 2}), "short low counts");
        });
        test("regression: a circuit through one node is that node, as in MiniZinc", () -> {
            Model m = new Model();
            IntVar[] x = m.intVars("x", 1, 0, 3);
            m.circuit(x, 1);
            eq(new TreeSet<>(List.of("[1]")), allSolutions(m, x), "circuit([x]) with x in 0..3");
        });
        test("regression: lex on arrays of different lengths compares the common prefix, then the lengths", () -> {
            for (long seed = 1; seed <= 400; seed++) {
                SplittableRandom r = new SplittableRandom(seed);
                int nx = r.nextInt(4), ny = r.nextInt(4);
                boolean strict = r.nextBoolean();
                Model m = new Model();
                IntVar[] all = m.intVars("v", nx + ny, 0, 1);
                m.lex(Arrays.copyOfRange(all, 0, nx), Arrays.copyOfRange(all, nx, nx + ny), strict);
                int[][] doms = new int[nx + ny][];
                for (int i = 0; i < doms.length; i++) doms[i] = new int[] {0, 1};
                String what = "lex " + nx + " vs " + ny + (strict ? " strict" : "");
                eq(brute(m, doms), allSolutions(m, all), what);
                // the definition itself, on one assignment: [0] < [0, 0] and [0, 0] > [0]
                if (nx == 1 && ny == 2) check(m.satisfied(new int[] {0, 0, 0}), "[0] <= [0, 0]");
                if (nx == 2 && ny == 1) check(!m.satisfied(new int[] {0, 0, 0}), "[0, 0] is not <= [0]");
            }
        });
        test("regression: portfolio and LNS stop at a time limit for the whole run", () -> {
            // pigeonhole: 11 pigeons in 10 holes with forward checking only is far too slow to finish
            Model m = new Model();
            IntVar[] x = m.intVars("p", 11, 1, 10);
            m.allDifferent(x, AllDifferent.Level.VALUE);
            IntVar obj = m.intVar("obj", 0, 200);
            int[] a = new int[12];
            Arrays.fill(a, 1);
            a[11] = -1;
            IntVar[] xs = Arrays.copyOf(x, 12);
            xs[11] = obj;
            m.linear(a, xs, Linear.Op.EQ, 0);
            Portfolio p = new Portfolio();
            p.timeLimitMillis = 200;
            long t0 = System.nanoTime();
            check(!p.run(m.solver, x, obj, false, Portfolio.defaults(1), Long.MAX_VALUE / 4), "not proved");
            check(System.nanoTime() - t0 < 60_000_000_000L, "portfolio stopped");
            Model q = new Model();
            IntVar[] y = q.intVars("q", 30, 1, 30);
            q.allDifferent(y, AllDifferent.Level.VALUE);
            IntVar o = q.intVar("o", 0, 20000);
            int[] b = new int[31];
            for (int i = 0; i < 30; i++) b[i] = i + 1;
            b[30] = -1;
            IntVar[] ys = Arrays.copyOf(y, 31);
            ys[30] = o;
            q.linear(b, ys, Linear.Op.EQ, 0);
            Search.Options opt = new Search.Options();
            opt.timeLimitMillis = 200;
            Lns lns = new Lns();
            t0 = System.nanoTime();
            int[] best = lns.run(q.solver, y, o, false, opt, Integer.MAX_VALUE, 30, 50);
            check(System.nanoTime() - t0 < 60_000_000_000L, "LNS stopped");
            check(best != null && q.satisfied(best) && best[o.id] == lns.bestObjective(), "LNS reports its incumbent");
        });
    }
}
