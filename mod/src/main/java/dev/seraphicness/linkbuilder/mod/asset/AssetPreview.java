package dev.seraphicness.linkbuilder.mod.asset;

import com.mojang.blaze3d.platform.NativeImage;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.render.TextureColors;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pictures of schematic files, drawn on this computer from the block textures: the blocks seen from above at an angle,
 * from any of four sides. Reading and drawing run on a worker; only the colours of the blocks are taken on the client
 * thread, where the textures live.
 */
public final class AssetPreview {

    /** Pixels of one picture. */
    public static final int SIZE = 192;
    /** Larger files are not drawn. */
    private static final long MAX_VOLUME = 16L << 20;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "LinkBuilder asset preview");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    /** What a schematic holds, read from its file. */
    public record Schem(int w, int h, int l, String[] palette, int[] cells, int entities, int solid) {
    }

    /** Colours of the blocks of one file: per palette entry and face (up, north, south, west, east) {@code m×m} cells. */
    private record Colors(int m, int[][][] faces, boolean[] opaque, float[][] bounds, boolean[] liquid) {
    }

    private static final class Entry {
        volatile Schem schem;
        volatile Colors colors;
        volatile String error;
        final Map<Integer, Identifier> pictures = new HashMap<>();
        final Map<Integer, Boolean> drawing = new HashMap<>();
        boolean reading;
        boolean coloring;
    }

    private static final Map<Path, Entry> CACHE = new LinkedHashMap<>(64, 0.75f, true);
    private static final Map<Path, Long> STAMP = new HashMap<>();
    private static int next;

    private AssetPreview() {
    }

    /** What the file holds, or {@code null} while it is read. */
    public static Schem info(AssetLibrary.Asset a) {
        Entry e = entry(a);
        return e.schem;
    }

    public static String error(AssetLibrary.Asset a) {
        return entry(a).error;
    }

    /** The picture seen from side {@code turn} (0–3), or {@code null} while it is drawn. Client thread only. */
    public static Identifier picture(AssetLibrary.Asset a, int turn) {
        Entry e = entry(a);
        turn &= 3;
        Identifier id = e.pictures.get(turn);
        if (id != null || e.error != null) {
            return id;
        }
        Schem s = e.schem;
        if (s == null) {
            if (!e.reading) {
                e.reading = true;
                Path file = a.file();
                CompletableFuture.supplyAsync(() -> read(file), POOL).whenComplete((r, ex) -> Minecraft.getInstance().execute(() -> {
                    e.reading = false;
                    if (ex != null || r == null) {
                        e.error = ex == null ? "?" : String.valueOf(ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage());
                        LinkBuilderClient.LOGGER.debug("Could not read {}", file, ex);
                    } else {
                        e.schem = r;
                    }
                }));
            }
            return null;
        }
        if (e.colors == null) {
            if (!e.coloring) {
                e.coloring = true;
                e.colors = colors(s);
            }
            return null;
        }
        if (e.drawing.getOrDefault(turn, false)) {
            return null;
        }
        e.drawing.put(turn, true);
        int t = turn;
        Colors c = e.colors;
        CompletableFuture.supplyAsync(() -> draw(s, c, t), POOL).whenComplete((argb, ex) -> Minecraft.getInstance().execute(() -> {
            if (ex != null || argb == null) {
                e.error = "draw";
                LinkBuilderClient.LOGGER.debug("Could not draw {}", a.file(), ex);
                return;
            }
            if (CACHE.get(a.file()) != e) {
                return; // forgotten meanwhile
            }
            NativeImage img = new NativeImage(SIZE, SIZE, true);
            for (int y = 0; y < SIZE; y++) {
                for (int x = 0; x < SIZE; x++) {
                    img.setPixel(x, y, argb[x + y * SIZE]);
                }
            }
            Identifier key = Identifier.fromNamespaceAndPath(LinkBuilderClient.MOD_ID, "asset_preview/" + (next++));
            Minecraft.getInstance().getTextureManager().register(key, new DynamicTexture(key::toString, img));
            e.pictures.put(t, key);
        }));
        return null;
    }

    private static Entry entry(AssetLibrary.Asset a) {
        Long stamp = STAMP.get(a.file());
        if (stamp != null && stamp != a.modified()) {
            forget(a.file());
        }
        STAMP.put(a.file(), a.modified());
        Entry e = CACHE.get(a.file());
        if (e == null) {
            e = new Entry();
            CACHE.put(a.file(), e);
            trim();
        }
        return e;
    }

    private static void trim() {
        Iterator<Map.Entry<Path, Entry>> it = CACHE.entrySet().iterator();
        while (CACHE.size() > 96 && it.hasNext()) {
            Map.Entry<Path, Entry> old = it.next();
            release(old.getValue());
            STAMP.remove(old.getKey());
            it.remove();
        }
    }

    private static void release(Entry e) {
        for (Identifier id : e.pictures.values()) {
            Minecraft.getInstance().getTextureManager().release(id);
        }
        e.pictures.clear();
    }

    public static void forget(Path file) {
        Entry e = CACHE.remove(file);
        STAMP.remove(file);
        if (e != null) {
            Minecraft.getInstance().execute(() -> release(e));
        }
    }

    public static void forgetAll() {
        for (Path p : new ArrayList<>(CACHE.keySet())) {
            forget(p);
        }
    }

    // ---------------------------------------------------------------- reading

    /** Sponge schematics (versions 1 to 3), vanilla structures, and Litematica and Axiom files turned into Sponge ones. */
    static Schem read(Path file) {
        try {
            byte[] bytes = java.nio.file.Files.readAllBytes(file);
            var foreign = dev.seraphicness.linkbuilder.common.nbt.ForeignSchematics.convert(bytes, 0);
            if (foreign != null) {
                bytes = dev.seraphicness.linkbuilder.common.nbt.Nbt.writeGzip("", foreign);
            }
            CompoundTag root = NbtIo.readCompressed(new java.io.ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
            if (root.contains("blocks") && root.contains("palette") && root.contains("size")) {
                return structure(root);
            }
            CompoundTag s = root.getCompound("Schematic").orElse(root);
            int w = s.getShortOr("Width", (short) 0) & 0xFFFF, h = s.getShortOr("Height", (short) 0) & 0xFFFF, l = s.getShortOr("Length", (short) 0) & 0xFFFF;
            if ((long) w * h * l > MAX_VOLUME || w * h * l == 0) {
                throw new IllegalArgumentException("size " + w + "x" + h + "x" + l);
            }
            CompoundTag holder = s.getCompound("Blocks").orElse(s);
            CompoundTag palette = holder.getCompoundOrEmpty("Palette");
            byte[] data = holder.getByteArray("Data").or(() -> holder.getByteArray("BlockData")).orElse(new byte[0]);
            // CraftEngine blocks: the file maps the server's numbers to their CraftEngine states.
            CompoundTag custom = s.getCompoundOrEmpty("Metadata").getCompoundOrEmpty("LinkBuilder").getCompoundOrEmpty("States");
            String[] names = new String[palette.size()];
            for (String key : palette.keySet()) {
                int id = palette.getIntOr(key, -1);
                if (id >= 0 && id < names.length) {
                    names[id] = custom.getStringOr(key, key);
                }
            }
            int[] cells = new int[w * h * l];
            int pos = 0, solid = 0;
            for (int i = 0; i < cells.length && pos < data.length; i++) {
                int v = 0, shift = 0;
                byte b;
                do {
                    b = data[pos++];
                    v |= (b & 0x7F) << shift;
                    shift += 7;
                } while ((b & 0x80) != 0 && pos < data.length);
                cells[i] = v;
            }
            for (int v : cells) {
                String n = v < names.length ? names[v] : null;
                solid += n == null || n.endsWith(":air") || n.endsWith(":cave_air") || n.endsWith(":void_air") ? 0 : 1;
            }
            int entities = s.getListOrEmpty("Entities").size();
            return new Schem(w, h, l, names, cells, entities, solid);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** A vanilla structure file: {@code size}, {@code palette} of states and {@code blocks} with {@code pos} and {@code state}. */
    private static Schem structure(CompoundTag root) {
        var size = root.getListOrEmpty("size");
        int w = size.getIntOr(0, 0), h = size.getIntOr(1, 0), l = size.getIntOr(2, 0);
        if ((long) w * h * l > MAX_VOLUME || w * h * l == 0) {
            throw new IllegalArgumentException("size " + w + "x" + h + "x" + l);
        }
        var palette = root.getListOrEmpty("palette");
        // index 0 is air, the palette follows
        String[] names = new String[palette.size() + 1];
        names[0] = "minecraft:air";
        for (int i = 0; i < palette.size(); i++) {
            CompoundTag st = palette.getCompoundOrEmpty(i);
            // 26.3 writes id/properties, older files Name/Properties
            StringBuilder n = new StringBuilder(st.getStringOr("id", st.getStringOr("Name", "minecraft:air")));
            CompoundTag props = st.contains("properties") ? st.getCompoundOrEmpty("properties") : st.getCompoundOrEmpty("Properties");
            if (!props.isEmpty()) {
                n.append('[').append(String.join(",", props.keySet().stream().sorted().map(k -> k + "=" + props.getStringOr(k, "")).toList())).append(']');
            }
            names[i + 1] = n.toString();
        }
        int[] cells = new int[w * h * l];
        int solid = 0;
        for (var t : root.getListOrEmpty("blocks")) {
            if (!(t instanceof CompoundTag b)) {
                continue;
            }
            var pos = b.getListOrEmpty("pos");
            int x = pos.getIntOr(0, -1), y = pos.getIntOr(1, -1), z = pos.getIntOr(2, -1), st = b.getIntOr("state", -1);
            if (x < 0 || y < 0 || z < 0 || x >= w || y >= h || z >= l || st < 0 || st + 1 >= names.length) {
                continue;
            }
            cells[(y * l + z) * w + x] = st + 1;
            String n = names[st + 1];
            solid += n.endsWith(":air") || n.endsWith(":structure_void") ? 0 : 1;
        }
        return new Schem(w, h, l, names, cells, root.getListOrEmpty("entities").size(), solid);
    }

    // ----------------------------------------------------------------- colours

    private static final Direction[] FACES = { Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST };

    private static Colors colors(Schem s) {
        double k = scale(s.w, s.h, s.l);
        int m = (int) Math.clamp(Math.ceil(k), 1, s.palette.length > 300 ? 4 : 8);
        int n = s.palette.length;
        int[][][] faces = new int[n][][];
        boolean[] opaque = new boolean[n], liquid = new boolean[n];
        float[][] bounds = new float[n][];
        ClientState cs = ClientState.get();
        for (int i = 0; i < n; i++) {
            String text = s.palette[i];
            BlockState st = text == null ? null : TextureColors.state(text, cs);
            if (st == null || st.isAir()) {
                continue;
            }
            opaque[i] = st.canOcclude();
            liquid[i] = st.liquid();
            AABB box;
            try {
                var shape = st.getShape(EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO);
                box = shape.isEmpty() || liquid[i] ? new AABB(0, 0, 0, 1, liquid[i] ? 0.875 : 1, 1) : shape.bounds();
            } catch (RuntimeException e) {
                box = new AABB(0, 0, 0, 1, 1, 1);
            }
            bounds[i] = new float[] { (float) box.minX, (float) box.minY, (float) box.minZ, (float) box.maxX, (float) box.maxY, (float) box.maxZ };
            faces[i] = new int[FACES.length][m * m];
            for (int f = 0; f < FACES.length; f++) {
                for (int v = 0; v < m; v++) {
                    for (int u = 0; u < m; u++) {
                        int c;
                        try {
                            c = TextureColors.face(st, FACES[f], u / (double) m, v / (double) m, (u + 1) / (double) m, (v + 1) / (double) m, null, null);
                        } catch (RuntimeException e) {
                            c = TextureColors.of(st);
                        }
                        faces[i][f][u + v * m] = c;
                    }
                }
            }
        }
        return new Colors(m, faces, opaque, bounds, liquid);
    }

    // ---------------------------------------------------------------- drawing

    /** Pixels per block edge so the whole schematic fits. */
    static double scale(int w, int h, int l) {
        return Math.min((SIZE - 8) / (double) (w + l), (SIZE - 8) / ((w + l) / 2.0 + h));
    }

    /**
     * Seen from the corner of larger x, y and z after turning by {@code turn} quarters: the top and the two sides that face
     * that corner are drawn, each texel as a small patch, with a depth buffer.
     */
    static int[] draw(Schem s, Colors c, int turn) {
        int W = s.w, H = s.h, L = s.l;
        int rw = turn % 2 == 0 ? W : L, rl = turn % 2 == 0 ? L : W;
        double k = scale(W, H, L);
        // the sides seen: +rx and +rz, as directions of the file
        int[][] dirs = { { 1, 0, 0 }, { 0, 0, 1 } };
        int faceX, faceZ; // index into FACES
        int[] dx, dz;
        switch (turn) {
            case 1 -> { // rx = L-1-z, rz = x
                dx = new int[] { 0, 0, -1 }; dz = new int[] { 1, 0, 0 }; faceX = 1; faceZ = 4;
            }
            case 2 -> { // rx = W-1-x, rz = L-1-z
                dx = new int[] { -1, 0, 0 }; dz = new int[] { 0, 0, -1 }; faceX = 3; faceZ = 1;
            }
            case 3 -> { // rx = z, rz = W-1-x
                dx = new int[] { 0, 0, 1 }; dz = new int[] { -1, 0, 0 }; faceX = 2; faceZ = 3;
            }
            default -> {
                dx = dirs[0]; dz = dirs[1]; faceX = 4; faceZ = 2;
            }
        }
        double ox = SIZE / 2.0 - (rw - rl) * k / 2, oy = (SIZE - ((rw + rl) * k / 2 + H * k)) / 2 + H * k;
        int[] out = new int[SIZE * SIZE];
        float[] depth = new float[SIZE * SIZE];
        java.util.Arrays.fill(depth, -Float.MAX_VALUE);
        int m = c.m;
        int samples = (int) Math.clamp(Math.ceil(k * 2.2) + 1, 2, 96);
        for (int y = 0; y < H; y++) {
            for (int z = 0; z < L; z++) {
                for (int x = 0; x < W; x++) {
                    int id = s.cells[x + z * W + y * W * L];
                    if (id >= c.faces.length || c.faces[id] == null) {
                        continue;
                    }
                    boolean up = open(s, c, id, x, y + 1, z), sx = open(s, c, id, x + dx[0], y, z + dx[2]), sz = open(s, c, id, x + dz[0], y, z + dz[2]);
                    if (!up && !sx && !sz) {
                        continue;
                    }
                    int rx, rz;
                    switch (turn) {
                        case 1 -> { rx = L - 1 - z; rz = x; }
                        case 2 -> { rx = W - 1 - x; rz = L - 1 - z; }
                        case 3 -> { rx = z; rz = W - 1 - x; }
                        default -> { rx = x; rz = z; }
                    }
                    float[] b = turned(c.bounds[id], turn);
                    int[][] f = c.faces[id];
                    if (up) {
                        face(out, depth, f[0], m, samples, k, ox, oy, rx, y, rz, b, 0, 1.0);
                    }
                    if (sx) {
                        face(out, depth, f[faceX], m, samples, k, ox, oy, rx, y, rz, b, 1, 0.8);
                    }
                    if (sz) {
                        face(out, depth, f[faceZ], m, samples, k, ox, oy, rx, y, rz, b, 2, 0.64);
                    }
                }
            }
        }
        return out;
    }

    /** The block's box after turning, in the turned axes: minX, minY, minZ, maxX, maxY, maxZ. */
    private static float[] turned(float[] b, int turn) {
        return switch (turn) {
            case 1 -> new float[] { 1 - b[5], b[1], b[0], 1 - b[2], b[4], b[3] };
            case 2 -> new float[] { 1 - b[3], b[1], 1 - b[5], 1 - b[0], b[4], 1 - b[2] };
            case 3 -> new float[] { b[2], b[1], 1 - b[3], b[5], b[4], 1 - b[0] };
            default -> b;
        };
    }

    /** Whether the face toward this cell can be seen: nothing that hides it is there. */
    private static boolean open(Schem s, Colors c, int self, int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= s.w || y >= s.h || z >= s.l) {
            return true;
        }
        int id = s.cells[x + z * s.w + y * s.w * s.l];
        if (id >= c.faces.length || c.faces[id] == null) {
            return true;
        }
        return id != self && !c.opaque[id];
    }

    /** @param side 0 top, 1 the +x side, 2 the +z side (turned axes) */
    private static void face(int[] out, float[] depth, int[] tex, int m, int n, double k, double ox, double oy, int bx, int by, int bz, float[] b,
                             int side, double shade) {
        for (int j = 0; j < n; j++) {
            double v = (j + 0.5) / n;
            for (int i = 0; i < n; i++) {
                double u = (i + 0.5) / n;
                double px, py, pz;
                switch (side) {
                    case 0 -> { px = bx + b[0] + (b[3] - b[0]) * u; py = by + b[4]; pz = bz + b[2] + (b[5] - b[2]) * v; }
                    case 1 -> { px = bx + b[3]; py = by + b[4] - (b[4] - b[1]) * v; pz = bz + b[2] + (b[5] - b[2]) * u; }
                    default -> { px = bx + b[0] + (b[3] - b[0]) * u; py = by + b[4] - (b[4] - b[1]) * v; pz = bz + b[5]; }
                }
                int sx = (int) Math.floor(ox + (px - pz) * k), sy = (int) Math.floor(oy + (px + pz) * k / 2 - py * k);
                if (sx < 0 || sy < 0 || sx >= SIZE || sy >= SIZE) {
                    continue;
                }
                float d = (float) (px + py + pz);
                int at = sx + sy * SIZE;
                if (d <= depth[at]) {
                    continue;
                }
                int tu = Math.min(m - 1, (int) (u * m)), tv = Math.min(m - 1, (int) (v * m));
                int rgb = tex[tu + tv * m];
                if (rgb < 0) {
                    continue;
                }
                depth[at] = d;
                double edge = k >= 5 && (u < 0.5 / k * 1.2 || v < 0.5 / k * 1.2 || u > 1 - 0.6 / k || v > 1 - 0.6 / k) ? 0.86 : 1;
                double f = shade * edge;
                out[at] = 0xFF000000 | (int) (((rgb >> 16) & 0xFF) * f) << 16 | (int) (((rgb >> 8) & 0xFF) * f) << 8 | (int) ((rgb & 0xFF) * f);
            }
        }
    }

    /** Pictures waiting for work: the panel keeps asking while they are missing. */
    public static List<Path> cached() {
        return new ArrayList<>(CACHE.keySet());
    }
}
