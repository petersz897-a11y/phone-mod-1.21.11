package dev.craftphone.apps;

/** Recursive-descent evaluator for + - * / % ^, parentheses, decimals and unary minus. No scripting engine. */
public final class Calc {
    private final String s;
    private int pos;

    private Calc(String s) { this.s = s.replace(" ", "").replace('×', '*').replace('÷', '/').replace('−', '-'); }

    public static double eval(String expr) {
        Calc c = new Calc(expr);
        if (c.s.isEmpty()) throw new IllegalArgumentException("Empty");
        double v = c.expr();
        if (c.pos != c.s.length()) throw new IllegalArgumentException("Unexpected '" + c.s.charAt(c.pos) + "'");
        if (Double.isNaN(v) || Double.isInfinite(v)) throw new ArithmeticException("Not a number");
        return v;
    }

    public static String format(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        String out = String.format(java.util.Locale.ROOT, "%.10g", v);
        if (out.contains("e")) return out;
        out = out.replaceAll("0+$", "");
        return out.endsWith(".") ? out.substring(0, out.length() - 1) : out;
    }

    private double expr() {
        double v = term();
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == '+') { pos++; v += term(); }
            else if (c == '-') { pos++; v -= term(); }
            else break;
        }
        return v;
    }

    private double term() {
        double v = power();
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (c == '*') { pos++; v *= power(); }
            else if (c == '/') { pos++; double d = power(); if (d == 0) throw new ArithmeticException("Division by zero"); v /= d; }
            else if (c == '%') { pos++; double d = power(); if (d == 0) throw new ArithmeticException("Division by zero"); v %= d; }
            else break;
        }
        return v;
    }

    private double power() {
        double base = unary();
        if (pos < s.length() && s.charAt(pos) == '^') { pos++; return Math.pow(base, power()); } // right-associative
        return base;
    }

    private double unary() {
        if (pos < s.length() && s.charAt(pos) == '-') { pos++; return -unary(); }
        if (pos < s.length() && s.charAt(pos) == '+') { pos++; return unary(); }
        return atom();
    }

    private double atom() {
        if (pos < s.length() && s.charAt(pos) == '(') {
            pos++;
            double v = expr();
            if (pos >= s.length() || s.charAt(pos) != ')') throw new IllegalArgumentException("Missing )");
            pos++;
            return v;
        }
        int start = pos;
        while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
        if (start == pos) throw new IllegalArgumentException(pos < s.length() ? "Unexpected '" + s.charAt(pos) + "'" : "Incomplete");
        try { return Double.parseDouble(s.substring(start, pos)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Bad number"); }
    }
}
