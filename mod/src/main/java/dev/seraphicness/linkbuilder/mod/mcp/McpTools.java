package dev.seraphicness.linkbuilder.mod.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.protocol.S2C;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** The tools the MCP server offers. Each runs its game work on the client thread. */
public final class McpTools {

    static final String INSTRUCTIONS = """
            LinkBuilder is a world editor for Minecraft (Paper server plugin + this client mod), with full CraftEngine block and furniture support.
            Every edit is done by the server with the player's permissions and can be undone (run_action undo / redo, count=n).
            Coordinates are block coordinates. Most region actions work on the current selection, or on area=x1,y1,z1,x2,y2,z2.
            Patterns: a block state ("minecraft:oak_stairs[facing=east]"), a CraftEngine id ("default:palm_log"), or weighted lists ("50%stone,30%andesite,20%cobblestone").
            Masks use the same block syntax, with "!" for not and "#tag" for block tags.
            Useful actions (run_action, args as strings):
              set pattern | replace from,to | walls pattern | outline pattern | hollow thickness | fill_air pattern
              shape x,y,z,type(sphere|cylinder|cuboid|cone|pyramid|torus|…),rx,ry,rz,pattern,thickness(0=solid),yaw,pitch,roll
              path type(smooth|straight|…),points="x,y,z;x,y,z;…",radius,pattern
              text x,y,z,text,pattern,size  |  copy  |  paste x,y,z (air=true to paste air)  |  stack count,direction  |  move by
              smooth / melt / weld with bx,by,bz,radius (a brush stroke at a point)  |  analyze  |  count mask
              undo / redo count  |  teleport x,y,z,yaw,pitch  |  place_block x,y,z,block  |  break_block x,y,z
            Call describe_action (no name) for every action by category, or describe_action with a name for its arguments and defaults.
            Use run_batch to run many actions in one call (stops at the first failure unless stop_on_error=false). Look before and after with read_blocks or screenshot.
            Show an edit without doing it with preview (the player sees the real blocks only on their screen), then run it with run_action.
            """;

    /** Answers to requests, by request number. */
    private static final Map<Integer, CompletableFuture<S2C.ActionResult>> WAITING = new ConcurrentHashMap<>();
    /** What the preview tool keeps showing. */
    private static volatile String previewAction;
    private static volatile ActionArgs previewArgs;

    private McpTools() {
    }

    /** Called by the client state for every action result. */
    public static void result(S2C.ActionResult r) {
        CompletableFuture<S2C.ActionResult> f = WAITING.remove(r.requestId());
        if (f != null) {
            f.complete(r);
        }
    }

    /** Called every client tick: keeps the preview the AI asked for on screen. */
    public static void tick() {
        String a = previewAction;
        if (a != null) {
            Ghosts.show(a, previewArgs);
        }
    }

    // ----------------------------------------------------------------------- schema

