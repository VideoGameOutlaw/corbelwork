package corbelwork.text;

import corbelwork.cons.AllDifferent;
import corbelwork.cons.Linear;
import corbelwork.core.IntVar;
import corbelwork.model.Model;
import corbelwork.search.Search;
import corbelwork.text.Lexer.ModelError;
import corbelwork.text.Lexer.Pos;
import corbelwork.text.Parser.And;
import corbelwork.text.Parser.ArrLit;
import corbelwork.text.Parser.Bin;
import corbelwork.text.Parser.Call;
import corbelwork.text.Parser.Comp;
import corbelwork.text.Parser.Expr;
import corbelwork.text.Parser.Forall;
import corbelwork.text.Parser.Gens;
import corbelwork.text.Parser.Neg;
import corbelwork.text.Parser.Num;
import corbelwork.text.Parser.Ref;
import corbelwork.text.Parser.Reif;
import corbelwork.text.Parser.Rel;
import corbelwork.text.Parser.Sum;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a parsed .cw model into a {@link Model}. Arrays count from their declared lower bounds (1 in the examples, as
 * in MiniZinc). Linear expressions are collected into sums; a non-variable expression used where a variable is needed
 * gets an auxiliary variable tied to it by a linear equality, and an integer array indexed by a variable becomes an
 * element constraint.
 */
public final class Interpreter {
    /** A loaded model: decision variables (the declared ones), the objective, and how to print a solution. */
    public record Loaded(Model model, IntVar[] decision, IntVar objective, boolean maximize, Search.VarSel varSel,
                         Search.ValSel valSel, List<String> names, Map<String, Object> declared) {
        /** Prints a solution as name = value lines, arrays flattened in row-major order. */
        public String format(int[] values) {
            StringBuilder b = new StringBuilder();
            for (String n : names) {
                Object o = declared.get(n);
                b.append(n).append(" = ");
                if (o instanceof IntVar x) b.append(values[x.id]);
                else {
                    IntVar[] xs = ((VarArr) o).data;
                    b.append('[');
                    for (int i = 0; i < xs.length; i++) b.append(i == 0 ? "" : ", ").append(values[xs[i].id]);
                    b.append(']');
                }
                b.append(";\n");
            }
            return b.toString();
        }
    }

    record IntArr(int[] data, int[] lo, int[] dims) {
    }

    record VarArr(IntVar[] data, int[] lo, int[] dims) {
    }

    /** sum(coef * var) + constant; insertion-ordered so models build the same way every time. */
    static final class Lin {
        final LinkedHashMap<IntVar, Long> terms = new LinkedHashMap<>();
        long k;

        static Lin of(long c) {
            Lin l = new Lin();
            l.k = c;
            return l;
        }

        static Lin of(IntVar x) {
            Lin l = new Lin();
            l.terms.put(x, 1L);
            return l;
        }

        Lin plus(Lin o, long s) {
            Lin r = new Lin();
            r.terms.putAll(terms);
            r.k = Math.addExact(k, Math.multiplyExact(s, o.k));
            for (Map.Entry<IntVar, Long> e : o.terms.entrySet()) r.terms.merge(e.getKey(), Math.multiplyExact(s, e.getValue()), Math::addExact);
            r.terms.values().removeIf(v -> v == 0);
            return r;
        }

        Lin times(long c) {
            Lin r = new Lin();
            r.k = Math.multiplyExact(k, c);
            if (c != 0) for (Map.Entry<IntVar, Long> e : terms.entrySet()) r.terms.put(e.getKey(), Math.multiplyExact(e.getValue(), c));
            return r;
        }

        boolean isConst() {
            return terms.isEmpty();
        }

        int[] coefs() {
            int[] a = new int[terms.size()];
            int i = 0;
            for (long v : terms.values()) a[i++] = Math.toIntExact(v);
            return a;
        }

        IntVar[] vars() {
            return terms.keySet().toArray(new IntVar[0]);
        }
    }

    private final Model m = new Model();
    private final Map<String, Object> env = new HashMap<>();
    private final Map<String, Object> declared = new LinkedHashMap<>();
    private final List<String> names = new ArrayList<>();
    private int aux;

    private Interpreter() {
    }

    /**
     * Parses and builds a model. Every error, including arithmetic overflow, an invalid constraint argument and nesting
     * too deep to evaluate, is reported as a {@link ModelError} whose message starts with a line and column.
     */
    public static Loaded load(String src) {
        Parser.Parsed parsed = Parser.parse(src);
        return new Interpreter().run(parsed.items(), parsed.at());
    }

