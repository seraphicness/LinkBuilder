package dev.seraphicness.linkbuilder.common.shape;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shapes defined by control points (Axiom's modelling/surface shapes), in world coordinates.
 * Points are block centres ({@code x+0.5}).
 */
public final class PointShapes {

    public enum Kind {
        /** Organic blobs; {@code param} = radius of each ball. */
        METABALL,
        /** Smallest convex solid containing every point. */
        CONVEX_HULL,
        /** Bézier patch; points are a row-major grid ({@code columns} per row). */
        BEZIER_SURFACE,
        /** Catmull-Rom patch through a row-major grid. */
        CATMULL_ROM_SURFACE,
        /** Polygon through the points, filled (fan from the first point). */
        FLAT_SURFACE,
        /** Smooth surface through points in any order. */
        SMART_SURFACE,
        TRIANGLE_FAN,
        TRIANGLE_STRIP;

        public static Kind byId(String id) {
            return valueOf(id.trim().toUpperCase(Locale.ROOT));
        }
    }

    private PointShapes() {
    }

    /**
     * @param param     METABALL ball radius; surfaces: thickness (0 = one block)
     * @param columns   grid width for patch surfaces
     */
    public static VoxelSet generate(Kind kind, List<double[]> pts, double param, int columns) {
        if (pts.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("shape.control_points_are_required"));
        }
        return switch (kind) {
            case METABALL -> metaball(pts, param <= 0 ? 4 : param);
            case CONVEX_HULL -> hull(pts);
            case BEZIER_SURFACE -> patch(pts, columns, false, param);
            case CATMULL_ROM_SURFACE -> patch(pts, columns, true, param);
            case SMART_SURFACE -> Loft.through(pts, param);
            case FLAT_SURFACE, TRIANGLE_FAN -> {
                List<double[][]> tris = new ArrayList<>();
                for (int i = 1; i + 1 < pts.size(); i++) {
                    tris.add(new double[][] { pts.getFirst(), pts.get(i), pts.get(i + 1) });
                }
                yield triangles(tris, param);
            }
            case TRIANGLE_STRIP -> {
                List<double[][]> tris = new ArrayList<>();
                for (int i = 0; i + 2 < pts.size(); i++) {
                    tris.add(new double[][] { pts.get(i), pts.get(i + 1), pts.get(i + 2) });
                }
                yield triangles(tris, param);
            }
        };
    }

    private static Box bounds(List<double[]> pts, double pad) {
        double[] mn = { Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE }, mx = { -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE };
        for (double[] p : pts) {
            for (int i = 0; i < 3; i++) {
                mn[i] = Math.min(mn[i], p[i]);
                mx[i] = Math.max(mx[i], p[i]);
            }
        }
        return new Box(new BlockPos((int) Math.floor(mn[0] - pad), (int) Math.floor(mn[1] - pad), (int) Math.floor(mn[2] - pad)),
                new BlockPos((int) Math.floor(mx[0] + pad), (int) Math.floor(mx[1] + pad), (int) Math.floor(mx[2] + pad)));
    }

    private static VoxelSet metaball(List<double[]> pts, double r) {
        Box b = bounds(pts, r * 1.6);
        VoxelSet set = new VoxelSet(b);
        double r2 = r * r;
        for (BlockPos p : b) {
            double cx = p.x() + 0.5, cy = p.y() + 0.5, cz = p.z() + 0.5, field = 0;
            for (double[] q : pts) {
                double d = (q[0] - cx) * (q[0] - cx) + (q[1] - cy) * (q[1] - cy) + (q[2] - cz) * (q[2] - cz);
                field += r2 / Math.max(1e-3, d);
            }
            if (field >= 1) {
                set.add(p.x(), p.y(), p.z());
            }
        }
        return set;
    }

    /** Convex hull by brute-force face enumeration (fine for the ≤64 points a player places). */
    private static VoxelSet hull(List<double[]> pts) {
        if (pts.size() > 64) {
            throw new IllegalArgumentException(Tr.t("shape.a_convex_hull_supports_at_most"));
        }
        List<double[]> planes = new ArrayList<>(); // nx,ny,nz,d : inside when n·p <= d
        int n = pts.size();
        for (int a = 0; a < n; a++) {
            for (int b = a + 1; b < n; b++) {
                for (int c = b + 1; c < n; c++) {
                    double[] p = pts.get(a), q = pts.get(b), r = pts.get(c);
                    double ux = q[0] - p[0], uy = q[1] - p[1], uz = q[2] - p[2];
                    double vx = r[0] - p[0], vy = r[1] - p[1], vz = r[2] - p[2];
                    double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
                    double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (len < 1e-9) {
                        continue;
                    }
                    nx /= len;
                    ny /= len;
                    nz /= len;
                    double d = nx * p[0] + ny * p[1] + nz * p[2];
                    int pos = 0, neg = 0;
                    for (double[] s : pts) {
                        double v = nx * s[0] + ny * s[1] + nz * s[2] - d;
                        if (v > 1e-6) {
                            pos++;
                        } else if (v < -1e-6) {
                            neg++;
                        }
                    }
                    if (pos == 0) {
                        planes.add(new double[] { nx, ny, nz, d });
                    } else if (neg == 0) {
                        planes.add(new double[] { -nx, -ny, -nz, -d });
                    }
                }
            }
        }
        Box b = bounds(pts, 1);
        VoxelSet set = new VoxelSet(b);
        if (planes.isEmpty()) {
            // Degenerate (collinear/coplanar): fall back to a thin surface.
            return pts.size() >= 3 ? generate(Kind.FLAT_SURFACE, pts, 0, 0) : generate(Kind.METABALL, pts, 1, 0);
        }
        for (BlockPos p : b) {
            double cx = p.x() + 0.5, cy = p.y() + 0.5, cz = p.z() + 0.5;
            boolean inside = true;
            for (double[] pl : planes) {
                if (pl[0] * cx + pl[1] * cy + pl[2] * cz > pl[3] + 0.5) {
                    inside = false;
                    break;
                }
            }
            if (inside) {
                set.add(p.x(), p.y(), p.z());
            }
        }
        return set;
    }

    private static VoxelSet patch(List<double[]> pts, int columns, boolean catmull, double thickness) {
        int cols = Math.max(2, columns <= 0 ? (int) Math.round(Math.sqrt(pts.size())) : columns);
        int rows = pts.size() / cols;
        if (rows < 2) {
            throw new IllegalArgumentException(Tr.t("shape.a_surface_needs_a_grid_of", cols));
        }
        double[][][] grid = new double[rows][cols][];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                grid[r][c] = pts.get(r * cols + c);
            }
        }
        double size = 0;
        for (double[] p : pts) {
            size = Math.max(size, Math.abs(p[0] - pts.getFirst()[0]) + Math.abs(p[1] - pts.getFirst()[1]) + Math.abs(p[2] - pts.getFirst()[2]));
        }
        int steps = Math.max(8, (int) Math.ceil(size * 3));
        double[][][] sampled = new double[steps + 1][steps + 1][];
        for (int i = 0; i <= steps; i++) {
            double u = (double) i / steps;
            for (int j = 0; j <= steps; j++) {
                double v = (double) j / steps;
                sampled[i][j] = catmull ? catmullPatch(grid, u, v) : bezierPatch(grid, u, v);
            }
        }
        List<double[][]> tris = new ArrayList<>();
        for (int i = 0; i < steps; i++) {
            for (int j = 0; j < steps; j++) {
                tris.add(new double[][] { sampled[i][j], sampled[i + 1][j], sampled[i + 1][j + 1] });
                tris.add(new double[][] { sampled[i][j], sampled[i + 1][j + 1], sampled[i][j + 1] });
            }
        }
        return triangles(tris, thickness);
    }

    private static double[] bezierPatch(double[][][] g, double u, double v) {
        double[][] row = new double[g.length][];
        for (int r = 0; r < g.length; r++) {
            row[r] = bezier(g[r], v);
        }
        return bezier(row, u);
    }

    static double[] bezier(double[][] pts, double t) {
        double[][] tmp = new double[pts.length][];
        for (int i = 0; i < pts.length; i++) {
            tmp[i] = pts[i].clone();
        }
        for (int k = tmp.length - 1; k > 0; k--) {
            for (int i = 0; i < k; i++) {
                for (int a = 0; a < 3; a++) {
                    tmp[i][a] = tmp[i][a] + (tmp[i + 1][a] - tmp[i][a]) * t;
                }
            }
        }
        return tmp[0];
    }

    private static double[] catmullPatch(double[][][] g, double u, double v) {
        double[][] row = new double[g.length][];
        for (int r = 0; r < g.length; r++) {
            row[r] = catmull(g[r], v);
        }
        return catmull(row, u);
    }

    static double[] catmull(double[][] p, double t) {
        int n = p.length - 1;
        double f = t * n;
        int i = Math.min(n - 1, (int) Math.floor(f));
        double lt = f - i;
        double[] p0 = p[Math.max(0, i - 1)], p1 = p[i], p2 = p[i + 1], p3 = p[Math.min(n, i + 2)];
        double t2 = lt * lt, t3 = t2 * lt;
        double[] o = new double[3];
        for (int a = 0; a < 3; a++) {
            o[a] = 0.5 * ((2 * p1[a]) + (-p0[a] + p2[a]) * lt + (2 * p0[a] - 5 * p1[a] + 4 * p2[a] - p3[a]) * t2
                    + (-p0[a] + 3 * p1[a] - 3 * p2[a] + p3[a]) * t3);
        }
        return o;
    }

    /** Voxelises triangles by dense barycentric sampling, thickened by {@code thickness}. */
    public static VoxelSet triangles(List<double[][]> tris, double thickness) {
        List<double[]> all = new ArrayList<>();
        for (double[][] t : tris) {
            all.add(t[0]);
            all.add(t[1]);
            all.add(t[2]);
        }
        int r = (int) Math.ceil(thickness);
        Box b = bounds(all, r + 1);
        VoxelSet set = new VoxelSet(b);
        for (double[][] t : tris) {
            double l = Math.max(dist(t[0], t[1]), Math.max(dist(t[1], t[2]), dist(t[0], t[2])));
            int n = Math.max(1, (int) Math.ceil(l * 2.5));
            for (int i = 0; i <= n; i++) {
                for (int j = 0; j <= n - i; j++) {
                    double a = (double) i / n, c = (double) j / n, w = 1 - a - c;
                    double x = t[0][0] * w + t[1][0] * a + t[2][0] * c;
                    double y = t[0][1] * w + t[1][1] * a + t[2][1] * c;
                    double z = t[0][2] * w + t[1][2] * a + t[2][2] * c;
                    int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
                    if (r == 0) {
                        set.add(bx, by, bz);
                    } else {
                        for (int dx = -r; dx <= r; dx++) {
                            for (int dy = -r; dy <= r; dy++) {
                                for (int dz = -r; dz <= r; dz++) {
                                    if (dx * dx + dy * dy + dz * dz <= thickness * thickness + 0.5) {
                                        set.add(bx + dx, by + dy, bz + dz);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return set;
    }

    private static double dist(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
