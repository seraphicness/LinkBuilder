package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.paper.edit.Workers;
import io.papermc.paper.math.Position;
import net.kyori.adventure.util.TriState;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.generator.CustomChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Worlds nobody visits, opened only to read from: freshly generated land for {@code //regen} and
 * backups for {@code //restore}.
 *
 * <p>Letting the server open a backup instead of parsing region files ourselves means everything
 * that happens when a chunk loads also happens here: old versions are upgraded, CraftEngine puts
 * its blocks back (it stores them next to the region files), furniture comes to life.
 *
 * <p>They are kept for a while so a brush does not reopen them for every stamp, then closed and
 * deleted. Opened and used from worker threads.
 */
public final class SideWorlds {

    private static final String NAMESPACE = "linkbuilder";
    private static final long IDLE_MILLIS = 120_000;
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\..+");
    /** What a chunk consists of; CraftEngine keeps its block names in its own folder. */
    public static final List<String> PARTS = List.of("region", "entities", "craftengine");

    /** An open world and, for backups, which of its chunks exist. */
    public static final class Side {
        private final World world;
        private final Set<Long> regions;
        private final Map<Long, boolean[]> present;
        private int users;
        private long lastUsed;

        private Side(World world, Set<Long> regions, Map<Long, boolean[]> present) {
            this.world = world;
            this.regions = regions;
            this.present = present;
        }

        public World world() {
            return world;
        }

        /** Whether the backup contains the chunk of a block column. Always true for generated worlds. */
        public boolean has(int x, int z) {
            if (present == null) {
                return true;
            }
            boolean[] r = present.get(key(x >> 9, z >> 9));
            return r != null && r[(z >> 4 & 31) * 32 + (x >> 4 & 31)];
        }
    }

    private final JavaPlugin plugin;
    private final Map<String, Side> open = new HashMap<>();
    /** Held by workers while a world opens; the main thread only ever tries it. */
    private final ReentrantLock lock = new ReentrantLock();
    private int next;

    public SideWorlds(JavaPlugin plugin) {
        this.plugin = plugin;
        // Left over from a crash.
        Path left = path(new NamespacedKey(NAMESPACE, "x")).getParent();
        if (Files.isDirectory(left)) {
            delete(left);
        }
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::closeIdle, 400, 400);
    }

    public static long key(int rx, int rz) {
        return ((long) rx << 32) | (rz & 0xFFFFFFFFL);
    }

    /** Folder of a world's region files and everything beside them. */
    public static Path path(World w) {
        return MinecraftServer.getServer().storageSource.getDimensionPath(((CraftWorld) w).getHandle().dimension());
    }

    private static Path path(NamespacedKey k) {
        return MinecraftServer.getServer().storageSource.getDimensionPath(
                ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath(k.getNamespace(), k.getKey())));
    }

    private <T> T sync(Callable<T> c) {
        CompletableFuture<T> f = new CompletableFuture<>();
        // Through the scheduler: worlds cannot be opened while others tick.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                f.complete(c.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return Workers.await(f);
    }

    // ------------------------------------------------------------------ opening

    /** The land a world would have without anybody's changes. Call {@link #release} afterwards. */
    public Side generated(World source, long seed) {
        lock.lock();
        try {
            String id = "regen/" + source.getKey() + "/" + seed;
            Side s = open.get(id);
            if (s == null) {
                s = new Side(sync(() -> {
                    World w = creator(source, "regen").seed(seed).createWorld();
                    if (w == null) {
                        throw new IllegalStateException("createWorld");
                    }
                    sameGenerator(source, w, seed);
                    return quiet(w);
                }), null, null);
                open.put(id, s);
            }
            return use(s);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Opens a backup. Call {@link #release} afterwards.
     *
     * @param root    folder holding {@code region}, possibly inside a zip
     * @param regions region files needed ({@link #key})
     */
    public Side backup(World source, String name, Path root, Set<Long> regions) {
        lock.lock();
        try {
            String id = "snapshot/" + source.getKey() + "/" + name;
            Side s = open.get(id);
            Set<Long> wanted = new HashSet<>(regions);
            if (s != null && !s.regions.containsAll(regions)) {
                open.remove(id);
                if (s.users > 0) {
                    // Somebody reads from it: open another one beside it.
                    open.put(id + "/" + ++next, s);
                } else {
                    if (wanted.size() + s.regions.size() < 64) {
                        wanted.addAll(s.regions);
                    }
                    close(s);
                }
                s = null;
            }
            if (s == null) {
                WorldCreator c = creator(source, "snapshot").generator(new org.bukkit.generator.ChunkGenerator() {
                    // Generates nothing: chunks the backup lacks stay empty.
                });
                Path to = path(c.key());
                Map<Long, boolean[]> present = new HashMap<>();
                for (String part : PARTS) {
                    copy(root.resolve(part), to.resolve(part), wanted);
                }
                for (long r : wanted) {
                    present.put(r, chunks(to.resolve("region"), (int) (r >> 32), (int) r));
                }
                s = new Side(sync(() -> quiet(c.createWorld())), wanted, present);
                open.put(id, s);
            }
            return use(s);
        } finally {
            lock.unlock();
        }
    }

    private static Side use(Side s) {
        s.users++;
        return s;
    }

    public void release(Side s) {
        lock.lock();
        try {
            s.users--;
            s.lastUsed = System.currentTimeMillis();
        } finally {
            lock.unlock();
        }
    }

    private WorldCreator creator(World source, String kind) {
        String name = kind + "_" + ++next;
        return WorldCreator.ofKey(new NamespacedKey(NAMESPACE, name)).copy(source)
                .forcedSpawnPosition(Position.block(0, 64, 0), 0, 0).keepSpawnLoaded(TriState.FALSE);
    }

    @SuppressWarnings("deprecation")
    private static World quiet(World w) {
        w.setAutoSave(false);
        w.setSpawnFlags(false, false);
        return w;
    }

    /**
     * Bukkit can only create worlds of the default types. Flat layers, amplified terrain and data
     * pack generators are taken from the original world instead, before the first chunk is made.
     */
    private static void sameGenerator(World source, World copy, long seed) throws ReflectiveOperationException {
        ServerLevel from = ((CraftWorld) source).getHandle(), to = ((CraftWorld) copy).getHandle();
        ChunkGenerator g = from.getChunkSource().getGenerator();
        if (g instanceof CustomChunkGenerator) {
            return; // a plugin's generator; WorldCreator.copy took it over
        }
        ChunkMap map = to.getChunkSource().chunkMap;
        Field context = field("worldGenContext");
        WorldGenContext old = (WorldGenContext) context.get(map);
        RandomState random = g instanceof NoiseBasedChunkGenerator n
                ? RandomState.create(to.registryAccess().lookupOrThrow(Registries.NOISE), seed, n.generatorSettings().value())
                : to.getChunkSource().randomState();
        context.set(map, new WorldGenContext(old.level(), g, old.structureManager(), old.lightEngine(), old.mainThreadExecutor(),
                old.unsavedListener()));
        field("randomState").set(map, random);
        field("chunkGeneratorState").set(map,
                g.createState(to.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET), random, seed, to.spigotConfig));
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field f = ChunkMap.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    // -------------------------------------------------------------------- files

    /** Copies the region files of a set of regions (all of them for {@code null}). @return bytes copied */
    public static long copy(Path from, Path to, Set<Long> regions) {
        if (!Files.isDirectory(from)) {
            return 0;
        }
        long bytes = 0;
        try (Stream<Path> files = Files.list(from)) {
            Files.createDirectories(to);
            for (Path f : (Iterable<Path>) files::iterator) {
                Matcher m = REGION.matcher(f.getFileName().toString());
                if (m.matches() && (regions == null || regions.contains(key(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)))))) {
                    Path target = to.resolve(f.getFileName().toString());
                    // Once more if the server wrote to it meanwhile.
                    for (int i = 0; i < 3; i++) {
                        var before = Files.getLastModifiedTime(f);
                        Files.copy(f, target, StandardCopyOption.REPLACE_EXISTING);
                        if (before.equals(Files.getLastModifiedTime(f))) {
                            break;
                        }
                    }
                    bytes += Files.size(target);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes;
    }

    /** Which of a region's 32×32 chunks are stored: the first 4 KiB hold each chunk's place in the file. */
    private static boolean[] chunks(Path folder, int rx, int rz) {
        boolean[] out = new boolean[1024];
        Path f = folder.resolve("r." + rx + "." + rz + ".mca");
        if (!Files.isRegularFile(f)) {
            return out;
        }
        try (RandomAccessFile in = new RandomAccessFile(f.toFile(), "r")) {
            if (in.length() >= 4096) {
                for (int i = 0; i < 1024; i++) {
                    out[i] = in.readInt() != 0;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    private static void delete(Path folder) {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> all = Files.walk(folder)) {
            all.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException | UncheckedIOException gone) {
            // Tried again at the next start.
        }
    }

    // ------------------------------------------------------------------ closing

    private void close(Side s) {
        Path folder = path(s.world);
        // Plugins see every loaded chunk when a world goes; half-unloaded ones confuse CraftEngine.
        for (int i = 0; i < 40 && sync(() -> s.world.getLoadedChunks().length) > 0; i++) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        sync(() -> Bukkit.unloadWorld(s.world, false));
        delete(folder);
    }

    private void closeIdle() {
        if (!lock.tryLock()) {
            return;
        }
        try {
            for (String id : new ArrayList<>(open.keySet())) {
                Side s = open.get(id);
                if (s.users == 0 && System.currentTimeMillis() - s.lastUsed > IDLE_MILLIS) {
                    open.remove(id);
                    Path folder = path(s.world);
                    Bukkit.unloadWorld(s.world, false);
                    plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> delete(folder));
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** Server shutdown, after the workers have stopped. */
    public void closeAll() {
        for (Side s : open.values()) {
            Path folder = path(s.world);
            Bukkit.unloadWorld(s.world, false);
            delete(folder);
        }
        open.clear();
    }
}
