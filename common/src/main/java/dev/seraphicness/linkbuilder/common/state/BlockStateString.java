package dev.seraphicness.linkbuilder.common.state;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * A block state written as text: {@code namespace:id[key=value,...]}.
 *
 * <p>This is the one representation both sides agree on. Vanilla states use vanilla ids;
 * CraftEngine states use their CraftEngine ids ({@code default:palm_log[axis=y]}). The server
 * is the only party that turns text into a placeable state, so a client can never forge a
 * state the server does not know.
 */
public record BlockStateString(String id, Map<String, String> properties) {

    public BlockStateString {
        properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
    }

    public static BlockStateString parse(String text) {
        String s = text.trim();
        int bracket = s.indexOf('[');
        String id = bracket < 0 ? s : s.substring(0, bracket);
        Map<String, String> props = new LinkedHashMap<>();
        if (bracket >= 0) {
            int end = s.lastIndexOf(']');
            String body = s.substring(bracket + 1, end < 0 ? s.length() : end);
            for (String part : body.split(",")) {
                int eq = part.indexOf('=');
                if (eq > 0) {
                    props.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
                }
            }
        }
        if (!id.contains(":")) {
            id = "minecraft:" + id;
        }
        return new BlockStateString(id, props);
    }

    public BlockStateString with(String key, String value) {
        Map<String, String> p = new LinkedHashMap<>(properties);
        p.put(key, value);
        return new BlockStateString(id, p);
    }

    public BlockStateString withProperties(Map<String, String> props) {
        return new BlockStateString(id, props);
    }

    public boolean isMinecraft() {
        return id.startsWith("minecraft:");
    }

    @Override
    public String toString() {
        if (properties.isEmpty()) {
            return id;
        }
        StringJoiner j = new StringJoiner(",", id + "[", "]");
        properties.forEach((k, v) -> j.add(k + "=" + v));
        return j.toString();
    }
}
