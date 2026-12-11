package dev.seraphicness.linkbuilder.common.nbt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ForeignSchematicsTest {

    private static final int DATA_VERSION = 4999;

    // ------------------------------------------------------------- helpers

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> xyz(int x, int y, int z) {
        return map("x", x, "y", y, "z", z);
    }

    private static Map<String, Object> state(String name, Object... props) {
        return props.length == 0 ? map("Name", name) : map("Name", name, "Properties", map(props));
    }

    private static NbtList compounds(Object... items) {
        return new NbtList(Nbt.COMPOUND, List.of(items));
    }

    /** Litematica packing: entries run on across long boundaries. */
    private static long[] packTight(int[] ids, int bits) {
        long[] out = new long[(int) (((long) ids.length * bits + 63) / 64)];
        for (int i = 0; i < ids.length; i++) {
            long bit = (long) i * bits;
            int word = (int) (bit >>> 6), off = (int) (bit & 63);
            out[word] |= (long) ids[i] << off;
            if (off + bits > 64) {
                out[word + 1] |= (long) ids[i] >>> (64 - off);
            }
        }
        return out;
    }

    /** Chunk-section packing: whole entries per long. */
    private static long[] packSection(int[] ids, int bits) {
        int perLong = 64 / bits;
        long[] out = new long[(ids.length + perLong - 1) / perLong];
        for (int i = 0; i < ids.length; i++) {
            out[i / perLong] |= (long) ids[i] << ((i % perLong) * bits);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> m(Object o) {
        return (Map<String, Object>) o;
    }

    /** Decoded Sponge v3 output: state per cell plus the raw tag. */
    private record Sponge(Map<String, Object> s, int w, int h, int l, String[] cells) {
        String at(int x, int y, int z) {
            return cells[(y * l + z) * w + x];
        }
    }

    private static Sponge decode(Map<String, Object> root) {
        Map<String, Object> s = m(root.get("Schematic"));
        assertEquals(3, s.get("Version"));
        int w = ((Short) s.get("Width")) & 0xFFFF, h = ((Short) s.get("Height")) & 0xFFFF, l = ((Short) s.get("Length")) & 0xFFFF;
        Map<String, Object> blocks = m(s.get("Blocks"));
        Map<Integer, String> byId = new HashMap<>();
        m(blocks.get("Palette")).forEach((k, v) -> byId.put((Integer) v, k));
        byte[] data = (byte[]) blocks.get("Data");
        String[] cells = new String[w * h * l];
        int pos = 0;
        for (int i = 0; i < cells.length; i++) {
            int v = 0, shift = 0, b;
            do {
                b = data[pos++];
                v |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0);
            cells[i] = byId.get(v);
        }
        assertEquals(data.length, pos);
        return new Sponge(s, w, h, l, cells);
    }

    private static byte[] gzipNbt(Map<String, Object> root) throws IOException {
        return Nbt.writeGzip("", root);
    }

    // ------------------------------------------------------------- Litematica

    private static final String[] PALETTE_A = { "minecraft:air", "minecraft:stone", "minecraft:dirt", "minecraft:oak_log[axis=x]",
            "minecraft:chest[facing=north,type=single]" };

    private static int idA(int i) {
        return i == 21 ? 4 : (i * 2 + 1) % 5 == 4 ? 1 : (i * 2 + 1) % 5;
    }

    private static byte[] litematic() throws IOException {
        // Region A: size x is negative, so it spans x = -3..0; 4x2x3 = 24 cells at 3 bits, cell 21 crosses a long.
        int[] ids = new int[24];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = idA(i);
        }
        Map<String, Object> chest = map("id", "minecraft:chest", "x", 1, "y", 1, "z", 2,
                "Items", compounds(map("Slot", (byte) 0, "id", "minecraft:diamond", "count", 3)));
        Map<String, Object> a = map("Position", xyz(0, 0, 0), "Size", xyz(-4, 2, 3),
                "BlockStatePalette", compounds(state("minecraft:air"), state("minecraft:stone"), state("minecraft:dirt"),
                        state("minecraft:oak_log", "axis", "x"), state("minecraft:chest", "facing", "north", "type", "single")),
                "BlockStates", packTight(ids, 3),
                "TileEntities", compounds(chest),
                "Entities", new NbtList(Nbt.COMPOUND));
        assertEquals(2, ((long[]) a.get("BlockStates")).length);
        // Region B: a 1x2x1 glass pillar at (5,1,0) with an armor stand.
        Map<String, Object> stand = map("id", "minecraft:armor_stand", "Pos", new NbtList(Nbt.DOUBLE, List.of(0.5, 0.0, 0.5)));
        Map<String, Object> b = map("Position", xyz(5, 1, 0), "Size", xyz(1, 2, 1),
                "BlockStatePalette", compounds(state("minecraft:air"), state("minecraft:glass")),
                "BlockStates", packTight(new int[] { 1, 1 }, 2),
                "TileEntities", new NbtList(Nbt.COMPOUND),
                "Entities", compounds(stand));
        return gzipNbt(map("Version", 6, "MinecraftDataVersion", 3700,
                "Metadata", map("Name", "Test", "Author", "Builder", "RegionCount", 2),
                "Regions", map("A", a, "B", b)));
    }

    @Test
    void litematicRegionsMerge() throws IOException {
        byte[] bytes = litematic();
        Map<String, Object> root = ForeignSchematics.convert(bytes, DATA_VERSION);
        assertNotNull(root);
        assertTrue(ForeignSchematics.read(bytes, DATA_VERSION).containsKey("Schematic"));
        Sponge sp = decode(root);
        assertEquals(List.of(9, 3, 3), List.of(sp.w, sp.h, sp.l));
        assertArrayEquals(new int[] { -3, 0, 0 }, (int[]) sp.s.get("Offset"));
        assertEquals(3700, sp.s.get("DataVersion"));
        assertEquals("Builder", m(sp.s.get("Metadata")).get("Author"));

        for (int y = 0; y < 2; y++) {
            for (int z = 0; z < 3; z++) {
                for (int x = 0; x < 4; x++) {
                    assertEquals(PALETTE_A[idA((y * 3 + z) * 4 + x)], sp.at(x, y, z), x + "," + y + "," + z);
                }
            }
        }
        assertEquals("minecraft:chest[facing=north,type=single]", sp.at(1, 1, 2));
        assertEquals("minecraft:glass", sp.at(8, 1, 0));
        assertEquals("minecraft:glass", sp.at(8, 2, 0));
        assertEquals("minecraft:air", sp.at(8, 0, 0));
        assertEquals("minecraft:air", sp.at(5, 2, 2));

        List<?> tiles = (List<?>) m(sp.s.get("Blocks")).get("BlockEntities");
        assertEquals(1, tiles.size());
        Map<String, Object> te = m(tiles.getFirst());
        assertArrayEquals(new int[] { 1, 1, 2 }, (int[]) te.get("Pos"));
        assertEquals("minecraft:chest", te.get("Id"));
        Map<String, Object> data = m(te.get("Data"));
        assertFalse(data.containsKey("x"));
        assertEquals(1, ((List<?>) data.get("Items")).size());

        List<?> entities = (List<?>) sp.s.get("Entities");
        assertEquals(1, entities.size());
        Map<String, Object> e = m(entities.getFirst());
        assertEquals("minecraft:armor_stand", e.get("Id"));
        assertEquals(List.of(8.5, 1.0, 0.5), e.get("Pos"));
    }

    @Test
    void otherFilesAreNotForeign() throws IOException {
        byte[] sponge = gzipNbt(map("Schematic", map("Version", 3)));
        assertNull(ForeignSchematics.convert(sponge, DATA_VERSION));
        assertTrue(m(ForeignSchematics.read(sponge, DATA_VERSION).get("Schematic")).containsKey("Version"));
        assertNull(ForeignSchematics.convert(new byte[] { 1, 2, 3 }, DATA_VERSION));
    }

    @Test
    void brokenLitematicIsReported() throws IOException {
        Map<String, Object> region = map("Position", xyz(0, 0, 0), "Size", xyz(4, 4, 4),
                "BlockStatePalette", compounds(state("minecraft:air"), state("minecraft:stone")), "BlockStates", new long[1]);
        byte[] bytes = gzipNbt(map("Version", 6, "Regions", map("R", region)));
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> ForeignSchematics.convert(bytes, DATA_VERSION));
        assertTrue(ex.getMessage().contains("schematic.litematic_damaged"));
    }

    // ------------------------------------------------------------- Axiom

    private static byte[] axiom() throws IOException {
        // Section (0,0,0): 3-entry palette at 4 bits.
        int[] s0 = new int[4096];
        s0[(2 * 16 + 3) * 16 + 1] = 1;     // chest at (1,2,3)
        s0[(15 * 16 + 15) * 16 + 15] = 2;  // stairs at (15,15,15)
        Map<String, Object> sec0 = map("X", 0, "Y", 0, "Z", 0, "BlockStates", map(
                "palette", compounds(state("minecraft:air"), state("minecraft:chest", "facing", "south"),
                        state("minecraft:oak_stairs", "facing", "east", "half", "bottom")),
                "data", packSection(s0, 4)));
        // Section (0,1,0): 18 entries → 5 bits, 12 per long.
        NbtList big = new NbtList(Nbt.COMPOUND);
        big.add(state("minecraft:air"));
        for (int i = 1; i < 18; i++) {
            big.add(state("minecraft:block_" + i));
        }
        int[] s1 = new int[4096];
        for (int i = 0; i < s1.length; i++) {
            s1[i] = i % 18;
        }
        Map<String, Object> sec1 = map("X", 0, "Y", 1, "Z", 0, "BlockStates", map("palette", big, "data", packSection(s1, 5)));
        // Section (-1,0,0): a single palette entry and no data.
        Map<String, Object> sec2 = map("X", -1, "Y", 0, "Z", 0, "BlockStates", map("palette", compounds(state("minecraft:glass"))));
        Map<String, Object> chest = map("x", 1, "y", 2, "z", 3, "id", "minecraft:chest", "CustomName", "\"Loot\"");
        Map<String, Object> body = map("BlockRegion", compounds(sec0, sec1, sec2), "BlockEntities", compounds(chest));

        ByteArrayOutputStream header = new ByteArrayOutputStream();
        Nbt.write(header, "", map("Name", "Tower", "Author", "Axe", "Tags", new NbtList(Nbt.STRING), "BlockCount", 9000,
                "ContainsAir", (byte) 0, "Version", 1L));
        byte[] thumb = { (byte) 0x89, 'P', 'N', 'G', 1, 2, 3, 4 };
        byte[] blocks = gzipNbt(body);
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(file);
        out.writeInt(ForeignSchematics.AXIOM_MAGIC);
        out.writeInt(header.size());
        out.write(header.toByteArray());
        out.writeInt(thumb.length);
        out.write(thumb);
        out.writeInt(blocks.length);
        out.write(blocks);
        return file.toByteArray();
    }

    @Test
    void axiomSections() throws IOException {
        byte[] bytes = axiom();
        assertTrue(ForeignSchematics.isAxiom(bytes));
        Map<String, Object> root = ForeignSchematics.convert(bytes, DATA_VERSION);
        assertNotNull(root);
        Sponge sp = decode(root);
        assertEquals(List.of(32, 32, 16), List.of(sp.w, sp.h, sp.l));
        assertArrayEquals(new int[] { -16, 0, 0 }, (int[]) sp.s.get("Offset"));
        assertEquals(DATA_VERSION, sp.s.get("DataVersion"));
        assertEquals("Axe", m(sp.s.get("Metadata")).get("Author"));
        assertEquals("Tower", m(sp.s.get("Metadata")).get("Name"));

        int ox = 16; // world x → schematic x
        assertEquals("minecraft:chest[facing=south]", sp.at(ox + 1, 2, 3));
        assertEquals("minecraft:oak_stairs[facing=east,half=bottom]", sp.at(ox + 15, 15, 15));
        assertEquals("minecraft:air", sp.at(ox, 0, 0));
        assertEquals("minecraft:glass", sp.at(0, 0, 0));
        assertEquals("minecraft:glass", sp.at(15, 15, 15));
        for (int i : new int[] { 1, 11, 12, 13, 17, 18, 100, 4095 }) {
            int x = i & 15, z = (i >> 4) & 15, y = 16 + (i >> 8);
            String expect = i % 18 == 0 ? "minecraft:air" : "minecraft:block_" + (i % 18);
            assertEquals(expect, sp.at(ox + x, y, z), "cell " + i);
        }

        List<?> tiles = (List<?>) m(sp.s.get("Blocks")).get("BlockEntities");
        assertEquals(1, tiles.size());
        Map<String, Object> te = m(tiles.getFirst());
        assertArrayEquals(new int[] { ox + 1, 2, 3 }, (int[]) te.get("Pos"));
        assertEquals("minecraft:chest", te.get("Id"));
        assertEquals("\"Loot\"", m(te.get("Data")).get("CustomName"));
    }

    @Test
    void truncatedAxiomIsReported() throws IOException {
        byte[] bytes = axiom();
        byte[] cut = java.util.Arrays.copyOf(bytes, bytes.length - 20);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> ForeignSchematics.read(cut, DATA_VERSION));
        assertTrue(ex.getMessage().contains("schematic.axiom_blueprint_damaged"));
    }
}
