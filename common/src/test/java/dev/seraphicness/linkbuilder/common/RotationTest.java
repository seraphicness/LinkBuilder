package dev.seraphicness.linkbuilder.common;

import dev.seraphicness.linkbuilder.common.mask.Mask;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.common.state.StateTurner;
import dev.seraphicness.linkbuilder.common.voxel.Grid;
import dev.seraphicness.linkbuilder.common.voxel.Resample;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RotationTest {

    private static final Rotation3 X = Rotation3.of(0, 90, 0), Z = Rotation3.of(0, 0, 90), OVER = Rotation3.of(0, 180, 0);

    private static String turn(String s, Rotation3 r) {
        return StateTurner.apply(BlockStateString.parse(s), r).toString();
    }

    @Test
    void directionsFollowWorldEdit() {
        assertEquals(Direction.SOUTH, Rotation3.of(90, 0, 0).apply(Direction.EAST));
        assertEquals(Direction.UP, X.apply(Direction.SOUTH));
        assertEquals(Direction.NORTH, X.apply(Direction.UP));
        assertEquals(Direction.EAST, Z.apply(Direction.UP));
        assertEquals(new BlockPos(1, 3, -2), X.apply(new BlockPos(1, 2, 3)));
        assertTrue(Rotation3.of(90, 180, 270).isExact());
        assertTrue(!Rotation3.of(45, 0, 0).isExact());
        assertArrayEquals(new int[] { 0, 1, 0 }, Rotation3.of(0, 80, 10).quarters());
    }

    @Test
    void statesTurn() {
        assertEquals("minecraft:oak_log[axis=z]", turn("oak_log[axis=y]", X));
        assertEquals("minecraft:oak_log[axis=x]", turn("oak_log[axis=y]", Z));
        assertEquals("default:palm_log[axis=z]", turn("default:palm_log[axis=y]", X));
        assertEquals("minecraft:piston[facing=down]", turn("piston[facing=north]", X));
        // north → down, down → south
        assertEquals("minecraft:oak_stairs[facing=south,half=bottom,shape=straight]", turn("oak_stairs[facing=north,half=bottom,shape=straight]", X));
        assertEquals("minecraft:oak_stairs[facing=south,half=top,shape=inner_right]", turn("oak_stairs[facing=north,half=bottom,shape=inner_left]", OVER));
        // Turning sideways about its own facing cannot be shown: unchanged.
        assertEquals("minecraft:oak_stairs[facing=north,half=bottom,shape=straight]", turn("oak_stairs[facing=north,half=bottom,shape=straight]", Z));
        assertEquals("minecraft:lever[face=wall,facing=north]", turn("lever[face=floor,facing=north]", X));
        assertEquals("minecraft:stone_slab[type=top]", turn("stone_slab[type=bottom]", OVER));
        assertEquals("minecraft:oak_trapdoor[facing=north,half=bottom,open=true]", turn("oak_trapdoor[facing=north,half=bottom,open=false]", X));
        assertEquals("minecraft:glow_lichen[down=false,east=false,north=true,south=false,up=false,west=false]",
                turn("glow_lichen[down=false,east=false,north=false,south=false,up=true,west=false]", X));
    }

    @Test
    void fourQuarterTurnsAreIdentity() {
        for (String s : new String[] { "oak_log[axis=y]", "piston[facing=north]", "oak_stairs[facing=north,half=bottom,shape=straight]",
                "crafter[orientation=north_up]" }) {
            for (Rotation3 r : new Rotation3[] { X, OVER.after(OVER), Rotation3.of(90, 0, 0) }) {
                assertEquals(BlockStateString.parse(s).toString(), turn(turn(turn(turn(s, r), r), r), r), s);
            }
        }
    }

    @Test
    void gridsTurn() {
        Grid g = new Grid(1, 3, 2);
        g.set(0, 2, 0, 7);
        Grid out = Resample.rotate(g, X, 1, 1, 1, Resample.Algorithm.NEAREST);
        assertEquals(1, out.sx);
        assertEquals(2, out.sy);
        assertEquals(3, out.sz);
        // top north corner → north (z=0), and north → bottom (y=0)
        assertEquals(7, out.get(0, 0, 0));
    }

    @Test
    void worldEditMasks() {
        Mask.parse("##logs & !^[axis=y]");
        Mask.parse("^=[waterlogged=true]");
        Mask.parse("#region & >stone");
    }
}
