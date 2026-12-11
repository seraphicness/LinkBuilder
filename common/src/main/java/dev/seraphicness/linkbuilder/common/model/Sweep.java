package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;

import java.util.ArrayList;
import java.util.List;

/**
 * A 2D profile pulled along a curve, kept upright (its v axis as close to world up as the curve allows), optionally twisted along the way.
 */
public final class Sweep {

    /** A profile cell: offsets across ({@code u}) and up ({@code v}) from the curve, and its state ({@link #PATTERN} = the pattern). */
    public record Cell(double u, double v, int state) {
    }

    public static final int PATTERN = -2;

    private Sweep() {
    }

    public static List<Cell> circle(double r, boolean hollow) {
        List<Cell> out = new ArrayList<>();
        int n = (int) Math.ceil(r);
        double outer = r * r + 0.5 * r + 1e-9, ri = Math.max(0, r - 1), inner = ri * ri + 0.5 * ri + 1e-9;
        for (int u = -n; u <= n; u++) {
            for (int v = -n; v <= n; v++) {
                double d = u * u + v * v;
                if (d <= outer && (!hollow || r < 1 || d > inner)) {
                    out.add(new Cell(u, v, PATTERN));
                }
            }
        }
        return out;
    }

    public static List<Cell> square(double r, boolean hollow) {
        List<Cell> out = new ArrayList<>();
        int n = (int) Math.round(r);
        for (int u = -n; u <= n; u++) {
            for (int v = -n; v <= n; v++) {
                if (!hollow || n == 0 || Math.abs(u) == n || Math.abs(v) == n) {
                    out.add(new Cell(u, v, PATTERN));
                }
            }
        }
        return out;
    }

    /**
     * @param fill states for {@link #PATTERN} cells, by position; may be {@code null} when there are none
     */
    public static VoxelGrid generate(List<double[]> points, boolean closed, List<Cell> profile, double twistDegrees, StateOps.Filler fill) {
        if (points.size() < 2) {
            throw new IllegalArgumentException(Tr.t("model.curve_needs_points", "sweep"));
        }
        List<double[]> s = Geo.curve(points, closed, true, 0.25);
        double total = 0;
        double[] walked = new double[s.size()];
        for (int i = 1; i < s.size(); i++) {
            total += Geo.dist(s.get(i - 1), s.get(i));
            walked[i] = total;
        }
        VoxelGrid out = new VoxelGrid();
        double[] prevN = { 0, 1, 0 };
        double[][] sub = { { 0, 0 }, { -0.34, -0.34 }, { 0.34, -0.34 }, { -0.34, 0.34 }, { 0.34, 0.34 }, { 0, -0.34 }, { 0, 0.34 }, { -0.34, 0 }, { 0.34, 0 } };
        for (int i = 0; i < s.size(); i++) {
            double[] p = s.get(i), t = Geo.tangent(s, i);
            double[] n = { -t[1] * t[0], 1 - t[1] * t[1], -t[1] * t[2] };
            double nl = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
            if (nl < 0.05) {
                // Straight up or down: keep the last frame, made perpendicular again.
                double dot = prevN[0] * t[0] + prevN[1] * t[1] + prevN[2] * t[2];
                n = new double[] { prevN[0] - dot * t[0], prevN[1] - dot * t[1], prevN[2] - dot * t[2] };
                nl = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
                if (nl < 1e-6) {
                    n = new double[] { 1, 0, 0 };
                    nl = 1;
                }
            }
            n = new double[] { n[0] / nl, n[1] / nl, n[2] / nl };
            prevN = n;
            double[] b = { t[1] * n[2] - t[2] * n[1], t[2] * n[0] - t[0] * n[2], t[0] * n[1] - t[1] * n[0] };
            double a = Math.toRadians(twistDegrees) * (total <= 0 ? 0 : walked[i] / total), ca = Math.cos(a), sa = Math.sin(a);
            for (Cell c : profile) {
                for (double[] o : sub) {
                    double u0 = c.u() + o[0], v0 = c.v() + o[1];
                    double u = u0 * ca - v0 * sa, v = u0 * sa + v0 * ca;
                    int x = Geo.fl(p[0] + u * b[0] + v * n[0]), y = Geo.fl(p[1] + u * b[1] + v * n[1]), z = Geo.fl(p[2] + u * b[2] + v * n[2]);
                    if (!out.has(x, y, z)) {
                        out.set(x, y, z, c.state() == PATTERN && fill != null ? fill.at(x, y, z) : c.state());
                    }
                }
            }
            if (out.size() > Modifiers.MAX_CELLS) {
                throw new IllegalArgumentException(Tr.t("model.too_many_cells", "sweep", out.size(), Modifiers.MAX_CELLS));
            }
        }
        return out;
    }
}
