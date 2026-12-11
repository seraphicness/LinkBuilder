package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code k=v,k=v} of one modifier or node. A part without {@code =} belongs to the value before it, so {@code in=a,b} lists two
 * inputs and {@code pattern=50%stone,50%dirt} keeps its comma.
 */
public final class Params {

    private final String owner;
    private final Map<String, String> map = new LinkedHashMap<>();

    public Params(String owner, Map<String, String> values) {
        this.owner = owner;
        map.putAll(values);
    }

    public static Params parse(String owner, String text) {
        Map<String, String> m = new LinkedHashMap<>();
        String last = null;
        if (text != null && !text.isBlank()) {
            for (String part : text.split(",")) {
                int eq = part.indexOf('=');
                if (eq > 0 && part.substring(0, eq).trim().matches("[A-Za-z_][A-Za-z0-9_]*")) {
                    last = part.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    m.put(last, part.substring(eq + 1).trim());
                } else if (last != null) {
                    m.put(last, m.get(last) + "," + part.trim());
                } else if (!part.isBlank()) {
                    throw new IllegalArgumentException(Tr.t("model.bad_param", owner, part.trim()));
                }
            }
        }
        return new Params(owner, m);
    }

    public String owner() {
        return owner;
    }

    public boolean has(String k) {
        String v = map.get(k);
        return v != null && !v.isEmpty();
    }

    public String string(String k, String def) {
        String v = map.get(k);
        return v == null || v.isEmpty() ? def : v;
    }

    public double decimal(String k, double def) {
        String v = map.get(k);
        if (v == null || v.isEmpty()) {
            return def;
        }
        try {
            double d = Double.parseDouble(v);
            if (!Double.isFinite(d)) {
                throw new NumberFormatException();
            }
            return d;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(Tr.t("model.bad_number", owner, k, v));
        }
    }

    public int integer(String k, int def) {
        return (int) Math.round(decimal(k, def));
    }

    public boolean bool(String k, boolean def) {
        String v = map.get(k);
        return v == null || v.isEmpty() ? def : v.equalsIgnoreCase("true") || v.equals("1") || v.equalsIgnoreCase("yes");
    }

    /** Axis letter x, y or z as 0, 1, 2. */
    public int axis(String k, String def) {
        String v = string(k, def).toLowerCase(Locale.ROOT);
        int i = "xyz".indexOf(v);
        if (v.length() != 1 || i < 0) {
            throw new IllegalArgumentException(Tr.t("model.bad_axis", owner, v));
        }
        return i;
    }

    /** {@code x/y/z|x/y/z…} (also {@code x,y,z;…} when given as an action argument). */
    public static List<double[]> points(String owner, String text) {
        List<double[]> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        String[] parts = text.contains("|") || text.contains("/") ? text.split("\\|") : text.split(";");
        for (String p : parts) {
            if (p.isBlank()) {
                continue;
            }
            String[] c = p.trim().split(p.contains("/") ? "/" : ",");
            if (c.length != 3) {
                throw new IllegalArgumentException(Tr.t("model.bad_point", owner, p.trim()));
            }
            try {
                out.add(new double[] { Double.parseDouble(c[0].trim()), Double.parseDouble(c[1].trim()), Double.parseDouble(c[2].trim()) });
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(Tr.t("model.bad_point", owner, p.trim()));
            }
        }
        return out;
    }

    public Map<String, String> asMap() {
        return java.util.Collections.unmodifiableMap(map);
    }
}
