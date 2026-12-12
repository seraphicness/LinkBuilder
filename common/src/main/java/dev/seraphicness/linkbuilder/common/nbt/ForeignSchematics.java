package dev.seraphicness.linkbuilder.common.nbt;

import dev.seraphicness.linkbuilder.common.i18n.Tr;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns schematic formats of other mods into the Sponge v3 layout the server's schematic reader
 * already understands:
 * <ul>
 *   <li>Litematica {@code .litematic}: gzipped NBT with a {@code Regions} compound. All regions are
 *       merged into one box.</li>
 *   <li>Axiom {@code .bp}: magic {@code 0x0AE5BB36}, an NBT header, a PNG thumbnail and gzipped NBT
 *       with 16³ block sections.</li>
 * </ul>
 * The result is {@code {Schematic: {Version: 3, DataVersion, Metadata, Width, Height, Length, Offset,
 * Blocks: {Palette, Data, BlockEntities}, Entities}}}. {@code Offset} is the minimum corner, so the
 * file's own origin becomes the clipboard's anchor.
 */
public final class ForeignSchematics {

    public static final int AXIOM_MAGIC = 0x0AE5BB36;
    private static final String AIR = "minecraft:air";
    private static final long MAX_VOLUME = 200_000_000L;
    private static final int SECTION = 4096;

    private ForeignSchematics() {
    }

    // ------------------------------------------------------------- detection

    public static boolean isAxiom(byte[] bytes) {
        return bytes.length >= 4 && ((bytes[0] & 0xFF) << 24 | (bytes[1] & 0xFF) << 16 | (bytes[2] & 0xFF) << 8 | (bytes[3] & 0xFF)) == AXIOM_MAGIC;
    }

    public static boolean isLitematic(Map<String, Object> root) {
        return root.get("Regions") instanceof Map<?, ?>;
    }

    /**
     * Reads any schematic file: foreign formats come back converted, everything else as its plain NBT root.
     *
     * @param dataVersion used when the file does not say which game version wrote it
     */
    public static Map<String, Object> read(byte[] bytes, int dataVersion) throws IOException {
        if (isAxiom(bytes)) {
            return fromAxiom(bytes, dataVersion);
        }
        Map<String, Object> root;
        try {
            root = Nbt.read(bytes);
        } catch (IOException | RuntimeException notNbt) {
            // e.g. SuperiorSkyblock's own .schematic layout, or a cut-off download
            throw new IllegalArgumentException(Tr.t("schematic.unreadable", String.valueOf(notNbt.getMessage())));
        }
        return isLitematic(root) ? fromLitematic(root, dataVersion) : root;
    }

    /** The converted file, or null when the bytes are neither a Litematica nor an Axiom file. */
    public static Map<String, Object> convert(byte[] bytes, int dataVersion) throws IOException {
        if (isAxiom(bytes)) {
            return fromAxiom(bytes, dataVersion);
        }
        if (bytes.length < 2 || (bytes[0] & 0xFF) != 0x1F || (bytes[1] & 0xFF) != 0x8B) {
            return null;
        }
        Map<String, Object> root;
        try {
            root = Nbt.read(bytes);
        } catch (IOException notNbt) {
            return null;
        }
        return isLitematic(root) ? fromLitematic(root, dataVersion) : null;
    }

    // ------------------------------------------------------------- Litematica

    private record Region(String name, Map<String, Object> tag, int x, int y, int z, int sx, int sy, int sz, int px, int py, int pz) {
    }