    static JsonArray list() {
        JsonArray tools = new JsonArray();
        tools.add(tool("get_state", "Where the player is and looks, the selection, the chosen pattern and mask, the clipboard, the undo history size and whether the server has the plugin.",
                obj(), true));
        tools.add(tool("list_actions", "Every editing action this player may run on this server.", obj(), true));
        tools.add(tool("run_action", "Runs one LinkBuilder action on the server and waits for its result (up to 120 s). Edits land in the undo history.",
                obj("action", prop("string", "Action name, e.g. set, replace, shape, paste, undo"),
                        "args", propObj("Action arguments; values are given as strings (numbers and booleans are turned into strings)")).required("action"), false));
        tools.add(tool("describe_action", "Without a name: every action this player may use, by category, with its argument names. With a name: that action's arguments, types, defaults and which are required.",
                obj("action", prop("string", "Action name; leave out for the overview")), true));
        JsonObject steps = prop("array", "The actions, in order");
        steps.add("items", obj("action", prop("string", null), "args", propObj(null)).required("action").json);
        tools.add(tool("run_batch", "Runs several actions one after another (at most 200) and reports each result. Each is its own undo step.",
                obj("steps", steps, "stop_on_error", prop("boolean", "Stop at the first failure (default true)")).required("steps"), false));
        tools.add(tool("preview", "Shows what an action would do with real blocks on the player's screen only, without changing the world. It stays until preview is called with no action.",
                obj("action", prop("string", "Action to preview; leave out to remove the preview"),
                        "args", propObj("Action arguments, as for run_action")), false));
        tools.add(tool("set_selection", "Selects the box between two corners, or clears the selection with clear=true.",
                obj("x1", prop("integer", null), "y1", prop("integer", null), "z1", prop("integer", null),
                        "x2", prop("integer", null), "y2", prop("integer", null), "z2", prop("integer", null),
                        "clear", prop("boolean", "Clear the selection instead")), false));
        tools.add(tool("read_blocks", "Reads the blocks of a box (or of the selection when no corners are given) exactly as the server has them, CraftEngine blocks and furniture included. "
                        + "Answers a palette and the cells layer by layer (y from bottom), each layer as rows along z, each row as palette numbers along x. At most 65,536 cells.",
                obj("x1", prop("integer", null), "y1", prop("integer", null), "z1", prop("integer", null),
                        "x2", prop("integer", null), "y2", prop("integer", null), "z2", prop("integer", null)), true));
        tools.add(tool("search_blocks", "Finds block and furniture ids by name or id: vanilla blocks and this server's CraftEngine blocks and furniture.",
                obj("query", prop("string", "Part of an id or a name"), "limit", prop("integer", "Most results, default 40")).required("query"), true));
        tools.add(tool("get_listing", "The last list the server sent of a kind, e.g. history, analyze, blueprints, schematics, displays, markers, snapshots, features.",
                obj("kind", prop("string", "Listing kind")).required("kind"), true));
        tools.add(tool("screenshot", "A picture of the player's screen right now (PNG).",
                obj("scale", prop("integer", "Shrink by this factor (1-4), default 2")), true));
        return tools;
    }

    private static JsonObject tool(String name, String description, Schema input, boolean readOnly) {
        JsonObject t = new JsonObject();
        t.addProperty("name", name);
        t.addProperty("description", description);
        t.add("inputSchema", input.json);
        JsonObject ann = new JsonObject();
        ann.addProperty("readOnlyHint", readOnly);
        ann.addProperty("destructiveHint", !readOnly && name.equals("run_action"));
        ann.addProperty("openWorldHint", false);
        t.add("annotations", ann);
        return t;
    }

    private record Schema(JsonObject json) {
        Schema required(String... names) {
            JsonArray a = new JsonArray();
            for (String n : names) {
                a.add(n);
            }
            json.add("required", a);
            return this;
        }
    }

