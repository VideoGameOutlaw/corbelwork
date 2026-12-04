package corbelwork.text;

import java.util.ArrayList;
import java.util.List;

/** Splits a .cw model into tokens. Comments run from % to the end of the line. */
final class Lexer {
    enum Kind { INT, ID, SYM, EOF }

    /** A position in the source, printed as "line L, column C" (both from 1). */
    record Pos(int line, int col) {
        @Override
        public String toString() {
            return "line " + line + ", column " + col;
        }
    }

    record Token(Kind kind, String text, Pos pos) {
        boolean is(String s) {
            return kind != Kind.INT && text.equals(s);
        }
    }

    private static final String[] SYMBOLS = {"<->", "[|", "|]", "..", "::", "!=", "<=", ">=", "/\\", ":", ";", ",", "[", "]", "(", ")",
        "{", "}", "+", "-", "*", "=", "<", ">", "|"};

    static List<Token> lex(String src) {
        List<Token> out = new ArrayList<>();
        int i = 0, line = 1, lineStart = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '\n') {
                line++;
                i++;
                lineStart = i;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '%') {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (Character.isDigit(c)) {
                int j = i;
                while (j < n && Character.isDigit(src.charAt(j))) j++;
                out.add(new Token(Kind.INT, src.substring(i, j), new Pos(line, i - lineStart + 1)));
                i = j;
            } else if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                out.add(new Token(Kind.ID, src.substring(i, j), new Pos(line, i - lineStart + 1)));
                i = j;
            } else {
                String sym = null;
                for (String s : SYMBOLS) {
                    if (src.startsWith(s, i)) {
                        sym = s;
                        break;
                    }
                }
                Pos at = new Pos(line, i - lineStart + 1);
                if (sym == null) {
                    String shown = Character.isISOControl(c) ? String.format("\\u%04x", (int) c) : String.valueOf(c);
                    throw new ModelError(at + ": unexpected character '" + shown + "'");
                }
                out.add(new Token(Kind.SYM, sym, at));
                i += sym.length();
            }
        }
        out.add(new Token(Kind.EOF, "end of file", new Pos(line, i - lineStart + 1)));
        return out;
    }

    /** A syntax or semantic error in a model, with its line and column in the message. */
    static final class ModelError extends RuntimeException {
        private static final long serialVersionUID = 1L;

        ModelError(String m) {
            super(m);
        }
    }
}
