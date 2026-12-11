package dev.seraphicness.linkbuilder.common.expr;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * WorldEdit's expression language ({@code //generate}, {@code //deform}, {@code =mask}):
 * arithmetic, comparisons, {@code && || ! ?:}, assignments, {@code ++ --}, {@code if/else},
 * {@code while}, {@code do}, {@code for}, {@code break}, {@code continue}, {@code return} and the
 * usual functions. The value of the last statement is the result.
 *
 * <p>A compiled expression is immutable; each {@link #eval} gets its own variables, so many
 * threads may evaluate the same one.
 */
public final class Expression {

    /** Steps one evaluation may take, so an endless loop ends with an error. */
    private static final int STEP_LIMIT = 100_000;

    /** Variables of one evaluation. */
    private static final class Frame {
        final double[] vars;
        int steps;

        Frame(int n) {
            vars = new double[n];
        }
    }

    private interface Node {
        double eval(Frame f);
    }

    /** A variable: the only thing that can be assigned. */
    private record Var(int slot) implements Node {
        public double eval(Frame f) {
            return f.vars[slot];
        }
    }

    private static final class Jump extends RuntimeException {
        static final Jump BREAK = new Jump(0), CONTINUE = new Jump(0);
        final double value;

        Jump(double value) {
            super(null, null, false, false);
            this.value = value;
        }
    }

    private final Node root;
    private final int slots;
    private final int inputs;

    private Expression(Node root, int slots, int inputs) {
        this.root = root;
        this.slots = slots;
        this.inputs = inputs;
    }

    /** @param inputs names of the variables given to {@link #eval}, in order */
    public static Expression parse(String text, String... inputs) {
        Parser p = new Parser(text);
        for (String v : inputs) {
            p.slot(v);
        }
        Node n = p.statements(false);
        return new Expression(n, p.names.size(), inputs.length);
    }

    public double eval(double... in) {
        return run(in).result;
    }

    /** The input variables after evaluation: expressions may assign to them (deform). */
    public double[] transform(double... in) {
        return run(in).vars;
    }

    private record Outcome(double result, double[] vars) {
    }

    private Outcome run(double[] in) {
        Frame f = new Frame(slots);
        System.arraycopy(in, 0, f.vars, 0, inputs);
        double r;
        try {
            r = root.eval(f);
        } catch (Jump j) {
            r = j.value;
        }
        return new Outcome(r, f.vars);
    }

    private static void tick(Frame f) {
        if (++f.steps > STEP_LIMIT) {
            throw new IllegalArgumentException(Tr.t("expression.the_expression_takes_too_long_endless"));
        }
    }

    // --------------------------------------------------------------- parser

    private static final class Parser {
        final List<String> tok = new ArrayList<>();
        final Map<String, Integer> names = new HashMap<>();
        int pos;

        Parser(String s) {
            int i = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (Character.isWhitespace(c)) {
                    i++;
                    continue;
                }
                int from = i;
                if (Character.isDigit(c) || c == '.' && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1))) {
                    while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
                        i++;
                    }
                    if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                        int e = i + 1;
                        if (e < s.length() && (s.charAt(e) == '-' || s.charAt(e) == '+')) {
                            e++;
                        }
                        if (e < s.length() && Character.isDigit(s.charAt(e))) {
                            while (e < s.length() && Character.isDigit(s.charAt(e))) {
                                e++;
                            }
                            i = e;
                        }
                    }
                } else if (Character.isLetter(c) || c == '_') {
                    while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                        i++;
                    }
                } else {
                    String two = s.substring(i, Math.min(s.length(), i + 2));
                    i += List.of("==", "!=", "<=", ">=", "&&", "||", "+=", "-=", "*=", "/=", "%=", "^=", "++", "--", "~=", "<<", ">>")
                            .contains(two) ? 2 : 1;
                }
                tok.add(s.substring(from, i));
            }
        }

        int slot(String name) {
            return names.computeIfAbsent(name, k -> names.size());
        }

        String peek() {
            return pos < tok.size() ? tok.get(pos) : "";
        }

        boolean eat(String t) {
            if (peek().equals(t)) {
                pos++;
                return true;
            }
            return false;
        }

        void expect(String t) {
            if (!eat(t)) {
                throw error(Tr.t("expression.expected", t));
            }
        }

        IllegalArgumentException error(String what) {
            return new IllegalArgumentException(Tr.t("expression.expression_error", what, (pos < tok.size() ? Tr.t("expression.near", peek()) : Tr.t("expression.at_the_end"))));
        }

        Node statements(boolean inBlock) {
            List<Node> list = new ArrayList<>();
            while (pos < tok.size() && !(inBlock && peek().equals("}"))) {
                if (!eat(";")) {
                    list.add(statement());
                }
            }
            if (list.isEmpty() && !inBlock) {
                throw error(Tr.t("expression.it_is_empty"));
            }
            if (list.size() == 1) {
                return list.getFirst();
            }
            Node[] nodes = list.toArray(Node[]::new);
            return f -> {
                double r = 0;
                for (Node n : nodes) {
                    r = n.eval(f);
                }
                return r;
            };
        }

        Node statement() {
            if (eat("{")) {
                Node n = statements(true);
                expect("}");
                return n;
            }
            if (eat("if")) {
                expect("(");
                Node c = expr();
                expect(")");
                Node yes = statement();
                int back = pos;
                eat(";");
                Node no = f -> 0;
                if (eat("else")) {
                    no = statement();
                } else {
                    pos = back;
                }
                Node other = no;
                return f -> c.eval(f) > 0 ? yes.eval(f) : other.eval(f);
            }
            if (eat("while")) {
                expect("(");
                Node c = expr();
                expect(")");
                return loop(c, statement(), f -> 0, false);
            }
            if (eat("do")) {
                Node body = statement();
                eat(";");
                expect("while");
                expect("(");
                Node c = expr();
                expect(")");
                return loop(c, body, f -> 0, true);
            }
            if (eat("for")) {
                return forLoop();
            }
            if (eat("break")) {
                return f -> {
                    throw Jump.BREAK;
                };
            }
            if (eat("continue")) {
                return f -> {
                    throw Jump.CONTINUE;
                };
            }
            if (eat("return")) {
                Node v = peek().equals(";") || peek().isEmpty() || peek().equals("}") ? f -> 0 : expr();
                return f -> {
                    throw new Jump(v.eval(f));
                };
            }
            Node n = expr();
            if (!peek().isEmpty() && !peek().equals("}") && !peek().equals("else") && !eat(";")) {
                throw error(Tr.t("expression.unknown_symbol"));
            }
            return n;
        }

        /** {@code for (init; condition; step) body} or {@code for (i = a, b) body}. */
        private Node forLoop() {
            expect("(");
            Node init = expr();
            if (eat(",")) {
                // Simple form: the variable is the one just assigned.
                int slot = lastAssigned;
                Node last = expr();
                expect(")");
                Node body = statement();
                return f -> {
                    init.eval(f);
                    double end = last.eval(f), r = 0;
                    for (double i = f.vars[slot]; i <= end; i++) {
                        tick(f);
                        f.vars[slot] = i;
                        try {
                            r = body.eval(f);
                        } catch (Jump j) {
                            if (j == Jump.BREAK) {
                                break;
                            }
                            if (j != Jump.CONTINUE) {
                                throw j;
                            }
                        }
                    }
                    return r;
                };
            }
            expect(";");
            Node c = expr();
            expect(";");
            Node step = expr();
            expect(")");
            Node run = loop(c, statement(), step, false);
            return f -> {
                init.eval(f);
                return run.eval(f);
            };
        }

        private static Node loop(Node cond, Node body, Node step, boolean bodyFirst) {
            return f -> {
                double r = 0;
                boolean first = bodyFirst;
                while (first || cond.eval(f) > 0) {
                    first = false;
                    tick(f);
                    try {
                        r = body.eval(f);
                    } catch (Jump j) {
                        if (j == Jump.BREAK) {
                            break;
                        }
                        if (j != Jump.CONTINUE) {
                            throw j;
                        }
                    }
                    step.eval(f);
                }
                return r;
            };
        }

        int lastAssigned;

        Node expr() {
            Node left = ternary();
            String op = peek();
            if (op.equals("=") || op.length() == 2 && op.charAt(1) == '=' && "+-*/%^".indexOf(op.charAt(0)) >= 0) {
                if (!(left instanceof Var(int slot))) {
                    throw error(Tr.t("expression.only_variables_can_be_assigned_to"));
                }
                pos++;
                Node right = expr();
                lastAssigned = slot;
                if (op.equals("=")) {
                    return f -> f.vars[slot] = right.eval(f);
                }
                Node sum = binary(op.substring(0, 1), left, right);
                return f -> f.vars[slot] = sum.eval(f);
            }
            return left;
        }

        Node ternary() {
            Node c = level(0);
            if (!eat("?")) {
                return c;
            }
            Node a = expr();
            expect(":");
            Node b = expr();
            return f -> c.eval(f) > 0 ? a.eval(f) : b.eval(f);
        }

        private static final List<List<String>> LEVELS = List.of(List.of("||"), List.of("&&"), List.of("==", "!=", "~="),
                List.of("<", ">", "<=", ">="), List.of("<<", ">>"), List.of("+", "-"), List.of("*", "/", "%"));

        Node level(int l) {
            if (l == LEVELS.size()) {
                return power();
            }
            Node left = level(l + 1);
            while (LEVELS.get(l).contains(peek())) {
                String op = tok.get(pos++);
                left = binary(op, left, level(l + 1));
            }
            return left;
        }

        Node power() {
            Node base = unary();
            // Right-associative, and -2^2 style signs belong to the base as in WorldEdit.
            return eat("^") ? binary("^", base, power()) : base;
        }

        private static Node binary(String op, Node a, Node b) {
            return switch (op) {
                case "||" -> f -> a.eval(f) > 0 || b.eval(f) > 0 ? 1 : 0;
                case "&&" -> f -> a.eval(f) > 0 && b.eval(f) > 0 ? 1 : 0;
                case "==" -> f -> a.eval(f) == b.eval(f) ? 1 : 0;
                case "!=" -> f -> a.eval(f) != b.eval(f) ? 1 : 0;
                case "~=" -> f -> {
                    double x = a.eval(f), y = b.eval(f);
                    return Math.abs(x - y) <= 1e-7 * Math.max(1, Math.max(Math.abs(x), Math.abs(y))) ? 1 : 0;
                };
                case "<" -> f -> a.eval(f) < b.eval(f) ? 1 : 0;
                case ">" -> f -> a.eval(f) > b.eval(f) ? 1 : 0;
                case "<=" -> f -> a.eval(f) <= b.eval(f) ? 1 : 0;
                case ">=" -> f -> a.eval(f) >= b.eval(f) ? 1 : 0;
                case "<<" -> f -> (long) a.eval(f) << (long) b.eval(f);
                case ">>" -> f -> (long) a.eval(f) >> (long) b.eval(f);
                case "+" -> f -> a.eval(f) + b.eval(f);
                case "-" -> f -> a.eval(f) - b.eval(f);
                case "*" -> f -> a.eval(f) * b.eval(f);
                case "/" -> f -> a.eval(f) / b.eval(f);
                case "%" -> f -> a.eval(f) % b.eval(f);
                default -> f -> Math.pow(a.eval(f), b.eval(f));
            };
        }

        Node unary() {
            if (eat("-")) {
                Node n = unary();
                return f -> -n.eval(f);
            }
            if (eat("+")) {
                return unary();
            }
            if (eat("!")) {
                Node n = unary();
                return f -> n.eval(f) > 0 ? 0 : 1;
            }
            if (eat("~")) {
                Node n = unary();
                return f -> ~(long) n.eval(f);
            }
            if (peek().equals("++") || peek().equals("--")) {
                int d = tok.get(pos++).equals("++") ? 1 : -1;
                if (!(unary() instanceof Var(int slot))) {
                    throw error(Tr.t("expression.only_works_on_variables"));
                }
                return f -> f.vars[slot] += d;
            }
            Node n = primary();
            if (n instanceof Var(int slot) && (peek().equals("++") || peek().equals("--"))) {
                int d = tok.get(pos++).equals("++") ? 1 : -1;
                return f -> {
                    double old = f.vars[slot];
                    f.vars[slot] = old + d;
                    return old;
                };
            }
            return n;
        }

        Node primary() {
            String t = peek();
            if (t.isEmpty()) {
                throw error(Tr.t("expression.value_expected"));
            }
            if (eat("(")) {
                Node n = expr();
                expect(")");
                return n instanceof Var ? n::eval : n;
            }
            char c = t.charAt(0);
            if (Character.isDigit(c) || c == '.' && t.length() > 1) {
                pos++;
                try {
                    double v = Double.parseDouble(t);
                    return f -> v;
                } catch (NumberFormatException e) {
                    pos--;
                    throw error(Tr.t("expression.invalid_number"));
                }
            }
            if (!Character.isLetter(c) && c != '_') {
                throw error(Tr.t("expression.value_expected"));
            }
            pos++;
            if (eat("(")) {
                List<Node> args = new ArrayList<>();
                if (!eat(")")) {
                    do {
                        args.add(expr());
                    } while (eat(","));
                    expect(")");
                }
                return function(t.toLowerCase(Locale.ROOT), args.toArray(Node[]::new));
            }
            if (!names.containsKey(t)) {
                switch (t) {
                    case "pi" -> {
                        return f -> Math.PI;
                    }
                    case "e" -> {
                        return f -> Math.E;
                    }
                    case "true" -> {
                        return f -> 1;
                    }
                    case "false" -> {
                        return f -> 0;
                    }
                    default -> {
                        if (!peek().equals("=")) {
                            pos--;
                            throw error(Tr.t("expression.unknown_variable", t));
                        }
                    }
                }
            }
            return new Var(slot(t));
        }

        private interface F1 {
            double apply(double a);
        }

        private Node one(String name, Node[] a, F1 fn) {
            need(name, a, 1, 1);
            Node x = a[0];
            return f -> fn.apply(x.eval(f));
        }

        private void need(String name, Node[] a, int min, int max) {
            if (a.length < min || a.length > max) {
                throw new IllegalArgumentException(Tr.t("expression.expression_error_wrong_number_of_arguments", name));
            }
        }

        private int variable(String name, Node n) {
            if (n instanceof Var(int slot)) {
                return slot;
            }
            throw new IllegalArgumentException(Tr.t("expression.expression_error_needs_a_variable", name));
        }

        private Node function(String name, Node[] a) {
            switch (name) {
                case "sin": return one(name, a, Math::sin);
                case "cos": return one(name, a, Math::cos);
                case "tan": return one(name, a, Math::tan);
                case "asin": return one(name, a, Math::asin);
                case "acos": return one(name, a, Math::acos);
                case "atan": return one(name, a, Math::atan);
                case "sinh": return one(name, a, Math::sinh);
                case "cosh": return one(name, a, Math::cosh);
                case "tanh": return one(name, a, Math::tanh);
                case "sqrt": return one(name, a, Math::sqrt);
                case "cbrt": return one(name, a, Math::cbrt);
                case "abs": return one(name, a, Math::abs);
                case "ceil": return one(name, a, Math::ceil);
                case "floor": return one(name, a, Math::floor);
                case "rint": return one(name, a, Math::rint);
                case "round": return one(name, a, Math::round);
                case "exp": return one(name, a, Math::exp);
                case "ln", "log": return one(name, a, Math::log);
                case "log10": return one(name, a, Math::log10);
                case "randint": return one(name, a, n -> ThreadLocalRandom.current().nextInt(Math.max(1, (int) Math.floor(n))));
                case "random": {
                    need(name, a, 0, 0);
                    return f -> ThreadLocalRandom.current().nextDouble();
                }
                case "atan2": {
                    need(name, a, 2, 2);
                    return f -> Math.atan2(a[0].eval(f), a[1].eval(f));
                }
                case "min", "max": {
                    need(name, a, 1, 64);
                    boolean max = name.equals("max");
                    return f -> {
                        double r = a[0].eval(f);
                        for (int i = 1; i < a.length; i++) {
                            double v = a[i].eval(f);
                            r = max ? Math.max(r, v) : Math.min(r, v);
                        }
                        return r;
                    };
                }
                case "rotate": {
                    need(name, a, 3, 3);
                    int x = variable(name, a[0]), y = variable(name, a[1]);
                    return f -> {
                        double t = a[2].eval(f), cos = Math.cos(t), sin = Math.sin(t), ox = f.vars[x], oy = f.vars[y];
                        f.vars[x] = ox * cos - oy * sin;
                        f.vars[y] = ox * sin + oy * cos;
                        return 0;
                    };
                }
                case "swap": {
                    need(name, a, 2, 2);
                    int x = variable(name, a[0]), y = variable(name, a[1]);
                    return f -> {
                        double t = f.vars[x];
                        f.vars[x] = f.vars[y];
                        f.vars[y] = t;
                        return 0;
                    };
                }
                // (seed, x, y, z, frequency[, octaves, persistence])
                case "perlin", "ridgedmulti", "voronoi": {
                    need(name, a, 5, 7);
                    NoiseType type = name.equals("voronoi") ? NoiseType.WORLEY : NoiseType.PERLIN;
                    boolean ridged = name.equals("ridgedmulti");
                    Map<Long, Noise> bySeed = new java.util.concurrent.ConcurrentHashMap<>();
                    return f -> {
                        long seed = (long) a[0].eval(f);
                        Noise n = bySeed.get(seed);
                        if (n == null) {
                            n = new Noise(type, 1, seed);
                            if (bySeed.size() < 256) {
                                bySeed.put(seed, n);
                            }
                        }
                        double x = a[1].eval(f), y = a[2].eval(f), z = a[3].eval(f), freq = a[4].eval(f);
                        int octaves = a.length > 5 ? Math.clamp((long) a[5].eval(f), 1, 16) : 1;
                        double persistence = a.length > 6 ? a[6].eval(f) : 0.5, amp = 1, sum = 0;
                        for (int o = 0; o < octaves; o++) {
                            tick(f);
                            double v = n.sample(x * freq, y * freq, z * freq) * 2 - 1;
                            sum += (ridged ? 1 - 2 * Math.abs(v) : v) * amp;
                            amp *= persistence;
                            freq *= 2;
                        }
                        return sum;
                    };
                }
                default:
                    throw new IllegalArgumentException(Tr.t("expression.expression_error_unknown_function", name));
            }
        }
    }
}
