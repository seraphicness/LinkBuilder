package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Rotation3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shared helpers of the voxel algorithms: sampling, rotation, distances, curves. */
public final class Geo {

    private Geo() {
    }

    static int fl(double v) {
        return (int) Math.floor(v + 1e-7);
    }

    /** Where a target cell centre comes from; {@code false} = nothing. */
    @FunctionalInterface
    public interface Inverse {
        boolean source(double x, double y, double z, double[] out);
    }

    /** A sampled state, given where it was taken and where it lands. */
    @FunctionalInterface
    public interface Restate {
        int apply(int state, double x, double y, double z);
    }

    /**
     * Every cell of {@code target} takes the state of the source cell its centre maps back to (nearest neighbour), so stretched results have no
     * holes.
     */
    public static VoxelGrid warp(VoxelGrid src, Box target, Inverse inv, Restate restate) {
        VoxelGrid out = new VoxelGrid(src.size());
        if (target == null) {
            return out;
        }
        double[] p = new double[3];
        for (int y = target.min().y(); y <= target.max().y(); y++) {
            for (int z = target.min().z(); z <= target.max().z(); z++) {
                for (int x = target.min().x(); x <= target.max().x(); x++) {
                    if (!inv.source(x + 0.5, y + 0.5, z + 0.5, p)) {
                        continue;
                    }
                    int s = src.get(fl(p[0]), fl(p[1]), fl(p[2]));
                    if (s != -1) {
                        out.set(x, y, z, restate == null ? s : restate.apply(s, x + 0.5, y + 0.5, z + 0.5));
                    }
                }
            }
        }
        return out;
    }

    /** Box around the images of every cell centre under {@code forward}, one cell wider. */
    public static Box forwardBounds(VoxelGrid src, java.util.function.UnaryOperator<double[]> forward) {
        double[] b = { Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE };
        src.forEach((x, y, z, s) -> {
            for (int k = 0; k < 8; k++) {
                double[] q = forward.apply(new double[] { x + ((k & 1) == 0 ? 0.01 : 0.99), y + ((k & 2) == 0 ? 0.01 : 0.99), z + ((k & 4) == 0 ? 0.01 : 0.99) });
                for (int i = 0; i < 3; i++) {
                    b[i] = Math.min(b[i], q[i]);
                    b[i + 3] = Math.max(b[i + 3], q[i]);
                }
            }
        });
        if (b[0] > b[3]) {
            return null;
        }
        return new Box(new BlockPos(fl(b[0]) - 1, fl(b[1]) - 1, fl(b[2]) - 1), new BlockPos(fl(b[3]) + 1, fl(b[4]) + 1, fl(b[5]) + 1));
    }

    /** Box around the images of the 8 corners of {@code box} under {@code forward}, one cell wider. */
    public static Box cornerBounds(Box box, java.util.function.UnaryOperator<double[]> forward) {
        double[] b = { Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE };
        for (int k = 0; k < 8; k++) {
            double[] q = forward.apply(new double[] { (k & 1) == 0 ? box.min().x() : box.max().x() + 1, (k & 2) == 0 ? box.min().y() : box.max().y() + 1,
                    (k & 4) == 0 ? box.min().z() : box.max().z() + 1 });
            for (int i = 0; i < 3; i++) {
                b[i] = Math.min(b[i], q[i]);
                b[i + 3] = Math.max(b[i + 3], q[i]);
            }
        }
        return new Box(new BlockPos(fl(b[0]) - 1, fl(b[1]) - 1, fl(b[2]) - 1), new BlockPos(fl(b[3]) + 1, fl(b[4]) + 1, fl(b[5]) + 1));
    }

    /** The rotation of {@code degrees} about an axis (0 = x, 1 = y, 2 = z) in {@link Rotation3}'s sense. */
    public static Rotation3 rotation(int axis, double degrees) {
        return switch (axis) {
            case 0 -> Rotation3.of(0, degrees, 0);
            case 1 -> Rotation3.of(degrees, 0, 0);
            default -> Rotation3.of(0, 0, degrees);
        };
    }

