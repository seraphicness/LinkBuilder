package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A modifier stack as in Blender, on voxels: {@code mirror:axis=x;array:count=3,dx=5;!smooth} — entries split by {@code ;}, each
 * {@code name:k=v,k=v}, {@code !} in front switches one off. Every modifier maps a grid to a new grid; {@code pivot} is a point
 * (not a cell) in the grid's coordinates.
 */
public final class Modifiers {

    /** Most copies one modifier may make. */
    public static final int MAX_COPIES = 512;
    /** Most cells a grid may grow to while a stack runs. */
    public static final int MAX_CELLS = 8_000_000;

    public static final Set<String> NAMES = Set.of("mirror", "array", "radial", "curve", "solidify", "smooth", "displace", "bend", "twist", "taper",
            "scale", "boolean");

    public record Entry(String name, Params params, boolean enabled) {
    }

    private Modifiers() {
    }

    public static List<Entry> parse(String stack) {
        List<Entry> out = new ArrayList<>();
        if (stack == null) {
            return out;
        }
        for (String raw : stack.split(";")) {
            String s = raw.trim();
            if (s.isEmpty()) {
                continue;
            }
            boolean on = !s.startsWith("!");
            if (!on) {
                s = s.substring(1).trim();
            }
            int colon = s.indexOf(':');
            String name = (colon < 0 ? s : s.substring(0, colon)).trim().toLowerCase(Locale.ROOT);
            if (!NAMES.contains(name)) {
                throw new IllegalArgumentException(Tr.t("model.unknown_modifier", name));
            }
            out.add(new Entry(name, Params.parse(name, colon < 0 ? "" : s.substring(colon + 1)), on));
        }
        return out;
    }

    /** Runs every enabled entry in order. */
    public static VoxelGrid apply(VoxelGrid g, String stack, double[] pivot, StateOps ops) {
        for (Entry e : parse(stack)) {
            if (e.enabled()) {
                g = apply(g, e.name(), e.params(), pivot, ops);
            }
        }
        return g;
    }

    public static VoxelGrid apply(VoxelGrid g, String name, Params p, double[] pivot, StateOps ops) {
        if (g.isEmpty() && !name.equals("boolean")) {
            return g;
        }
        VoxelGrid out = switch (name) {
            case "mirror" -> mirror(g, p, pivot, ops);
            case "array" -> array(g, p);
            case "radial" -> radial(g, p, pivot, ops);
            case "curve" -> curve(g, p, pivot, ops);
            case "solidify" -> solidify(g, p);
            case "smooth" -> smooth(g, p);
            case "displace" -> displace(g, p);
            case "bend" -> bend(g, p, pivot);
            case "twist" -> twist(g, p, pivot, ops);
            case "taper" -> taper(g, p, pivot);
            case "scale" -> scale(g, p, pivot);
            case "boolean" -> booleanShape(g, p, pivot, ops);
            default -> throw new IllegalArgumentException(Tr.t("model.unknown_modifier", name));
        };
        if (out.size() > MAX_CELLS) {
            throw new IllegalArgumentException(Tr.t("model.too_many_cells", name, out.size(), MAX_CELLS));
        }
        return out;
    }

    private static int copies(Params p, int def) {
        int n = p.integer("count", def);
        if (n < 1 || n > MAX_COPIES) {
            throw new IllegalArgumentException(Tr.t("model.bad_count", p.owner(), n, MAX_COPIES));
        }
        return n;
    }

    // ------------------------------------------------------------ copies

    /** One or more axes ({@code axis=xz}); the mirrored half joins the original. */
    static VoxelGrid mirror(VoxelGrid g, Params p, double[] pivot, StateOps ops) {
        String axes = p.string("axis", "x").toLowerCase(Locale.ROOT);
        VoxelGrid out = g.copy();
        for (char c : axes.toCharArray()) {
            int a = "xyz".indexOf(c);
            if (a < 0) {
                throw new IllegalArgumentException(Tr.t("model.bad_axis", "mirror", axes));
            }
            VoxelGrid cur = out;
            VoxelGrid next = cur.copy();
            Map<Integer, Integer> flipped = new HashMap<>();
            cur.forEach((x, y, z, s) -> {
                int[] q = { x, y, z };
                q[a] = Geo.fl(2 * pivot[a] - q[a] - 0.5);
                next.setIfEmpty(q[0], q[1], q[2], flipped.computeIfAbsent(s, k -> ops.mirror(k, a)));
            });
            out = next;
        }
        return out;
    }

