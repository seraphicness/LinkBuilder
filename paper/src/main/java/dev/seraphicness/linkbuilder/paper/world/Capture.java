package dev.seraphicness.linkbuilder.paper.world;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * A level that world generation can write into without touching the real one: what features and
 * structures place is collected, and read back by them, until it becomes an ordinary edit.
 * Main thread only.
 */
public final class Capture implements InvocationHandler {

    private final ServerLevel real;
    public final WorldGenLevel level;
    public final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
    public final Map<BlockPos, BlockEntity> tiles = new HashMap<>();
    public final List<Entity> entities = new ArrayList<>();
    /** Highest captured block per column. */
    private final Map<Long, Integer> tops = new HashMap<>();

    public Capture(ServerLevel real) {
        this.real = real;
        this.level = (WorldGenLevel) Proxy.newProxyInstance(Capture.class.getClassLoader(), new Class<?>[] { WorldGenLevel.class }, this);
    }

    private static long column(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private BlockState state(BlockPos p) {
        BlockState s = blocks.get(p);
        return s != null ? s : real.getBlockState(p);
    }

    private boolean set(BlockPos at, BlockState s) {
        if (real.isOutsideBuildHeight(at)) {
            return false;
        }
        BlockPos p = at.immutable();
        blocks.put(p, s);
        tiles.remove(p);
        if (s.hasBlockEntity() && s.getBlock() instanceof EntityBlock e) {
            BlockEntity t = e.newBlockEntity(p, s);
            if (t != null) {
                tiles.put(p, t);
            }
        }
        if (!s.isAir()) {
            tops.merge(column(p.getX(), p.getZ()), p.getY(), Math::max);
        }
        return true;
    }

    private BlockEntity tile(BlockPos p) {
        return blocks.containsKey(p) ? tiles.get(p) : real.getBlockEntity(p);
    }

    private int height(Heightmap.Types type, int x, int z) {
        int h = real.getHeight(type, x, z);
        for (int y = tops.getOrDefault(column(x, z), Integer.MIN_VALUE); y >= h; y--) {
            BlockState s = blocks.get(new BlockPos(x, y, z));
            if (s != null && type.isOpaque().test(s)) {
                return y + 1;
            }
        }
        // Something captured may have removed the real top.
        while (h > real.getMinY() && !type.isOpaque().test(state(new BlockPos(x, h - 1, z)))) {
            h--;
        }
        return h;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
        int n = m.getParameterCount();
        switch (m.getName()) {
            case "setBlock" -> {
                return set((BlockPos) a[0], (BlockState) a[1]);
            }
            case "setBlockAndUpdate" -> {
                return set((BlockPos) a[0], (BlockState) a[1]);
            }
            case "removeBlock", "destroyBlock" -> {
                return set((BlockPos) a[0], Blocks.AIR.defaultBlockState());
            }
            case "getBlockState", "getBlockStateIfLoaded" -> {
                return state((BlockPos) a[0]);
            }
            case "getFluidState", "getFluidIfLoaded" -> {
                return state((BlockPos) a[0]).getFluidState();
            }
            case "isStateAtPosition" -> {
                return ((Predicate<BlockState>) a[1]).test(state((BlockPos) a[0]));
            }
            case "isFluidAtPosition" -> {
                return ((Predicate<Object>) a[1]).test(state((BlockPos) a[0]).getFluidState());
            }
            case "isEmptyBlock" -> {
                return state((BlockPos) a[0]).isAir();
            }
            case "getBlockEntity" -> {
                BlockEntity t = tile((BlockPos) a[0]);
                return n == 1 ? t : t != null && t.getType() == (BlockEntityType<?>) a[1] ? Optional.of(t) : Optional.empty();
            }
            case "getHeight" -> {
                if (n == 3) {
                    return height((Heightmap.Types) a[0], (int) a[1], (int) a[2]);
                }
            }
            case "getHeightmapPos" -> {
                BlockPos p = (BlockPos) a[1];
                return new BlockPos(p.getX(), height((Heightmap.Types) a[0], p.getX(), p.getZ()), p.getZ());
            }
            case "addFreshEntity" -> {
                entities.add((Entity) a[0]);
                return true;
            }
            case "addFreshEntityWithPassengers" -> {
                entities.add((Entity) a[0]);
                return null;
            }
            case "ensureCanWrite" -> {
                return true;
            }
            // Side effects that belong to real changes only.
            case "scheduleTick", "updateNeighborsAt", "neighborShapeChanged", "levelEvent", "gameEvent", "playSound", "addParticle",
                 "blockUpdated", "setCurrentlyGenerating" -> {
                return null;
            }
            default -> {
            }
        }
        try {
            return m.invoke(real, a);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /**
     * Runs something that may also write straight into chunk sections, as ore features do: those
     * changes are taken back out of the chunks around {@code at} and added to the captured ones.
     */
    public void watchChunks(BlockPos at, Runnable r) {
        int cx = at.getX() >> 4, cz = at.getZ() >> 4;
        List<LevelChunk> chunks = new ArrayList<>();
        List<LevelChunkSection[]> before = new ArrayList<>();
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int z = cz - 1; z <= cz + 1; z++) {
                LevelChunk c = real.getChunk(x, z);
                LevelChunkSection[] copy = c.getSections().clone();
                for (int i = 0; i < copy.length; i++) {
                    copy[i] = copy[i].copy();
                }
                chunks.add(c);
                before.add(copy);
            }
        }
        try {
            r.run();
        } finally {
            for (int k = 0; k < chunks.size(); k++) {
                LevelChunk c = chunks.get(k);
                for (int i = 0; i < before.get(k).length; i++) {
                    takeBack(c, i, before.get(k)[i]);
                }
            }
        }
    }

    private void takeBack(LevelChunk c, int index, LevelChunkSection old) {
        LevelChunkSection now = c.getSection(index);
        if (old.hasOnlyAir() && now.hasOnlyAir()) {
            return;
        }
        int bx = c.getPos().getMinBlockX(), by = c.getSectionYFromSectionIndex(index) << 4, bz = c.getPos().getMinBlockZ();
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState was = old.getBlockState(x, y, z), is = now.getBlockState(x, y, z);
                    if (was != is) {
                        now.setBlockState(x, y, z, was);
                        blocks.putIfAbsent(new BlockPos(bx + x, by + y, bz + z), is);
                    }
                }
            }
        }
    }
}