    public static Map<String, Object> fromLitematic(Map<String, Object> root, int dataVersion) {
        Map<String, Object> regions = compound(root.get("Regions"));
        List<Region> list = new ArrayList<>();
        long[] min = { Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE }, max = { Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE };
        for (Map.Entry<String, Object> e : regions.entrySet()) {
            Map<String, Object> r = compound(e.getValue());
            Map<String, Object> pos = compound(r.get("Position")), size = compound(r.get("Size"));
            int px = num(pos.get("x")), py = num(pos.get("y")), pz = num(pos.get("z"));
            int sx = num(size.get("x")), sy = num(size.get("y")), sz = num(size.get("z"));
            if (sx == 0 || sy == 0 || sz == 0) {
                continue;
            }
            // A negative size means the region extends from its position towards smaller coordinates.
            Region reg = new Region(e.getKey(), r, px + (sx < 0 ? sx + 1 : 0), py + (sy < 0 ? sy + 1 : 0), pz + (sz < 0 ? sz + 1 : 0),
                    Math.abs(sx), Math.abs(sy), Math.abs(sz), px, py, pz);
            list.add(reg);
            int[] lo = { reg.x, reg.y, reg.z }, ext = { reg.sx, reg.sy, reg.sz };
            for (int a = 0; a < 3; a++) {
                min[a] = Math.min(min[a], lo[a]);
                max[a] = Math.max(max[a], (long) lo[a] + ext[a] - 1);
            }
        }
        if (list.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("schematic.litematic_has_no_regions"));
        }
        Out out = new Out(min, max);
        for (Region r : list) {
            List<?> palette = list(r.tag.get("BlockStatePalette"));
            String[] states = new String[palette.size()];
            for (int i = 0; i < states.length; i++) {
                states[i] = stateText(palette.get(i));
            }
            long volume = (long) r.sx * r.sy * r.sz;
            if (states.length == 0 || volume > MAX_VOLUME) {
                throw new IllegalArgumentException(Tr.t("schematic.litematic_damaged", r.name));
            }
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(states.length - 1));
            long[] data = r.tag.get("BlockStates") instanceof long[] a ? a : new long[0];
            if ((long) data.length * 64 < volume * bits) {
                throw new IllegalArgumentException(Tr.t("schematic.litematic_damaged", r.name));
            }
            long mask = (1L << bits) - 1;
            int i = 0;
            for (int y = 0; y < r.sy; y++) {
                for (int z = 0; z < r.sz; z++) {
                    for (int x = 0; x < r.sx; x++, i++) {
                        long bit = (long) i * bits;
                        int word = (int) (bit >>> 6), off = (int) (bit & 63);
                        long v = data[word] >>> off;
                        if (off + bits > 64) {
                            v |= data[word + 1] << (64 - off);
                        }
                        int id = (int) (v & mask);
                        if (id < states.length) {
                            out.set(r.x + x, r.y + y, r.z + z, states[id]);
                        }
                    }
                }
            }
            for (Object o : list(r.tag.get("TileEntities"))) {
                Map<String, Object> te = compound(o);
                out.tile(r.x + num(te.get("x")), r.y + num(te.get("y")), r.z + num(te.get("z")), te);
            }
            // Litematica keeps entities relative to the region's position, not its minimum corner.
            for (Object o : list(r.tag.get("Entities"))) {
                Map<String, Object> e = compound(o);
                List<?> p = list(e.get("Pos"));
                if (p.size() == 3) {
                    out.entity(r.px + dbl(p.get(0)), r.py + dbl(p.get(1)), r.pz + dbl(p.get(2)), e);
                }
            }
        }
        Map<String, Object> meta = compound(root.get("Metadata"));
        int version = root.get("MinecraftDataVersion") instanceof Number n ? n.intValue() : dataVersion;
        return out.build(version, str(meta.get("Name")), str(meta.get("Author")), "litematic");
    }

    // ------------------------------------------------------------- Axiom

    private record Section(int x, int y, int z, String[] cells) {
    }

    public static Map<String, Object> fromAxiom(byte[] bytes, int dataVersion) {
        Map<String, Object> header;
        Map<String, Object> body;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            in.readInt();
            byte[] head = block(in, bytes.length);
            Map<String, Object> h;
            try {
                h = Nbt.read(head);
            } catch (IOException badHeader) {
                h = Map.of();
            }
            header = h;
            block(in, bytes.length); // thumbnail
            body = Nbt.read(block(in, bytes.length));
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException(Tr.t("schematic.axiom_blueprint_damaged"));
        }
        List<Section> sections = new ArrayList<>();
        long[] min = { Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE }, max = { Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE };
        for (Object o : list(body.get("BlockRegion"))) {
            Map<String, Object> s = compound(o);
            Section sec = new Section(num(s.get("X")) * 16, num(s.get("Y")) * 16, num(s.get("Z")) * 16, section(compound(s.get("BlockStates"))));
            sections.add(sec);
            for (int i = 0; i < SECTION; i++) {
                if (!isAir(sec.cells[i])) {
                    long[] p = { sec.x + (i & 15), sec.y + (i >> 8), sec.z + ((i >> 4) & 15) };
                    for (int a = 0; a < 3; a++) {
                        min[a] = Math.min(min[a], p[a]);
                        max[a] = Math.max(max[a], p[a]);
                    }
                }
            }
        }
        if (min[0] > max[0]) {
            min = new long[3];
            max = new long[3];
        }
        Out out = new Out(min, max);
        for (Section sec : sections) {
            for (int i = 0; i < SECTION; i++) {
                if (!isAir(sec.cells[i])) {
                    out.set(sec.x + (i & 15), sec.y + (i >> 8), sec.z + ((i >> 4) & 15), sec.cells[i]);
                }
            }
        }
        for (Object o : list(body.get("BlockEntities"))) {
            Map<String, Object> te = compound(o);
            int[] p = te.get("Pos") instanceof int[] a && a.length == 3 ? a
                    : te.containsKey("X") ? new int[] { num(te.get("X")), num(te.get("Y")), num(te.get("Z")) }
                    : new int[] { num(te.get("x")), num(te.get("y")), num(te.get("z")) };
            Map<String, Object> data = te;
            for (String k : List.of("Data", "data", "Nbt", "nbt", "BlockEntity")) {
                if (te.get(k) instanceof Map<?, ?> m) {
                    data = new LinkedHashMap<>(cast(m));
                    if (!data.containsKey("id") && te.get("id") instanceof String id) {
                        data.put("id", id);
                    }
                    break;
                }
            }
            out.tile(p[0], p[1], p[2], data);
        }
        int version = body.get("DataVersion") instanceof Number n ? n.intValue()
                : header.get("DataVersion") instanceof Number n2 ? n2.intValue() : dataVersion;
        return out.build(version, str(header.get("Name")), str(header.get("Author")), "axiom");
    }

    private static byte[] block(DataInputStream in, int limit) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > limit) {
            throw new IOException("Bad length " + n);
        }
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }

    /** One 16³ section like a vanilla chunk section: entries never span two longs. */
    private static String[] section(Map<String, Object> states) {
        List<?> palette = list(states.get("palette"));
        String[] names = new String[palette.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = stateText(palette.get(i));
        }
        String[] cells = new String[SECTION];
        long[] data = states.get("data") instanceof long[] a ? a : null;
        if (names.length == 0) {
            java.util.Arrays.fill(cells, AIR);
            return cells;
        }
        if (names.length == 1 || data == null || data.length == 0) {
            java.util.Arrays.fill(cells, names[0]);
            return cells;
        }
        int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(names.length - 1));
        if (data.length != longsFor(bits)) {
            // Be lenient about the minimum width: take the one the array length implies.
            int found = -1;
            for (int b = 1; b <= 32 && found < 0; b++) {
                if (longsFor(b) == data.length && (1L << b) >= names.length) {
                    found = b;
                }
            }
            if (found < 0) {
                throw new IllegalArgumentException(Tr.t("schematic.axiom_blueprint_damaged"));
            }
            bits = found;
        }
        int perLong = 64 / bits;
        long mask = (1L << bits) - 1;
        for (int i = 0; i < SECTION; i++) {
            int id = (int) ((data[i / perLong] >>> ((i % perLong) * bits)) & mask);
            cells[i] = id < names.length ? names[id] : AIR;
        }
        return cells;
    }

    private static int longsFor(int bits) {
        int perLong = 64 / bits;
        return (SECTION + perLong - 1) / perLong;
    }

    // ------------------------------------------------------------- output

    /** The merged box being filled. */
    private static final class Out {
        final int minX, minY, minZ, w, h, l;
        final int[] cells;
        final Map<String, Object> palette = new LinkedHashMap<>();
        final NbtList tiles = new NbtList(Nbt.COMPOUND), entities = new NbtList(Nbt.COMPOUND);

        Out(long[] min, long[] max) {
            long w = max[0] - min[0] + 1, h = max[1] - min[1] + 1, l = max[2] - min[2] + 1;
            if (w > 65535 || h > 65535 || l > 65535 || w * h * l > MAX_VOLUME) {
                throw new IllegalArgumentException(Tr.t("schematic.invalid_schematic_size_xx", w, h, l));
            }
            this.minX = (int) min[0];
            this.minY = (int) min[1];
            this.minZ = (int) min[2];
            this.w = (int) w;
            this.h = (int) h;
            this.l = (int) l;
            this.cells = new int[(int) (w * h * l)];
            palette.put(AIR, 0);
        }

        private int index(int x, int y, int z) {
            int rx = x - minX, ry = y - minY, rz = z - minZ;
            if (rx < 0 || ry < 0 || rz < 0 || rx >= w || ry >= h || rz >= l) {
                return -1;
            }
            return (ry * l + rz) * w + rx;
        }

        /** Air never overwrites: overlapping regions keep the block. */
        void set(int x, int y, int z, String state) {
            int idx = index(x, y, z);
            if (idx < 0 || isAir(state)) {
                return;
            }
            Object id = palette.get(state);
            if (id == null) {
                id = palette.size();
                palette.put(state, id);
            }
            cells[idx] = (Integer) id;
        }

        void tile(int x, int y, int z, Map<String, Object> raw) {
            int idx = index(x, y, z);
            if (idx < 0) {
                return;
            }
            Map<String, Object> data = new LinkedHashMap<>(raw);
            for (String k : List.of("x", "y", "z", "X", "Y", "Z", "Pos", "id", "Id")) {
                data.remove(k);
            }
            String id = raw.get("id") instanceof String s ? s : raw.get("Id") instanceof String s2 ? s2 : blockId(idx);
            Map<String, Object> te = new LinkedHashMap<>();
            te.put("Pos", new int[] { x - minX, y - minY, z - minZ });
            te.put("Id", id);
            te.put("Data", data);
            tiles.add(te);
        }

        private String blockId(int idx) {
            for (Map.Entry<String, Object> e : palette.entrySet()) {
                if (e.getValue().equals(cells[idx])) {
                    int b = e.getKey().indexOf('[');
                    return b < 0 ? e.getKey() : e.getKey().substring(0, b);
                }
            }
            return AIR;
        }

        void entity(double x, double y, double z, Map<String, Object> raw) {
            if (!(raw.get("id") instanceof String id)) {
                return;
            }
            Map<String, Object> data = new LinkedHashMap<>(raw);
            data.remove("id");
            NbtList pos = new NbtList(Nbt.DOUBLE, List.of(x - minX, y - minY, z - minZ));
            data.put("Pos", pos);
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("Pos", pos);
            e.put("Id", id);
            e.put("Data", data);
            entities.add(e);
        }

        Map<String, Object> build(int dataVersion, String name, String author, String source) {
            ByteArrayOutputStream data = new ByteArrayOutputStream(cells.length);
            for (int c : cells) {
                while ((c & ~0x7F) != 0) {
                    data.write((c & 0x7F) | 0x80);
                    c >>>= 7;
                }
                data.write(c);
            }
            Map<String, Object> blocks = new LinkedHashMap<>();
            blocks.put("Palette", palette);
            blocks.put("Data", data.toByteArray());
            blocks.put("BlockEntities", tiles);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("Name", name);
            meta.put("Author", author);
            meta.put("Source", source);
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("Version", 3);
            s.put("DataVersion", dataVersion);
            s.put("Metadata", meta);
            s.put("Width", (short) w);
            s.put("Height", (short) h);
            s.put("Length", (short) l);
            s.put("Offset", new int[] { minX, minY, minZ });
            s.put("Blocks", blocks);
            s.put("Entities", entities);
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("Schematic", s);
            return root;
        }
    }

    // ------------------------------------------------------------- helpers

    private static boolean isAir(String state) {
        return state == null || state.equals(AIR) || state.equals("air");
    }

    /** {@code {Name, Properties: {k: v}}} (or 26.3's {@code id, properties}) → {@code name[k=v,...]}. */
    private static String stateText(Object entry) {
        Map<String, Object> m = compound(entry);
        String name = str(m.containsKey("Name") ? m.get("Name") : m.get("id"));
        if (name.isEmpty()) {
            return AIR;
        }
        if (!name.contains(":")) {
            name = "minecraft:" + name;
        }
        Map<String, Object> props = compound(m.containsKey("Properties") ? m.get("Properties") : m.get("properties"));
        if (props.isEmpty()) {
            return name;
        }
        StringBuilder sb = new StringBuilder(name).append('[');
        boolean first = true;
        for (Map.Entry<String, Object> p : props.entrySet()) {
            sb.append(first ? "" : ",").append(p.getKey()).append('=').append(p.getValue());
            first = false;
        }
        return sb.append(']').toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

    private static Map<String, Object> compound(Object o) {
        return o instanceof Map<?, ?> m ? cast(m) : Map.of();
    }

    private static List<?> list(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    private static int num(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    private static double dbl(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