    /** {@code count} copies in all, {@code dx,dy,dz} apart; {@code relative=true} counts in sizes of the grid. */
    static VoxelGrid array(VoxelGrid g, Params p) {
        int n = copies(p, 2);
        Box b = g.bounds();
        boolean rel = p.bool("relative", false);
        double dx = p.decimal("dx", rel ? 1 : 0) * (rel ? b.sizeX() : 1), dy = p.decimal("dy", 0) * (rel ? b.sizeY() : 1),
                dz = p.decimal("dz", 0) * (rel ? b.sizeZ() : 1);
        VoxelGrid out = g.copy();
        for (int i = 1; i < n; i++) {
            int ox = (int) Math.round(dx * i), oy = (int) Math.round(dy * i), oz = (int) Math.round(dz * i);
            g.forEach((x, y, z, s) -> out.setIfEmpty(x + ox, y + oy, z + oz, s));
        }
        return out;
    }

    /** {@code count} copies in all, turned evenly about the pivot ({@code angle} degrees in all, 360 by default). */
    static VoxelGrid radial(VoxelGrid g, Params p, double[] pivot, StateOps ops) {
        int n = copies(p, 4), axis = p.axis("axis", "y");
        double total = p.decimal("angle", 360);
        boolean full = Math.abs(Math.abs(total) - 360) < 1e-9;
        VoxelGrid out = g.copy();
        for (int i = 1; i < n; i++) {
            double deg = full ? total * i / n : total * i / Math.max(1, n - 1);
            turnInto(g, out, axis, deg, pivot, ops);
        }
        return out;
    }

    /** The grid turned about an axis through {@code pivot}, written where {@code out} is still empty. */
    static void turnInto(VoxelGrid g, VoxelGrid out, int axis, double deg, double[] pivot, StateOps ops) {
        Rotation3 r = Geo.rotation(axis, deg);
        VoxelGrid turned;
        if (r.isExact()) {
            turned = Geo.rotateExact(g, r, pivot, pivot, ops);
        } else {
            int[] q = r.quarters();
            Rotation3 nearest = Rotation3.of(q[0] * 90, q[1] * 90, q[2] * 90);
            Map<Integer, Integer> states = new HashMap<>();
            Box target = Geo.cornerBounds(g.bounds(), v -> add(r.apply(v[0] - pivot[0], v[1] - pivot[1], v[2] - pivot[2]), pivot));
            turned = Geo.warp(g, target, (x, y, z, o) -> {
                double[] s = r.applyInverse(x - pivot[0], y - pivot[1], z - pivot[2]);
                o[0] = s[0] + pivot[0];
                o[1] = s[1] + pivot[1];
                o[2] = s[2] + pivot[2];
                return true;
            }, (s, x, y, z) -> states.computeIfAbsent(s, k -> ops.rotate(k, nearest)));
        }
        turned.forEach(out::setIfEmpty);
    }

    private static double[] add(double[] a, double[] b) {
        return new double[] { a[0] + b[0], a[1] + b[1], a[2] + b[2] };
    }

    /**
     * Copies along a curve through the blocks {@code points} ({@code x/y/z|x/y/z…}), every {@code spacing} blocks, each turned so its +X follows the curve
     * (to the nearest quarter turn); the pivot of the grid goes onto the curve. {@code smooth=false}: straight lines; {@code keep=true} keeps
     * the original too.
     */
    static VoxelGrid curve(VoxelGrid g, Params p, double[] pivot, StateOps ops) {
        List<double[]> pts = Params.points("curve", p.string("points", ""));
        if (pts.size() < 2) {
            throw new IllegalArgumentException(Tr.t("model.curve_needs_points", "curve"));
        }
        // Block positions: the curve runs through their centres.
        pts = pts.stream().map(q -> new double[] { q[0] + 0.5, q[1] + 0.5, q[2] + 0.5 }).toList();
        double spacing = Math.max(0.5, p.decimal("spacing", Math.max(1, g.bounds().sizeX())));
        List<double[]> samples = Geo.curve(pts, p.bool("closed", false), p.bool("smooth", true), 0.25);
        List<double[][]> at = Geo.along(samples, spacing);
        if (at.size() > MAX_COPIES) {
            throw new IllegalArgumentException(Tr.t("model.bad_count", "curve", at.size(), MAX_COPIES));
        }
        VoxelGrid out = p.bool("keep", false) ? g.copy() : new VoxelGrid(g.size() * at.size());
        for (double[][] a : at) {
            int q = Geo.quarterTowards(a[1][0], a[1][2]);
            Geo.rotateExact(g, Rotation3.of(90 * q, 0, 0), pivot, a[0], ops).forEach(out::setIfEmpty);
        }
        return out;
    }

