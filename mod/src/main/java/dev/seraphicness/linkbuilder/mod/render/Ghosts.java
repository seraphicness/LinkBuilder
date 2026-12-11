package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.codec.CodecException;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.protocol.S2C;
import dev.seraphicness.linkbuilder.common.voxel.GhostBlocks;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Real blocks only this client sees. While chunks are meshed the mixins ask {@link #at} first, so a
 * preview looks exactly like the finished edit; the world itself, collision, targeting and the
 * server know nothing of it.
 */
public final class Ghosts {

    /** @param tooMany the edit has more blocks than are sent: only an outline can be shown */
    public record Layer(Long2ObjectMap<BlockState[]> sections, List<GhostBlocks.Furniture> furniture, Box box, long count, boolean tooMany) {
        static final Layer EMPTY = new Layer(Long2ObjectMaps.emptyMap(), List.of(), null, 0, false);
        static final Layer TOO_MANY = new Layer(Long2ObjectMaps.emptyMap(), List.of(), null, 0, true);
    }

    /** Ticks without an answer after which a held or requested preview is given up. */
    private static final int TIMEOUT = 400;

    /** Read by the meshing threads. */
    private static volatile Long2ObjectMap<BlockState[]> shown = Long2ObjectMaps.emptyMap();

    private static Layer layer = Layer.EMPTY;
    private static ClientLevel level;
    private static Object wanted, built;
    private static Supplier<Layer> builder;
    private static boolean asked;
    private static Object runningKey;
    private static CompletableFuture<Layer> running;
    private static int ticks, holdUntil, releaseAt;

    // dry runs
    private static int serial, sentAt;
    private static String sentKey;
    private static Object sentFor;
    private static ByteArrayOutputStream parts = new ByteArrayOutputStream();

    /** Blocks the server keeps for this player, by name: {@code clipboard} and {@code placement}. */
    private static final class Slot {
        ByteArrayOutputStream parts = new ByteArrayOutputStream();
        GhostBlocks blocks;
        int version;
    }

    private static final Map<String, Slot> SLOTS = Map.of("clipboard", new Slot(), "placement", new Slot());
    private static int heldFor;

    private Ghosts() {
    }

    // ------------------------------------------------------------ meshing threads

    public static boolean any() {
        return !shown.isEmpty();
    }

    /** The preview's block at a position, or {@code null} for the world's own. */
    public static BlockState at(int x, int y, int z) {
        Long2ObjectMap<BlockState[]> m = shown;
        if (m.isEmpty()) {
            return Visibility.hides(x, y, z) ? AIR : null;
        }
        BlockState[] s = m.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        BlockState g = s == null ? null : s[(y & 15) << 8 | (z & 15) << 4 | x & 15];
        return g == null && Visibility.hides(x, y, z) ? AIR : g;
    }

    private static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

    public static boolean covers(int sx, int sy, int sz) {
        Long2ObjectMap<BlockState[]> m = shown;
        return !m.isEmpty() && m.containsKey(SectionPos.asLong(sx, sy, sz));
    }

    /** Chests, signs, banners… are drawn from a block entity: one that exists only for drawing. */
    public static BlockEntity blockEntity(BlockState state, net.minecraft.core.BlockPos pos) {
        if (!state.hasBlockEntity() || !(state.getBlock() instanceof EntityBlock b)) {
            return null;
        }
        try {
            BlockEntity e = b.newBlockEntity(pos.immutable(), state);
            if (e != null) {
                e.setLevel(Minecraft.getInstance().level);
            }
            return e;
        } catch (RuntimeException unsupported) {
            return null;
        }
    }

    // -------------------------------------------------------------- client thread

    /**
     * Shows a preview for as long as this is called every frame.
     *
     * @param build runs on a worker whenever the key changes; must only use what it captured
     */
    public static void show(Object key, Supplier<Layer> build) {
        asked = true;
        if (holding()) {
            return;
        }
        wanted = key;
        builder = build;
    }

    /** Shows what an action would do. The server computes it without doing it. */
    public static void show(String action, ActionArgs args) {
        show(List.of(action, args.asMap()), null);
    }

    public static Layer layer() {
        return layer;
    }

    /** Whether what is wanted is also what is shown. */
    public static boolean ready() {
        return wanted != null && wanted.equals(built);
    }

    /** The shown edit was just confirmed by a request: keeps it until the server's blocks are here. */
    public static void hold(int request) {
        if (layer != Layer.EMPTY && request >= 0) {
            heldFor = request;
            holdUntil = ticks + TIMEOUT;
            releaseAt = 0;
        }
    }

    public static boolean holding() {
        return holdUntil != 0;
    }

    public static void result(int request) {
        if (holding() && request == heldFor) {
            releaseAt = ticks + 3;
        }
    }

    public static GhostBlocks blocks(String slot) {
        return SLOTS.get(slot).blocks;
    }

    /** Changes whenever the blocks of a slot do. */
    public static int version(String slot) {
        return SLOTS.get(slot).version;
    }

    public static void forget() {
        SLOTS.values().forEach(s -> {
            s.blocks = null;
            s.version++;
        });
    }

    public static void tick(Minecraft mc) {
        ticks++;
        if (mc.level != level) {
            level = mc.level;
            GhostFurniture.forget();
            shown = Long2ObjectMaps.emptyMap();
            layer = Layer.EMPTY;
            wanted = built = null;
            holdUntil = 0;
        }
        if (level == null) {
            return;
        }
        if (holding() && (ticks > holdUntil || releaseAt != 0 && ticks >= releaseAt)) {
            holdUntil = 0;
            built = null;
        }
        if (holding()) {
            return;
        }
        if (!asked) {
            wanted = null;
            builder = null;
        }
        asked = false;
        if (running != null && running.isDone()) {
            Layer l = running.isCompletedExceptionally() ? Layer.EMPTY : running.join();
            running = null;
            if (wanted != null) {
                built = runningKey;
                apply(l);
            }
        }
        if (wanted == null) {
            if (layer != Layer.EMPTY) {
                apply(Layer.EMPTY);
            }
            built = null;
        } else if (!wanted.equals(built)) {
            request();
        }
        if (ticks % 20 == 0) {
            shown.keySet().forEach(Ghosts::keepVisible);
        }
    }

    private static void request() {
        if (running != null) {
            return;
        }
        if (builder != null) {
            runningKey = wanted;
            running = CompletableFuture.supplyAsync(builder, Async.POOL);
            return;
        }
        if (sentKey != null && ticks - sentAt < TIMEOUT) {
            return;
        }
        List<?> call = (List<?>) wanted;
        String action = (String) call.get(0);
        if (!ClientState.get().can(action) || !ClientState.get().accepted) {
            built = wanted;
            apply(Layer.EMPTY);
            return;
        }
        ActionArgs args = ActionArgs.create();
        ((Map<?, ?>) call.get(1)).forEach((k, v) -> args.put((String) k, (String) v));
        sentFor = wanted;
        sentAt = ticks;
        sentKey = "g" + serial++;
        parts = new ByteArrayOutputStream();
        ClientState.get().action(action, args.put("ghost", sentKey));
    }

    public static void receive(S2C.Ghost g) {
        Slot slot = SLOTS.get(g.key());
        if (slot == null && !g.key().equals(sentKey)) {
            return;
        }
        if (slot != null && g.part() == 0) {
            slot.parts = new ByteArrayOutputStream();
        }
        ByteArrayOutputStream to = slot != null ? slot.parts : parts;
        to.writeBytes(g.data());
        if (g.part() < g.parts() - 1) {
            return;
        }
        byte[] all = to.toByteArray();
        if (slot != null) {
            slot.parts = new ByteArrayOutputStream();
            if (g.parts() == 0) {
                slot.blocks = null;
                slot.version++;
                return;
            }
            CompletableFuture.supplyAsync(() -> decode(all), Async.POOL).thenAccept(b -> Minecraft.getInstance().execute(() -> {
                slot.blocks = b;
                slot.version++;
            }));
            return;
        }
        sentKey = null;
        runningKey = sentFor;
        ClientState s = ClientState.get();
        boolean none = g.parts() == 0;
        running = CompletableFuture.supplyAsync(() -> none ? Layer.TOO_MANY : place(decode(all), BlockPos.ZERO, true, null, null, s), Async.POOL);
    }

    private static GhostBlocks decode(byte[] data) {
        try {
            return GhostBlocks.fromBytes(data);
        } catch (CodecException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @param air  whether air cells clear what is there
     * @param keep the level whose blocks stay where there are some; {@code null} = everything is replaced
     * @param free cells of this layer count as empty; may be {@code null}
     */
    public static Layer place(GhostBlocks g, BlockPos at, boolean air, ClientLevel keep, Layer free, ClientState s) {
        BlockState[] states = g.palette().stream().map(t -> TextureColors.state(t, s)).toArray(BlockState[]::new);
        Long2ObjectOpenHashMap<BlockState[]> out = new Long2ObjectOpenHashMap<>();
        int ox = g.origin().x() + at.x(), oy = g.origin().y() + at.y(), oz = g.origin().z() + at.z();
        var p = new net.minecraft.core.BlockPos.MutableBlockPos();
        long[] last = { 0 };
        BlockState[][] section = { null };
        g.forEach((x, y, z, id) -> {
            BlockState b = states[id];
            int wx = ox + x, wy = oy + y, wz = oz + z;
            if (b == null || !air && b.isAir() || keep != null && !keep.getBlockState(p.set(wx, wy, wz)).isAir() && !has(free, wx, wy, wz)) {
                return;
            }
            long k = SectionPos.asLong(wx >> 4, wy >> 4, wz >> 4);
            if (section[0] == null || k != last[0]) {
                last[0] = k;
                section[0] = out.computeIfAbsent(k, n -> new BlockState[4096]);
            }
            section[0][(wy & 15) << 8 | (wz & 15) << 4 | wx & 15] = b;
        });
        List<GhostBlocks.Furniture> furniture = new ArrayList<>();
        for (GhostBlocks.Furniture f : g.furniture()) {
            furniture.add(new GhostBlocks.Furniture(f.id(), f.add(), f.x() + at.x(), f.y() + at.y(), f.z() + at.z(), f.yaw(), f.uuid()));
        }
        Box box = g.count() == 0 ? null : new Box(new BlockPos(ox, oy, oz), new BlockPos(ox + g.sx() - 1, oy + g.sy() - 1, oz + g.sz() - 1));
        return new Layer(out, furniture, box, g.count(), false);
    }

    private static boolean has(Layer l, int x, int y, int z) {
        BlockState[] s = l == null ? null : l.sections.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        return s != null && s[(y & 15) << 8 | (z & 15) << 4 | x & 15] != null;
    }

    /** Air and no furniture where blocks were taken from. */
    public static Layer hole(GhostBlocks g, BlockPos at) {
        Long2ObjectOpenHashMap<BlockState[]> out = new Long2ObjectOpenHashMap<>();
        int ox = g.origin().x() + at.x(), oy = g.origin().y() + at.y(), oz = g.origin().z() + at.z();
        BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        g.forEach((x, y, z, id) -> out.computeIfAbsent(SectionPos.asLong(ox + x >> 4, oy + y >> 4, oz + z >> 4), n -> new BlockState[4096])
                [(oy + y & 15) << 8 | (oz + z & 15) << 4 | ox + x & 15] = air);
        return new Layer(out, g.furniture().stream().map(f -> new GhostBlocks.Furniture(f.id(), false, f.x() + at.x(), f.y() + at.y(), f.z() + at.z(), f.yaw(), f.uuid()))
                .toList(), null, g.count(), false);
    }

    /** Single blocks by position. */
    public static Layer cells(Map<BlockPos, BlockState> cells) {
        Long2ObjectOpenHashMap<BlockState[]> out = new Long2ObjectOpenHashMap<>();
        cells.forEach((p, b) -> out.computeIfAbsent(SectionPos.asLong(p.x() >> 4, p.y() >> 4, p.z() >> 4), n -> new BlockState[4096])
                [(p.y() & 15) << 8 | (p.z() & 15) << 4 | p.x() & 15] = b);
        return new Layer(out, List.of(), null, cells.size(), false);
    }

    /** Puts another layer over a first one; either may be {@link Layer#EMPTY}. */
    public static Layer over(Layer below, Layer top) {
        Long2ObjectOpenHashMap<BlockState[]> out = new Long2ObjectOpenHashMap<>();
        below.sections.forEach((k, v) -> out.put((long) k, v.clone()));
        top.sections.forEach((k, v) -> {
            BlockState[] to = out.get((long) k);
            if (to == null) {
                out.put((long) k, v);
                return;
            }
            for (int i = 0; i < v.length; i++) {
                if (v[i] != null) {
                    to[i] = v[i];
                }
            }
        });
        List<GhostBlocks.Furniture> furniture = new ArrayList<>(below.furniture);
        furniture.addAll(top.furniture);
        return new Layer(out, furniture, top.box == null ? below.box : top.box, below.count + top.count, false);
    }

    private static void apply(Layer next) {
        Long2ObjectMap<BlockState[]> before = shown;
        layer = next;
        shown = next.sections;
        for (long k : before.keySet()) {
            if (!Arrays.equals(before.get(k), next.sections.get(k))) {
                dirty(k);
            }
            if (!next.sections.containsKey(k)) {
                int x = SectionPos.x(k), y = SectionPos.y(k), z = SectionPos.z(k);
                if (emptyInWorld(x, y, z)) {
                    level.getChunkSource().onSectionEmptinessChanged(x, y, z, true);
                }
            }
        }
        for (long k : next.sections.keySet()) {
            keepVisible(k);
            if (!before.containsKey(k)) {
                dirty(k);
            }
        }
        GhostFurniture.show(level, next.furniture);
    }

    private static void dirty(long k) {
        level.setSectionDirtyWithNeighbors(SectionPos.x(k), SectionPos.y(k), SectionPos.z(k));
    }

    private static boolean emptyInWorld(int x, int y, int z) {
        var chunk = level.getChunkSource().getChunk(x, z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
        int i = level.getSectionIndexFromSectionY(y);
        return chunk != null && i >= 0 && i < chunk.getSections().length && chunk.getSection(i).hasOnlyAir();
    }

    /** The renderer never visits sections without blocks, unless told they have some. */
    private static void keepVisible(long k) {
        int x = SectionPos.x(k), y = SectionPos.y(k), z = SectionPos.z(k);
        if (emptyInWorld(x, y, z)) {
            level.getChunkSource().onSectionEmptinessChanged(x, y, z, false);
        }
    }
}
