package dev.seraphicness.linkbuilder.mod.local;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.registries.BuiltInRegistries;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Writer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Singleplayer with LinkBuilder: the editing engine is a Paper plugin, so a singleplayer world is opened by a Paper
 * server this mod starts in the background, bound to 127.0.0.1, and the game joins it like any server.
 *
 * <p>Paper 26.3 keeps worlds in the same layout as singleplayer, so the world is used where it is. The game passes
 * its own UUID in the handshake (BungeeCord forwarding, see the handshake mixin), so the player's inventory and
 * position are the singleplayer ones. The server stops when the player leaves or the game exits.
 */
public final class LocalServer {

    public enum Stage { WAITING, DOWNLOADING, PREPARING, STARTING, READY, FAILED, STOPPED }

    private static final String API = "https://fill.papermc.io/v3/projects/paper/versions/";
    private static final Pattern PAPER_JAR = Pattern.compile("paper-(.+)-(\\d+)\\.jar");
    private static final int LOG_LINES = 300;

    private static volatile LocalServer current;

    public final String worldId, worldName;
    private final String gameMode;
    private final boolean hardcore;
    public final ConcurrentLinkedDeque<String> log = new ConcurrentLinkedDeque<>();
    private volatile Stage stage = Stage.WAITING;
    private volatile String status = "";
    private volatile String error;
    private volatile long got, total;
    private volatile Process process;
    private volatile int port;
    private volatile boolean cancelled, connected;
    /** The world's data is back where singleplayer reads it after the server stopped. */
    private volatile boolean cleaned;
    private final long started = System.currentTimeMillis();

    private LocalServer(String worldId, String worldName, String gameMode, boolean hardcore) {
        this.worldId = worldId;
        this.worldName = worldName;
        this.gameMode = gameMode;
        this.hardcore = hardcore;
    }

    // ---------------------------------------------------------------- state

    public static LocalServer current() {
        return current;
    }

    /** A local server is starting, running, or stopping and giving the world back to singleplayer. */
    public static boolean running() {
        LocalServer s = current;
        return s != null && s.process != null && (s.process.isAlive() || !s.cleaned);
    }

    public Stage stage() {
        return stage;
    }

    public String status() {
        return status;
    }

    public String error() {
        return error;
    }

    /** Download progress 0..1, or -1 when nothing is being downloaded. */
    public double progress() {
        return stage == Stage.DOWNLOADING && total > 0 ? Math.min(1, (double) got / total) : -1;
    }

    public long seconds() {
        return (System.currentTimeMillis() - started) / 1000;
    }

    public boolean finished() {
        return stage == Stage.FAILED || stage == Stage.STOPPED;
    }

    /** The folder the server runs in: Paper, its plugins and its settings, shared by every world. */
    public static Path folder() {
        return FabricLoader.getInstance().getGameDir().resolve("linkbuilder").resolve("local-server");
    }

    /** Namespaces of blocks and items other mods add: a Paper server does not know them and drops them. */
    public static List<String> modContent() {
        TreeSet<String> out = new TreeSet<>();
        for (var key : BuiltInRegistries.BLOCK.keySet()) {
            out.add(key.getNamespace());
        }
        for (var key : BuiltInRegistries.ITEM.keySet()) {
            out.add(key.getNamespace());
        }
        out.remove("minecraft");
        out.remove("linkbuilder");
        return new ArrayList<>(out);
    }

    // ---------------------------------------------------------------- start / stop

    /** Opens a singleplayer world through a local Paper server; the returned server reports its progress. */
    public static synchronized LocalServer start(String worldId, String worldName, String gameMode, boolean hardcore) {
        LocalServer old = current;
        LocalServer s = new LocalServer(worldId, worldName, gameMode, hardcore);
        current = s;
        Thread t = new Thread(() -> s.run(old), "LinkBuilder local server");
        t.setDaemon(true);
        t.start();
        return s;
    }

