package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** A mask as nested blocks of rules, like Axiom's mask editor. The text stays the only thing that is kept and sent. */
public final class MaskRules {

    /** Kinds with other rules inside, with numbers, with a text, and with nothing. */
    private static final List<String> OUTER = List.of("all", "any", "not", "above", "below", "adjacent", "neighbor", "near", "offset", "src"),
            NUMBERS = List.of("y", "angle", "chance"), TEXTS = List.of("blocks", "tag", "biome", "props", "text"),
            FLAGS = List.of("air", "existing", "solid", "surface", "sky", "sel");

    /** Ready-made masks. */
    static final String[][] PRESETS = { { "surface", "#surface" }, { "top", "!#air&below(#air)" }, { "walls", "angle(60,90)&#surface" }, { "flat", "angle(0,25)&below(#air)&!#air" },
            { "on_ground", "#air&above(#solid)" }, { "beside_water", "near(2,water)&!water" } };

    private static final class Rule {
        String kind, text = "";
        double[] n = new double[3];
        final List<Rule> inner = new ArrayList<>();

        Rule(String kind) {
            this.kind = kind;
            switch (kind) {
                case "y" -> n = new double[] { -64, 320, 0 };
                case "angle" -> n = new double[] { 0, 45, 0 };
                case "near" -> n = new double[] { 3, 0, 0 };
                case "chance" -> n = new double[] { 50, 0, 0 };
                case "offset" -> n = new double[] { 0, 1, 0 };
                case "blocks" -> text = "minecraft:stone";
                case "tag" -> text = "logs";
                case "biome" -> text = "plains";
                case "props" -> text = "waterlogged=true";
                default -> {
                }
            }
        }
    }

    private static String shown;
    private static Rule root = new Rule("all");

    private MaskRules() {
    }

    // ---------------------------------------------------------------- text → rules