    private static Schema obj(Object... pairs) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "object");
        JsonObject props = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2) {
            props.add((String) pairs[i], (JsonObject) pairs[i + 1]);
        }
        o.add("properties", props);
        return new Schema(o);
    }

    private static JsonObject prop(String type, String description) {
        JsonObject p = new JsonObject();
        p.addProperty("type", type);
        if (description != null) {
            p.addProperty("description", description);
        }
        return p;
    }

    private static JsonObject propObj(String description) {
        JsonObject p = prop("object", description);
        p.add("additionalProperties", new JsonObject());
        return p;
    }

    // ----------------------------------------------------------------------- calls

    static JsonObject call(String name, JsonObject a) {
        try {
            return switch (name) {
                case "get_state" -> text(onClient(McpTools::state));
                case "list_actions" -> text(onClient(() -> {
                    need();
                    return String.join(", ", ClientState.get().allowedActions.stream().sorted().toList());
                }));
                case "run_action" -> runAction(str(a, "action"), args(a.get("args")));
                case "describe_action" -> text(describe(a.has("action") && !a.get("action").isJsonNull() ? a.get("action").getAsString() : null));
                case "run_batch" -> batch(a);
                case "preview" -> preview(a);
                case "set_selection" -> selection(a);
                case "read_blocks" -> readBlocks(a);
                case "search_blocks" -> text(search(str(a, "query"), a.has("limit") ? a.get("limit").getAsInt() : 40));
                case "get_listing" -> text(onClient(() -> listing(ClientState.get().listing(str(a, "kind")))));
                case "screenshot" -> screenshot(a.has("scale") ? a.get("scale").getAsInt() : 2);
                default -> throw new IllegalArgumentException("Unknown tool: " + name);
            };
        } catch (Failure e) {
            return fail(e.getMessage());
        } catch (RuntimeException e) {
            return fail(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** A failure the AI should read as a tool error. */
    private static final class Failure extends RuntimeException {
        Failure(String m) {
            super(m);
        }
    }

    private static void need() {
        ClientState s = ClientState.get();
        if (Minecraft.getInstance().player == null) {
            throw new Failure("The player is not in a world.");
        }
        if (!s.accepted) {
            throw new Failure("This server has no LinkBuilder plugin, or it has not answered yet.");
        }
    }

    private static <T> T onClient(Supplier<T> work) {
        try {
            return Minecraft.getInstance().submit(work).get(10, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new Failure(String.valueOf(e.getCause()));
        } catch (java.util.concurrent.TimeoutException e) {
            throw new Failure("The game did not answer in time.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure("Interrupted.");
        }
    }

    private static String str(JsonObject a, String key) {
        if (!a.has(key) || a.get(key).isJsonNull()) {
            throw new Failure("Missing argument: " + key);
        }
        return a.get(key).getAsString();
    }

    private static ActionArgs args(JsonElement e) {
        ActionArgs args = ActionArgs.create();
        if (e != null && e.isJsonObject()) {
            for (Map.Entry<String, JsonElement> kv : e.getAsJsonObject().entrySet()) {
                JsonElement v = kv.getValue();
                if (v.isJsonNull()) {
                    continue;
                }
                args.put(kv.getKey(), v.isJsonPrimitive() ? v.getAsJsonPrimitive().getAsString() : v.toString());
            }
        } else if (e != null && e.isJsonPrimitive()) { // some clients send the object as JSON text
            return args(JsonParser.parseString(e.getAsString()));
        }
        return args;
    }

    /** Sends an action and waits for its answer. */
    private static S2C.ActionResult send(String action, ActionArgs args, int seconds) {
        CompletableFuture<S2C.ActionResult> answer = new CompletableFuture<>();
        int id = onClient(() -> {
            need();
            ClientState s = ClientState.get();
            if (!s.can(action)) {
                throw new Failure("No such action, or this player may not use it: " + action + " (see list_actions)");
            }
            int n = s.action(action, args);
            if (n >= 0) {
                WAITING.put(n, answer);
            }
            return n;
        });
        if (id < 0) {
            throw new Failure("The action was not sent (too long, or the editor is only previewing).");
        }
        try {
            return answer.get(seconds, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            WAITING.remove(id);
            throw new Failure("No answer from the server within " + seconds + " s; the action may still be running.");
        } catch (Exception e) {
            throw new Failure(String.valueOf(e.getMessage()));
        }
    }

    private static JsonObject runAction(String action, ActionArgs args) {
        S2C.ActionResult r = send(action, args, 120);
        String msg = (r.success() ? "OK" : "FAILED") + (r.affected() != 0 ? " (" + r.affected() + " changed)" : "") + ": " + r.message();
        return r.success() ? text(msg) : fail(msg);
    }

    private static JsonObject docs;

    private static synchronized JsonObject docs() {
        if (docs == null) {
            try (var in = McpTools.class.getResourceAsStream("/assets/linkbuilder/mcp/actions.json")) {
                docs = in == null ? new JsonObject() : JsonParser.parseString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (java.io.IOException e) {
                docs = new JsonObject();
            }
        }
        return docs;
    }

    /** Values some arguments take. */
    private static String values(String action, String arg) {
        if (arg.equals("type") && (action.equals("shape") || action.equals("point_shape"))) {
            return String.join("|", java.util.Arrays.stream(dev.seraphicness.linkbuilder.common.shape.ShapeType.values()).map(dev.seraphicness.linkbuilder.common.shape.ShapeType::id).toList());
        }
        if (arg.equals("type") && action.equals("path")) {
            return String.join("|", java.util.Arrays.stream(dev.seraphicness.linkbuilder.common.path.PathType.values()).map(p -> p.name().toLowerCase(Locale.ROOT)).toList());
        }
        if (arg.equals("brush_shape")) {
            return "sphere|cube|cylinder|…";
        }
        if (arg.equals("pattern") || arg.equals("to") || arg.equals("block")) {
            return "block pattern, e.g. minecraft:stone or 60%stone,40%andesite or a CraftEngine id";
        }
        if (arg.equals("mask") || arg.equals("from")) {
            return "block mask, e.g. minecraft:grass_block or !#air";
        }
        return null;
    }

    private static String describe(String action) {
        List<String> allowed = onClient(() -> {
            need();
            return List.copyOf(ClientState.get().allowedActions);
        });
        JsonObject all = docs();
        if (action == null) {
            Map<String, List<String>> byCat = new java.util.TreeMap<>();
            for (String name : allowed.stream().sorted().toList()) {
                JsonObject d = all.has(name) ? all.getAsJsonObject(name) : null;
                String cat = d == null ? "other" : d.get("category").getAsString();
                String args = d == null ? "" : String.join(",", d.getAsJsonObject("args").keySet());
                byCat.computeIfAbsent(cat, k -> new ArrayList<>()).add(name + (args.isEmpty() ? "" : "(" + args + ")"));
            }
            StringBuilder sb = new StringBuilder("Actions this player may use, by category (argument names in brackets):\n");
            byCat.forEach((cat, list) -> sb.append("\n[").append(cat).append("]\n  ").append(String.join("\n  ", list)).append('\n'));
            return sb.toString();
        }
        if (!all.has(action)) {
            return allowed.contains(action) ? action + ": no argument list is known." : "Unknown action: " + action + ". Call describe_action without a name for the list.";
        }
        JsonObject d = all.getAsJsonObject(action);
        StringBuilder sb = new StringBuilder(action + " (" + d.get("category").getAsString() + ")" + (allowed.contains(action) ? "" : " — this player may NOT use it") + "\n");
        for (Map.Entry<String, JsonElement> e : d.getAsJsonObject("args").entrySet()) {
            JsonObject p = e.getValue().getAsJsonObject();
            sb.append("  ").append(e.getKey()).append(": ").append(p.get("type").getAsString());
            if (p.has("required") && p.get("required").getAsBoolean()) {
                sb.append(", required");
            } else if (p.has("default")) {
                sb.append(", default ").append(p.get("default").getAsString().isEmpty() ? "none" : p.get("default").getAsString());
            }
            if (p.has("about")) {
                sb.append(" — ").append(p.get("about").getAsString());
            }
            String v = values(action, e.getKey());
            if (v != null) {
                sb.append(" — ").append(v);
            }
            sb.append('\n');
        }
        sb.append("Values are given as strings. Booleans: true/false.");
        return sb.toString();
    }

    private static JsonObject batch(JsonObject a) {
        if (!a.has("steps") || !a.get("steps").isJsonArray()) {
            throw new Failure("steps must be a list of {action, args}");
        }
        JsonArray steps = a.getAsJsonArray("steps");
        if (steps.size() > 200) {
            throw new Failure("At most 200 steps at once.");
        }
        boolean stop = !a.has("stop_on_error") || a.get("stop_on_error").getAsBoolean();
        StringBuilder sb = new StringBuilder();
        int ok = 0, failed = 0;
        for (int i = 0; i < steps.size(); i++) {
            JsonObject st = steps.get(i).getAsJsonObject();
            String action = st.has("action") ? st.get("action").getAsString() : "?";
            String line;
            boolean good;
            try {
                S2C.ActionResult r = send(action, args(st.get("args")), 120);
                good = r.success();
                line = (good ? "OK" : "FAILED") + (r.affected() != 0 ? " (" + r.affected() + ")" : "") + ": " + r.message();
            } catch (Failure e) {
                good = false;
                line = "FAILED: " + e.getMessage();
            }
            sb.append(i + 1).append(". ").append(action).append(" — ").append(line).append('\n');
            if (good) {
                ok++;
            } else {
                failed++;
                if (stop) {
                    sb.append("Stopped here; ").append(steps.size() - i - 1).append(" steps were not run.\n");
                    break;
                }
            }
        }
        sb.insert(0, ok + " succeeded, " + failed + " failed.\n");
        return failed > 0 && stop ? fail(sb.toString()) : text(sb.toString());
    }

    private static JsonObject preview(JsonObject a) {
        if (!a.has("action") || a.get("action").isJsonNull() || a.get("action").getAsString().isBlank()) {
            previewAction = null;
            return text("The preview is removed.");
        }
        String action = a.get("action").getAsString();
        ActionArgs args = args(a.get("args"));
        onClient(() -> {
            need();
            if (!ClientState.get().can(action)) {
                throw new Failure("No such action, or this player may not use it: " + action);
            }
            return true;
        });
        previewArgs = ClientState.get().seeded(args);
        previewAction = action;
        // Wait until the server has worked it out, so a screenshot right after shows it.
        long until = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < until) {
            if (onClient(Ghosts::ready)) {
                Ghosts.Layer l = onClient(Ghosts::layer);
                return text(l.tooMany() ? "Too many blocks to show them all; only the outline is shown." : "Shown on the player's screen: " + l.count() + " changed blocks. Run it with run_action, or call preview with no action to remove it.");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return text("The preview was asked for but is not ready yet (large edits take longer).");
    }

    private static JsonObject selection(JsonObject a) {
        if (a.has("clear") && a.get("clear").getAsBoolean()) {
            onClient(() -> {
                need();
                ClientState.get().clearSelection();
                return true;
            });
            return text("The selection is cleared.");
        }
        BlockPos p1 = new BlockPos(a.get("x1").getAsInt(), a.get("y1").getAsInt(), a.get("z1").getAsInt());
        BlockPos p2 = new BlockPos(a.get("x2").getAsInt(), a.get("y2").getAsInt(), a.get("z2").getAsInt());
        return text(onClient(() -> {
            need();
            ClientState s = ClientState.get();
            s.selectionType("cuboid");
            s.setPos(1, p1);
            s.setPos(2, p2);
            Box b = s.selection();
            return "Selected " + box(b) + " (" + b.sizeX() + "×" + b.sizeY() + "×" + b.sizeZ() + " = " + b.volume() + " blocks).";
        }));
    }

    private static JsonObject readBlocks(JsonObject a) {
        ActionArgs args = ActionArgs.create();
        if (a.has("x1")) {
            args.put("area", a.get("x1").getAsInt() + "," + a.get("y1").getAsInt() + "," + a.get("z1").getAsInt() + ","
                    + a.get("x2").getAsInt() + "," + a.get("y2").getAsInt() + "," + a.get("z2").getAsInt());
        }
        S2C.ActionResult r = send("read_blocks", args, 60);
        if (!r.success()) {
            return fail(r.message());
        }
        Map<String, String> row = onClient(() -> {
            List<Map<String, String>> l = ClientState.get().listing("blocks");
            return l.isEmpty() ? Map.<String, String>of() : l.getFirst();
        });
        if (row.isEmpty()) {
            return fail("The server sent no blocks.");
        }
        String[] size = row.get("size").split(",");
        int sx = Integer.parseInt(size[0]), sy = Integer.parseInt(size[1]), sz = Integer.parseInt(size[2]);
        String[] min = row.get("min").split(",");
        String[] palette = row.get("palette").split("\n");
        byte[] data = Base64.getDecoder().decode(row.get("data"));
        StringBuilder out = new StringBuilder();
        out.append("min ").append(String.join(",", min)).append("  size ").append(sx).append("x").append(sy).append("x").append(sz).append('\n');
        out.append("palette:\n");
        for (int i = 0; i < palette.length; i++) {
            out.append("  ").append(i).append(" = ").append(palette[i]).append('\n');
        }
        int at = 0;
        int baseY = Integer.parseInt(min[1]);
        for (int y = 0; y < sy; y++) {
            out.append("y=").append(baseY + y).append(" (rows z=").append(min[2]).append("..").append(Integer.parseInt(min[2]) + sz - 1)
                    .append(", columns x=").append(min[0]).append("..").append(Integer.parseInt(min[0]) + sx - 1).append(")\n");
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    int v = 0, shift = 0, b;
                    do {
                        b = data[at++];
                        v |= (b & 0x7F) << shift;
                        shift += 7;
                    } while ((b & 0x80) != 0);
                    if (x > 0) {
                        out.append(' ');
                    }
                    out.append(v);
                }
                out.append('\n');
            }
        }
        String furniture = row.getOrDefault("furniture", "");
        if (!furniture.isBlank()) {
            out.append("furniture (id@x,y,z,yaw):\n");
            for (String f : furniture.split(";")) {
                out.append("  ").append(f).append('\n');
            }
        }
        return text(out.toString());
    }

    private static String search(String query, int limit) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        int max = Math.clamp(limit, 1, 500);
        List<String> found = onClient(() -> {
            List<String> out = new ArrayList<>();
            for (PaletteEntry e : ClientState.get().palette) {
                if (out.size() < max && (e.id().toLowerCase(Locale.ROOT).contains(q) || e.displayName().toLowerCase(Locale.ROOT).contains(q))) {
                    out.add((e.kind() == PaletteEntry.FURNITURE ? "CraftEngine furniture " : "CraftEngine block ") + e.id() + "  \"" + plain(e.displayName()) + "\"");
                }
            }
            for (Block b : BuiltInRegistries.BLOCK) {
                if (out.size() >= max) {
                    break;
                }
                String id = BuiltInRegistries.BLOCK.getKey(b).toString();
                String shown = b.getName().getString();
                if (id.contains(q) || shown.toLowerCase(Locale.ROOT).contains(q)) {
                    out.add(id + "  \"" + shown + "\"");
                }
            }
            return out;
        });
        return found.isEmpty() ? "Nothing found for \"" + query + "\"." : String.join("\n", found);
    }

    private static String plain(String name) {
        return ClientState.displayName(name).getString();
    }

    private static String state() {
        Minecraft mc = Minecraft.getInstance();
        ClientState s = ClientState.get();
        Map<String, Object> o = new LinkedHashMap<>();
        if (mc.player == null || mc.level == null) {
            return "The player is not in a world.";
        }
        o.put("plugin", s.accepted ? "connected" : "missing");
        o.put("world", mc.level.dimension().identifier().toString());
        o.put("position", String.format(Locale.ROOT, "%.2f, %.2f, %.2f", mc.player.getX(), mc.player.getY(), mc.player.getZ()));
        o.put("block", mc.player.blockPosition().getX() + ", " + mc.player.blockPosition().getY() + ", " + mc.player.blockPosition().getZ());
        o.put("look", String.format(Locale.ROOT, "yaw %.1f, pitch %.1f (facing %s)", mc.player.getYRot(), mc.player.getXRot(), mc.player.getDirection().getName()));
        if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult h && h.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
            o.put("looking at", h.getBlockPos().getX() + ", " + h.getBlockPos().getY() + ", " + h.getBlockPos().getZ() + " (as this client sees it: "
                    + mc.level.getBlockState(h.getBlockPos()).toString().replace("Block{", "").replace("}", "") + "; read_blocks gives the server's real block)");
        }
        Box b = s.selection();
        o.put("selection", b == null ? "none" : box(b) + " (" + b.sizeX() + "x" + b.sizeY() + "x" + b.sizeZ() + ", " + s.selType + ")");
        o.put("tool", s.tool.name().toLowerCase(Locale.ROOT));
        o.put("pattern", s.pattern);
        o.put("mask", s.mask.isBlank() ? "none" : s.mask);
        o.put("clipboard", s.clipboard == null ? "empty" : s.clipboard.size().x() + "x" + s.clipboard.size().y() + "x" + s.clipboard.size().z()
                + ", " + s.clipboard.blockCount() + " blocks, " + s.clipboard.furnitureCount() + " furniture");
        o.put("undo", s.undoCount + " steps" + (s.undoLabels.isEmpty() ? "" : ", last: " + s.undoLabels.getFirst()));
        o.put("redo", s.redoCount + " steps");
        o.put("actions allowed", s.allowedActions.size());
        o.put("preview", previewAction == null ? "none" : previewAction);
        StringBuilder sb = new StringBuilder();
        o.forEach((k, v) -> sb.append(k).append(": ").append(v).append('\n'));
        return sb.toString();
    }

    private static String box(Box b) {
        return b.min().x() + "," + b.min().y() + "," + b.min().z() + " to " + b.max().x() + "," + b.max().y() + "," + b.max().z();
    }

    private static String listing(List<Map<String, String>> rows) {
        if (rows.isEmpty()) {
            return "Nothing listed yet. Run the action that lists it first (e.g. history, blueprint_list, analyze).";
        }
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> r : rows.subList(0, Math.min(rows.size(), 500))) {
            r.forEach((k, v) -> sb.append(k).append('=').append(v.length() > 300 ? v.substring(0, 300) + "…" : v).append("  "));
            sb.append('\n');
        }
        if (rows.size() > 500) {
            sb.append("… ").append(rows.size() - 500).append(" more\n");
        }
        return sb.toString();
    }

    private static JsonObject screenshot(int scale) {
        Minecraft mc = Minecraft.getInstance();
        CompletableFuture<byte[]> png = new CompletableFuture<>();
        int down = Math.clamp(scale, 1, 4);
        mc.execute(() -> Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), down, image -> {
            try (image) {
                Path tmp = Files.createTempFile("linkbuilder-mcp", ".png");
                try {
                    image.writeToFile(tmp);
                    png.complete(Files.readAllBytes(tmp));
                } finally {
                    Files.deleteIfExists(tmp);
                }
            } catch (Exception e) {
                png.completeExceptionally(e);
            }
        }));
        try {
            byte[] b = png.get(15, TimeUnit.SECONDS);
            JsonObject r = new JsonObject();
            JsonArray content = new JsonArray();
            JsonObject img = new JsonObject();
            img.addProperty("type", "image");
            img.addProperty("data", Base64.getEncoder().encodeToString(b));
            img.addProperty("mimeType", "image/png");
            content.add(img);
            r.add("content", content);
            return r;
        } catch (Exception e) {
            throw new Failure("The screenshot failed: " + e.getMessage());
        }
    }

    static JsonObject text(String s) {
        JsonObject r = new JsonObject();
        JsonArray content = new JsonArray();
        JsonObject t = new JsonObject();
        t.addProperty("type", "text");
        t.addProperty("text", s);
        content.add(t);
        r.add("content", content);
        return r;
    }

    static JsonObject fail(String s) {
        JsonObject r = text(s);
        r.addProperty("isError", true);
        return r;
    }
}
