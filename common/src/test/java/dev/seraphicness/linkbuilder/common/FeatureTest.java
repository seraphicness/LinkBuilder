package dev.seraphicness.linkbuilder.common;

import dev.seraphicness.linkbuilder.common.codec.CodecException;
import dev.seraphicness.linkbuilder.common.mask.Mask;
import dev.seraphicness.linkbuilder.common.mask.MaskContext;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.nbt.Nbt;
import dev.seraphicness.linkbuilder.common.nbt.NbtList;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.path.PathRasterizer;
import dev.seraphicness.linkbuilder.common.path.PathSpec;
import dev.seraphicness.linkbuilder.common.path.PathType;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.common.protocol.PacketCodec;
import dev.seraphicness.linkbuilder.common.protocol.S2C;
import dev.seraphicness.linkbuilder.common.shape.PointShapes;
import dev.seraphicness.linkbuilder.common.voxel.Grid;
import dev.seraphicness.linkbuilder.common.voxel.Resample;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FeatureTest {

    /** A tiny world: stone floor at y=0, grass on top at y=1 for x<5, a water pool at x=8. */
    private static final class FakeWorld implements MaskContext {
        final Map<Long, String> blocks = new HashMap<>();

        FakeWorld() {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    blocks.put(new BlockPos(x, 0, z).pack(), "minecraft:stone");
                    if (x < 5) {
                        blocks.put(new BlockPos(x, 1, z).pack(), "minecraft:grass_block[snowy=false]");
                    }
                }
            }
            blocks.put(new BlockPos(8, 1, 8).pack(), "minecraft:water[level=0]");
        }

        public String stateAt(int x, int y, int z) {
            return blocks.getOrDefault(new BlockPos(x, y, z).pack(), "minecraft:air");
        }

        public String biomeAt(int x, int y, int z) {
            return x < 8 ? "minecraft:plains" : "minecraft:desert";
        }

        public boolean inSelection(int x, int y, int z) {
            return x >= 0 && x < 4;
        }

        public boolean canSeeSky(int x, int y, int z) {
            for (int yy = y + 1; yy < 10; yy++) {
                if (!isAir(x, yy, z)) {
                    return false;
                }
            }
            return true;
        }

        public boolean isSolid(int x, int y, int z) {
            String s = stateAt(x, y, z);
            return !s.startsWith("minecraft:air") && !s.startsWith("minecraft:water");
        }

        public boolean isAir(int x, int y, int z) {
            return stateAt(x, y, z).equals("minecraft:air");
        }
    }

    @Test
    void maskExpressions() {
        FakeWorld w = new FakeWorld();
        assertTrue(Mask.parse("").isAll());
        assertTrue(Mask.parse("stone").test(w, 6, 0, 6), "stone");
        assertFalse(Mask.parse("!stone").test(w, 6, 0, 6), "!stone");
        assertTrue(Mask.parse("grass_block").test(w, 1, 1, 1), "grass_block");
        assertTrue(Mask.parse("#surface").test(w, 6, 0, 6), "exposed stone is surface");
        w.blocks.put(new BlockPos(1, -1, 1).pack(), "minecraft:stone");
        assertFalse(Mask.parse("#surface").test(w, 1, 0, 1), "covered stone is not surface");
        assertTrue(Mask.parse("above(stone)").test(w, 6, 1, 6), "above(stone)");
        assertTrue(Mask.parse("stone & #sel").test(w, 2, 0, 2), "stone & #sel");
        assertFalse(Mask.parse("stone & #sel").test(w, 6, 0, 6), "stone & #sel");
        assertTrue(Mask.parse("grass_block | biome(desert)").test(w, 9, 0, 9), "grass_block | biome(desert)");
        assertTrue(Mask.parse("near(2, water)").test(w, 7, 1, 8), "near(2, water)");
        assertFalse(Mask.parse("near(1, water)").test(w, 1, 1, 1), "near(1, water)");
        assertTrue(Mask.parse("y(0,0) & !(grass_block)").test(w, 3, 0, 3), "y(0,0) & !(grass_block)");
        assertThrows(IllegalArgumentException.class, () -> Mask.parse("near(2, stone"));
        // grass step at x=4→5 makes a slope; open flat stone far from it is level.
        assertTrue(Mask.parse("angle(0,10)").test(w, 10, 0, 10), "flat");
        assertTrue(Mask.parse("angle(20,90)").test(w, 5, 0, 5), "step edge is steep");
    }

    @Test
    void voxelTransformKeepsHandedness() {
        // An L: (0,0,0) (1,0,0) (2,0,0) (0,0,1) — asymmetric, so a mirror cannot be a rotation.
        VoxelSet l = new VoxelSet(new Box(new BlockPos(0, 0, 0), new BlockPos(2, 0, 1)));
        l.add(0, 0, 0);
        l.add(1, 0, 0);
        l.add(2, 0, 0);
        l.add(0, 0, 1);
        VoxelSet mx = l.transform(new dev.seraphicness.linkbuilder.common.math.Transform(0, true, false));
        assertEquals(4, mx.size());
        assertTrue(mx.contains(-2, 0, 0) && mx.contains(0, 0, 1) && !mx.contains(2, 0, 0));
        VoxelSet r1 = l.transform(new dev.seraphicness.linkbuilder.common.math.Transform(1, false, false));
        // x→z positive quarter turn: (2,0,0) → (0,0,2), (0,0,1) → (-1,0,0)
        assertTrue(r1.contains(0, 0, 2) && r1.contains(-1, 0, 0));
        assertSame(l, l.transform(dev.seraphicness.linkbuilder.common.math.Transform.IDENTITY));
    }

    @Test
    void voxelMorphology() {
        VoxelSet cube = VoxelSet.ofBox(new Box(new BlockPos(0, 0, 0), new BlockPos(6, 6, 6)));
        VoxelSet eroded = cube.erode(1);
        assertEquals(5 * 5 * 5, eroded.size());
        VoxelSet grown = eroded.withBounds(cube.bounds()).dilate(1);
        assertTrue(grown.size() >= eroded.size());
        assertEquals(cube.bounds(), cube.tightBounds());
        VoxelSet back = VoxelSet.fromBytes(cube.bounds(), eroded.withBounds(cube.bounds()).toBytes());
        assertEquals(eroded.size(), back.size());
    }

    @Test
    void noiseIsBoundedAndDeterministic() {
        for (NoiseType t : NoiseType.values()) {
            Noise a = new Noise(t, 6, 42), b = new Noise(t, 6, 42);
            double min = 1, max = 0;
            for (int i = 0; i < 2000; i++) {
                double v = a.sample(i * 0.37, i * 0.11, i * 0.53);
                assertEquals(v, b.sample(i * 0.37, i * 0.11, i * 0.53), t + " not deterministic");
                assertTrue(v >= 0 && v <= 1, t + " out of range: " + v);
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            assertTrue(max - min > 0.2, t + " has no variation");
        }
    }

    @Test
    void pointShapes() {
        List<double[]> tetra = List.of(new double[] { 0.5, 0.5, 0.5 }, new double[] { 10.5, 0.5, 0.5 },
                new double[] { 0.5, 10.5, 0.5 }, new double[] { 0.5, 0.5, 10.5 });
        VoxelSet hull = PointShapes.generate(PointShapes.Kind.CONVEX_HULL, tetra, 0, 0);
        assertTrue(hull.contains(1, 1, 1));
        assertFalse(hull.contains(9, 9, 9));
        VoxelSet balls = PointShapes.generate(PointShapes.Kind.METABALL, List.of(new double[] { 0.5, 0.5, 0.5 }), 3, 0);
        assertTrue(balls.contains(0, 0, 0) && balls.contains(2, 0, 0) && !balls.contains(5, 0, 0));
        List<double[]> grid = List.of(new double[] { 0.5, 0.5, 0.5 }, new double[] { 10.5, 0.5, 0.5 },
                new double[] { 0.5, 0.5, 10.5 }, new double[] { 10.5, 0.5, 10.5 });
        VoxelSet patch = PointShapes.generate(PointShapes.Kind.BEZIER_SURFACE, grid, 0, 2);
        assertTrue(patch.contains(5, 0, 5));
        assertTrue(PointShapes.generate(PointShapes.Kind.TRIANGLE_FAN, grid, 0, 0).size() > 20);
    }

    @Test
    void taperedDdaPath() {
        PathSpec spec = new PathSpec(PathType.DDA, List.of(new double[] { 0.5, 0.5, 0.5 }, new double[] { 20.5, 0.5, 0.5 }),
                3, false, 0, false, 0, PathSpec.Easing.LINEAR, false);
        VoxelSet set = PathRasterizer.rasterize(spec);
        assertTrue(set.contains(0, 3, 0), "thick start");
        assertFalse(set.contains(20, 3, 0), "thin end");
        assertEquals(21, PathRasterizer.centreline(spec).size());
    }

    @Test
    void nbtBinaryAndSnbt() throws Exception {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("b", (byte) 3);
        root.put("s", (short) -2);
        root.put("i", 7);
        root.put("l", 1L << 40);
        root.put("f", 1.5f);
        root.put("d", 2.25);
        root.put("str", "한글 \"quote\"");
        root.put("ba", new byte[] { 1, 2 });
        root.put("ia", new int[] { 1, -1 });
        root.put("la", new long[] { 5L });
        root.put("list", new NbtList(Nbt.INT, List.of(1, 2, 3)));
        root.put("empty", new NbtList(Nbt.COMPOUND));
        root.put("nested", new LinkedHashMap<>(Map.of("k", "v")));
        Map<String, Object> back = Nbt.read(Nbt.writeGzip("", root));
        assertEquals(7, back.get("i"));
        assertEquals("한글 \"quote\"", back.get("str"));
        assertArrayEquals(new int[] { 1, -1 }, (int[]) back.get("ia"));
        assertEquals(List.of(1, 2, 3), back.get("list"));
        Map<String, Object> parsed = Nbt.parseCompound(Nbt.toSnbt(root));
        assertEquals((byte) 3, parsed.get("b"));
        assertEquals((short) -2, parsed.get("s"));
        assertEquals(1L << 40, parsed.get("l"));
        assertEquals(1.5f, parsed.get("f"));
        assertEquals("한글 \"quote\"", parsed.get("str"));
        assertArrayEquals(new long[] { 5L }, (long[]) parsed.get("la"));
        assertEquals("v", ((Map<?, ?>) parsed.get("nested")).get("k"));
    }

    @Test
    void resampling() {
        Grid g = new Grid(4, 1, 2);
        for (int x = 0; x < 4; x++) {
            g.set(x, 0, 0, 1);
        }
        Grid rotated = Resample.nearest(g, 90, 1, 1, 1);
        assertEquals(2, rotated.sx);
        assertEquals(4, rotated.sz);
        Grid doubled = Resample.transform(g, 0, 2, 2, 2, Resample.Algorithm.SCALE2X);
        assertEquals(8, doubled.sx);
        int filled = 0;
        for (int v : doubled.data) {
            filled += v == 1 ? 1 : 0;
        }
        assertEquals(8 * 2 * 2, filled, "a filled row doubles in every axis");
        Grid rs = Resample.transform(g, 45, 1, 1, 1, Resample.Algorithm.ROTSPRITE);
        assertTrue(rs.sx >= 3);
    }

    @Test
    void protocolV2Packets() throws CodecException {
        Box b = new Box(new BlockPos(0, 0, 0), new BlockPos(3, 3, 3));
        C2S.SetSelection sel = new C2S.SetSelection(b, C2S.SetSelection.SUBTRACT);
        assertEquals(sel, PacketCodec.decode(PacketCodec.encode(sel), true));
        VoxelSet v = VoxelSet.ofBox(b);
        v.remove(1, 1, 1);
        S2C.SelectionSync sync = new S2C.SelectionSync(b, v.toBytes());
        assertEquals(sync, PacketCodec.decode(PacketCodec.encode(sync), false));
        S2C.Listing listing = new S2C.Listing("blueprints", List.of(Map.of("name", "집", "tags", "a,b")));
        assertEquals(listing, PacketCodec.decode(PacketCodec.encode(listing), false));
    }
}
