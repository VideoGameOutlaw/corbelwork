package corbelwork.cli;

import corbelwork.core.IntVar;
import corbelwork.core.Propagator;
import corbelwork.search.Lns;
import corbelwork.search.Portfolio;
import corbelwork.search.Search;
import corbelwork.text.Interpreter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/** The command line: solve and stats for .cw models, bench, and record (the browser page's fixture). */
public final class Main {
    private static final String USAGE = """
        usage:
          corbelwork solve model.cw [--all] [--opt] [--timeout ms] [--seed n] [--lns iterations] [--portfolio]
                                    [--var input|first_fail|dom_wdeg|impact] [--val min|max|mid|random|split] [--luby scale]
          corbelwork stats model.cw      the model's variables and constraints, and what root propagation removes
          corbelwork bench [--quick]     nodes/s, propagations/s and time to optimum on the built-in examples
          corbelwork record              the recorded runs the browser page is tested against (JSON)
        With --opt a model's objective is optimised (branch and bound, or LNS, or the portfolio); without it the first
        solution is printed. Output follows MiniZinc: each solution, then ----------; ========== once the search is
        complete. Exit status: 0 solved, 1 no solution, 2 usage or model error, 3 limit reached without an answer.""";

    private Main() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println(USAGE);
            System.exit(2);
        }
        try {
            switch (args[0]) {
                case "solve" -> System.exit(solve(args));
                case "stats" -> System.exit(stats(args));
                case "bench" -> Bench.run(args.length > 1 && args[1].equals("--quick"));
                case "record" -> System.out.print(Record.json());
                default -> {
                    System.err.println(USAGE);
                    System.exit(2);
                }
            }
        } catch (IllegalArgumentException | ArithmeticException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(2);
        } catch (RuntimeException e) {
            if (!e.getClass().getName().startsWith("corbelwork.text")) throw e;
            System.err.println("model error: " + e.getMessage());
            System.exit(2);
        }
    }

    private static Interpreter.Loaded load(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println(USAGE);
            System.exit(2);
        }
        return Interpreter.load(Files.readString(Path.of(args[1])));
    }

    private static String value(String[] args, int i) {
        if (i + 1 >= args.length) throw new IllegalArgumentException(args[i] + " needs a value");
        return args[i + 1];
    }

    static int solve(String[] args) throws IOException {
        Interpreter.Loaded l = load(args);
        Search.Options o = new Search.Options();
        o.varSel = l.varSel();
        o.valSel = l.valSel();
        boolean all = false, opt = false, portfolio = false;
        int lns = 0;
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--all" -> all = true;
                case "--opt" -> opt = true;
                case "--portfolio" -> portfolio = true;
                case "--timeout" -> o.timeLimitMillis = Long.parseLong(value(args, i++));
                case "--seed" -> o.seed = Long.parseLong(value(args, i++));
                case "--lns" -> lns = Integer.parseInt(value(args, i++));
                case "--luby" -> o.lubyScale = Integer.parseInt(value(args, i++));
                case "--var" -> o.varSel = Search.VarSel.valueOf(value(args, i++).toUpperCase(java.util.Locale.ROOT));
                case "--val" -> o.valSel = Search.ValSel.valueOf(value(args, i++).toUpperCase(java.util.Locale.ROOT));
                default -> {
                    System.err.println("unknown option " + args[i] + "\n" + USAGE);
                    return 2;
                }
            }
        }
        IntVar obj = opt ? l.objective() : null;
        if (opt && obj == null) {
            System.err.println("--opt needs a model with solve minimize or solve maximize");
            return 2;
        }
        long t0 = System.nanoTime();
        int[] best;
        boolean complete;
        long nodes, fails;
        if (lns > 0 && obj != null) {
            Lns s = new Lns();
            best = s.run(l.model().solver, l.decision(), obj, l.maximize(), o, lns, 30, 200);
            if (best != null) System.out.print(l.format(best) + "objective = " + best[obj.id] + ";\n----------\n");
            complete = false;
            nodes = s.nodes;
            fails = s.fails;
        } else if (portfolio) {
            Portfolio p = new Portfolio();
            p.timeLimitMillis = o.timeLimitMillis;
            complete = p.run(l.model().solver, l.decision(), obj, l.maximize(), Portfolio.defaults(o.seed), Long.MAX_VALUE / 4);
            best = p.best();
            if (best != null) System.out.print(l.format(best) + (obj != null ? "objective = " + best[obj.id] + ";\n" : "") + "----------\n");
            nodes = p.nodes;
            fails = p.fails;
            if (best != null) System.err.println("% portfolio winner: " + p.winner);
        } else {
            o.solutionLimit = all ? 0 : 1;
            if (all) o.lubyScale = 0;
            Search s = new Search(l.model().solver, l.decision(), o);
            if (obj != null) {
                if (l.maximize()) s.maximize(obj);
                else s.minimize(obj);
            }
            s.onSolution(v -> System.out.print(l.format(v) + (obj != null ? "objective = " + v[obj.id] + ";\n" : "") + "----------\n"));
            Search.Status st = s.solve();
            complete = st == Search.Status.COMPLETE;
            best = s.best();
            nodes = s.nodes;
            fails = s.fails;
        }
        if (complete) System.out.println(best == null ? "=====UNSATISFIABLE=====" : "==========");
        else if (obj != null && best != null) System.err.println("% search not complete: the last objective printed is the best found, not proved optimal");
        else if (best == null) System.err.println("% search stopped by a limit before finding a solution or proving there is none");
        System.err.printf("%% nodes %d, failures %d, propagations %d, %.3f s%n", nodes, fails, l.model().solver.propagations(),
            (System.nanoTime() - t0) / 1e9);
        if (best != null) return 0;
        return complete ? 1 : 3;
    }

    static int stats(String[] args) throws IOException {
        Interpreter.Loaded l = load(args);
        System.out.println("variables: " + l.model().vars().size() + " (" + l.decision().length + " declared)");
        System.out.println("constraints: " + l.model().constraints().size());
        for (Map.Entry<String, Integer> e : l.model().kinds().entrySet()) System.out.println("  " + e.getKey() + ": " + e.getValue());
        Map<String, Integer> props = new TreeMap<>();
        for (Propagator p : l.model().solver.propagators()) props.merge(p.kind(), 1, Integer::sum);
        System.out.println("propagators: " + l.model().solver.propagators().size());
        for (Map.Entry<String, Integer> e : props.entrySet()) System.out.println("  " + e.getKey() + ": " + e.getValue());
        System.out.println("objective: " + (l.objective() == null ? "none" : (l.maximize() ? "maximize " : "minimize ") + l.objective().name));
        long sizeBefore = 0;
        for (IntVar x : l.decision()) sizeBefore += x.size();
        String before = space(l.decision());
        boolean ok = l.model().solver.propagate();
        if (!ok) {
            System.out.println("root propagation: fails (the model has no solution)");
            return 1;
        }
        long sizeAfter = 0;
        for (IntVar x : l.decision()) sizeAfter += x.size();
        System.out.printf("root propagation: %d of %d declared domain values removed in %d propagator runs; search space %s -> %s%n",
            sizeBefore - sizeAfter, sizeBefore, l.model().solver.propagations(), before, space(l.decision()));
        return 0;
    }

    /** The product of domain sizes as a power of ten, from integer digit counts (no floating-point library calls). */
    private static String space(IntVar[] xs) {
        java.math.BigInteger p = java.math.BigInteger.ONE;
        for (IntVar x : xs) p = p.multiply(java.math.BigInteger.valueOf(x.size()));
        String d = p.toString();
        return d.length() <= 6 ? d : d.charAt(0) + "." + d.charAt(1) + "e" + (d.length() - 1);
    }
}
