package dev.seraphicness.linkbuilder.mod.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** The arguments of every server action, from the list made out of the server's code (the same one the AI gets). */
final class ActionDocs {

    private static JsonObject all;

    private ActionDocs() {
    }

    private static JsonObject all() {
        if (all == null) {
            try (var in = ActionDocs.class.getResourceAsStream("/assets/linkbuilder/mcp/actions.json")) {
                all = in == null ? new JsonObject() : JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                all = new JsonObject();
            }
        }
        return all;
    }

    /** Argument name → {type, default}. */
    static Map<String, String[]> args(String action) {
        Map<String, String[]> out = new LinkedHashMap<>();
        JsonElement a = all().get(action);
        if (a == null || !a.isJsonObject() || !a.getAsJsonObject().has("args")) {
            return out;
        }
        for (var e : a.getAsJsonObject().getAsJsonObject("args").entrySet()) {
            JsonObject o = e.getValue().getAsJsonObject();
            out.put(e.getKey(), new String[] { o.has("type") ? o.get("type").getAsString() : "string", o.has("default") ? o.get("default").getAsString() : null });
        }
        return out;
    }
}