    private IntVar objective;
    private boolean maximize;
    private Search.VarSel varSel = Search.VarSel.DOM_WDEG;
    private Search.ValSel valSel = Search.ValSel.MIN;

    private Loaded run(List<Parser.Item> items, List<Pos> at) {
        for (int k = 0; k < items.size(); k++) {
            Pos where = at.get(k);
            try {
                item(items.get(k));
            } catch (ModelError e) {
                if (e.getMessage() != null && e.getMessage().startsWith("line ")) throw e;
                throw new ModelError(where + ": " + e.getMessage());
            } catch (ArithmeticException e) {
                throw new ModelError(where + ": integer overflow (" + e.getMessage() + ")");
            } catch (IllegalArgumentException e) {
                throw new ModelError(where + ": " + e.getMessage());
            } catch (StackOverflowError e) {
                throw new ModelError(where + ": expression too deeply nested to evaluate");
            }
        }
        List<IntVar> dec = new ArrayList<>();
        for (Object o : declared.values()) {
            if (o instanceof IntVar x) dec.add(x);
            else for (IntVar x : ((VarArr) o).data) dec.add(x);
        }
        return new Loaded(m, dec.toArray(new IntVar[0]), objective, maximize, varSel, valSel, names, declared);
    }

    private void item(Parser.Item it) {
        switch (it) {
            case Parser.Param p -> define(p.name(), evalInt(p.value()));
            case Parser.ParamArray p -> {
                int[] lo = new int[p.ranges().size()], dims = new int[lo.length];
                for (int i = 0; i < lo.length; i++) {
                    lo[i] = evalInt(p.ranges().get(i)[0]);
                    dims[i] = extent(lo[i], evalInt(p.ranges().get(i)[1]));
                }
                int[] data = toInts(p.value());
                long size = 1;
                for (int d : dims) size = Math.min(size * d, MAX_ARRAY + 1L);
                if (size > MAX_ARRAY) throw new ModelError(p.name() + " has more than " + MAX_ARRAY + " elements");
                if (data.length != size) throw new ModelError(p.name() + ": " + data.length + " values for " + size + " places");
                define(p.name(), new IntArr(data, lo, dims));
            }
            case Parser.VarDecl v -> declareVar(v);
            case Parser.Constraint c -> post(c.e());
            case Parser.Solve s -> {
                if (s.objective() != null) {
                    objective = toVar(lin(s.objective()));
                    maximize = s.kind().equals("maximize");
                }
            }
            case Parser.SearchItem s -> {
                varSel = parseEnum(Search.VarSel.class, s.varSel(), "search choice");
                valSel = parseEnum(Search.ValSel.class, s.valSel(), "search choice");
            }
        }
    }

    /** Arrays hold at most this many elements. */
    static final int MAX_ARRAY = 1 << 24;