    /** Parts of a text between a separator that is not inside brackets. */
    private static List<String> split(String s, char by) {
        List<String> out = new ArrayList<>();
        int depth = 0, start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[') {
                depth++;
            } else if (c == ')' || c == ']') {
                depth--;
            } else if (c == '=' && depth == 0 && s.substring(start, i).isBlank()) {
                break; // an expression goes on to the end
            } else if (c == by && depth == 0) {
                out.add(s.substring(start, i).trim());
                start = i + 1;
            }
        }
        out.add(s.substring(start).trim());
        return out;
    }

    private static Rule read(String text) {
        String s = text.trim();
        for (char by : new char[] { '|', '&' }) {
            List<String> parts = split(s, by);
            if (parts.size() > 1) {
                Rule r = new Rule(by == '|' ? "any" : "all");
                parts.forEach(p -> r.inner.add(read(p)));
                return r;
            }
        }
        if (s.startsWith("!")) {
            return outer("not", s.substring(1));
        }
        int open = s.indexOf('(');
        if (open >= 0 && s.endsWith(")") && s.substring(0, open).matches("\\w*")) {
            return function(s, s.substring(0, open).toLowerCase(Locale.ROOT), s.substring(open + 1, s.length() - 1));
        }
        if (s.startsWith("##")) {
            return leaf("tag", s.substring(2));
        }
        if (s.startsWith("#") && FLAGS.contains(s.substring(1).toLowerCase(Locale.ROOT))) {
            return new Rule(s.substring(1).toLowerCase(Locale.ROOT));
        }
        if (s.startsWith("$")) {
            return leaf("biome", s.substring(1));
        }
        if (s.startsWith("%")) {
            Rule r = new Rule("chance");
            r.n[0] = Ui.parse(s.substring(1), 50);
            return r;
        }
        if (s.startsWith("^[") && s.endsWith("]")) {
            return leaf("props", s.substring(2, s.length() - 1));
        }
        return leaf(s.isEmpty() || Character.isLetterOrDigit(s.charAt(0)) ? "blocks" : "text", s);
    }

    private static Rule function(String all, String name, String in) {
        switch (name) {
            case "" -> {
                return read(in);
            }
            case "biome" -> {
                return leaf("biome", in);
            }
            case "above", "below", "adjacent", "neighbor", "src" -> {
                return outer(name, in);
            }
            case "near", "offset", "y", "angle" -> {
                int numbers = name.equals("near") ? 1 : name.equals("offset") ? 3 : 2;
                boolean rest = name.equals("near") || name.equals("offset");
                String[] args = in.split(",", rest ? numbers + 1 : numbers);
                if (args.length == (rest ? numbers + 1 : numbers)) {
                    Rule r = rest ? outer(name, args[numbers]) : new Rule(name);
                    for (int i = 0; i < numbers; i++) {
                        r.n[i] = Ui.parse(args[i], 0);
                    }
                    return r;
                }
            }
            default -> {
            }
        }
        return leaf("text", all);
    }

    /** Rules inside another one are alternatives. */
    private static Rule outer(String kind, String text) {
        Rule r = new Rule(kind), in = read(text);
        if (in.kind.equals("any")) {
            r.inner.addAll(in.inner);
        } else {
            r.inner.add(in);
        }
        return r;
    }

    private static Rule leaf(String kind, String text) {
        Rule r = new Rule(kind);
        r.text = text;
        return r;
    }

    // ---------------------------------------------------------------- rules → text

    private static String write(Rule r) {
        List<String> parts = r.inner.stream().map(MaskRules::write).filter(t -> !t.isEmpty()).toList();
        String in = String.join(r.kind.equals("all") ? "&" : "|", parts);
        if (OUTER.contains(r.kind) && in.isEmpty()) {
            return "";
        }
        return switch (r.kind) {
            case "all", "any" -> parts.size() == 1 ? in : "(" + in + ")";
            case "not" -> parts.size() == 1 ? "!" + in : "!(" + in + ")";
            case "near" -> "near(" + (int) r.n[0] + "," + in + ")";
            case "offset" -> "offset(" + (int) r.n[0] + "," + (int) r.n[1] + "," + (int) r.n[2] + "," + in + ")";
            case "above", "below", "adjacent", "neighbor", "src" -> r.kind + "(" + in + ")";
            case "y" -> "y(" + (int) r.n[0] + "," + (int) r.n[1] + ")";
            case "angle" -> "angle(" + Ui.format(r.n[0]) + "," + Ui.format(r.n[1]) + ")";
            case "chance" -> "%" + Ui.format(r.n[0]);
            case "tag" -> r.text.isBlank() ? "" : "##" + r.text.trim();
            case "biome" -> r.text.isBlank() ? "" : "biome(" + r.text.trim() + ")";
            case "props" -> r.text.isBlank() ? "" : "^[" + r.text.trim() + "]";
            case "blocks", "text" -> r.text.trim();
            default -> "#" + r.kind;
        };
    }

    private static String whole(Rule r) {
        String s = write(r);
        boolean group = r.kind.equals("all") || r.kind.equals("any");
        return group && s.startsWith("(") && r.inner.stream().filter(i -> !write(i).isEmpty()).count() > 1 ? s.substring(1, s.length() - 1) : s;
    }

    /** A mask as this editor writes it. */
    public static String normal(String text) {
        return text.isBlank() ? "" : whole(read(text));
    }

    // ------------------------------------------------------------------------ view

    static void draw(Ui ui, String mask, Consumer<String> set) {
        if (!mask.equals(shown)) {
            shown = mask;
            root = mask.isBlank() ? new Rule("all") : read(mask);
            if (!root.kind.equals("all") && !root.kind.equals("any")) {
                Rule r = new Rule("all");
                r.inner.add(root);
                root = r;
            }
        }
        rule(ui, root, "r", null, () -> {
            shown = whole(root);
            set.accept(shown);
        }, 0);
    }

    private static void rule(Ui ui, Rule r, String id, List<Rule> siblings, Runnable changed, int depth) {
        int top = ui.cursorY(), in = depth == 0 ? 0 : 10;
        ui.indent(in);
        List<String> kinds = new ArrayList<>(OUTER);
        kinds.addAll(FLAGS);
        kinds.addAll(TEXTS);
        kinds.addAll(NUMBERS);
        ui.select(id, "", r.kind, siblings == null ? List.of("all", "any") : kinds, k -> Lang.t("rule." + k), k -> {
            Rule fresh = new Rule(k);
            r.kind = k;
            r.n = fresh.n;
            if (!OUTER.contains(k)) {
                r.inner.clear();
                r.text = fresh.text;
            }
            changed.run();
        });
        Consumer<String> put = v -> {
            r.text = v;
            changed.run();
        };
        switch (r.kind) {
            case "near" -> number(ui, id, "radius", r, 0, 1, 8, changed);
            case "offset" -> ui.vector(id + "o", Lang.t("rule.distance"), r.n, 1, -64, 64, (axis, v) -> {
                r.n[axis] = v;
                changed.run();
            });
            case "y", "angle" -> {
                number(ui, id, "from", r, 0, r.kind.equals("y") ? -64 : 0, r.kind.equals("y") ? 320 : 90, changed);
                number(ui, id, "to", r, 1, r.kind.equals("y") ? -64 : 0, r.kind.equals("y") ? 320 : 90, changed);
            }
            case "chance" -> number(ui, id, "percent", r, 0, 0, 100, changed);
            case "blocks" -> {
                ui.text(id + "t", "", r.text, "", put);
                BlockList.slots(ui, id + "s", r.text, put);
            }
            default -> {
                if (TEXTS.contains(r.kind)) {
                    ui.text(id + "t", "", r.text, "", put);
                }
            }
        }
        for (int i = 0; i < r.inner.size(); i++) {
            rule(ui, r.inner.get(i), id + "." + i, r.inner, changed, depth + 1);
        }
        List<Button> buttons = new ArrayList<>();
        if (OUTER.contains(r.kind) && depth < 6) {
            buttons.add(new Button(Icon.PLACE, Lang.t("rule.add"), () -> ui.contextMenu("rule:" + id, kinds(r, changed)), false));
        }
        if (siblings != null) {
            buttons.add(new Button(Icon.DELETE, Lang.t("rule.remove"), () -> {
                siblings.remove(r);
                changed.run();
            }, false));
        }
        ui.buttons(buttons.toArray(Button[]::new));
        if (depth > 0) {
            ui.rect(ui.cursorX() - 6, top, 2, ui.cursorY() - top - Ui.GAP, OUTER.contains(r.kind) ? ui.accent() : Ui.HOVER);
        }
        ui.indent(-in);
    }

    private static List<Item> kinds(Rule parent, Runnable changed) {
        List<Item> out = new ArrayList<>();
        for (List<String> group : List.of(TEXTS, FLAGS, NUMBERS, OUTER)) {
            if (!out.isEmpty()) {
                out.add(Item.LINE);
            }
            for (String k : group) {
                out.add(Item.of(Lang.t("rule." + k), () -> {
                    parent.inner.add(new Rule(k));
                    changed.run();
                }));
            }
        }
        return out;
    }

    private static void number(Ui ui, String id, String label, Rule r, int i, double min, double max, Runnable changed) {
        ui.number(id + "n" + i, Lang.t("rule." + label), r.n[i], 1, min, max, v -> {
            r.n[i] = v;
            changed.run();
        });
    }
}
