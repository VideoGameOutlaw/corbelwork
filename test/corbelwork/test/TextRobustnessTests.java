package corbelwork.test;

import static corbelwork.test.Tests.check;
import static corbelwork.test.Tests.eq;
import static corbelwork.test.Tests.test;

import corbelwork.search.Search;
import corbelwork.text.Interpreter;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/** Malformed and extreme .cw input: every rejection is a model error naming a line and column, never another exception. */
final class TextRobustnessTests {
    private TextRobustnessTests() {
    }

    static final String POSITIONED = "(?s)line \\d+, column \\d+: .*";

    /** Loads src; returns null if it loads, else the error message. Fails on anything but a positioned model error. */
    static String errorOf(String src) {
        try {
            Interpreter.Loaded l = Interpreter.load(src);
            Search.Options o = new Search.Options();
            o.nodeLimit = 300;
            new Search(l.model().solver, l.decision(), o).solve();
            return null;
        } catch (RuntimeException e) {
            boolean model = e.getClass().getName().startsWith("corbelwork.text");
            if (!model || e.getMessage() == null || !e.getMessage().matches(POSITIONED)) {
                throw new AssertionError("bad error " + e + " for model:\n" + src, e);
            }
            return e.getMessage();
        } catch (StackOverflowError e) {
            throw new AssertionError("stack overflow for model of length " + src.length());
        }
    }

    static void rejects(String src, String part) {
        String m = errorOf(src);
        check(m != null && m.contains(part), "expected an error containing '" + part + "' but got " + m + " for:\n" + src);
    }

    static final String[] PIECES = {"(", ")", "[", "]", "[|", "|]", "|", ",", ";", "..", "::", "<->", "/\\", "-", "+", "*", " div ", " mod ",
        "0", "-1", "2147483647", "2147483648", "99999999999999999999", "65536", "forall", "sum", "in", "where", "var", "int", "array", "of",
        "constraint", "solve", "minimize", "maximize", "satisfy", "search", "bool", "{", "}", "x", "q", "n", "i", "alldifferent", "table",
        "element", "circuit", "subcircuit", "cumulative", "global_cardinality", "lex_lt", "lex_le", "clause", " ", "\n", "%", "=", "!=", "<",
        ">", "<=", ">=", "@", "\u0000", "é"};

    static void register() {
        test("text: 4000 mutated example models load or fail with a positioned model error", () -> {
            List<String> bases = new ArrayList<>();
            try (DirectoryStream<Path> d = Files.newDirectoryStream(Path.of("examples"), "*.cw")) {
                for (Path p : d) bases.add(Files.readString(p));
            }
            bases.sort(null);
            SplittableRandom r = new SplittableRandom(20261204);
            int rejected = 0;
            for (int k = 0; k < 4000; k++) {
                String s = bases.get(r.nextInt(bases.size()));
                int muts = 1 + r.nextInt(4);
                for (int j = 0; j < muts; j++) {
                    int at = r.nextInt(s.length() + 1);
                    int kind = r.nextInt(4);
                    if (kind == 0) {
                        int e = Math.min(s.length(), at + r.nextInt(8));
                        s = s.substring(0, at) + s.substring(e);
                    } else if (kind == 1) {
                        s = s.substring(0, at) + PIECES[r.nextInt(PIECES.length)] + s.substring(at);
                    } else if (kind == 2) {
                        int e = Math.min(s.length(), at + r.nextInt(20));
                        s = s.substring(0, at) + s.substring(at, e) + s.substring(at);
                    } else {
                        int at2 = r.nextInt(s.length() + 1);
                        s = s.substring(0, Math.min(at, at2)) + s.substring(Math.max(at, at2));
                    }
                }
                if (errorOf(s) != null) rejected++;
            }
            check(rejected > 1000, "most mutants are malformed (" + rejected + ")");
        });
        test("text: overflow, huge literals, deep nesting, reversed ranges and unknown names are positioned errors", () -> {
            rejects("int: a = 65536 * 65536 * 65536 * 65536;\nvar 0..a: x;\n", "line 1, column 1: integer overflow");
            rejects("int: a = 2147483647 + 1;\nvar 0..a: x;\n", "line 1, column 1: integer overflow");
            rejects("var 1..3: x;\nconstraint x <= 99999999999;\n", "line 2, column 17: integer 99999999999 is too large");
            rejects("var 1..3: x;\nconstraint x = " + "(".repeat(5000) + "1" + ")".repeat(5000) + ";\n", "nested more than");
            rejects("var 1..3: x;\nsearch dom_wdeg sideways;\n", "line 2, column 1: unknown search choice 'sideways'");
            rejects("var 1..3: x;\nconstraint alldifferent([x]) :: strongest;\n", "line 2, column 1: unknown alldifferent level 'strongest'");
            rejects("var 1..3: x;\n  constraint x = y;\n", "line 2, column 18: unknown name 'y'");
            rejects("var 1..3: x;\nconstraint x @ 2;\n", "line 2, column 14: unexpected character '@'");
            rejects("var 1..3: x;\nconstraint x = 1\u0000;\n", "unexpected character '\\u0000'");
            rejects("var 0..2000000000: x;\nvar 0..2000000000: y;\nconstraint alldifferent([x + y, 1]);\n", "line 3, column 1: integer overflow");
            rejects("array[1..2] of var 1..2: x;\nconstraint global_cardinality(x, [1, 1], [2, 2], [2, 2]);\n", "line 2, column 1: global_cardinality: value 1 is listed twice");
            rejects("array[1..2] of var 0..9: s;\nconstraint cumulative(s, [1], [1, 1], 1);\n", "line 2, column 1: cumulative");
            rejects("var 1..3: x;\nconstraint 1000000000 * x + 1000000000 * x + 1000000000 * x + 1000000000 * x + 1000000000 * x = 7;\n", "line 2, column 1: integer overflow");
            rejects("array[1..100000, 1..100000] of var 0..1: x;\n", "line 1, column 1: x has more than");
            // an empty range is empty, in arrays and in generators
            check(errorOf("array[5..1] of var 1..3: x;\nconstraint alldifferent(x);\nconstraint forall(i in 3..1)(x[i] = 1);\nsolve satisfy;\n") == null,
                "reversed ranges are empty");
            eq(0, Interpreter.load("array[5..1] of var 1..3: x;\n").decision().length, "no variables in 5..1");
        });
        test("text: div truncates toward zero and mod takes the dividend's sign, as in MiniZinc", () -> {
            String src = "int: a = -7 div 2;\nint: b = -7 mod 2;\nint: c = 7 div -2;\nint: d = 7 mod -2;\nint: e = 7 div 2;\n"
                + "var a..a: va;\nvar b..b: vb;\nvar c..c: vc;\nvar d..d: vd;\nvar e..e: ve;\n";
            Interpreter.Loaded l = Interpreter.load(src);
            int[] v = new int[l.decision().length];
            for (int i = 0; i < v.length; i++) v[i] = l.decision()[i].min();
            eq("[-3, -1, -3, 1, 3]", java.util.Arrays.toString(v), "-7 div 2, -7 mod 2, 7 div -2, 7 mod -2, 7 div 2");
            rejects("int: a = 1 div 0;\n", "line 1, column 1: division by zero");
        });
    }
}
