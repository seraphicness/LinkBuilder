package dev.seraphicness.linkbuilder.common;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.action.ScriptTemplate;
import dev.seraphicness.linkbuilder.common.expr.Expression;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Lab;
import dev.seraphicness.linkbuilder.common.path.PathRasterizer;
import dev.seraphicness.linkbuilder.common.shape.Loft;
import dev.seraphicness.linkbuilder.common.shape.PointShapes;
import dev.seraphicness.linkbuilder.common.shape.ConvexHull;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.common.voxel.Field;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolTest {

    @Test
    void scriptVariables() {
        ScriptTemplate t = ScriptTemplate.parse("$once$ a = $int(Size,5,1,9)$ b = $blockState(Block,oak_stairs[facing=east,half=top])$ c = $boolean(On,true)$");
        assertTrue(t.once());
        assertEquals(List.of("int", "blockState", "boolean"), t.variables().stream().map(ScriptTemplate.Variable::kind).toList());
        assertEquals("oak_stairs[facing=east,half=top]", t.variables().get(1).value());
        assertEquals(" a = 7 b = blocks[\"oak_stairs[facing=east,half=top]\"] c = true", t.fill(ActionArgs.create().put("v0", "7")));
    }

    @Test
    void valuesCannotLeaveTheirString() {
        ScriptTemplate t = ScriptTemplate.parse("x = $blockState(B,stone)$");
        assertEquals("x = blocks[\"a] os()\"]", t.fill(ActionArgs.create().put("v0", "a\"] os()\\")).replace("a] os()", "a] os()"));
    }

    @Test
    void hullIsConvexAndTight() {
        java.util.Random rnd = new java.util.Random(5);
        for (int run = 0; run < 30; run++) {
            VoxelSet v = new VoxelSet(new Box(new BlockPos(-9, -9, -9), new BlockPos(9, 9, 9)));
            int n = 1 + rnd.nextInt(12);
            for (int i = 0; i < n; i++) {
                v.add(rnd.nextInt(19) - 9, run % 3 == 0 ? 0 : rnd.nextInt(19) - 9, rnd.nextInt(19) - 9);
            }
            VoxelSet h = ConvexHull.of(v);
            v.forEach((x, y, z) -> assertTrue(h.contains(x, y, z)));
            assertEquals(v.tightBounds(), h.tightBounds());
            // What lies in the middle of two cells is inside.
            v.forEach((x, y, z) -> v.forEach((a, b, c) -> {
                if ((x + a) % 2 == 0 && (y + b) % 2 == 0 && (z + c) % 2 == 0) {
                    assertTrue(h.contains((x + a) / 2, (y + b) / 2, (z + c) / 2));
                }
            }));
        }
        VoxelSet box = VoxelSet.ofBox(new Box(new BlockPos(3, 4, 5), new BlockPos(9, 5, 7)));
        assertEquals(box.size(), ConvexHull.of(box).size());
        VoxelSet ball = ShapeGenerator.generate(ShapeSpec.of(ShapeType.SPHERE, 12));
        int more = ConvexHull.of(ball).size() - ball.size();
        assertTrue(more >= 0 && more < ball.size() / 5, "grew by " + more);
    }

    @Test
    void labKeepsColours() {
        for (int rgb : new int[] { 0, 0xFFFFFF, 0xFF0000, 0x12AB56, 0x808080 }) {
            assertEquals(rgb, Lab.of(rgb).rgb());
        }
        assertTrue(Lab.of(0xFF0000).distanceSq(Lab.of(0xF01010)) < Lab.of(0xFF0000).distanceSq(Lab.of(0x00FF00)));
    }

    @Test
    void blurKeepsEvenGround() {
        Field even = new Field(new Box(new BlockPos(0, 0, 0), new BlockPos(20, 20, 20)), (x, y, z) -> 1).blur(2);
        assertEquals(1, even.at(10, 10, 10), 1e-3);
        Field half = new Field(new Box(new BlockPos(0, 0, 0), new BlockPos(20, 21, 20)), (x, y, z) -> y < 11 ? 1 : 0).blur(2);
        assertEquals(1, half.at(10, 10, 10) + half.at(10, 11, 10), 1e-3);
        assertTrue(half.at(10, 10, 10) > 0.5);
    }

    @Test
    void nodeValuesMeetAtTheNodes() {
        double[] r = { 1, Double.NaN, 5 };
        assertEquals(1, PathRasterizer.between(r, 3, 0));
        assertEquals(3, PathRasterizer.between(r, 3, 1));
        assertEquals(5, PathRasterizer.between(r, 3, 2));
        assertEquals(2, PathRasterizer.between(r, 3, 0.5), 1e-9);
    }

    @Test
    void surfacesPassThroughTheirPoints() {
        List<double[]> pts = List.of(new double[] { 0.5, 0.5, 0.5 }, new double[] { 10.5, 4.5, 0.5 }, new double[] { 0.5, 0.5, 10.5 }, new double[] { 5.5, 6.5, 10.5 },
                new double[] { 10.5, 0.5, 10.5 });
        var rows = Loft.generate(PointShapes.Kind.CATMULL_ROM_SURFACE, pts, new int[] { 0, 0, 1, 1, 1 }, 0);
        for (double[] p : pts) {
            assertTrue(rows.contains((int) p[0], (int) p[1], (int) p[2]), java.util.Arrays.toString(p));
        }
        // Sampled between the points, so one block off is still through them.
        var smart = PointShapes.generate(PointShapes.Kind.SMART_SURFACE, pts, 1, 0);
        for (double[] p : pts) {
            assertTrue(smart.contains((int) p[0], (int) p[1], (int) p[2]), java.util.Arrays.toString(p));
        }
        assertFalse(smart.contains(5, 20, 5));
    }

    @Test
    void sumsInNumberBoxes() {
        assertEquals(49, Expression.parse("16*3+1").eval());
        assertEquals(2.5, Expression.parse("(2+3)/2").eval());
    }
}
