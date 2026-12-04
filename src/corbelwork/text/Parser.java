package corbelwork.text;

import corbelwork.text.Lexer.ModelError;
import corbelwork.text.Lexer.Pos;
import corbelwork.text.Lexer.Token;
import java.util.ArrayList;
import java.util.List;

/** Recursive-descent parser for .cw models; produces the syntax tree that {@link Interpreter} turns into a model. */
final class Parser {
    sealed interface Expr permits Num, Ref, Bin, Neg, Sum, ArrLit, Comp, Call, Rel, Reif, And, Forall {
    }

    record Num(int v) implements Expr {
    }

    record Ref(String name, List<Expr> idx, Pos line) implements Expr {
    }

    record Bin(char op, Expr l, Expr r) implements Expr {
    }

    record Neg(Expr e) implements Expr {
    }

    record Gen(String var, Expr lo, Expr hi) {
    }

    record Gens(List<Gen> gens, Rel where) {
    }

    record Sum(Gens gens, Expr body) implements Expr {
    }

    /** An array literal; rows > 0 for a [| ... | ... |] two-dimensional literal. */
    record ArrLit(List<Expr> items, int rows) implements Expr {
    }

    record Comp(Expr body, Gens gens) implements Expr {
    }

    record Call(String name, List<Expr> args, String annotation, Pos line) implements Expr {
    }

    record Rel(String op, Expr l, Expr r, Pos line) implements Expr {
    }

    record Reif(Expr b, Rel rel, Pos line) implements Expr {
    }

    record And(List<Expr> parts) implements Expr {
    }

    record Forall(Gens gens, Expr body) implements Expr {
    }

    sealed interface Item permits Param, ParamArray, VarDecl, Constraint, Solve, SearchItem {
    }

    record Param(String name, Expr value) implements Item {
    }

    record ParamArray(String name, List<Expr[]> ranges, Expr value) implements Item {
    }

    /** A variable or array of variables; values != null for a set domain {a, b, c}. */
    record VarDecl(String name, List<Expr[]> ranges, Expr lo, Expr hi, List<Expr> values) implements Item {
    }

    record Constraint(Expr e, Pos line) implements Item {
    }

    record Solve(String kind, Expr objective) implements Item {
    }

    record SearchItem(String varSel, String valSel) implements Item {
    }

    /** The items of a model and where each one starts. */
    record Parsed(List<Item> items, List<Pos> at) {
    }

    /** How deeply parentheses, brackets, unary minus and forall may nest. */
    static final int MAX_DEPTH = 200;

    private final List<Token> t;
    private int p;
    private int depth;

    private Parser(List<Token> t) {
        this.t = t;
    }

    static Parsed parse(String src) {
        Parser ps = new Parser(Lexer.lex(src));
        List<Item> items = new ArrayList<>();
        List<Pos> at = new ArrayList<>();
        while (ps.peek().kind() != Lexer.Kind.EOF) {
            at.add(ps.peek().pos());
            items.add(ps.item());
            ps.expect(";");
        }
        return new Parsed(items, at);
    }

    private void enter(Token k) {
        if (++depth > MAX_DEPTH) throw err(k, "nested more than " + MAX_DEPTH + " levels deep");
    }

    private Token peek() {
        return t.get(p);
    }

    private Token next() {
        return t.get(p++);
    }

    private boolean accept(String s) {
        if (peek().is(s)) {
            p++;
            return true;
        }
        return false;
    }

    private Token expect(String s) {
        Token k = next();
        if (!k.is(s)) throw err(k, "expected '" + s + "' but found '" + k.text() + "'");
        return k;
    }

    private static ModelError err(Token k, String m) {
        return new ModelError(k.pos() + ": " + m);
    }

    private String ident() {
        Token k = next();
        if (k.kind() != Lexer.Kind.ID) throw err(k, "expected a name but found '" + k.text() + "'");
        return k.text();
    }

    private Item item() {
        Token k = peek();
        if (accept("int")) {
            expect(":");
            String name = ident();
            expect("=");
            return new Param(name, expr());
        }
        if (accept("var")) {
            Object[] dom = domain();
            expect(":");
            String name = ident();
            return varDecl(name, new ArrayList<>(), dom);
        }
        if (accept("array")) {
            expect("[");
            List<Expr[]> ranges = new ArrayList<>();
            do {
                Expr lo = expr();
                expect("..");
                ranges.add(new Expr[] {lo, expr()});
            } while (accept(","));
            expect("]");
            expect("of");
            if (accept("int")) {
                expect(":");
                String name = ident();
                expect("=");
                return new ParamArray(name, ranges, expr());
            }
            expect("var");
            Object[] dom = domain();
            expect(":");
            return varDecl(ident(), ranges, dom);
        }
        if (accept("constraint")) return new Constraint(constraint(), k.pos());
        if (accept("solve")) {
            if (accept("satisfy")) return new Solve("satisfy", null);
            if (accept("minimize")) return new Solve("minimize", expr());
            if (accept("maximize")) return new Solve("maximize", expr());
            throw err(peek(), "expected satisfy, minimize or maximize");
        }
        if (accept("search")) return new SearchItem(ident(), ident());
        throw err(k, "expected int, var, array, constraint, solve or search but found '" + k.text() + "'");
    }