    /** The number of indices in lo..hi; an empty range (hi < lo) has none. */
    private static int extent(int lo, int hi) {
        long n = Math.max(0, (long) hi - lo + 1);
        if (n > MAX_ARRAY) throw new ModelError("index range " + lo + ".." + hi + " has more than " + MAX_ARRAY + " indices");
        return (int) n;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> c, String s, String what) {
        try {
            return Enum.valueOf(c, s.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ModelError("unknown " + what + " '" + s + "'");
        }
    }

    private void define(String name, Object v) {
        if (env.containsKey(name)) throw new ModelError(name + " is defined twice");
        env.put(name, v);
    }

    private void declareVar(Parser.VarDecl v) {
        int lo = 0, hi = 0;
        int[] vals = null;
        if (v.values() != null) {
            vals = new int[v.values().size()];
            for (int i = 0; i < vals.length; i++) vals[i] = evalInt(v.values().get(i));
        } else {
            lo = evalInt(v.lo());
            hi = evalInt(v.hi());
        }
        Object made;
        if (v.ranges().isEmpty()) {
            made = vals != null ? m.intVar(v.name(), vals) : m.intVar(v.name(), lo, hi);
        } else {
            int k = v.ranges().size();
            int[] alo = new int[k], dims = new int[k];
            long size = 1;
            for (int i = 0; i < k; i++) {
                alo[i] = evalInt(v.ranges().get(i)[0]);
                dims[i] = extent(alo[i], evalInt(v.ranges().get(i)[1]));
                size = Math.min(size * dims[i], MAX_ARRAY + 1L);
            }
            if (size > MAX_ARRAY) throw new ModelError(v.name() + " has more than " + MAX_ARRAY + " elements");
            IntVar[] xs = new IntVar[(int) size];
            for (int f = 0; f < size; f++) {
                StringBuilder nm = new StringBuilder(v.name()).append('[');
                int rest = f;
                int[] idx = new int[k];
                for (int i = k - 1; i >= 0; i--) {
                    idx[i] = rest % dims[i] + alo[i];
                    rest /= dims[i];
                }
                for (int i = 0; i < k; i++) nm.append(i == 0 ? "" : ",").append(idx[i]);
                nm.append(']');
                xs[f] = vals != null ? m.intVar(nm.toString(), vals) : m.intVar(nm.toString(), lo, hi);
            }
            made = new VarArr(xs, alo, dims);
        }
        define(v.name(), made);
        declared.put(v.name(), made);
        names.add(v.name());
    }

    // ---- evaluation

    private Object lookup(String name, Pos line) {
        Object o = env.get(name);
        if (o == null) throw new ModelError(line + ": unknown name '" + name + "'");
        return o;
    }

    int evalInt(Expr e) {
        Lin l = lin(e);
        if (!l.isConst()) throw new ModelError("expected a constant expression");
        return Math.toIntExact(l.k);
    }

    private static int flat(int[] lo, int[] dims, int[] idx, String name) {
        if (idx.length != dims.length) throw new ModelError(name + " needs " + dims.length + " indices");
        int f = 0;
        for (int i = 0; i < dims.length; i++) {
            int k = idx[i] - lo[i];
            if (k < 0 || k >= dims[i]) throw new ModelError(name + ": index " + idx[i] + " out of range");
            f = f * dims[i] + k;
        }
        return f;
    }

    Lin lin(Expr e) {
        switch (e) {
            case Num n -> {
                return Lin.of(n.v());
            }
            case Neg n -> {
                return lin(n.e()).times(-1);
            }
            case Bin b -> {
                Lin l = lin(b.l()), r = lin(b.r());
                if (b.op() == '+') return l.plus(r, 1);
                if (b.op() == '-') return l.plus(r, -1);
                if (b.op() == '/' || b.op() == '%') {
                    if (!l.isConst() || !r.isConst()) throw new ModelError("div and mod need constant operands");
                    if (r.k == 0) throw new ModelError("division by zero");
                    // as in MiniZinc: div truncates toward zero and mod takes the sign of the dividend
                    return Lin.of(b.op() == '/' ? Math.divideExact(l.k, r.k) : l.k % r.k);
                }
                if (l.isConst()) return r.times(l.k);
                if (r.isConst()) return l.times(r.k);
                throw new ModelError("product of two variable expressions is not linear");
            }
            case Sum s -> {
                Lin acc = Lin.of(0);
                if (s.gens() == null) {
                    for (IntVar x : toVars(s.body())) acc = acc.plus(Lin.of(x), 1);
                    return acc;
                }
                List<Lin> parts = new ArrayList<>();
                each(s.gens(), 0, () -> parts.add(lin(s.body())));
                for (Lin p : parts) acc = acc.plus(p, 1);
                return acc;
            }
            case Ref r -> {
                Object o = lookup(r.name(), r.line());
                if (r.idx().isEmpty()) {
                    if (o instanceof Integer i) return Lin.of(i);
                    if (o instanceof IntVar x) return Lin.of(x);
                    throw new ModelError(r.line() + ": " + r.name() + " is an array; index it");
                }
                List<Lin> idx = new ArrayList<>();
                boolean constIdx = true;
                for (Expr ie : r.idx()) {
                    Lin l = lin(ie);
                    idx.add(l);
                    constIdx &= l.isConst();
                }
                if (constIdx) {
                    int[] ii = new int[idx.size()];
                    for (int i = 0; i < ii.length; i++) ii[i] = Math.toIntExact(idx.get(i).k);
                    if (o instanceof IntArr a) return Lin.of(a.data[flat(a.lo, a.dims, ii, r.name())]);
                    if (o instanceof VarArr a) return Lin.of(a.data[flat(a.lo, a.dims, ii, r.name())]);
                    throw new ModelError(r.line() + ": " + r.name() + " is not an array");
                }
                if (o instanceof IntArr a && a.dims.length == 1) {
                    IntVar z = m.intVar("_elem" + aux++, min(a.data), max(a.data));
                    elementOneBased(lin(r.idx().get(0)), a.data, a.lo[0], z);
                    return Lin.of(z);
                }
                throw new ModelError(r.line() + ": only one-dimensional integer arrays can be indexed by a variable");
            }
            default -> throw new ModelError("not an integer expression: " + e.getClass().getSimpleName());
        }
    }

    private static int min(int[] a) {
        int r = Integer.MAX_VALUE;
        for (int v : a) r = Math.min(r, v);
        return r;
    }

    private static int max(int[] a) {
        int r = Integer.MIN_VALUE;
        for (int v : a) r = Math.max(r, v);
        return r;
    }

    private void elementOneBased(Lin index, int[] table, int lo, IntVar z) {
        IntVar x = toVar(index.plus(Lin.of(lo), -1));
        m.element(x, table, z);
    }

    /** Runs body once per binding of the generators (rightmost fastest), skipping bindings that fail the where clause. */
    private void each(Gens g, int k, Runnable body) {
        if (k == g.gens().size()) {
            if (g.where() == null || truth(g.where())) body.run();
            return;
        }
        Parser.Gen gen = g.gens().get(k);
        int lo = evalInt(gen.lo()), hi = evalInt(gen.hi());
        Object saved = env.get(gen.var());
        for (long i = lo; i <= hi; i++) {
            env.put(gen.var(), (int) i);
            each(g, k + 1, body);
        }
        if (saved == null) env.remove(gen.var());
        else env.put(gen.var(), saved);
    }

    private boolean truth(Rel r) {
        int a = evalInt(r.l()), b = evalInt(r.r());
        return switch (r.op()) {
            case "=" -> a == b;
            case "!=" -> a != b;
            case "<=" -> a <= b;
            case ">=" -> a >= b;
            case "<" -> a < b;
            default -> a > b;
        };
    }

    IntVar toVar(Lin l) {
        if (l.isConst()) return m.constant(Math.toIntExact(l.k));
        if (l.terms.size() == 1 && l.k == 0) {
            Map.Entry<IntVar, Long> e = l.terms.entrySet().iterator().next();
            if (e.getValue() == 1) return e.getKey();
        }
        long lo = l.k, hi = l.k;
        for (Map.Entry<IntVar, Long> e : l.terms.entrySet()) {
            long a = e.getValue();
            lo = Math.addExact(lo, Math.multiplyExact(a, a > 0 ? e.getKey().min() : e.getKey().max()));
            hi = Math.addExact(hi, Math.multiplyExact(a, a > 0 ? e.getKey().max() : e.getKey().min()));
        }
        IntVar z = m.intVar("_aux" + aux++, Math.toIntExact(lo), Math.toIntExact(hi));
        Lin eq = l.plus(Lin.of(z), -1);
        m.linear(eq.coefs(), eq.vars(), Linear.Op.EQ, -eq.k);
        return z;
    }

    IntVar[] toVars(Expr e) {
        if (e instanceof Ref r && r.idx().isEmpty()) {
            Object o = lookup(r.name(), r.line());
            if (o instanceof VarArr a) return a.data.clone();
            if (o instanceof IntArr a) {
                IntVar[] xs = new IntVar[a.data.length];
                for (int i = 0; i < xs.length; i++) xs[i] = m.constant(a.data[i]);
                return xs;
            }
        }
        if (e instanceof Comp c) {
            List<IntVar> out = new ArrayList<>();
            each(c.gens(), 0, () -> out.add(toVar(lin(c.body()))));
            return out.toArray(new IntVar[0]);
        }
        if (e instanceof ArrLit a) {
            IntVar[] xs = new IntVar[a.items().size()];
            for (int i = 0; i < xs.length; i++) xs[i] = toVar(lin(a.items().get(i)));
            return xs;
        }
        throw new ModelError("expected an array of variables");
    }

    int[] toInts(Expr e) {
        if (e instanceof Ref r && r.idx().isEmpty() && lookup(r.name(), r.line()) instanceof IntArr a) return a.data.clone();
        if (e instanceof Comp c) {
            List<Integer> out = new ArrayList<>();
            each(c.gens(), 0, () -> out.add(evalInt(c.body())));
            return out.stream().mapToInt(Integer::intValue).toArray();
        }
        if (e instanceof ArrLit a) {
            int[] v = new int[a.items().size()];
            for (int i = 0; i < v.length; i++) v[i] = evalInt(a.items().get(i));
            return v;
        }
        throw new ModelError("expected an array of integers");
    }

    private int[][] toRows(Expr e, int arity) {
        int rows = e instanceof ArrLit a && a.rows() > 0 ? a.rows() : -1;
        int[] flat = toInts(e);
        if (rows < 0) {
            if (e instanceof Ref r && lookup(r.name(), r.line()) instanceof IntArr a && a.dims.length == 2) rows = a.dims[0];
            else rows = flat.length / Math.max(arity, 1);
        }
        if (rows * arity != flat.length) throw new ModelError("table rows must have " + arity + " values each");
        int[][] t = new int[rows][arity];
        for (int i = 0; i < rows; i++) System.arraycopy(flat, i * arity, t[i], 0, arity);
        return t;
    }

    // ---- constraints

    private void post(Expr e) {
        switch (e) {
            case And a -> a.parts().forEach(this::post);
            case Forall f -> each(f.gens(), 0, () -> post(f.body()));
            case Rel r -> postRel(r);
            case Reif r -> postReif(r);
            case Call c -> postCall(c);
            default -> throw new ModelError("not a constraint");
        }
    }

    private void postRel(Rel r) {
        Lin d = lin(r.l()).plus(lin(r.r()), -1);
        switch (r.op()) {
            case "=" -> m.linear(d.coefs(), d.vars(), Linear.Op.EQ, -d.k);
            case "<=" -> m.linear(d.coefs(), d.vars(), Linear.Op.LE, -d.k);
            case "<" -> m.linear(d.coefs(), d.vars(), Linear.Op.LE, -d.k - 1);
            case ">=" -> m.linear(d.coefs(), d.vars(), Linear.Op.GE, -d.k);
            case ">" -> m.linear(d.coefs(), d.vars(), Linear.Op.GE, -d.k + 1);
            default -> m.linearNe(d.coefs(), d.vars(), -d.k);
        }
    }

    private void postReif(Reif r) {
        IntVar b = toVar(lin(r.b()));
        Rel rel = r.rel();
        Lin d = lin(rel.l()).plus(lin(rel.r()), -1);
        switch (rel.op()) {
            case "=", "!=" -> {
                if (d.terms.size() != 1 || Math.abs(d.terms.values().iterator().next()) != 1) {
                    throw new ModelError(r.line() + ": reified = and != need one variable compared with a constant");
                }
                long a = d.terms.values().iterator().next();
                m.reifEq(b, d.vars()[0], Math.toIntExact(-d.k * a), rel.op().equals("!="));
            }
            case "<=" -> m.reifLe(b, d.coefs(), d.vars(), -d.k);
            case "<" -> m.reifLe(b, d.coefs(), d.vars(), -d.k - 1);
            case ">=" -> {
                Lin n = d.times(-1);
                m.reifLe(b, n.coefs(), n.vars(), -n.k);
            }
            default -> {
                Lin n = d.times(-1);
                m.reifLe(b, n.coefs(), n.vars(), -n.k - 1);
            }
        }
    }

    private void arity(Call c, int n) {
        if (c.args().size() != n) throw new ModelError(c.line() + ": " + c.name() + " takes " + n + " arguments");
    }

    private void postCall(Call c) {
        List<Expr> a = c.args();
        switch (c.name()) {
            case "alldifferent", "all_different" -> {
                arity(c, 1);
                AllDifferent.Level level = AllDifferent.Level.DOMAIN;
                if (c.annotation() != null) level = parseEnum(AllDifferent.Level.class, c.annotation(), "alldifferent level");
                m.allDifferent(toVars(a.get(0)), level);
            }
            case "element" -> {
                arity(c, 3);
                elementOneBased(lin(a.get(0)), toInts(a.get(1)), 1, toVar(lin(a.get(2))));
            }
            case "table" -> {
                arity(c, 2);
                IntVar[] xs = toVars(a.get(0));
                m.table(xs, toRows(a.get(1), xs.length));
            }
            case "global_cardinality" -> {
                arity(c, 4);
                m.gcc(toVars(a.get(0)), toInts(a.get(1)), toInts(a.get(2)), toInts(a.get(3)));
            }
            case "cumulative" -> {
                arity(c, 4);
                m.cumulative(toVars(a.get(0)), toInts(a.get(1)), toInts(a.get(2)), evalInt(a.get(3)));
            }
            case "circuit" -> {
                arity(c, 1);
                m.circuit(toVars(a.get(0)), 1);
            }
            case "subcircuit" -> {
                arity(c, 1);
                m.subcircuit(toVars(a.get(0)), 1);
            }
            case "lex_le", "lex_lt", "lex_less", "lex_lesseq" -> {
                arity(c, 2);
                m.lex(toVars(a.get(0)), toVars(a.get(1)), c.name().equals("lex_lt") || c.name().equals("lex_less"));
            }
            case "clause" -> {
                arity(c, 2);
                m.clause(toVars(a.get(0)), toVars(a.get(1)));
            }
            default -> throw new ModelError(c.line() + ": unknown constraint '" + c.name() + "'");
        }
    }
}
