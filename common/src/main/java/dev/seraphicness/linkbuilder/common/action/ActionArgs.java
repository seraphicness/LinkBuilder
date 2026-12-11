package dev.seraphicness.linkbuilder.common.action;

import dev.seraphicness.linkbuilder.common.math.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed view over an action's string arguments; also a builder on the client side. */
public final class ActionArgs {

    private final Map<String, String> map;

    public ActionArgs(Map<String, String> map) {
        this.map = map;
    }

    public static ActionArgs create() {
        return new ActionArgs(new LinkedHashMap<>());
    }

    public Map<String, String> asMap() {
        return map;
    }

    public ActionArgs put(String key, Object value) {
        map.put(key, String.valueOf(value));
        return this;
    }

    public ActionArgs pos(BlockPos p) {
        return put("x", p.x()).put("y", p.y()).put("z", p.z());
    }

    public boolean has(String key) {
        return map.containsKey(key) && !map.get(key).isEmpty();
    }

    public String string(String key, String def) {
        String v = map.get(key);
        return v == null || v.isEmpty() ? def : v;
    }

    public String require(String key) {
        String v = map.get(key);
        if (v == null || v.isEmpty()) {
            throw new IllegalArgumentException("Missing argument '" + key + "'");
        }
        return v;
    }

    public int integer(String key, int def) {
        String v = map.get(key);
        if (v == null || v.isEmpty()) {
            return def;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Argument '" + key + "' is not an integer: " + v);
        }
    }

    public double decimal(String key, double def) {
        String v = map.get(key);
        if (v == null || v.isEmpty()) {
            return def;
        }
        try {
            double d = Double.parseDouble(v.trim());
            if (!Double.isFinite(d)) {
                throw new NumberFormatException();
            }
            return d;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Argument '" + key + "' is not a number: " + v);
        }
    }

    public boolean bool(String key, boolean def) {
        String v = map.get(key);
        return v == null || v.isEmpty() ? def : Boolean.parseBoolean(v.trim());
    }

    public BlockPos blockPos(BlockPos def) {
        if (!has("x") || !has("y") || !has("z")) {
            return def;
        }
        return new BlockPos(integer("x", 0), integer("y", 0), integer("z", 0));
    }

    /** {@code "x,y,z;x,y,z"} → list of {@code double[3]}. */
    public List<double[]> points(String key) {
        List<double[]> out = new ArrayList<>();
        for (String p : require(key).split(";")) {
            String[] c = p.split(",");
            if (c.length != 3) {
                throw new IllegalArgumentException("Bad point '" + p + "'");
            }
            out.add(new double[] { Double.parseDouble(c[0]), Double.parseDouble(c[1]), Double.parseDouble(c[2]) });
        }
        return out;
    }

    public static String formatPoints(List<double[]> points) {
        StringBuilder sb = new StringBuilder();
        for (double[] p : points) {
            if (!sb.isEmpty()) {
                sb.append(';');
            }
            sb.append(p[0]).append(',').append(p[1]).append(',').append(p[2]);
        }
        return sb.toString();
    }
}
