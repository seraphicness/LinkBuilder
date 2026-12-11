package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.Box;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

/**
 * A lattice around the selection: its control points are dragged like any other point (with the handles or with G),
 * and the blocks inside bend along. The server does the bending; until then the result is a preview.
 */
public final class Lattice {

    private static Box box;
    private static int res = 2;
    private static final List<double[]> POINTS = new ArrayList<>();
    private static final List<double[]> REST = new ArrayList<>();

    private Lattice() {
    }

    public static boolean on() {
        return box != null;
    }

    public static int res() {
        return res;
    }

    public static Box box() {
        return box;
    }

    /** Puts a lattice of res³ points on the outer faces of a box. */
    public static void start(Box b, int resolution) {
        box = b;
        res = Math.clamp(resolution, 2, 4);
        POINTS.clear();
        REST.clear();
        for (int k = 0; k < res; k++) {
            for (int j = 0; j < res; j++) {
                for (int i = 0; i < res; i++) {
                    double x = b.min().x() + b.sizeX() * (double) i / (res - 1), y = b.min().y() + b.sizeY() * (double) j / (res - 1),
                            z = b.min().z() + b.sizeZ() * (double) k / (res - 1);
                    REST.add(new double[] { x, y, z });
                    POINTS.add(new double[] { x, y, z });
                }
            }
        }
    }

    public static void stop() {
        box = null;
        POINTS.clear();
        REST.clear();
    }

    public static void reset() {
        for (int i = 0; i < POINTS.size(); i++) {
            System.arraycopy(REST.get(i), 0, POINTS.get(i), 0, 3);
        }
    }

    public static List<double[]> points() {
        return POINTS;
    }

    public static boolean moved() {
        for (int i = 0; i < POINTS.size(); i++) {
            double[] p = POINTS.get(i), r = REST.get(i);
            if (p[0] != r[0] || p[1] != r[1] || p[2] != r[2]) {
                return true;
            }
        }
        return false;
    }

    /** The server's arguments: offsets of the points, x fastest. */
    public static ActionArgs args() {
        StringJoiner j = new StringJoiner(";");
        for (int i = 0; i < POINTS.size(); i++) {
            double[] p = POINTS.get(i), r = REST.get(i);
            j.add(String.format(Locale.ROOT, "%.3f,%.3f,%.3f", p[0] - r[0], p[1] - r[1], p[2] - r[2]));
        }
        return ActionArgs.create().put("res", res).put("points", j.toString());
    }
}
