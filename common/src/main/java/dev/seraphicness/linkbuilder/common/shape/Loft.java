package dev.seraphicness.linkbuilder.common.shape;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;

import java.util.ArrayList;
import java.util.List;

/** Surfaces over rows of points that need not be equally long, and over points without any order. */
public final class Loft {

    private Loft() {
    }

    /** @param rows the row of each point, from 0; rows connect to the next one */
    public static VoxelSet generate(PointShapes.Kind kind, List<double[]> pts, int[] rows, double thickness) {
        if (kind != PointShapes.Kind.FLAT_SURFACE && kind != PointShapes.Kind.BEZIER_SURFACE && kind != PointShapes.Kind.CATMULL_ROM_SURFACE) {
            return PointShapes.generate(kind, pts, thickness, 0);
        }
        List<List<double[]>> grid = new ArrayList<>();
        for (int i = 0; i < pts.size(); i++) {
            int r = i < rows.length ? Math.max(0, rows[i]) : 0;
            while (grid.size() <= r) {
                grid.add(new ArrayList<>());
            }
            grid.get(r).add(pts.get(i));
        }
        grid.removeIf(List::isEmpty);
        if (grid.size() < 2) {
            return PointShapes.generate(PointShapes.Kind.FLAT_SURFACE, pts, thickness, 0);
        }
        double size = 0;
        for (double[] p : pts) {
            size = Math.max(size, Math.abs(p[0] - pts.getFirst()[0]) + Math.abs(p[1] - pts.getFirst()[1]) + Math.abs(p[2] - pts.getFirst()[2]));
        }
        int n = Math.clamp((int) Math.ceil(size * 2), 8, 400);
        double[][][] s = new double[n + 1][n + 1][];
        for (int j = 0; j <= n; j++) {
            double[][] column = new double[grid.size()][];
            for (int r = 0; r < column.length; r++) {
                column[r] = at(kind, grid.get(r).toArray(double[][]::new), (double) j / n);
            }
            for (int i = 0; i <= n; i++) {
                s[i][j] = at(kind, column, (double) i / n);
            }
        }
        return sheet(s, thickness);
    }

    private static double[] at(PointShapes.Kind kind, double[][] p, double t) {
        if (p.length == 1) {
            return p[0];
        }
        if (kind == PointShapes.Kind.BEZIER_SURFACE) {
            return PointShapes.bezier(p, t);
        }
        if (kind == PointShapes.Kind.CATMULL_ROM_SURFACE) {
            return PointShapes.catmull(p, t);
        }
        double f = t * (p.length - 1);
        int i = Math.min(p.length - 2, (int) f);
        double w = f - i;
        return new double[] { p[i][0] + (p[i + 1][0] - p[i][0]) * w, p[i][1] + (p[i + 1][1] - p[i][1]) * w, p[i][2] + (p[i + 1][2] - p[i][2]) * w };
    }

    private static VoxelSet sheet(double[][][] s, double thickness) {
        List<double[][]> tris = new ArrayList<>();
        for (int i = 0; i + 1 < s.length; i++) {
            for (int j = 0; j + 1 < s[i].length; j++) {
                if (s[i][j] != null && s[i + 1][j + 1] != null) {
                    if (s[i + 1][j] != null) {
                        tris.add(new double[][] { s[i][j], s[i + 1][j], s[i + 1][j + 1] });
                    }
                    if (s[i][j + 1] != null) {
                        tris.add(new double[][] { s[i][j], s[i + 1][j + 1], s[i][j + 1] });
                    }
                }
            }
        }
        return PointShapes.triangles(tris, thickness);
    }

