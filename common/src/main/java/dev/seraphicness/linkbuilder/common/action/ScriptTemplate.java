package dev.seraphicness.linkbuilder.common.action;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The {@code $…$} variables of a script brush: {@code $once$}, {@code $blockState(title,default)$}, {@code $int(title,default,min,max)$},
 * {@code $float(title,default,min,max)$} and {@code $boolean(title,default)$}. The editor shows an input for each, the server fills them in.
 */
public record ScriptTemplate(String source, boolean once, List<Variable> variables) {

    public record Variable(String kind, String title, String value, double min, double max) {
    }

    private static final Pattern SLOT = Pattern.compile("\\$(once|blockState|int|float|boolean)(?:\\(([^$]*)\\))?\\$");

    public static ScriptTemplate parse(String source) {
        boolean once = false;
        List<Variable> all = new ArrayList<>();
        Matcher m = SLOT.matcher(source);
        while (m.find()) {
            if (m.group(1).equals("once")) {
                once = true;
                continue;
            }
            String text = m.group(2) == null ? "" : m.group(2);
            // A block's default may have properties with commas of its own.
            String[] p = m.group(1).equals("blockState") ? text.split(",", 2) : text.split(",");
            String kind = m.group(1), def = p.length > 1 ? p[1].trim() : kind.equals("boolean") ? "false" : kind.equals("blockState") ? "stone" : "0";
            all.add(new Variable(kind, p[0].trim(), def, p.length > 2 ? number(p[2], 0) : 0, p.length > 3 ? number(p[3], 100) : 100));
        }
        return new ScriptTemplate(source, once, List.copyOf(all));
    }

    private static double number(String s, double def) {
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** The Lua source with values for the variables, taken in order from {@code v0}, {@code v1}… */
    public String fill(ActionArgs a) {
        StringBuilder sb = new StringBuilder();
        Matcher m = SLOT.matcher(source);
        int i = 0;
        while (m.find()) {
            if (m.group(1).equals("once")) {
                m.appendReplacement(sb, "");
                continue;
            }
            Variable v = variables.get(i);
            String value = a.string("v" + i++, v.value);
            m.appendReplacement(sb, Matcher.quoteReplacement(switch (v.kind) {
                case "blockState" -> "blocks[\"" + value.replaceAll("[\"\\\\\n\r]", "") + "\"]";
                case "int" -> Long.toString(Math.round(number(value, 0)));
                case "float" -> String.format(Locale.ROOT, "%.6f", number(value, 0));
                default -> Boolean.toString(Boolean.parseBoolean(value));
            }));
        }
        return m.appendTail(sb).toString();
    }
}
