package dev.seraphicness.linkbuilder.paper.clipboard;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.nbt.Nbt;
import dev.seraphicness.linkbuilder.common.nbt.NbtList;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.DataFix;
import dev.seraphicness.linkbuilder.paper.world.TileNbt;
import net.minecraft.core.Direction;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Clipboard ↔ schematic files: Sponge {@code .schem} (WorldEdit's format; v3 written, v1–v3 read),
 * vanilla structure {@code .nbt}, and reading legacy MCEdit {@code .schematic}. Works on
 * immutable clipboards only, so it runs off the main thread.
 *
 * <p>CraftEngine content survives in both directions:
 * <ul>
 *   <li>Blocks are written under their server registry name, exactly like WorldEdit does. Those
 *       names ({@code craftengine:custom_12}) are only numbers that differ between servers, so the
 *       file also maps each one to its CraftEngine state ({@code LinkBuilder.States}), which is
 *       what reading uses.</li>
 *   <li>Furniture is written as the tagged item display CraftEngine keeps in the world, and
 *       furniture in WorldEdit's own entity schematics is recognised here.</li>
 * </ul>
 */
public final class SchematicIO {

    private static final String FURNITURE_ID = "craftengine:furniture_id";
    private static final String FURNITURE_DATA = "craftengine:furniture_extra_data";
    /** Data versions of 1.12.2 ({@code .schematic}) and 1.13.2 (Sponge v1, which stores none). */
    private static final int V1_12 = 1343, V1_13 = 1631;

    /** @param missing block states the server does not know (read as air) */
    public record Result(Clipboard clip, Set<String> missing) {
    }

    private final BlockCodec codec;

    public SchematicIO(BlockCodec codec) {
        this.codec = codec;
    }

    // --------------------------------------------------------------- writing

    public Map<String, Object> toSponge(Clipboard clip, String name, String author) {
        Box b = clip.sourceBox();
        if (b.sizeX() > 65535 || b.sizeY() > 65535 || b.sizeZ() > 65535) {
            throw new IllegalArgumentException(Tr.t("schematic.too_large_to_save_as_a"));
        }
        BlockPos anchor = clip.anchor().subtract(b.min());
        Map<String, Object> palette = new LinkedHashMap<>();
        Map<BlockData, Integer> ids = new HashMap<>();
        Map<String, Object> custom = new LinkedHashMap<>();
        ByteArrayOutputStream data = new ByteArrayOutputStream(clip.volume());
        NbtList tiles = new NbtList(Nbt.COMPOUND);
        // Sponge order: index = x + z*W + y*W*L — the same as the clipboard's y-z-x order.
        for (int i = 0; i < clip.volume(); i++) {
            BlockData d = clip.block(i) == null ? BlockCodec.AIR : clip.block(i);
            writeVarInt(data, ids.computeIfAbsent(d, k -> {
                String key = k.getAsString();
                if (codec.isCustom(k)) {
                    custom.put(key, codec.encode(k));
                }
                Integer known = (Integer) palette.putIfAbsent(key, palette.size());
                return known != null ? known : palette.size() - 1;
            }));
            Map<String, Object> nbt = tile(clip.tile(i));
            if (nbt != null) {
                BlockPos rel = clip.relative(i).offset(anchor);
                Map<String, Object> te = new LinkedHashMap<>();
                te.put("Pos", new int[] { rel.x(), rel.y(), rel.z() });
                te.put("Id", String.valueOf(nbt.getOrDefault("id", d.getMaterial().getKey().asString())));
                te.put("Data", nbt);
                tiles.add(te);
            }
        }
        NbtList entities = new NbtList(Nbt.COMPOUND);
        for (Placed p : entities(clip)) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("Pos", doubles(p.x, p.y, p.z));
            e.put("Id", String.valueOf(p.nbt.get("id")));
            e.put("Data", p.nbt);
            entities.add(e);
        }
        Map<String, Object> blocks = new LinkedHashMap<>();
        blocks.put("Palette", palette);
        blocks.put("Data", data.toByteArray());
        blocks.put("BlockEntities", tiles);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("Name", name);
        meta.put("Author", author);
        meta.put("Date", System.currentTimeMillis());
        meta.put("LinkBuilder", states(custom));
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("Version", 3);
        s.put("DataVersion", DataFix.current());
        s.put("Metadata", meta);
        s.put("Width", (short) b.sizeX());
        s.put("Height", (short) b.sizeY());
        s.put("Length", (short) b.sizeZ());
        s.put("Offset", new int[] { -anchor.x(), -anchor.y(), -anchor.z() });
        s.put("Blocks", blocks);
        s.put("Entities", entities);
        if (clip.biomes() != null) {
            Map<String, Object> names = new LinkedHashMap<>();
            ByteArrayOutputStream cells = new ByteArrayOutputStream(clip.volume());
            for (org.bukkit.block.Biome biome : clip.biomes()) {
                String key = biome == null ? "minecraft:plains" : biome.getKey().asString();
                Integer id = (Integer) names.get(key);
                if (id == null) {
                    id = names.size();
                    names.put(key, id);
                }
                writeVarInt(cells, id);
            }
            Map<String, Object> biomes = new LinkedHashMap<>();
            biomes.put("Palette", names);
            biomes.put("Data", cells.toByteArray());
            s.put("Biomes", biomes);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("Schematic", s);
        return root;
    }

    public Map<String, Object> toStructure(Clipboard clip, String author) {
        Box b = clip.sourceBox();
        BlockPos anchor = clip.anchor().subtract(b.min());
        NbtList palette = new NbtList(Nbt.COMPOUND);
        Map<String, Object> custom = new LinkedHashMap<>();
        Map<BlockData, Integer> ids = new HashMap<>();
        NbtList blocks = new NbtList(Nbt.COMPOUND);
        for (int i = 0; i < clip.volume(); i++) {
            BlockData d = clip.block(i);
            if (d == null) {
                continue;
            }
            int id = ids.computeIfAbsent(d, k -> {
                BlockStateString s = BlockStateString.parse(k.getAsString());
                Map<String, Object> m = new LinkedHashMap<>();
                // 26.3 reads id/properties; Name/Properties keep the file loading in older versions and tools.
                m.put("Name", s.id());
                m.put("id", s.id());
                if (!s.properties().isEmpty()) {
                    m.put("Properties", new LinkedHashMap<String, Object>(s.properties()));
                    m.put("properties", new LinkedHashMap<String, Object>(s.properties()));
                }
                palette.add(m);
                if (codec.isCustom(k)) {
                    custom.put(s.toString(), codec.encode(k));
                }
                return palette.size() - 1;
            });
            BlockPos rel = clip.relative(i).offset(anchor);
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("pos", new NbtList(Nbt.INT, List.of(rel.x(), rel.y(), rel.z())));
            e.put("state", id);
            Map<String, Object> nbt = tile(clip.tile(i));
            if (nbt != null) {
                e.put("nbt", nbt);
            }
            blocks.add(e);
        }
        NbtList entities = new NbtList(Nbt.COMPOUND);
        for (Placed p : entities(clip)) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("pos", doubles(p.x, p.y, p.z));
            e.put("blockPos", new NbtList(Nbt.INT, List.of((int) Math.floor(p.x), (int) Math.floor(p.y), (int) Math.floor(p.z))));
            e.put("nbt", p.nbt);
            entities.add(e);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("DataVersion", DataFix.current());
        root.put("author", author);
        root.put("size", new NbtList(Nbt.INT, List.of(b.sizeX(), b.sizeY(), b.sizeZ())));
        root.put("palette", palette);
        root.put("blocks", blocks);
        root.put("entities", entities);
        root.put("LinkBuilder", states(custom));
        return root;
    }

    private static Map<String, Object> states(Map<String, Object> custom) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("States", custom);
        return m;
    }

    private record Placed(double x, double y, double z, Map<String, Object> nbt) {
    }

    /** Plain entities and furniture, positioned from the minimum corner. */
    private static List<Placed> entities(Clipboard clip) {
        BlockPos anchor = clip.anchor().subtract(clip.sourceBox().min());
        List<Placed> out = new ArrayList<>();
        for (FurnitureSnapshot f : clip.furniture()) {
            Map<String, Object> tags = new LinkedHashMap<>();
            tags.put(FURNITURE_ID, f.id());
            if (f.data() != null && f.data().length > 0) {
                tags.put(FURNITURE_DATA, f.data());
            }
            Map<String, Object> nbt = new LinkedHashMap<>();
            nbt.put("id", "minecraft:item_display");
            nbt.put("BukkitValues", tags);
            out.add(placed(anchor, f.x(), f.y(), f.z(), f.yaw(), f.pitch(), nbt));
        }
        for (Clipboard.EntitySnapshot e : clip.entities()) {
            try {
                Map<String, Object> nbt = new LinkedHashMap<>(Nbt.read(e.data()));
                nbt.remove("UUID");
                out.add(placed(anchor, e.x(), e.y(), e.z(), e.yaw(), e.pitch(), nbt));
            } catch (IOException unreadable) {
                // Nothing a schematic could hold.
            }
        }
        return out;
    }

    private static Placed placed(BlockPos anchor, double x, double y, double z, float yaw, float pitch, Map<String, Object> nbt) {
        double px = anchor.x() + x, py = anchor.y() + y, pz = anchor.z() + z;
        nbt.put("Pos", doubles(px, py, pz));
        if (nbt.containsKey("block_pos")) {
            nbt.put("block_pos", new int[] { (int) Math.floor(px), (int) Math.floor(py), (int) Math.floor(pz) });
        }
        nbt.put("Rotation", new NbtList(Nbt.FLOAT, List.of(yaw, pitch)));
        return new Placed(px, py, pz, nbt);
    }

    private static NbtList doubles(double x, double y, double z) {
        return new NbtList(Nbt.DOUBLE, List.of(x, y, z));
    }

    private static Map<String, Object> tile(BlockState t) {
        String snbt = t == null ? null : TileNbt.save(t);
        return snbt == null ? null : Nbt.parseCompound(snbt);
    }

    private static void writeVarInt(ByteArrayOutputStream out, int v) {
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    // --------------------------------------------------------------- reading

    /** Reads any supported format; the contents decide which. */
    public Result read(Map<String, Object> root) {
        if (root.containsKey("palette") && root.containsKey("blocks")) {
            return structure(root);
        }
        Map<String, Object> s = root.get("Schematic") instanceof Map<?, ?> m ? cast(m) : root;
        return s.get("Blocks") instanceof byte[] ? legacy(s) : sponge(s);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private static int num(Object o, int def) {
        return o instanceof Number n ? n.intValue() : def;
    }

    private static List<?> list(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    /** Width, height and length of any schematic root this class or a blueprint reads, or null if it names none. */
    public static int[] size(Map<String, Object> root) {
        if (root.get("Size") instanceof int[] s && s.length == 3) {
            return s.clone();
        }
        if (root.get("size") instanceof List<?> s && s.size() == 3) {
            return new int[] { num(s.get(0), 0), num(s.get(1), 0), num(s.get(2), 0) };
        }
        Map<String, Object> s = root.get("Schematic") instanceof Map<?, ?> m ? cast(m) : root;
        if (s.containsKey("Width") && s.containsKey("Height") && s.containsKey("Length")) {
            return new int[] { num(s.get("Width"), 0) & 0xFFFF, num(s.get("Height"), 0) & 0xFFFF, num(s.get("Length"), 0) & 0xFFFF };
        }
        return null;
    }

    /**
     * Refuses, before any of it is decoded, a schematic the server has no memory for (about 12 bytes a cell while it
     * is read) or one past the 200M-cell cap. How many blocks a paste may place is still checked when pasting.
     */
    public static void checkSize(Map<String, Object> root) {
        int[] s = size(root);
        if (s == null) {
            return;
        }
        long v = (long) s[0] * s[1] * s[2];
        Runtime rt = Runtime.getRuntime();
        long free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
        long cap = Math.min(200_000_000L, Math.max(0, free / 12));
        if (v > cap) {
            throw new IllegalArgumentException(Tr.t("schematic.too_big", s[0], s[1], s[2], String.format("%,d", v), String.format("%,d", cap)));
        }
    }

    private static int volume(int w, int h, int l) {
        long v = (long) w * h * l;
        if (w <= 0 || h <= 0 || l <= 0 || v > 200_000_000L) {
            throw new IllegalArgumentException(Tr.t("schematic.invalid_schematic_size_xx", w, h, l));
        }
        return (int) v;
    }

    private static Box box(int w, int h, int l) {
        return new Box(BlockPos.ZERO, new BlockPos(w - 1, h - 1, l - 1));
    }

    /** State text → block: the CraftEngine mapping first, then the (upgraded) registry name. */
    private BlockData state(String key, Map<?, ?> custom, int version, Set<String> missing) {
        Object ce = custom.get(key);
        String text = ce != null ? String.valueOf(ce) : DataFix.state(key, version);
        try {
            return codec.decode(text);
        } catch (IllegalArgumentException e) {
            missing.add(text);
            return BlockCodec.AIR;
        }
    }

    private static Map<?, ?> customStates(Map<String, Object> holder) {
        return holder.get("LinkBuilder") instanceof Map<?, ?> lb && lb.get("States") instanceof Map<?, ?> st ? st : Map.of();
    }

    private static void loadTile(BlockData[] blocks, int idx, Map<String, Object> nbt, int version, Map<Integer, BlockState> tiles) {
        if (idx < 0 || idx >= blocks.length || blocks[idx] == null) {
            return;
        }
        BlockState st = blocks[idx].createBlockState();
        if (TileNbt.load(st, Nbt.toSnbt(DataFix.blockEntity(nbt, version)))) {
            tiles.put(idx, st);
        }
    }

    private Result sponge(Map<String, Object> s) {
        int w = num(s.get("Width"), 0) & 0xFFFF, h = num(s.get("Height"), 0) & 0xFFFF, l = num(s.get("Length"), 0) & 0xFFFF;
        int version = num(s.get("DataVersion"), V1_13);
        boolean v3 = s.get("Blocks") instanceof Map<?, ?>;
        Map<String, Object> holder = v3 ? cast((Map<?, ?>) s.get("Blocks")) : s;
        if (!(holder.get("Palette") instanceof Map<?, ?> palette) || !(holder.get(v3 ? "Data" : "BlockData") instanceof byte[] data)) {
            throw new IllegalArgumentException(Tr.t("schematic.unsupported_schematic_format"));
        }
        Map<String, Object> meta = s.get("Metadata") instanceof Map<?, ?> m ? cast(m) : Map.of();
        Map<?, ?> custom = customStates(meta);
        Set<String> missing = new TreeSet<>();
        Map<Integer, BlockData> byId = new HashMap<>();
        palette.forEach((k, v) -> byId.put(num(v, -1), state(String.valueOf(k), custom, version, missing)));
        BlockData[] blocks = new BlockData[volume(w, h, l)];
        int[] ids = varInts(data, blocks.length);
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = byId.getOrDefault(ids[i], BlockCodec.AIR);
        }
        Map<Integer, BlockState> tiles = new HashMap<>();
        for (Object o : list(holder.containsKey("BlockEntities") ? holder.get("BlockEntities") : holder.get("TileEntities"))) {
            Map<String, Object> te = cast((Map<?, ?>) o);
            if (te.get("Pos") instanceof int[] p) {
                Map<String, Object> nbt = new LinkedHashMap<>(te.get("Data") instanceof Map<?, ?> m ? cast(m) : te);
                nbt.remove("Pos");
                nbt.remove("Id");
                nbt.put("id", String.valueOf(te.get("Id")));
                loadTile(blocks, (p[1] * l + p[2]) * w + p[0], nbt, version, tiles);
            }
        }
        // v3: Offset = corner − origin, entities from the corner. v1/v2 (WorldEdit): Offset is the
        // corner's world position, entities are in world coordinates, corner − origin is metadata.
        int[] off = s.get("Offset") instanceof int[] o && o.length == 3 ? o : new int[3];
        BlockPos corner = v3 ? BlockPos.ZERO : new BlockPos(off[0], off[1], off[2]);
        BlockPos anchor = v3 ? new BlockPos(-off[0], -off[1], -off[2])
                : new BlockPos(-num(meta.get("WEOffsetX"), 0), -num(meta.get("WEOffsetY"), 0), -num(meta.get("WEOffsetZ"), 0));
        Contents found = new Contents(anchor, version);
        for (Object o : list(s.get("Entities"))) {
            Map<String, Object> e = cast((Map<?, ?>) o);
            Map<String, Object> nbt = new LinkedHashMap<>(e.get("Data") instanceof Map<?, ?> m ? cast(m) : e);
            nbt.remove("Id");
            nbt.put("id", String.valueOf(e.get("Id")));
            found.add(list(e.get("Pos")), corner, nbt);
        }
        Clipboard clip = new Clipboard(box(w, h, l), anchor, blocks, tiles, found.furniture, found.entities);
        clip.setBiomes(biomes(s, w * l, blocks.length));
        return new Result(clip, missing);
    }

    /** v3 stores a biome per block, v2 one per column. */
    private static org.bukkit.block.Biome[] biomes(Map<String, Object> s, int columns, int volume) {
        boolean v3 = s.get("Biomes") instanceof Map<?, ?>;
        Map<String, Object> from = v3 ? cast((Map<?, ?>) s.get("Biomes")) : s;
        if (!(from.get(v3 ? "Palette" : "BiomePalette") instanceof Map<?, ?> palette) || !(from.get(v3 ? "Data" : "BiomeData") instanceof byte[] data)) {
            return null;
        }
        Map<Integer, org.bukkit.block.Biome> byId = new HashMap<>();
        palette.forEach((k, v) -> byId.put(num(v, -1), dev.seraphicness.linkbuilder.paper.world.Biomes.find(String.valueOf(k))));
        int[] ids = varInts(data, v3 ? volume : columns);
        org.bukkit.block.Biome[] out = new org.bukkit.block.Biome[volume];
        for (int i = 0; i < volume; i++) {
            out[i] = byId.get(ids[v3 ? i : i % columns]);
        }
        return out;
    }

    private static int[] varInts(byte[] data, int count) {
        int[] out = new int[count];
        int pos = 0;
        for (int i = 0; i < count; i++) {
            int shift = 0, b;
            do {
                if (pos >= data.length || shift > 28) {
                    throw new IllegalArgumentException(Tr.t("schematic.the_schematics_block_data_is_corrupted"));
                }
                b = data[pos++];
                out[i] |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0);
        }
        return out;
    }

    private Result structure(Map<String, Object> root) {
        List<?> size = list(root.get("size"));
        if (size.size() != 3) {
            throw new IllegalArgumentException(Tr.t("schematic.unsupported_schematic_format"));
        }
        int w = num(size.get(0), 0), h = num(size.get(1), 0), l = num(size.get(2), 0);
        int version = num(root.get("DataVersion"), 0);
        Map<?, ?> custom = customStates(root);
        Set<String> missing = new TreeSet<>();
        List<BlockData> states = new ArrayList<>();
        for (Object p : list(root.get("palette"))) {
            states.add(state(DataFix.text((Map<?, ?>) p), custom, version, missing));
        }
        BlockData[] blocks = new BlockData[volume(w, h, l)];
        Map<Integer, BlockState> tiles = new HashMap<>();
        for (Object o : list(root.get("blocks"))) {
            Map<?, ?> e = (Map<?, ?>) o;
            List<?> p = list(e.get("pos"));
            int idx = (num(p.get(1), 0) * l + num(p.get(2), 0)) * w + num(p.get(0), 0);
            if (idx < 0 || idx >= blocks.length) {
                continue;
            }
            blocks[idx] = states.get(num(e.get("state"), 0));
            if (e.get("nbt") instanceof Map<?, ?> nbt) {
                loadTile(blocks, idx, cast(nbt), version, tiles);
            }
        }
        Contents found = new Contents(BlockPos.ZERO, version);
        for (Object o : list(root.get("entities"))) {
            Map<?, ?> e = (Map<?, ?>) o;
            if (e.get("nbt") instanceof Map<?, ?> nbt) {
                found.add(list(e.get("pos")), BlockPos.ZERO, new LinkedHashMap<>(cast(nbt)));
            }
        }
        return new Result(new Clipboard(box(w, h, l), BlockPos.ZERO, blocks, tiles, found.furniture, found.entities), missing);
    }

    /** MCEdit/WorldEdit 1.12 {@code .schematic}: numeric ids + data. */
    @SuppressWarnings("deprecation")
    private Result legacy(Map<String, Object> s) {
        int w = num(s.get("Width"), 0) & 0xFFFF, h = num(s.get("Height"), 0) & 0xFFFF, l = num(s.get("Length"), 0) & 0xFFFF;
        BlockData[] blocks = new BlockData[volume(w, h, l)];
        if (!(s.get("Blocks") instanceof byte[] ids) || !(s.get("Data") instanceof byte[] data) || ids.length < blocks.length
                || data.length < blocks.length) {
            throw new IllegalArgumentException(Tr.t("schematic.unsupported_schematic_format"));
        }
        byte[] high = s.get("AddBlocks") instanceof byte[] a ? a : new byte[0];
        Map<Integer, Material> byId = new HashMap<>();
        for (Material m : Material.values()) {
            if (m.isLegacy() && m.getId() < 256) {
                byId.putIfAbsent(m.getId(), m);
            }
        }
        Set<String> missing = new TreeSet<>();
        Map<Integer, BlockData> cache = new HashMap<>();
        for (int i = 0; i < blocks.length; i++) {
            int add = (i >> 1) < high.length ? ((i & 1) == 0 ? high[i >> 1] & 0xF : (high[i >> 1] >> 4) & 0xF) : 0;
            int id = (ids[i] & 0xFF) | add << 8, meta = data[i] & 0xF;
            blocks[i] = cache.computeIfAbsent(id << 4 | meta, k -> {
                Material m = byId.get(id);
                if (m == null) {
                    missing.add(id + ":" + meta);
                    return BlockCodec.AIR;
                }
                return Bukkit.getUnsafe().fromLegacy(m, (byte) meta);
            });
        }
        Map<Integer, BlockState> tiles = new HashMap<>();
        for (Object o : list(s.get("TileEntities"))) {
            Map<String, Object> te = cast((Map<?, ?>) o);
            loadTile(blocks, (num(te.get("y"), 0) * l + num(te.get("z"), 0)) * w + num(te.get("x"), 0), te, V1_12, tiles);
        }
        BlockPos anchor = new BlockPos(-num(s.get("WEOffsetX"), 0), -num(s.get("WEOffsetY"), 0), -num(s.get("WEOffsetZ"), 0));
        return new Result(new Clipboard(box(w, h, l), anchor, blocks, tiles, List.of()), missing);
    }

    /** Sorts file entities into CraftEngine furniture and plain entities. */
    private static final class Contents {
        final List<FurnitureSnapshot> furniture = new ArrayList<>();
        final List<Clipboard.EntitySnapshot> entities = new ArrayList<>();
        private final BlockPos anchor;
        private final int version;

        Contents(BlockPos anchor, int version) {
            this.anchor = anchor;
            this.version = version;
        }

        private static double at(List<?> l, int i) {
            return ((Number) l.get(i)).doubleValue();
        }

        private static double between(double v) {
            return Math.abs(v - Math.rint(v)) < 0.1 ? 0.5 : 0;
        }

        void add(List<?> pos, BlockPos corner, Map<String, Object> raw) {
            if (pos.size() != 3) {
                return;
            }
            double x = at(pos, 0) - corner.x() - anchor.x(), y = at(pos, 1) - corner.y() - anchor.y(), z = at(pos, 2) - corner.z() - anchor.z();
            List<?> rot = list(raw.get("Rotation"));
            float yaw = rot.size() == 2 ? (float) at(rot, 0) : 0, pitch = rot.size() == 2 ? (float) at(rot, 1) : 0;
            if (raw.get("BukkitValues") instanceof Map<?, ?> tags && tags.get(FURNITURE_ID) instanceof String id) {
                furniture.add(new FurnitureSnapshot(id, tags.get(FURNITURE_DATA) instanceof byte[] d ? d : new byte[0], x, y, z, yaw, pitch));
                return;
            }
            Map<String, Object> nbt = new LinkedHashMap<>(DataFix.entity(raw, version));
            if (nbt.containsKey("block_pos")) {
                // Item frames and paintings belong to a cell; the stored one is from the original world.
                if (nbt.get("facing") instanceof Number facing) {
                    // The middle of an even-sized painting lies between cells, half a block to its left and up.
                    Direction side = Direction.from2DDataValue(facing.intValue()).getCounterClockWise();
                    x -= between(x * side.getStepX() + z * side.getStepZ()) * side.getStepX();
                    z -= between(x * side.getStepX() + z * side.getStepZ()) * side.getStepZ();
                    y -= between(y);
                }
                x = Math.floor(x) + 0.5;
                y = Math.floor(y) + 0.5;
                z = Math.floor(z) + 0.5;
                nbt.put("Pos", doubles(x, y, z));
                nbt.put("block_pos", new int[] { (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z) });
            }
            nbt.remove("UUID");
            nbt.put("DataVersion", DataFix.current());
            try {
                entities.add(new Clipboard.EntitySnapshot(Nbt.writeGzip("", nbt), x, y, z, yaw, pitch));
            } catch (IOException impossible) {
                throw new UncheckedIOException(impossible);
            }
        }
    }
}
