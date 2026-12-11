package dev.seraphicness.linkbuilder.mod.mcp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.state.Prefs;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.concurrent.Executors;

/**
 * A Model Context Protocol server inside the mod (Streamable HTTP, JSON answers), so AI clients such as Claude Code
 * can look at the world and build with the same actions as the editor.
 *
 * <p>Off until turned on in the settings. It listens on 127.0.0.1 only, wants the token as
 * {@code Authorization: Bearer …} and refuses pages from other sites (the {@code Origin} check), so nothing but
 * programs on this PC that know the token can use it. Every edit goes through the server plugin with the player's
 * own permissions and lands in the undo history.
 */
public final class McpServer {

    public static final String PROTOCOL = "2025-06-18";
    private static final Gson GSON = new Gson();
    private static HttpServer server;
    private static int runningPort;

    private McpServer() {
    }

    public static boolean running() {
        return server != null;
    }

    public static int port() {
        return runningPort;
    }

    /** The token, made on first use. */
    public static String token() {
        Prefs.Theme t = Prefs.get().theme;
        if (t.mcpToken == null || t.mcpToken.length() < 32) {
            newToken();
        }
        return t.mcpToken;
    }

    public static void newToken() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        Prefs.get().theme.mcpToken = HexFormat.of().formatHex(b);
        Prefs.get().save();
    }

    public static String url() {
        return "http://127.0.0.1:" + Prefs.get().theme.mcpPort + "/mcp";
    }

    /** The command that adds this server to Claude Code. */
    public static String claudeCommand() {
        return "claude mcp add --transport http linkbuilder " + url() + " --header \"Authorization: Bearer " + token() + "\"";
    }

    /** Starts, stops or moves the server to follow the settings. Returns an error text or {@code null}. */
    public static synchronized String sync() {
        Prefs.Theme t = Prefs.get().theme;
        if (server != null && (!t.mcpEnabled || runningPort != t.mcpPort)) {
            server.stop(0);
            server = null;
            runningPort = 0;
        }
        if (server == null && t.mcpEnabled) {
            try {
                HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), t.mcpPort), 16);
                s.createContext("/mcp", McpServer::handle);
                s.setExecutor(Executors.newFixedThreadPool(4, r -> {
                    Thread th = new Thread(r, "LinkBuilder MCP");
                    th.setDaemon(true);
                    return th;
                }));
                s.start();
                server = s;
                runningPort = t.mcpPort;
                token();
                LinkBuilderClient.LOGGER.info("LinkBuilder MCP server on {}", url());
            } catch (IOException | RuntimeException e) {
                LinkBuilderClient.LOGGER.warn("LinkBuilder MCP server could not start", e);
                return e.getMessage();
            }
        }
        return null;
    }

    private static void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String origin = ex.getRequestHeaders().getFirst("Origin");
            if (origin != null && !local(origin)) {
                send(ex, 403, null);
                return;
            }
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            byte[] want = ("Bearer " + token()).getBytes(StandardCharsets.UTF_8);
            if (auth == null || !MessageDigest.isEqual(auth.trim().getBytes(StandardCharsets.UTF_8), want)) {
                send(ex, 401, null);
                return;
            }
            if (ex.getRequestMethod().equals("GET")) {
                send(ex, 405, null); // no server-sent stream: every answer comes with its request
                return;
            }
            if (ex.getRequestMethod().equals("DELETE")) {
                send(ex, 200, null);
                return;
            }
            if (!ex.getRequestMethod().equals("POST")) {
                send(ex, 405, null);
                return;
            }
            JsonElement body;
            try (InputStream in = ex.getRequestBody()) {
                byte[] b = in.readNBytes(4 * 1024 * 1024);
                body = JsonParser.parseString(new String(b, StandardCharsets.UTF_8));
            } catch (RuntimeException e) {
                send(ex, 400, error(null, -32700, "Parse error"));
                return;
            }
            if (body.isJsonArray()) {
                JsonArray out = new JsonArray();
                for (JsonElement m : body.getAsJsonArray()) {
                    JsonObject r = message(m.getAsJsonObject());
                    if (r != null) {
                        out.add(r);
                    }
                }
                send(ex, out.isEmpty() ? 202 : 200, out.isEmpty() ? null : out);
            } else {
                JsonObject r = message(body.getAsJsonObject());
                send(ex, r == null ? 202 : 200, r);
            }
        } catch (RuntimeException e) {
            LinkBuilderClient.LOGGER.warn("MCP request failed", e);
        }
    }

    private static boolean local(String origin) {
        try {
            String host = URI.create(origin).getHost();
            return host != null && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Answers one JSON-RPC message; {@code null} for notifications. */
    static JsonObject message(JsonObject m) {
        JsonElement id = m.get("id");
        String method = m.has("method") ? m.get("method").getAsString() : "";
        if (id == null || id.isJsonNull()) {
            return null;
        }
        JsonObject params = m.has("params") && m.get("params").isJsonObject() ? m.getAsJsonObject("params") : new JsonObject();
        try {
            JsonObject result = switch (method) {
                case "initialize" -> initialize(params);
                case "ping" -> new JsonObject();
                case "tools/list" -> {
                    JsonObject o = new JsonObject();
                    o.add("tools", McpTools.list());
                    yield o;
                }
                case "tools/call" -> McpTools.call(params.get("name").getAsString(),
                        params.has("arguments") && params.get("arguments").isJsonObject() ? params.getAsJsonObject("arguments") : new JsonObject());
                case "resources/list" -> {
                    JsonObject o = new JsonObject();
                    o.add("resources", new JsonArray());
                    yield o;
                }
                case "prompts/list" -> {
                    JsonObject o = new JsonObject();
                    o.add("prompts", new JsonArray());
                    yield o;
                }
                default -> null;
            };
            if (result == null) {
                return error(id, -32601, "Method not found: " + method);
            }
            JsonObject r = new JsonObject();
            r.addProperty("jsonrpc", "2.0");
            r.add("id", id);
            r.add("result", result);
            return r;
        } catch (RuntimeException e) {
            return error(id, -32602, String.valueOf(e.getMessage()));
        }
    }

    private static JsonObject initialize(JsonObject params) {
        JsonObject o = new JsonObject();
        String asked = params.has("protocolVersion") ? params.get("protocolVersion").getAsString() : PROTOCOL;
        o.addProperty("protocolVersion", asked.compareTo("2025-03-26") >= 0 && asked.compareTo(PROTOCOL) <= 0 ? asked : PROTOCOL);
        JsonObject caps = new JsonObject();
        caps.add("tools", new JsonObject());
        o.add("capabilities", caps);
        JsonObject info = new JsonObject();
        info.addProperty("name", "linkbuilder");
        info.addProperty("version", LinkBuilderClient.version());
        o.add("serverInfo", info);
        o.addProperty("instructions", McpTools.INSTRUCTIONS);
        return o;
    }

    private static JsonObject error(JsonElement id, int code, String text) {
        JsonObject r = new JsonObject();
        r.addProperty("jsonrpc", "2.0");
        r.add("id", id);
        JsonObject e = new JsonObject();
        e.addProperty("code", code);
        e.addProperty("message", text);
        r.add("error", e);
        return r;
    }

    private static void send(HttpExchange ex, int code, JsonElement body) throws IOException {
        if (body == null) {
            ex.sendResponseHeaders(code, -1);
            return;
        }
        byte[] b = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, b.length);
        ex.getResponseBody().write(b);
    }
}
