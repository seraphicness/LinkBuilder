package dev.seraphicness.linkbuilder.common.terrain;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainSpecTest {

    private static TerrainSpec spec(TerrainSpec.Style s, double edge, int erosion) {
        return new TerrainSpec(s, 42, 48, 40, 5, 0.3, edge, 0.5, erosion);
    }

    @Test
    void everyStyleHasReliefWithinItsHeight() {
        for (TerrainSpec.Style s : TerrainSpec.Style.values()) {
            double[] h = spec(s, 0.3, 2).shape(120, 90);
            double max = Arrays.stream(h).max().orElseThrow(), min = Arrays.stream(h).min().orElseThrow();
            assertTrue(Arrays.stream(h).allMatch(Double::isFinite), s + " is finite");
            assertTrue(max - min > 12, s + " relief " + min + ".." + max);
            assertTrue(max < 50 && min > -50, s + " range " + min + ".." + max);
        }
    }

    @Test
    void sameArgumentsGiveTheSameLand() {
        TerrainSpec a = spec(TerrainSpec.Style.ALPS, 0.3, 3), b = TerrainSpec.read(a.write(ActionArgs.create()));
        assertEquals(a, b);
        assertArrayEquals(a.shape(70, 60), b.shape(70, 60));
    }

    @Test
    void blendingKeepsTheBorder() {
        double[] ground = new double[80 * 80];
        Arrays.fill(ground, 64);
        double[] out = spec(TerrainSpec.Style.MOUNTAINS, 0.5, 1).apply(ground, 80, 80, "blend");
        for (int i = 0; i < 80; i++) {
            assertEquals(64, out[i], 0.6);
            assertEquals(64, out[i * 80], 0.6);
            assertEquals(64, out[79 + i * 80], 0.6);
        }
        assertTrue(Arrays.stream(out).max().orElseThrow() > 74);
    }

    @Test
    void thermalErosionKeepsMaterialAndLowersPeaks() {
        double[] h = new double[30 * 30];
        h[15 + 15 * 30] = 50;
        Erosion.thermal(h, 30, 30, 40, 1, 1);
        assertEquals(50, Arrays.stream(h).sum(), 1e-6);
        assertTrue(h[15 + 15 * 30] < 15);
    }

    @Test
    void mouseStrokesShapeTheLandscape() {
        TerrainEdits e = TerrainEdits.NONE.with(new TerrainEdits.Stroke(TerrainEdits.Kind.RAISE, 10.5, 10.5, 5, 3))
                .with(new TerrainEdits.Stroke(TerrainEdits.Kind.FLATTEN, 30, 30, 6, -2))
                .with(new TerrainEdits.Stroke(TerrainEdits.Kind.SMOOTH, 20, 20, 4, 0.5));
        assertEquals(e, TerrainEdits.parse(e.text()));
        assertEquals(TerrainEdits.NONE, TerrainEdits.parse(""));
        double[] h = new double[40 * 40];
        e.apply(h, 40, 40);
        assertEquals(3, h[10 + 10 * 40], 1e-9);
        assertEquals(0, h[2 + 2 * 40], 1e-9);
        assertEquals(-2, h[29 + 29 * 40], 0.1);
        TerrainSpec spec = spec(TerrainSpec.Style.HILLS, 0, 0);
        double[] ground = new double[40 * 40];
        double[] plain = spec.apply(ground, 40, 40, "set"), raised = spec.apply(ground, 40, 40, "set", e);
        assertEquals(plain[10 + 10 * 40] + 3, raised[10 + 10 * 40], 1e-9);
        assertEquals(1, e.first(1).size());
    }
}
