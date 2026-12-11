package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.paper.edit.Workers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.CraftChunk;
import org.bukkit.craftbukkit.CraftWorld;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads a world from any thread. Chunk sections keep their block storage behind a volatile
 * reference, so reading them without the main thread is safe; missing chunks are loaded by the
 * server's own chunk threads while the calling worker waits.
 */
public final class WorldView {

    /** One shared BlockData per state: a million stone blocks are one object. Never mutate these. */
    private static final Map<BlockState, BlockData> DATA = new ConcurrentHashMap<>();

    private final World world;
    private final ServerLevel level;
    private final int minY, maxY;
    /** Chunks this view had to load, kept readable even if the server unloads them again. */
    private final Map<Long, LevelChunk> loaded = new ConcurrentHashMap<>();

    public WorldView(World world) {
        this.world = world;
        this.level = ((CraftWorld) world).getHandle();
        this.minY = world.getMinHeight();
        this.maxY = world.getMaxHeight();
    }

    public World world() {
        return world;
    }

    public int minY() {
        return minY;
    }

    /** Exclusive. */
    public int maxY() {
        return maxY;
    }

    public boolean inWorld(int y) {
        return y >= minY && y < maxY;
    }

    public boolean isLoaded(int x, int z) {
        return level.getChunkSource().getChunkAtIfLoadedImmediately(x >> 4, z >> 4) != null;
    }

    private LevelChunk chunk(int cx, int cz) {
        LevelChunk c = level.getChunkSource().getChunkAtIfLoadedImmediately(cx, cz);
        if (c != null) {
            return c;
        }
        long key = Chunk.getChunkKey(cx, cz);
        c = loaded.get(key);
        if (c == null) {
            Chunk b = Bukkit.isPrimaryThread() ? world.getChunkAt(cx, cz) : Workers.await(world.getChunkAtAsync(cx, cz));
            c = (LevelChunk) ((CraftChunk) b).getHandle(ChunkStatus.FULL);
            loaded.put(key, c);
        }
        return c;
    }

    /** Requests every chunk at once, so a large region loads in parallel instead of one by one. */
    public void preload(Collection<Long> chunkKeys) {
        List<CompletableFuture<Chunk>> wait = new ArrayList<>();
        for (long k : chunkKeys) {
            int cx = (int) k, cz = (int) (k >> 32);
            if (level.getChunkSource().getChunkAtIfLoadedImmediately(cx, cz) == null) {
                wait.add(world.getChunkAtAsync(cx, cz));
            }
        }
        for (CompletableFuture<Chunk> f : wait) {
            Chunk c = Workers.await(f);
            loaded.put(c.getChunkKey(), (LevelChunk) ((CraftChunk) c).getHandle(ChunkStatus.FULL));
        }
    }

    public void preload(Box b) {
        List<Long> keys = new ArrayList<>();
        for (int cx = b.min().x() >> 4; cx <= b.max().x() >> 4; cx++) {
            for (int cz = b.min().z() >> 4; cz <= b.max().z() >> 4; cz++) {
                keys.add(Chunk.getChunkKey(cx, cz));
            }
        }
        preload(keys);
    }

    private BlockState state(int x, int y, int z) {
        return chunk(x >> 4, z >> 4).getBlockState(x, y, z);
    }

    /** Shared instance: clone before changing it. Air outside the build height. */
    public BlockData data(int x, int y, int z) {
        if (!inWorld(y)) {
            return BlockCodec.AIR;
        }
        BlockState s = state(x, y, z);
        BlockData d = DATA.get(s);
        return d != null ? d : DATA.computeIfAbsent(s, BlockState::asBlockData);
    }

    public Material type(int x, int y, int z) {
        return data(x, y, z).getMaterial();
    }

    public boolean isAir(int x, int y, int z) {
        return !inWorld(y) || state(x, y, z).isAir();
    }

    public boolean isLiquid(int x, int y, int z) {
        Material m = type(x, y, z);
        return m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN;
    }

    public boolean hasBlockEntity(int x, int y, int z) {
        return inWorld(y) && state(x, y, z).hasBlockEntity();
    }

    public String biome(int x, int y, int z) {
        return chunk(x >> 4, z >> 4).getNoiseBiome(x >> 2, Math.clamp(y, minY, maxY - 1) >> 2, z >> 2).unwrapKey()
                .map(k -> k.identifier().toString()).orElse("");
    }

    public int highest(int x, int z) {
        return chunk(x >> 4, z >> 4).getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
    }
}