    // ------------------------------------------------------------ surface

    /** {@code t > 0}: a shell {@code t} thick added outside, of the nearest block; {@code t < 0}: hollowed out, a shell {@code |t|} kept. */
    static VoxelGrid solidify(VoxelGrid g, Params p) {
        double t = Math.clamp(p.decimal("t", 1), -32, 32);
        if (t == 0) {
            return g.copy();
        }
        if (t > 0) {
            int r = (int) Math.ceil(t);
            double rr = t * t + 1e-9;
            VoxelGrid out = g.copy();
            Map<Long, Double> best = new HashMap<>();
            g.forEach((x, y, z, s) -> {
                if (!g.isSurface(x, y, z)) {
                    return;
                }
                for (int dx = -r; dx <= r; dx++) {
                    for (int dy = -r; dy <= r; dy++) {
                        for (int dz = -r; dz <= r; dz++) {
                            double d = dx * dx + dy * dy + dz * dz;
                            if (d > rr || g.has(x + dx, y + dy, z + dz)) {
                                continue;
                            }
                            long k = VoxelGrid.pack(x + dx, y + dy, z + dz);
                            Double old = best.get(k);
                            if (old == null || d < old) {
                                best.put(k, d);
                                out.set(x + dx, y + dy, z + dz, s);
                            }
                        }
                    }
                }
            });
            return out;
        }
        int keep = (int) Math.ceil(-t);
        Map<Long, Integer> depth = new HashMap<>();
        java.util.ArrayDeque<Long> queue = new java.util.ArrayDeque<>();
        g.forEach((x, y, z, s) -> {
            if (g.isSurface(x, y, z)) {
                long k = VoxelGrid.pack(x, y, z);
                depth.put(k, 1);
                queue.add(k);
            }
        });
        int[][] n6 = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
        while (!queue.isEmpty()) {
            long k = queue.poll();
            int d = depth.get(k);
            if (d >= keep) {
                continue;
            }
            int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
            for (int[] o : n6) {
                long nk = VoxelGrid.pack(x + o[0], y + o[1], z + o[2]);
                if (g.has(x + o[0], y + o[1], z + o[2]) && !depth.containsKey(nk)) {
                    depth.put(nk, d + 1);
                    queue.add(nk);
                }
            }
        }
        VoxelGrid out = new VoxelGrid(depth.size());
        g.forEach((x, y, z, s) -> {
            if (depth.containsKey(VoxelGrid.pack(x, y, z))) {
                out.set(x, y, z, s);
            }
        });
        return out;
    }