    /** Stops the server politely ("stop" saves the world), then forcefully after {@code waitMillis}. */
    public void stop(long waitMillis) {
        cancelled = true;
        Process p = process;
        if (p == null || !p.isAlive()) {
            return;
        }
        try {
            OutputStream in = p.getOutputStream();
            in.write("stop\n".getBytes(StandardCharsets.UTF_8));
            in.flush();
        } catch (IOException ignored) {
            // already closing
        }
        try {
            if (!p.waitFor(waitMillis, TimeUnit.MILLISECONDS)) {
                p.destroy();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Called as the game closes: give the server time to save. */
    public static void shutdown() {
        LocalServer s = current;
        if (s != null) {
            s.stop(25_000);
        }
    }

    private void run(LocalServer old) {
        try {
            if (old != null && old.process != null && (old.process.isAlive() || !old.cleaned)) {
                status = Lang.t("local.waiting_previous");
                old.stop(30_000);
                for (int i = 0; i < 100 && !old.cleaned; i++) {
                    Thread.sleep(100);
                }
            }
            Path dir = folder();
            Files.createDirectories(dir.resolve("plugins"));
            Path world = Minecraft.getInstance().getLevelSource().getBaseDir().resolve(worldId);
            waitUnlocked(world.resolve("session.lock"));
            check();
            Path paper = paper(dir);
            check();
            stage = Stage.PREPARING;
            status = Lang.t("local.preparing");
            plugin(dir);
            port = freePort();
            settings(dir, world);
            check();
            toPaper(world);
            launch(dir, paper, world);
        } catch (Cancelled c) {
            stage = Stage.STOPPED;
            status = Lang.t("local.cancelled");
        } catch (Exception e) {
            fail(e.getMessage() == null ? e.toString() : e.getMessage());
            LinkBuilderClient.LOGGER.warn("Local server failed", e);
        }
    }

    private static final class Cancelled extends RuntimeException {
    }

    private void check() {
        if (cancelled) {
            throw new Cancelled();
        }
    }

    private void fail(String why) {
        error = why;
        stage = Stage.FAILED;
        status = Lang.t("local.failed");
    }

    /** Singleplayer holds the world's lock until it has saved; Paper cannot open the world before that. */
    private void waitUnlocked(Path lock) throws IOException, InterruptedException {
        if (!Files.exists(lock)) {
            return;
        }
        status = Lang.t("local.waiting_world");
        // Leave the lock alone while this game's own singleplayer server is still saving the world.
        Minecraft mc = Minecraft.getInstance();
        for (int i = 0; i < 1800 && mc.getSingleplayerServer() != null; i++) {
            check();
            Thread.sleep(100);
        }
        for (int i = 0; i < 360; i++) {
            check();
            try (FileChannel ch = FileChannel.open(lock, StandardOpenOption.WRITE)) {
                FileLock l = ch.tryLock();
                if (l != null) {
                    l.release();
                    return;
                }
            } catch (OverlappingFileLockException | IOException busy) {
                // still held in this game
            }
            Thread.sleep(500);
        }
        throw new IOException(Lang.t("local.world_in_use"));
    }

    // ---------------------------------------------------------------- Paper

    /** The newest Paper build for this game version: checked once a day, downloaded when there is a newer one. */
    private Path paper(Path dir) throws IOException, InterruptedException {
        String version = SharedConstants.getCurrentVersion().name();
        Path have = null;
        int haveBuild = -1;
        try (var files = Files.list(dir)) {
            for (Path p : files.toList()) {
                Matcher m = PAPER_JAR.matcher(p.getFileName().toString());
                if (m.matches() && m.group(1).equals(version) && Integer.parseInt(m.group(2)) > haveBuild) {
                    have = p;
                    haveBuild = Integer.parseInt(m.group(2));
                }
            }
        }
        Path checked = dir.resolve("paper-checked.txt");
        boolean fresh = have != null && Files.exists(checked)
                && System.currentTimeMillis() - Files.getLastModifiedTime(checked).toMillis() < Duration.ofDays(1).toMillis();
        if (fresh) {
            return have;
        }
        status = Lang.t("local.checking_paper");
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
        JsonObject build;
        try {
            HttpResponse<String> r = http.send(request(API + version + "/builds/latest"), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 404) {
                throw new IOException(Lang.t("local.no_paper_for_version", version));
            }
            if (r.statusCode() != 200) {
                throw new IOException("HTTP " + r.statusCode());
            }
            build = JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (IOException e) {
            if (have != null) {
                return have; // offline: the one we have still works
            }
            throw new IOException(Lang.t("local.paper_download_failed", e.getMessage()), e);
        }
        int id = build.get("id").getAsInt();
        Files.writeString(checked, version + " " + id);
        if (have != null && haveBuild >= id) {
            return have;
        }
        JsonObject file = build.getAsJsonObject("downloads").getAsJsonObject("server:default");
        String url = file.get("url").getAsString();
        String sha = file.getAsJsonObject("checksums").get("sha256").getAsString();
        Path target = dir.resolve("paper-" + version + "-" + id + ".jar");
        Path tmp = dir.resolve(target.getFileName() + ".part");
        stage = Stage.DOWNLOADING;
        status = Lang.t("local.downloading_paper", id);
        total = file.has("size") ? file.get("size").getAsLong() : 0;
        got = 0;
        try {
            HttpResponse<InputStream> r = http.send(request(url), HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() != 200) {
                throw new IOException("HTTP " + r.statusCode());
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(tmp)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) {
                    check();
                    out.write(buf, 0, n);
                    digest.update(buf, 0, n);
                    got += n;
                }
            }
            if (!HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(sha)) {
                throw new IOException(Lang.t("local.paper_checksum"));
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            Files.deleteIfExists(tmp);
            if (have != null) {
                return have;
            }
            throw new IOException(Lang.t("local.paper_download_failed", e.getMessage()), e);
        } finally {
            Files.deleteIfExists(tmp);
        }
        if (have != null) {
            Files.deleteIfExists(have);
        }
        return target;
    }

    private static HttpRequest request(String url) {
        String version = FabricLoader.getInstance().getModContainer("linkbuilder")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5))
                .header("User-Agent", "LinkBuilder/" + version + " (https://github.com/seraphicness/LinkBuilder)").build();
    }

    /** The LinkBuilder Paper plugin travels inside this mod's jar. */
    private static void plugin(Path dir) throws IOException {
        byte[] jar;
        try (InputStream in = LocalServer.class.getResourceAsStream("/linkbuilder/server/LinkBuilder-Paper.jar")) {
            if (in == null) {
                throw new IOException(Lang.t("local.plugin_missing"));
            }
            jar = in.readAllBytes();
        }
        Path plugins = dir.resolve("plugins");
        try (var files = Files.list(plugins)) {
            for (Path p : files.toList()) {
                String n = p.getFileName().toString();
                if (n.startsWith("LinkBuilder") && n.endsWith(".jar") && !n.equals("LinkBuilder-Paper.jar")) {
                    Files.delete(p);
                }
            }
        }
        Path target = plugins.resolve("LinkBuilder-Paper.jar");
        if (!Files.exists(target) || !java.util.Arrays.equals(Files.readAllBytes(target), jar)) {
            Files.write(target, jar);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    /** server.properties, the EULA, BungeeCord forwarding and the player as operator. */
    private void settings(Path dir, Path world) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        Files.writeString(dir.resolve("eula.txt"), "# Accepted in LinkBuilder's singleplayer dialog\neula=true\n");
        Path propsFile = dir.resolve("server.properties");
        Properties props = new Properties();
        if (Files.exists(propsFile)) {
            try (var in = Files.newBufferedReader(propsFile, StandardCharsets.UTF_8)) {
                props.load(in);
            }
        }
        props.setProperty("server-ip", "127.0.0.1");
        props.setProperty("server-port", String.valueOf(port));
        props.setProperty("online-mode", "false");
        props.setProperty("enforce-secure-profile", "false");
        props.setProperty("prevent-proxy-connections", "false");
        props.setProperty("level-name", worldId);
        props.setProperty("motd", "LinkBuilder: " + worldName);
        props.setProperty("max-players", "8");
        props.setProperty("spawn-protection", "0");
        props.setProperty("allow-flight", "true");
        props.setProperty("enable-command-block", "true");
        props.setProperty("white-list", "false");
        props.setProperty("network-compression-threshold", "-1");
        props.setProperty("gamemode", gameMode);
        props.setProperty("hardcore", String.valueOf(hardcore));
        props.setProperty("view-distance", String.valueOf(Math.clamp(mc.options.renderDistance().get(), 3, 32)));
        props.setProperty("simulation-distance", String.valueOf(Math.clamp(mc.options.simulationDistance().get(), 3, 32)));
        props.setProperty("difficulty", difficulty(world));
        try (Writer out = Files.newBufferedWriter(propsFile, StandardCharsets.UTF_8)) {
            props.store(out, "LinkBuilder local server: rewritten on every start");
        }
        // The game sends its UUID in the handshake; only this machine can reach the server.
        Path spigot = dir.resolve("spigot.yml");
        String yml = Files.exists(spigot) ? Files.readString(spigot) : "settings:\n  bungeecord: true\n";
        yml = yml.replaceAll("(?m)^(\\s*bungeecord:)\\s*false", "$1 true");
        if (!yml.matches("(?s).*\\bbungeecord:\\s*true.*")) {
            yml = yml.replaceFirst("(?m)^settings:\\s*$", "settings:\n  bungeecord: true");
        }
        Files.writeString(spigot, yml);
        // Where the worlds are and which one: in UTF-8 files, since a Korean folder name does not survive a command line.
        Path bukkit = dir.resolve("bukkit.yml");
        String container = "  world-container: '" + world.getParent().toAbsolutePath().toString().replace("'", "''") + "'";
        String byml = Files.exists(bukkit) ? Files.readString(bukkit) : "settings:\n";
        byml = byml.replaceAll("(?m)^\\s*world-container:.*\\R?", "");
        byml = byml.replaceFirst("(?m)^settings:\\s*$", java.util.regex.Matcher.quoteReplacement("settings:\n" + container));
        Files.writeString(bukkit, byml);
        UUID id = mc.getUser().getProfileId();
        Files.writeString(dir.resolve("ops.json"), "[{\"uuid\":\"" + id + "\",\"name\":\"" + mc.getUser().getName()
                + "\",\"level\":4,\"bypassesPlayerLimit\":true}]\n");
    }

    /** The world's own difficulty, so the server does not reset it to its default. */
    private static String difficulty(Path world) {
        try {
            var root = net.minecraft.nbt.NbtIo.readCompressed(world.resolve("level.dat"), net.minecraft.nbt.NbtAccounter.unlimitedHeap());
            var data = root.getCompoundOrEmpty("Data");
            var settings = data.getCompoundOrEmpty("difficulty_settings");
            String d = settings.getStringOr("difficulty", "");
            if (!d.isEmpty()) {
                return d.toLowerCase(Locale.ROOT);
            }
            int old = data.getByteOr("Difficulty", (byte) 2);
            return switch (old) {
                case 0 -> "peaceful";
                case 1 -> "easy";
                case 3 -> "hard";
                default -> "normal";
            };
        } catch (IOException | RuntimeException e) {
            return "normal";
        }
    }

    private void launch(Path dir, Path paper, Path world) throws IOException {
        stage = Stage.STARTING;
        status = Lang.t("local.starting");
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        Path javaExe = Path.of(System.getProperty("java.home"), "bin", exe);
        long totalMb = 8192;
        try {
            totalMb = ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean())
                    .getTotalMemorySize() >> 20;
        } catch (RuntimeException | LinkageError ignored) {
            // keep the guess
        }
        long mem = Math.clamp(totalMb / 4, 1536, 6144);
        List<String> cmd = List.of(javaExe.toString(), "-Xms512M", "-Xmx" + mem + "M",
                "-Dlinkbuilder.local=" + ProcessHandle.current().pid(),
                "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dterminal.jline=false", "-Dterminal.ansi=false",
                "-jar", paper.toString(), "--nogui",
                "--port", String.valueOf(port), "--host", "127.0.0.1", "--online-mode", "false");
        log.add("> " + String.join(" ", cmd));
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        process = p;
        Thread reader = new Thread(() -> read(p), "LinkBuilder local server log");
        reader.setDaemon(true);
        reader.start();
        // Its own thread: the process reaper's stack is too small, and the shared pool is busy with the game.
        Thread after = new Thread(() -> {
            try {
                p.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                toVanilla(world);
            } catch (Throwable e) {
                LinkBuilderClient.LOGGER.warn("Could not give {} back to singleplayer", world, e);
            } finally {
                cleaned = true;
            }
            if (stage != Stage.READY && !cancelled) {
                fail(Lang.t("local.exited", p.exitValue()));
            } else {
                stage = Stage.STOPPED;
                status = Lang.t("local.stopped");
            }
        }, "LinkBuilder local server exit");
        after.setDaemon(false);
        after.start();
    }

    private void read(Process p) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                line = line.replaceAll("\u001B\\[[;\\d]*m", "");
                log.add(line);
                while (log.size() > LOG_LINES) {
                    log.pollFirst();
                }
                if (stage == Stage.STARTING && line.contains("Done (")) {
                    stage = Stage.READY;
                    status = Lang.t("local.joining");
                    Minecraft.getInstance().execute(this::join);
                } else if (line.contains("FAILED TO BIND") || line.contains("session.lock")) {
                    error = line;
                }
            }
        } catch (IOException ignored) {
            // the process ended
        }
    }

    /** Joins the server on the render thread. */
    private void join() {
        if (connected || cancelled) {
            return;
        }
        connected = true;
        Minecraft mc = Minecraft.getInstance();
        ServerAddress address = new ServerAddress("127.0.0.1", port);
        ConnectScreen.startConnecting(new TitleScreen(), mc, address, new ServerData(worldName, address.toString(), ServerData.Type.OTHER), false, null);
    }

    // ---------------------------------------------------------------- world data both ways

    /**
     * World-wide data vanilla keeps in {@code data/minecraft/} and Paper keeps in every dimension's own
     * {@code data/minecraft/}. Paper moves them there, after which singleplayer cannot open the world
     * ("Overworld settings missing"): they are copied over before Paper starts and back after it stops.
     */
    private static final List<String> SHARED = List.of("world_gen_settings.dat", "game_rules.dat", "weather.dat",
            "scheduled_events.dat", "world_clocks.dat");
    private static final String MARK = "linkbuilder-local-server.txt";

    private static List<Path> dimensions(Path world) throws IOException {
        List<Path> out = new ArrayList<>();
        Path root = world.resolve("dimensions");
        if (!Files.isDirectory(root)) {
            return out;
        }
        try (var spaces = Files.list(root)) {
            for (Path ns : spaces.filter(Files::isDirectory).toList()) {
                try (var dims = Files.list(ns)) {
                    dims.filter(Files::isDirectory).forEach(out::add);
                }
            }
        }
        return out;
    }

    private static void copy(Path from, Path to) throws IOException {
        if (Files.isRegularFile(from)) {
            Files.createDirectories(to.getParent());
            Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Singleplayer's newest world data into every dimension, so Paper reads it and moves nothing. */
    static void toPaper(Path world) throws IOException {
        Path global = world.resolve("data").resolve("minecraft");
        Files.writeString(world.resolve(MARK), "A LinkBuilder local server has this world; its data goes back for singleplayer when it stops.\n");
        for (Path dim : dimensions(world)) {
            Path local = dim.resolve("data").resolve("minecraft");
            for (String f : SHARED) {
                copy(global.resolve(f), local.resolve(f));
            }
        }
        copy(global.resolve("ender_dragon_fight.dat"), world.resolve("dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat"));
    }

    /** Paper's world data back where singleplayer reads it. */
    static void toVanilla(Path world) {
        try {
            Path global = world.resolve("data").resolve("minecraft");
            Path over = world.resolve("dimensions/minecraft/overworld/data/minecraft");
            for (String f : SHARED) {
                copy(over.resolve(f), global.resolve(f));
            }
            copy(world.resolve("dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat"), global.resolve("ender_dragon_fight.dat"));
            Files.deleteIfExists(world.resolve(MARK));
        } catch (IOException e) {
            LinkBuilderClient.LOGGER.warn("Could not give {} back to singleplayer", world, e);
        }
    }

    /** A world a local server had when the game crashed: its data goes back now (no server is running). */
    public static void repairAll() {
        if (running()) {
            return;
        }
        try (var worlds = Files.list(Minecraft.getInstance().getLevelSource().getBaseDir())) {
            for (Path w : worlds.filter(w -> Files.exists(w.resolve(MARK))).toList()) {
                LinkBuilderClient.LOGGER.info("Giving {} back to singleplayer after a local server", w.getFileName());
                toVanilla(w);
            }
        } catch (IOException | RuntimeException ignored) {
            // no saves folder yet
        }
    }

    // ---------------------------------------------------------------- handshake

    /**
     * The host the game writes into its handshake: for this server, BungeeCord's {@code host\0ip\0uuid}, so the
     * server uses the player's own UUID (and with it the singleplayer inventory and position).
     */
    public static String handshakeHost(String host, int port) {
        LocalServer s = current;
        // The port is a random free one of this server; the host may already be resolved to this PC's name.
        if (s == null || s.port != port || s.process == null || !s.process.isAlive()) {
            return host;
        }
        UUID id = Minecraft.getInstance().getUser().getProfileId();
        return host + "\u0000127.0.0.1\u0000" + id.toString().replace("-", "");
    }
}
