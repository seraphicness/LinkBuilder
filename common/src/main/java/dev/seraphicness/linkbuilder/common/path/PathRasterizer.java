package dev.seraphicness.linkbuilder.common.path;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Turns a {@link PathSpec} into blocks in world coordinates. */
public final class PathRasterizer {

    private PathRasterizer() {
    }

    /** Samples the curve densely enough that consecutive samples are under a quarter block apart. */
    public static List<double[]> sample(PathSpec spec) {
        List<double[]> pts = new ArrayList<>(spec.points());
        if (spec.invert()) {
            java.util.Collections.reverse(pts);
        }
        if (pts.isEmpty()) {
            return List.of();
        }
        if (spec.loop() && pts.size() > 2) {
            pts.add(pts.getFirst());
        }
        List<double[]> out = new ArrayList<>();
        switch (spec.type()) {
            case LINE -> {
                for (int i = 0; i + 1 < pts.size(); i++) {
                    addLine(out, pts.get(i), pts.get(i + 1));
                }
                if (pts.size() == 1) {
                    out.add(pts.getFirst());
                }
            }
            case DDA -> {
                for (int i = 0; i + 1 < pts.size(); i++) {
                    double[] a = pts.get(i), b = pts.get(i + 1);
                    double dx = b[0] - a[0], dy = b[1] - a[1], dz = b[2] - a[2];
                    int n = (int) Math.ceil(Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))));
                    for (int s2 = 0; s2 <= Math.max(1, n); s2++) {
                        double t = n == 0 ? 0 : (double) s2 / n;
                        out.add(new double[] { a[0] + dx * t, a[1] + dy * t, a[2] + dz * t });
                    }
                }
                if (pts.size() == 1) {
                    out.add(pts.getFirst());
                }
            }
            case BEZIER -> {
                int n = steps(pts);
                for (int i = 0; i <= n; i++) {
                    out.add(bezier(pts, (double) i / n));
                }
            }
            case CATMULL_ROM -> {
                for (int i = 0; i + 1 < pts.size(); i++) {
                    double[] p0 = pts.get(Math.max(0, i - 1));
                    double[] p1 = pts.get(i);
                    double[] p2 = pts.get(i + 1);
                    double[] p3 = pts.get(Math.min(pts.size() - 1, i + 2));
                    if (spec.loop() && pts.size() > 3) {
                        int m = pts.size() - 1; // last == first
                        p0 = pts.get(Math.floorMod(i - 1, m));
                        p3 = pts.get(Math.floorMod(i + 2, m));
                    }
                    int n = Math.max(4, (int) Math.ceil(dist(p1, p2) * 4));
                    for (int s = 0; s <= n; s++) {
                        out.add(catmull(p0, p1, p2, p3, (double) s / n));
                    }
                }
                if (pts.size() == 1) {
                    out.add(pts.getFirst());
                }
            }
            case CATENARY -> {
                for (int i = 0; i + 1 < pts.size(); i++) {
                    double[] a = pts.get(i), b = pts.get(i + 1);
                    int n = Math.max(4, (int) Math.ceil(dist(a, b) * 4));
                    for (int s = 0; s <= n; s++) {
                        double t = (double) s / n;
                        double[] p = lerp(a, b, t);
                        // Parabolic approximation of a catenary: zero at the ends, deepest mid-span.
                        p[1] -= spec.sag() * 4 * t * (1 - t);
                        out.add(p);
                    }
                }
            }
        }
        return out;
    }

    /**
     * The curve with, per sample, how far along the points it is: 0 at the first, 1 at the second…
     * as the fourth number. Loops end at the number of points.
     */
    public static List<double[]> sampleNodes(PathSpec spec) {
        int n = spec.points().size() + (spec.loop() && spec.points().size() > 2 ? 1 : 0);
        List<double[]> out = new ArrayList<>(), samples = sample(spec);
        if (spec.type() == PathType.BEZIER || n < 3) {
            for (int i = 0; i < samples.size(); i++) {
                out.add(with(samples.get(i), samples.size() < 2 ? 0 : (double) i / (samples.size() - 1) * (n - 1)));
            }
            return out;
        }
        // Segment by segment, the way sample() walks them.
        for (int s = 0, i = 0; s + 1 < n; s++) {
            double[] end = spec.points().get((s + 1) % spec.points().size());
            int from = i;
            while (i < samples.size() - 1 && !(i > from && near(samples.get(i), end, spec.type()))) {
                i++;
            }
            for (int k = from; k <= i; k++) {
                out.add(with(samples.get(k), s + (i == from ? 0 : (double) (k - from) / (i - from))));
            }
            i = Math.min(i + 1, samples.size() - 1);
        }
        return out;
    }

    private static boolean near(double[] p, double[] q, PathType type) {
        return type == PathType.LINE ? floor(p).equals(floor(q)) : dist(p, q) < 1e-6;
    }

    private static double[] with(double[] p, double u) {
        return new double[] { p[0], p[1], p[2], u };
    }

    /** Per node {@code values} (NaN = {@code def}) at {@code u}, changing smoothly from node to node. */
    public static double between(double[] values, double def, double u) {
        int n = values.length, i = (int) Math.floor(u);
        double a = values[Math.floorMod(i, n)], b = values[Math.floorMod(i + 1, n)], t = u - i;
        a = Double.isNaN(a) ? def : a;
        b = t == 0 ? a : Double.isNaN(b) ? def : b;
        return a + (b - a) * t * t * (3 - 2 * t);
    }

    private static void addLine(List<double[]> out, double[] a, double[] b) {
        for (BlockPos p : bresenham(floor(a), floor(b))) {
            out.add(new double[] { p.x() + 0.5, p.y() + 0.5, p.z() + 0.5 });
        }
    }

    /** 3D Bresenham between two block positions, inclusive. */
    public static List<BlockPos> bresenham(BlockPos from, BlockPos to) {
        List<BlockPos> out = new ArrayList<>();
        int x = from.x(), y = from.y(), z = from.z();
        int dx = Math.abs(to.x() - x), dy = Math.abs(to.y() - y), dz = Math.abs(to.z() - z);
        int sx = Integer.signum(to.x() - x), sy = Integer.signum(to.y() - y), sz = Integer.signum(to.z() - z);
        int dm = Math.max(dx, Math.max(dy, dz));
        int ex = dm / 2, ey = dm / 2, ez = dm / 2;
        for (int i = 0; i <= dm; i++) {
            out.add(new BlockPos(x, y, z));
            ex -= dx;
            if (ex < 0) {
                ex += dm;
                x += sx;
            }
            ey -= dy;
            if (ey < 0) {
                ey += dm;
                y += sy;
            }
            ez -= dz;
            if (ez < 0) {
                ez += dm;
                z += sz;
            }
        }
        return out;
    }

    /** Distinct block positions of the sampled curve, thickened by the (possibly tapering) brush radius. */
    public static VoxelSet rasterize(PathSpec spec) {
        List<double[]> samples = sample(spec);
        java.util.Map<BlockPos, Double> centres = new java.util.LinkedHashMap<>();
        for (int i = 0; i < samples.size(); i++) {
            double t = samples.size() == 1 ? 0 : (double) i / (samples.size() - 1);
            centres.merge(floor(samples.get(i)), spec.radiusAt(t), Math::max);
        }
        if (centres.isEmpty()) {
            return new VoxelSet(new Box(BlockPos.ZERO, BlockPos.ZERO));
        }
        int rMax = 0;
        for (double r : centres.values()) {
            rMax = Math.max(rMax, (int) Math.ceil(r));
        }
        Box bounds = null;
        for (BlockPos c : centres.keySet()) {
            Box b = new Box(c, c).expand(rMax, rMax, rMax);
            bounds = bounds == null ? b : bounds.union(b);
        }
        VoxelSet set = new VoxelSet(bounds);
        for (java.util.Map.Entry<BlockPos, Double> e : centres.entrySet()) {
            BlockPos c = e.getKey();
            double radius = e.getValue();
            int r = (int) Math.ceil(radius);
            double rr = (radius + 0.5) * (radius + 0.5);
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dx = -r; dx <= r; dx++) {
                        if (dx * dx + dy * dy + dz * dz <= rr) {
                            set.add(c.x() + dx, c.y() + dy, c.z() + dz);
                        }
                    }
                }
            }
        }
        return set;
    }

    /** Ordered distinct centre blocks of the path (used for stairs/slabs). */
    public static List<BlockPos> centreline(PathSpec spec) {
        Set<BlockPos> seen = new LinkedHashSet<>();
        for (double[] p : sample(spec)) {
            seen.add(floor(p));
        }
        return new ArrayList<>(seen);
    }

    private static int steps(List<double[]> pts) {
        double len = 0;
        for (int i = 0; i + 1 < pts.size(); i++) {
            len += dist(pts.get(i), pts.get(i + 1));
        }
        return Math.max(8, (int) Math.ceil(len * 4));
    }

    private static double[] bezier(List<double[]> pts, double t) {
        double[][] tmp = pts.stream().map(double[]::clone).toArray(double[][]::new);
        for (int k = tmp.length - 1; k > 0; k--) {
            for (int i = 0; i < k; i++) {
                tmp[i] = lerp(tmp[i], tmp[i + 1], t);
            }
        }
        return tmp[0];
    }

    private static double[] catmull(double[] p0, double[] p1, double[] p2, double[] p3, double t) {
        double t2 = t * t, t3 = t2 * t;
        double[] o = new double[3];
        for (int i = 0; i < 3; i++) {
            o[i] = 0.5 * ((2 * p1[i]) + (-p0[i] + p2[i]) * t
                    + (2 * p0[i] - 5 * p1[i] + 4 * p2[i] - p3[i]) * t2
                    + (-p0[i] + 3 * p1[i] - 3 * p2[i] + p3[i]) * t3);
        }
        return o;
    }

    private static double[] lerp(double[] a, double[] b, double t) {
        return new double[] { a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t };
    }

    private static double dist(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static BlockPos floor(double[] p) {
        return new BlockPos((int) Math.floor(p[0]), (int) Math.floor(p[1]), (int) Math.floor(p[2]));
    }
}