    /** Box blur of the solid cells, {@code iterations} times; a cell is solid when at least {@code threshold} of its 27 cells are. */
    static VoxelGrid smooth(VoxelGrid g, Params p) {
        int it = Math.clamp(p.integer("iterations", 1), 1, 16);
        double th = Math.clamp(p.decimal("threshold", 0.5), 0.01, 1);
        VoxelGrid cur = g;
        for (int i = 0; i < it; i++) {
            VoxelGrid prev = cur, shape = new VoxelGrid(prev.size());
            Set<Long> seen = new java.util.HashSet<>();
            prev.forEach((x, y, z, s) -> {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            int cx = x + dx, cy = y + dy, cz = z + dz;
                            if (!seen.add(VoxelGrid.pack(cx, cy, cz))) {
                                continue;
                            }
                            int n = 0;
                            for (int ex = -1; ex <= 1; ex++) {
                                for (int ey = -1; ey <= 1; ey++) {
                                    for (int ez = -1; ez <= 1; ez++) {
                                        if (prev.has(cx + ex, cy + ey, cz + ez)) {
                                            n++;
                                        }
                                    }
                                }
                            }
                            if (n / 27.0 >= th - 1e-9) {
                                shape.set(cx, cy, cz, 0);
                            }
                        }
                    }
                }
            });
            cur = Geo.colour(shape, prev, 3);
        }
        return cur;
    }

    /**
     * Noise moves the surface by up to {@code amp} blocks: {@code axis=normal} in and out, {@code x}, {@code y} or {@code z} sideways along
     * that axis. {@code scale} is the size of the bumps.
     */
    static VoxelGrid displace(VoxelGrid g, Params p) {
        double amp = Math.clamp(p.decimal("amp", 2), -32, 32);
        Noise noise = new Noise(NoiseType.SIMPLEX, Math.max(0.5, p.decimal("scale", 8)), p.integer("seed", 1));
        String axis = p.string("axis", "normal").toLowerCase(Locale.ROOT);
        Box b = g.bounds();
        int reach = (int) Math.ceil(Math.abs(amp)) + 1;
        if (!axis.equals("normal")) {
            int a = p.axis("axis", "y");
            Box target = b.expand(a == 0 ? reach : 0, a == 1 ? reach : 0, a == 2 ? reach : 0);
            return Geo.warp(g, target, (x, y, z, o) -> {
                double off = (noise.sample(x, y, z) - 0.5) * 2 * amp;
                o[0] = x;
                o[1] = y;
                o[2] = z;
                o[a] -= off;
                return true;
            }, null);
        }
        Map<Long, Double> dist = Geo.surfaceDistance(g, reach);
        VoxelGrid shape = new VoxelGrid(g.size());
        // Deep inside: stays; near the surface on either side: decided by the moved surface.
        g.forEach((x, y, z, s) -> {
            if (!dist.containsKey(VoxelGrid.pack(x, y, z))) {
                shape.set(x, y, z, 0);
            }
        });
        dist.forEach((k, d) -> {
            int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
            double sdf = g.has(x, y, z) ? d - 0.5 : -(d - 0.5);
            double off = (noise.sample(x, y, z) - 0.5) * 2 * amp;
            if (sdf + off > 0) {
                shape.set(x, y, z, 0);
            }
        });
        return Geo.colour(shape, g, reach + 1);
    }

    // ------------------------------------------------------------ deform

    private static int third(int a, int b) {
        return 3 - a - b;
    }

    /**
     * Bent about {@code axis} by {@code angle} degrees over the whole length along {@code along}; the pivot stays put. The other axis is the
     * one the ends lift along.
     */
    static VoxelGrid bend(VoxelGrid g, Params p, double[] pivot) {
        int axis = p.axis("axis", "z");
        int along = p.axis("along", axis == 0 ? "z" : "x");
        if (along == axis) {
            throw new IllegalArgumentException(Tr.t("model.bend_same_axis"));
        }
        int up = third(axis, along);
        double theta = Math.toRadians(Math.clamp(p.decimal("angle", 90), -350, 350));
        if (Math.abs(theta) < 1e-6) {
            return g.copy();
        }
        Box b = g.bounds();
        int len = along == 0 ? b.sizeX() : along == 1 ? b.sizeY() : b.sizeZ();
        double R = len / theta;
        java.util.function.UnaryOperator<double[]> forward = v -> {
            double u = v[along] - pivot[along], w = v[up] - pivot[up];
            double phi = u / R, r = R - w;
            double[] o = v.clone();
            o[along] = pivot[along] + r * Math.sin(phi);
            o[up] = pivot[up] + R - r * Math.cos(phi);
            return o;
        };
        Box target = Geo.forwardBounds(g, forward);
        return Geo.warp(g, target, (x, y, z, o) -> {
            double[] v = { x, y, z };
            double u2 = v[along] - pivot[along], w2 = v[up] - pivot[up];
            double r = Math.signum(R) * Math.hypot(u2, R - w2);
            if (Math.abs(r) < 1e-9) {
                return false;
            }
            double phi = Math.atan2(u2 / r, (R - w2) / r);
            o[0] = x;
            o[1] = y;
            o[2] = z;
            o[along] = pivot[along] + phi * R;
            o[up] = pivot[up] + R - r;
            return true;
        }, null);
    }

    /** Turned about {@code axis} through the pivot, from nothing at the low end to {@code angle} degrees at the high end. */
    static VoxelGrid twist(VoxelGrid g, Params p, double[] pivot, StateOps ops) {
        int axis = p.axis("axis", "y");
        double angle = Math.clamp(p.decimal("angle", 90), -3600, 3600);
        Box b = g.bounds();
        double lo = axis == 0 ? b.min().x() : axis == 1 ? b.min().y() : b.min().z();
        double size = axis == 0 ? b.sizeX() : axis == 1 ? b.sizeY() : b.sizeZ();
        double far = 0;
        for (int k = 0; k < 8; k++) {
            double[] c = { (k & 1) == 0 ? b.min().x() : b.max().x() + 1, (k & 2) == 0 ? b.min().y() : b.max().y() + 1, (k & 4) == 0 ? b.min().z() : b.max().z() + 1 };
            double s = 0;
            for (int i = 0; i < 3; i++) {
                if (i != axis) {
                    s += (c[i] - pivot[i]) * (c[i] - pivot[i]);
                }
            }
            far = Math.max(far, Math.sqrt(s));
        }
        int f = (int) Math.ceil(far) + 1;
        int[] mn = { Geo.fl(pivot[0]) - f, Geo.fl(pivot[1]) - f, Geo.fl(pivot[2]) - f }, mx = { Geo.fl(pivot[0]) + f, Geo.fl(pivot[1]) + f, Geo.fl(pivot[2]) + f };
        mn[axis] = axis == 0 ? b.min().x() : axis == 1 ? b.min().y() : b.min().z();
        mx[axis] = axis == 0 ? b.max().x() : axis == 1 ? b.max().y() : b.max().z();
        Box target = new Box(new BlockPos(mn[0], mn[1], mn[2]), new BlockPos(mx[0], mx[1], mx[2]));
        Map<Long, Integer> states = new HashMap<>();
        return Geo.warp(g, target, (x, y, z, o) -> {
            double[] v = { x, y, z };
            double deg = angle * Math.clamp((v[axis] - lo) / size, 0, 1);
            double[] s = Geo.rotation(axis, deg).applyInverse(x - pivot[0], y - pivot[1], z - pivot[2]);
            o[0] = s[0] + pivot[0];
            o[1] = s[1] + pivot[1];
            o[2] = s[2] + pivot[2];
            return true;
        }, (s, x, y, z) -> {
            double[] v = { x, y, z };
            int q = Math.floorMod((int) Math.round(angle * Math.clamp((v[axis] - lo) / size, 0, 1) / 90), 4);
            return q == 0 ? s : states.computeIfAbsent((long) s << 2 | q, k -> ops.rotate(s, Geo.rotation(axis, 90 * q)));
        });
    }

    /** Across {@code axis}, the high end scaled by {@code factor} about the pivot, the low end as it was. */
    static VoxelGrid taper(VoxelGrid g, Params p, double[] pivot) {
        int axis = p.axis("axis", "y");
        double factor = Math.clamp(p.decimal("factor", 0.5), 0, 16);
        Box b = g.bounds();
        double lo = axis == 0 ? b.min().x() : axis == 1 ? b.min().y() : b.min().z();
        double size = axis == 0 ? b.sizeX() : axis == 1 ? b.sizeY() : b.sizeZ();
        double grow = Math.max(1, factor);
        Box target = Geo.cornerBounds(b, v -> {
            double[] o = v.clone();
            for (int i = 0; i < 3; i++) {
                if (i != axis) {
                    o[i] = pivot[i] + (v[i] - pivot[i]) * grow;
                }
            }
            return o;
        });
        return Geo.warp(g, target, (x, y, z, o) -> {
            double[] v = { x, y, z };
            double s = 1 + (factor - 1) * Math.clamp((v[axis] - lo) / size, 0, 1);
            if (s < 1e-3) {
                return false;
            }
            for (int i = 0; i < 3; i++) {
                o[i] = i == axis ? v[i] : pivot[i] + (v[i] - pivot[i]) / s;
            }
            return true;
        }, null);
    }

    /** Scaled by {@code sx,sy,sz} about the pivot. */
    static VoxelGrid scale(VoxelGrid g, Params p, double[] pivot) {
        double[] s = { Math.clamp(p.decimal("sx", 1), 0.05, 16), Math.clamp(p.decimal("sy", 1), 0.05, 16), Math.clamp(p.decimal("sz", 1), 0.05, 16) };
        Box target = Geo.cornerBounds(g.bounds(), v -> new double[] { pivot[0] + (v[0] - pivot[0]) * s[0], pivot[1] + (v[1] - pivot[1]) * s[1],
                pivot[2] + (v[2] - pivot[2]) * s[2] });
        return Geo.warp(g, target, (x, y, z, o) -> {
            o[0] = pivot[0] + (x - pivot[0]) / s[0];
            o[1] = pivot[1] + (y - pivot[1]) / s[1];
            o[2] = pivot[2] + (z - pivot[2]) / s[2];
            return true;
        }, null);
    }

    // ------------------------------------------------------------ boolean

    /** A primitive ({@code sphere|box|cylinder|cone|torus|pyramid}) of radii {@code rx,ry,rz}. */
    public static VoxelSet primitive(String owner, String kind, double rx, double ry, double rz) {
        ShapeType t = switch (kind.toLowerCase(Locale.ROOT)) {
            case "sphere", "ellipsoid" -> ShapeType.SPHERE;
            case "box", "cube", "cuboid" -> ShapeType.CUBOID;
            case "cylinder" -> ShapeType.CYLINDER;
            case "cone" -> ShapeType.CONE;
            case "torus" -> ShapeType.TORUS;
            case "pyramid" -> ShapeType.PYRAMID;
            default -> throw new IllegalArgumentException(Tr.t("model.unknown_shape", owner, kind));
        };
        double max = 256;
        return ShapeGenerator.generate(new ShapeSpec(t, Math.clamp(rx, 0, max), Math.clamp(ry, 0, max), Math.clamp(rz, 0, max), 0, 0, 0, 0, 0));
    }

    /**
     * {@code op=union|difference|intersect} with a primitive whose centre is {@code ox,oy,oz} from the pivot. A union fills with
     * {@code pattern}, by default the block used most.
     */
    static VoxelGrid booleanShape(VoxelGrid g, Params p, double[] pivot, StateOps ops) {
        double r = p.decimal("r", 4);
        VoxelSet shape = primitive("boolean", p.string("shape", "sphere"), p.decimal("rx", r), p.decimal("ry", r), p.decimal("rz", r));
        int cx = Geo.fl(pivot[0] + p.decimal("ox", 0)), cy = Geo.fl(pivot[1] + p.decimal("oy", 0)), cz = Geo.fl(pivot[2] + p.decimal("oz", 0));
        VoxelGrid b = new VoxelGrid(shape.size());
        StateOps.Filler fill = ops.filler(p.string("pattern", ""));
        int common = g.isEmpty() ? 0 : g.mostCommon();
        shape.forEach((x, y, z) -> b.set(x + cx, y + cy, z + cz, fill == null ? common : fill.at(x + cx, y + cy, z + cz)));
        return combine(g, b, p.string("op", "difference"), "boolean");
    }

    /** A with B: {@code union} (A's cells win), {@code difference}, {@code intersect}. */
    public static VoxelGrid combine(VoxelGrid a, VoxelGrid b, String op, String owner) {
        switch (op.toLowerCase(Locale.ROOT)) {
            case "union", "add" -> {
                VoxelGrid out = a.copy();
                b.forEach(out::setIfEmpty);
                return out;
            }
            case "difference", "subtract", "diff" -> {
                VoxelGrid out = a.copy();
                b.forEach((x, y, z, s) -> out.remove(x, y, z));
                return out;
            }
            case "intersect", "intersection" -> {
                VoxelGrid out = new VoxelGrid(Math.min(a.size(), b.size()));
                a.forEach((x, y, z, s) -> {
                    if (b.has(x, y, z)) {
                        out.set(x, y, z, s);
                    }
                });
                return out;
            }
            default -> throw new IllegalArgumentException(Tr.t("model.unknown_op", owner, op));
        }
    }
}