    @SuppressWarnings("unchecked")
    private VarDecl varDecl(String name, List<Expr[]> ranges, Object[] dom) {
        return new VarDecl(name, ranges, (Expr) dom[0], (Expr) dom[1], (List<Expr>) dom[2]);
    }

    /** lo..hi, {a, b, c} or bool. */
    private Object[] domain() {
        if (accept("bool")) return new Object[] {new Num(0), new Num(1), null};
        if (accept("{")) {
            List<Expr> vals = new ArrayList<>();
            do vals.add(expr()); while (accept(","));
            expect("}");
            return new Object[] {null, null, vals};
        }
        Expr lo = expr();
        expect("..");
        return new Object[] {lo, expr(), null};
    }

    private Expr constraint() {
        List<Expr> parts = new ArrayList<>();
        do parts.add(atomConstraint()); while (accept("/\\"));
        return parts.size() == 1 ? parts.get(0) : new And(parts);
    }

    private Expr atomConstraint() {
        enter(peek());
        try {
            return atomConstraint0();
        } finally {
            depth--;
        }
    }

    private Expr atomConstraint0() {
        Token k = peek();
        if (k.is("forall")) {
            p++;
            expect("(");
            Gens g = gens();
            expect(")");
            expect("(");
            Expr body = constraint();
            expect(")");
            return new Forall(g, body);
        }
        if (k.kind() == Lexer.Kind.ID && t.get(p + 1).is("(") && !k.is("sum")) {
            String name = ident();
            expect("(");
            List<Expr> args = new ArrayList<>();
            if (!peek().is(")")) {
                do args.add(expr()); while (accept(","));
            }
            expect(")");
            String ann = null;
            if (accept("::")) ann = ident();
            return new Call(name, args, ann, k.pos());
        }
        Expr left = expr();
        if (accept("<->")) {
            expect("(");
            Rel r = relation();
            expect(")");
            return new Reif(left, r, k.pos());
        }
        return relationRest(left, k);
    }

    private Rel relation() {
        Token k = peek();
        return relationRest(expr(), k);
    }

    private Rel relationRest(Expr left, Token k) {
        Token op = next();
        if (!(op.is("=") || op.is("!=") || op.is("<=") || op.is(">=") || op.is("<") || op.is(">"))) {
            throw err(op, "expected a comparison but found '" + op.text() + "'");
        }
        return new Rel(op.text(), left, expr(), k.pos());
    }

    private Gens gens() {
        List<Gen> g = new ArrayList<>();
        do {
            String v = ident();
            expect("in");
            Expr lo = expr();
            expect("..");
            g.add(new Gen(v, lo, expr()));
        } while (accept(","));
        Rel where = accept("where") ? relation() : null;
        return new Gens(g, where);
    }

    Expr expr() {
        Expr e = term();
        while (true) {
            if (accept("+")) e = new Bin('+', e, term());
            else if (accept("-")) e = new Bin('-', e, term());
            else return e;
        }
    }

    private Expr term() {
        Expr e = factor();
        while (true) {
            if (accept("*")) e = new Bin('*', e, factor());
            else if (accept("div")) e = new Bin('/', e, factor());
            else if (accept("mod")) e = new Bin('%', e, factor());
            else return e;
        }
    }

    private Expr factor() {
        enter(peek());
        try {
            return factor0();
        } finally {
            depth--;
        }
    }

    private Expr factor0() {
        Token k = next();
        if (k.kind() == Lexer.Kind.INT) {
            try {
                return new Num(Integer.parseInt(k.text()));
            } catch (NumberFormatException e) {
                throw err(k, "integer " + k.text() + " is too large");
            }
        }
        if (k.is("-")) return new Neg(factor());
        if (k.is("(")) {
            Expr e = expr();
            expect(")");
            return e;
        }
        if (k.is("[|")) {
            List<Expr> items = new ArrayList<>();
            int rows = 0;
            while (!accept("|]")) {
                rows++;
                do items.add(expr()); while (accept(","));
                if (peek().is("|]")) continue;
                expect("|");
            }
            return new ArrLit(items, Math.max(rows, 1));
        }
        if (k.is("[")) {
            List<Expr> items = new ArrayList<>();
            if (accept("]")) return new ArrLit(items, 0);
            Expr first = expr();
            if (accept("|")) {
                Gens g = gens();
                expect("]");
                return new Comp(first, g);
            }
            items.add(first);
            while (accept(",")) items.add(expr());
            expect("]");
            return new ArrLit(items, 0);
        }
        if (k.kind() == Lexer.Kind.ID) {
            if (k.is("sum") && peek().is("(")) {
                p++;
                if (peek().kind() == Lexer.Kind.ID && t.get(p + 1).is("in")) {
                    Gens g = gens();
                    expect(")");
                    expect("(");
                    Expr body = expr();
                    expect(")");
                    return new Sum(g, body);
                }
                Expr arr = expr();
                expect(")");
                return new Sum(null, arr);
            }
            List<Expr> idx = new ArrayList<>();
            if (accept("[")) {
                do idx.add(expr()); while (accept(","));
                expect("]");
            }
            return new Ref(k.text(), idx, k.pos());
        }
        throw err(k, "unexpected '" + k.text() + "'");
    }
}
