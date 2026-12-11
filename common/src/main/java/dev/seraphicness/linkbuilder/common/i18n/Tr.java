package dev.seraphicness.linkbuilder.common.i18n;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

/**
 * Text that is translated only when it is shown. {@link #t} packs a language key and its arguments
 * into a plain string, which can be joined with other text, stored, or thrown as an exception
 * message; {@link #render} turns every packed part into the reader's language.
 *
 * <p>Templates use {@code {0}}, or {@code {0:,d}} / {@code {0:.1f}} for formatted numbers.
 */
public final class Tr {

    private static final char START = '\u0001', ARG = '\u0002', END = '\u0003';
    private static final int MAX_DEPTH = 16;

    private Tr() {
    }

    public static String t(String key, Object... args) {
        StringBuilder sb = new StringBuilder().append(START).append(key);
        for (Object a : args) {
            sb.append(ARG).append(a);
        }
        return sb.append(END).toString();
    }

    public static boolean isPacked(String text) {
        return text != null && text.indexOf(START) >= 0;
    }

    /** @param templates language key → template; an unknown key should return the key itself */
    public static String render(String text, UnaryOperator<String> templates) {
        if (!isPacked(text)) {
            return text;
        }
        return new Reader(text, templates).text(0, false);
    }

    /** Fills the arguments into one template. */
    public static String format(String template, List<String> args) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            int open = template.indexOf('{', i), close = open < 0 ? -1 : template.indexOf('}', open);
            if (close < 0) {
                break;
            }
            sb.append(template, i, open);
            String[] ref = template.substring(open + 1, close).split(":", 2);
            try {
                String v = args.get(Integer.parseInt(ref[0]));
                sb.append(ref.length == 1 ? v : number(v, ref[1]));
            } catch (NumberFormatException | IndexOutOfBoundsException e) {
                sb.append(template, open, close + 1);
            }
            i = close + 1;
        }
        return sb.append(template, i, template.length()).toString();
    }

    private static String number(String v, String spec) {
        try {
            return String.format(Locale.ROOT, "%" + spec, spec.endsWith("d") ? (Object) Long.parseLong(v) : (Object) Double.parseDouble(v));
        } catch (IllegalArgumentException e) {
            return v;
        }
    }

    private static final class Reader {
        private final String s;
        private final UnaryOperator<String> templates;
        private int i;

        Reader(String s, UnaryOperator<String> templates) {
            this.s = s;
            this.templates = templates;
        }

        /** Reads up to the end, or inside a packed part up to its next separator. */
        String text(int depth, boolean inside) {
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i);
                if (inside && (c == ARG || c == END)) {
                    break;
                }
                i++;
                if (c == START && depth < MAX_DEPTH) {
                    sb.append(packed(depth + 1));
                } else if (c != START && c != ARG && c != END) {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        private String packed(int depth) {
            String key = text(depth, true);
            List<String> args = new ArrayList<>();
            while (i < s.length() && s.charAt(i) == ARG) {
                i++;
                args.add(text(depth, true));
            }
            i++; // END
            return format(templates.apply(key), args);
        }
    }
}
