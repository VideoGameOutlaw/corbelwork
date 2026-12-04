package corbelwork.test;

import static corbelwork.test.Tests.check;
import static corbelwork.test.Tests.eq;
import static corbelwork.test.Tests.test;

import corbelwork.search.Search;
import corbelwork.text.Interpreter;
import java.nio.file.Files;
import java.nio.file.Path;

/** The .cw text format: the example models give the known answers, and errors name their line. */
final class TextTests {
    private TextTests() {
    }

    static Interpreter.Loaded load(String file) throws Exception {
        return Interpreter.load(Files.readString(Path.of("examples", file)));
    }

    static Search solve(Interpreter.Loaded l, boolean all, boolean opt, long[] count) {
        Search.Options o = new Search.Options();
        o.varSel = l.varSel();
        o.valSel = l.valSel();
        o.solutionLimit = all ? 0 : 1;
        Search s = new Search(l.model().solver, l.decision(), o);
        if (opt) {
            if (l.maximize()) s.maximize(l.objective());
            else s.minimize(l.objective());
        }
        s.onSolution(v -> {
            check(l.model().satisfied(v), "solution violates a checker");
            count[0]++;
        });
        s.solve();
        return s;
    }

    static void register() {
        test("text: queens.cw has 92 solutions and magic.cw 880", () -> {
            long[] n = {0};
            solve(load("queens.cw"), true, false, n);
            eq(92L, n[0], "queens");
            n[0] = 0;
            solve(load("magic.cw"), true, false, n);
            eq(880L, n[0], "magic");
        });
        test("text: sudoku.cw has one solution, the same as the Java model's", () -> {
            long[] n = {0};
            Search s = solve(load("sudoku.cw"), true, false, n);
            eq(1L, n[0], "solutions");
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 9; i++) b.append(s.best()[i]);
            eq("812753649", b.toString(), "first row");
        });
        test("text: optima of colouring.cw (3), jobshop.cw (55) and tsp.cw (brute force)", () -> {
            long[] n = {0};
            Interpreter.Loaded c = load("colouring.cw");
            eq(3, solve(c, false, true, n).best()[c.objective().id], "colours");
            Interpreter.Loaded j = load("jobshop.cw");
            Search sj = solve(j, false, true, n);
            eq(Search.Status.COMPLETE, sj.status(), "jobshop proved");
            eq(55, sj.best()[j.objective().id], "makespan");
            Interpreter.Loaded t = load("tsp.cw");
            int[][] d = {{0, 29, 20, 21, 16, 31}, {29, 0, 15, 29, 28, 40}, {20, 15, 0, 15, 14, 25}, {21, 29, 15, 0, 4, 12},
                {16, 28, 14, 4, 0, 16}, {31, 40, 25, 12, 16, 0}};
            eq(ModelTests.bruteTsp(d), solve(t, false, true, n).best()[t.objective().id], "tour");
        });
        test("text: rostering.cw has a valid roster", () -> {
            long[] n = {0};
            check(solve(load("rostering.cw"), false, false, n).best() != null, "a roster");
        });
        test("text: errors name the line", () -> {
            String[][] bad = {{"var 1..3: x;\nconstraint x <= y;\n", "line 2"}, {"int: n = 3;\nvar 1..n: x\nsolve satisfy;", "line 3"},
                {"var 1..3: x;\n\nconstraint foo(x);", "line 3"}};
            for (String[] b : bad) {
                try {
                    Interpreter.load(b[0]);
                    throw new AssertionError("accepted a bad model");
                } catch (RuntimeException e) {
                    check(e.getMessage() != null && e.getMessage().contains(b[1]), "message '" + e.getMessage() + "' should contain " + b[1]);
                }
            }
        });
    }
}