    /**
     * The smoothest sheet through all points: a thin-plate spline over the plane that fits them best, as far as their outline reaches.
     */
    static VoxelSet through(List<double[]> pts, double thickness) {
        int n = pts.size();
        if (n < 4) {
            return PointShapes.generate(PointShapes.Kind.FLAT_SURFACE, pts, thickness, 0);
        }
        if (n > 64) {
            throw new IllegalArgumentException(Tr.t("shape.a_convex_hull_supports_at_most"));
        }
        double[] o = new double[3];
        pts.forEach(p -> {
            for (int k = 0; k < 3; k++) {
                o[k] += p[k] / n;
            }
        });
        double[][] axes = axes(pts, o);
        double[][] uv = new double[n][];
        double[] h = new double[n + 3];
        for (int i = 0; i < n; i++) {
            double[] p = pts.get(i), d = { p[0] - o[0], p[1] - o[1], p[2] - o[2] };
            uv[i] = new double[] { dot(d, axes[0]), dot(d, axes[1]) };
            h[i] = dot(d, axes[2]);
        }
        double[][] m = new double[n + 3][n + 3];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                m[i][j] = plate(uv[i], uv[j]) + (i == j ? 1e-6 : 0);
            }
            m[i][n] = m[n][i] = 1;
            m[i][n + 1] = m[n + 1][i] = uv[i][0];
            m[i][n + 2] = m[n + 2][i] = uv[i][1];
        }
        double[] w = solve(m, h);
        if (w == null) {
            return PointShapes.generate(PointShapes.Kind.FLAT_SURFACE, pts, thickness, 0);
        }
        double[] lo = { Double.MAX_VALUE, Double.MAX_VALUE }, hi = { -Double.MAX_VALUE, -Double.MAX_VALUE };
        for (double[] p : uv) {
            for (int k = 0; k < 2; k++) {
                lo[k] = Math.min(lo[k], p[k]);
                hi[k] = Math.max(hi[k], p[k]);
            }
        }
        int steps = Math.clamp((int) Math.ceil(Math.max(hi[0] - lo[0], hi[1] - lo[1]) * 2), 8, 400);
        double[][][] s = new double[steps + 1][steps + 1][];
        for (int i = 0; i <= steps; i++) {
            for (int j = 0; j <= steps; j++) {
                double[] q = { lo[0] + (hi[0] - lo[0]) * i / steps, lo[1] + (hi[1] - lo[1]) * j / steps };
                if (!inside(uv, q)) {
                    continue;
                }
                double z = w[n] + w[n + 1] * q[0] + w[n + 2] * q[1];
                for (int k = 0; k < n; k++) {
                    z += w[k] * plate(uv[k], q);
                }
                s[i][j] = new double[3];
                for (int k = 0; k < 3; k++) {
                    s[i][j][k] = o[k] + axes[0][k] * q[0] + axes[1][k] * q[1] + axes[2][k] * z;
                }
            }
        }
        return sheet(s, thickness);
    }

    private static double plate(double[] a, double[] b) {
        double d = (a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]);
        return d < 1e-12 ? 0 : d * Math.log(d) / 2;
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    /** Inside the convex outline: no line through {@code q} has all points on one side. */
    private static boolean inside(double[][] uv, double[] q) {
        double[] angles = new double[uv.length];
        for (int i = 0; i < uv.length; i++) {
            double dx = uv[i][0] - q[0], dy = uv[i][1] - q[1];
            if (dx * dx + dy * dy < 1e-6) {
                return true;
            }
            angles[i] = Math.atan2(dy, dx);
        }
        java.util.Arrays.sort(angles);
        double gap = angles[0] + 2 * Math.PI - angles[angles.length - 1];
        for (int i = 1; i < angles.length; i++) {
            gap = Math.max(gap, angles[i] - angles[i - 1]);
        }
        return gap <= Math.PI + 1e-6;
    }

    /** Main directions of the points, the one they spread least along last (Jacobi's method). */
    private static double[][] axes(List<double[]> pts, double[] o) {
        double[][] a = new double[3][3], v = { { 1, 0, 0 }, { 0, 1, 0 }, { 0, 0, 1 } };
        for (double[] p : pts) {
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) {
                    a[i][j] += (p[i] - o[i]) * (p[j] - o[j]);
                }
            }
        }
        for (int sweep = 0; sweep < 30; sweep++) {
            for (int p = 0; p < 2; p++) {
                for (int q = p + 1; q < 3; q++) {
                    if (Math.abs(a[p][q]) < 1e-12) {
                        continue;
                    }
                    double t = 0.5 * Math.atan2(2 * a[p][q], a[q][q] - a[p][p]), c = Math.cos(t), s = Math.sin(t);
                    for (int k = 0; k < 3; k++) {
                        double x = a[k][p], y = a[k][q];
                        a[k][p] = c * x - s * y;
                        a[k][q] = s * x + c * y;
                    }
                    for (int k = 0; k < 3; k++) {
                        double x = a[p][k], y = a[q][k];
                        a[p][k] = c * x - s * y;
                        a[q][k] = s * x + c * y;
                        x = v[p][k];
                        y = v[q][k];
                        v[p][k] = c * x - s * y;
                        v[q][k] = s * x + c * y;
                    }
                }
            }
        }
        Integer[] order = { 0, 1, 2 };
        java.util.Arrays.sort(order, java.util.Comparator.comparingDouble(i -> -a[i][i]));
        return new double[][] { v[order[0]], v[order[1]], v[order[2]] };
    }

    private static double[] solve(double[][] m, double[] b) {
        int n = b.length;
        double[] x = b.clone();
        for (int c = 0; c < n; c++) {
            int best = c;
            for (int r = c + 1; r < n; r++) {
                best = Math.abs(m[r][c]) > Math.abs(m[best][c]) ? r : best;
            }
            if (Math.abs(m[best][c]) < 1e-10) {
                return null;
            }
            double[] row = m[c];
            m[c] = m[best];
            m[best] = row;
            double v = x[c];
            x[c] = x[best];
            x[best] = v;
            for (int r = c + 1; r < n; r++) {
                double f = m[r][c] / m[c][c];
                for (int k = c; k < n; k++) {
                    m[r][k] -= f * m[c][k];
                }
                x[r] -= f * x[c];
            }
        }
        for (int r = n - 1; r >= 0; r--) {
            for (int k = r + 1; k < n; k++) {
                x[r] -= m[r][k] * x[k];
            }
            x[r] /= m[r][r];
        }
        return x;
    }
}