    /** Every cell turned exactly (quarter turns) about the point {@code p}, then moved so {@code p} lands on {@code to}; states turned too. */
    public static VoxelGrid rotateExact(VoxelGrid src, Rotation3 r, double[] p, double[] to, StateOps ops) {
        VoxelGrid out = new VoxelGrid(src.size());
        Map<Integer, Integer> turned = new HashMap<>();
        src.forEach((x, y, z, s) -> {
            double[] q = r.apply(x + 0.5 - p[0], y + 0.5 - p[1], z + 0.5 - p[2]);
            int t = s < 0 ? s : turned.computeIfAbsent(s, k -> ops.rotate(k, r));
            out.set(fl(q[0] + to[0]), fl(q[1] + to[1]), fl(q[2] + to[2]), t);
        });
        return out;
    }

    /** State of the nearest cell of {@code src} within {@code reach}, else {@code def}. */
    public static int nearest(VoxelGrid src, int x, int y, int z, int reach, int def) {
        int here = src.get(x, y, z);
        if (here != -1) {
            return here;
        }
        int best = def;
        double bestD = Double.MAX_VALUE;
        for (int r = 1; r <= reach; r++) {
            if (r > Math.sqrt(bestD) + 1) {
                break;
            }
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) != r) {
                            continue;
                        }
                        double d = dx * dx + dy * dy + dz * dz;
                        if (d < bestD) {
                            int s = src.get(x + dx, y + dy, z + dz);
                            if (s != -1) {
                                bestD = d;
                                best = s;
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Cells of {@code shape} that {@code src} lacks take the nearest material of {@code src}. */
    public static VoxelGrid colour(VoxelGrid shape, VoxelGrid src, int reach) {
        int def = src.mostCommon();
        VoxelGrid out = new VoxelGrid(shape.size());
        shape.forEach((x, y, z, s) -> {
            int have = src.get(x, y, z);
            out.set(x, y, z, have != -1 ? have : nearest(src, x, y, z, reach, def));
        });
        return out;
    }

    private static final int[][] N6 = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };

    /**
     * Distance from every cell within {@code reach} of the surface to the nearest cell of the other kind (solid to empty, empty to solid),
     * by passing on the nearest seed; about Euclidean. Cells farther than {@code reach} are missing from the map.
     */
    public static Map<Long, Double> surfaceDistance(VoxelGrid g, int reach) {
        Map<Long, Double> dist = new HashMap<>();
        Map<Long, long[]> seed = new HashMap<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        // Seeds: cells next to the other kind. The distance is to the seed, the cell of the other kind beside it.
        g.forEach((x, y, z, s) -> {
            for (int[] d : N6) {
                int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                if (!g.has(nx, ny, nz)) {
                    long here = VoxelGrid.pack(x, y, z), there = VoxelGrid.pack(nx, ny, nz);
                    offer(dist, seed, queue, here, x, y, z, nx, ny, nz);
                    offer(dist, seed, queue, there, nx, ny, nz, x, y, z);
                }
            }
        });
        while (!queue.isEmpty()) {
            long k = queue.poll();
            long[] sd = seed.get(k);
            int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
            boolean solid = g.has(x, y, z);
            for (int[] d : N6) {
                int nx = x + d[0], ny = y + d[1], nz = z + d[2];
                if (g.has(nx, ny, nz) != solid) {
                    continue;
                }
                double dd = Math.sqrt(sq(nx - sd[0]) + sq(ny - sd[1]) + sq(nz - sd[2]));
                if (dd > reach + 1) {
                    continue;
                }
                long nk = VoxelGrid.pack(nx, ny, nz);
                Double old = dist.get(nk);
                if (old == null || dd < old - 1e-9) {
                    dist.put(nk, dd);
                    seed.put(nk, sd);
                    queue.add(nk);
                }
            }
        }
        return dist;
    }

    private static void offer(Map<Long, Double> dist, Map<Long, long[]> seed, ArrayDeque<Long> queue, long k, int x, int y, int z, int sx, int sy, int sz) {
        Double old = dist.get(k);
        if (old == null || old > 1) {
            dist.put(k, 1.0);
            seed.put(k, new long[] { sx, sy, sz });
            queue.add(k);
        }
    }

    private static double sq(double v) {
        return v * v;
    }

    // ----------------------------------------------------------- curves

    /** A smooth curve (Catmull–Rom) through the points, or straight lines; samples at most {@code step} apart. */
    public static List<double[]> curve(List<double[]> pts, boolean closed, boolean smooth, double step) {
        List<double[]> out = new ArrayList<>();
        if (pts.isEmpty()) {
            return out;
        }
        if (pts.size() == 1) {
            out.add(pts.getFirst().clone());
            return out;
        }
        int n = pts.size(), segs = closed ? n : n - 1;
        for (int i = 0; i < segs; i++) {
            double[] p1 = pts.get(i), p2 = pts.get((i + 1) % n);
            double[] p0 = closed ? pts.get(Math.floorMod(i - 1, n)) : pts.get(Math.max(0, i - 1));
            double[] p3 = closed ? pts.get((i + 2) % n) : pts.get(Math.min(n - 1, i + 2));
            double len = Math.sqrt(sq(p2[0] - p1[0]) + sq(p2[1] - p1[1]) + sq(p2[2] - p1[2]));
            int k = Math.max(1, (int) Math.ceil(len / step * 1.5));
            for (int j = 0; j < k; j++) {
                double t = (double) j / k;
                out.add(smooth ? catmull(p0, p1, p2, p3, t) : new double[] { p1[0] + (p2[0] - p1[0]) * t, p1[1] + (p2[1] - p1[1]) * t, p1[2] + (p2[2] - p1[2]) * t });
            }
        }
        out.add((closed ? pts.getFirst() : pts.getLast()).clone());
        return out;
    }

    private static double[] catmull(double[] p0, double[] p1, double[] p2, double[] p3, double t) {
        double t2 = t * t, t3 = t2 * t;
        double[] r = new double[3];
        for (int i = 0; i < 3; i++) {
            r[i] = 0.5 * (2 * p1[i] + (-p0[i] + p2[i]) * t + (2 * p0[i] - 5 * p1[i] + 4 * p2[i] - p3[i]) * t2 + (-p0[i] + 3 * p1[i] - 3 * p2[i] + p3[i]) * t3);
        }
        return r;
    }

    /** Points and unit tangents every {@code spacing} along a sampled curve, from its start. */
    public static List<double[][]> along(List<double[]> samples, double spacing) {
        List<double[][]> out = new ArrayList<>();
        if (samples.isEmpty()) {
            return out;
        }
        double next = 0, walked = 0;
        for (int i = 0; i < samples.size(); i++) {
            double[] a = samples.get(i);
            if (i > 0) {
                walked += dist(samples.get(i - 1), a);
            }
            if (walked + 1e-9 >= next) {
                out.add(new double[][] { a.clone(), tangent(samples, i) });
                next += spacing;
                while (next <= walked) {
                    next += spacing;
                }
            }
        }
        return out;
    }

    public static double[] tangent(List<double[]> s, int i) {
        double[] a = s.get(Math.max(0, i - 1)), b = s.get(Math.min(s.size() - 1, i + 1));
        double[] t = { b[0] - a[0], b[1] - a[1], b[2] - a[2] };
        double l = Math.sqrt(t[0] * t[0] + t[1] * t[1] + t[2] * t[2]);
        return l < 1e-9 ? new double[] { 1, 0, 0 } : new double[] { t[0] / l, t[1] / l, t[2] / l };
    }

    public static double dist(double[] a, double[] b) {
        return Math.sqrt(sq(a[0] - b[0]) + sq(a[1] - b[1]) + sq(a[2] - b[2]));
    }

    /** Quarter turns that bring +X closest to the horizontal direction (x, z), clockwise from above. */
    public static int quarterTowards(double x, double z) {
        return Math.floorMod((int) Math.round(Math.atan2(z, x) / (Math.PI / 2)), 4);
    }
}
