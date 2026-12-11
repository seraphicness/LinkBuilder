package dev.seraphicness.linkbuilder.common;

import dev.seraphicness.linkbuilder.common.codec.CodecException;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.path.PathRasterizer;
import dev.seraphicness.linkbuilder.common.path.PathSpec;
import dev.seraphicness.linkbuilder.common.path.PathType;
import dev.seraphicness.linkbuilder.common.pattern.BlockMask;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.common.protocol.PacketCodec;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.protocol.S2C;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.common.state.StateTransformer;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CommonTest {

    @Test
    void packetsRoundTrip() throws CodecException {
        var action = new C2S.Action(7, "set", Map.of("pattern", "70%stone,30%default:palm_log[axis=y]"));
        assertEquals(action, PacketCodec.decode(PacketCodec.encode(action), true));

        var sel = new C2S.SetSelection(new Box(new BlockPos(5, -64, 3), new BlockPos(-2, 10, 9)));
        assertEquals(sel, PacketCodec.decode(PacketCodec.encode(sel), true));

        var entry = new PaletteEntry(PaletteEntry.BLOCK, "default:palm_log", "Palm Log", "default:palm_log",
                "minecraft:paper", 1003f, "default:palm_log[axis=y]", "minecraft:note_block[instrument=bass,note=3,powered=false]",
                Map.of("axis", List.of("x", "y", "z")), Map.of("default:palm_log[axis=y]", "minecraft:note_block[note=3]"));
        var chunk = new S2C.RegistryChunk(0, 1, List.of(entry));
        S2C.RegistryChunk back = (S2C.RegistryChunk) PacketCodec.decode(PacketCodec.encode(chunk), false);
        assertEquals(entry, back.entries().getFirst());
    }

    @Test
    void serverRejectsClientboundIds() {
        byte[] bytes = PacketCodec.encode(new S2C.SelectionSync(null));
        assertThrows(CodecException.class, () -> PacketCodec.decode(bytes, true));
    }

    @Test
    void packedPositions() {
        for (BlockPos p : List.of(new BlockPos(0, 0, 0), new BlockPos(-30000000, -2048, 29999999), new BlockPos(123, 319, -456))) {
            assertEquals(p, BlockPos.unpack(p.pack()));
        }
    }

    @Test
    void sphereIsSymmetricAndHollowIsThinner() {
        VoxelSet solid = ShapeGenerator.generate(ShapeSpec.of(ShapeType.SPHERE, 5));
        assertTrue(solid.contains(0, 0, 0));
        assertTrue(solid.contains(5, 0, 0) && solid.contains(-5, 0, 0) && solid.contains(0, 5, 0));
        assertFalse(solid.contains(5, 5, 0));
        VoxelSet hollow = ShapeGenerator.generate(new ShapeSpec(ShapeType.SPHERE, 5, 5, 5, 0, 1, 0, 0, 0));
        assertFalse(hollow.contains(0, 0, 0));
        assertTrue(hollow.contains(5, 0, 0));
        assertTrue(hollow.size() < solid.size());
    }

    @Test
    void everyShapeProducesBlocks() {
        for (ShapeType t : ShapeType.values()) {
            VoxelSet s = ShapeGenerator.generate(new ShapeSpec(t, 6, 4, 6, 0, 0, 0, 0, 0));
            assertTrue(s.size() > 0, t + " produced nothing");
            VoxelSet r = ShapeGenerator.generate(new ShapeSpec(t, 6, 4, 6, 0, 0, 30, 15, 10));
            assertTrue(r.size() > 0, t + " rotated produced nothing");
        }
    }

    @Test
    void quarterTurnRotatesCuboid() {
        VoxelSet a = ShapeGenerator.generate(new ShapeSpec(ShapeType.CUBOID, 4, 1, 1, 0, 0, 0, 0, 0));
        VoxelSet b = ShapeGenerator.generate(new ShapeSpec(ShapeType.CUBOID, 4, 1, 1, 0, 0, 90, 0, 0));
        assertEquals(a.size(), b.size());
        assertTrue(a.contains(4, 0, 0) && !a.contains(0, 0, 4));
        assertTrue(b.contains(0, 0, 4) || b.contains(0, 0, -4));
    }

    @Test
    void transformComposes() {
        Transform t = Transform.IDENTITY.rotate(1);
        assertEquals(new BlockPos(0, 0, 1), t.apply(new BlockPos(1, 0, 0)));
        assertEquals(new BlockPos(-1, 0, 0), t.apply(new BlockPos(0, 0, 1)));
        assertEquals(new BlockPos(-1, 0, 0), Transform.IDENTITY.rotate(4).flipX().apply(new BlockPos(1, 0, 0)));
        // Facing vector of yaw 0 is south (+Z); one clockwise turn faces west (yaw 90).
        assertEquals(90f, t.applyYaw(0f), 1e-3);
    }

    @Test
    void stateRotation() {
        BlockStateString stairs = BlockStateString.parse("oak_stairs[facing=north,half=bottom,shape=inner_left]");
        BlockStateString cw = StateTransformer.apply(stairs, Transform.IDENTITY.rotate(1));
        assertEquals("east", cw.properties().get("facing"));
        assertEquals("inner_left", cw.properties().get("shape"));
        BlockStateString mirrored = StateTransformer.apply(stairs, Transform.IDENTITY.flipZ());
        assertEquals("south", mirrored.properties().get("facing"));
        assertEquals("inner_right", mirrored.properties().get("shape"));

        BlockStateString log = BlockStateString.parse("default:palm_log[axis=x]");
        assertEquals("z", StateTransformer.apply(log, Transform.IDENTITY.rotate(1)).properties().get("axis"));

        BlockStateString fence = BlockStateString.parse("oak_fence[north=true,east=false,south=false,west=false]");
        BlockStateString f2 = StateTransformer.apply(fence, Transform.IDENTITY.rotate(1));
        assertEquals("true", f2.properties().get("east"));
        assertEquals("false", f2.properties().get("north"));

        BlockStateString sign = BlockStateString.parse("oak_sign[rotation=0]");
        assertEquals("4", StateTransformer.apply(sign, Transform.IDENTITY.rotate(1)).properties().get("rotation"));

        BlockStateString rail = BlockStateString.parse("rail[shape=north_south]");
        assertEquals("east_west", StateTransformer.apply(rail, Transform.IDENTITY.rotate(1)).properties().get("shape"));
    }

    @Test
    void patternsAndMasks() {
        Pattern p = Pattern.parse("70%stone,30%default:palm_log[axis=y,waterlogged=false]");
        assertEquals(2, p.entries().size());
        assertEquals("default:palm_log[axis=y,waterlogged=false]", p.entries().get(1).state());
        int stone = 0;
        for (int i = 0; i < 10000; i++) {
            if (p.pick(i, 0, i * 7, 1).equals("stone")) {
                stone++;
            }
        }
        assertTrue(stone > 6500 && stone < 7500, "stone=" + stone);
        assertEquals(p.pick(3, 4, 5, 9), p.pick(3, 4, 5, 9));

        BlockMask m = BlockMask.parse("oak_stairs[half=top],default:palm_log");
        assertTrue(m.matches(BlockStateString.parse("minecraft:oak_stairs[facing=east,half=top]")));
        assertFalse(m.matches(BlockStateString.parse("minecraft:oak_stairs[facing=east,half=bottom]")));
        assertTrue(m.matches(BlockStateString.parse("default:palm_log[axis=x]")));
        assertTrue(BlockMask.parse("!air").matches(BlockStateString.parse("stone")));
        assertFalse(BlockMask.parse("!air").matches(BlockStateString.parse("air")));
        assertTrue(BlockMask.parse("*").matches(BlockStateString.parse("dirt")));
    }

    @Test
    void pathsConnect() {
        var line = PathRasterizer.bresenham(new BlockPos(0, 0, 0), new BlockPos(10, 3, -4));
        assertEquals(11, line.size());
        assertEquals(new BlockPos(10, 3, -4), line.getLast());
        for (PathType t : PathType.values()) {
            VoxelSet s = PathRasterizer.rasterize(new PathSpec(t,
                    List.of(new double[] { 0.5, 0.5, 0.5 }, new double[] { 10.5, 5.5, 0.5 }, new double[] { 20.5, 0.5, 8.5 }),
                    0, false, 3, false));
            assertTrue(s.contains(0, 0, 0), t + " misses start");
            assertTrue(s.size() >= 20, t + " too short: " + s.size());
        }
    }
}
