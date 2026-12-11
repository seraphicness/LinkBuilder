package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import org.bukkit.block.data.BlockData;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Bent, turned and repeated copies of the selection, flood fill, the screen lasso and the colour field. */
public final class ModifyModule {

    private static final int MAX_COPIES = 4096, MAX_RAYS = 400;

    private ModifyModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "modify";
        r.register(cat, "modify_revolve", c -> turned(c, ed, true));
        r.register(cat, "modify_rotate", c -> turned(c, ed, false));
        r.register(cat, "modify_translate", c -> translate(c, ed));
        r.register(cat, "modify_twist", c -> twist(c, ed));
        r.compute(cat, "floodfill", c -> floodfill(c, ed));
        r.compute("selection", "lasso_screen", c -> lasso(c, ed));
        r.compute(cat, "color_field", c -> colorField(c, ed));
    }

    /** A point turned around an axis (0 = x, 1 = y, 2 = z) through {@code o}, in the sense of the clipboard's turns. */
    private static double[] turn(double[] p, double[] o, int axis, double degrees) {
        double r = Math.toRadians(degrees), cos = Math.cos(r), sin = Math.sin(r);
        double x = p[0] - o[0], y = p[1] - o[1], z = p[2] - o[2];
        return switch (axis) {
            case 0 -> new double[] { o[0] + x, o[1] + y * cos + z * sin, o[2] + z * cos - y * sin };
            case 1 -> new double[] { o[0] + x * cos - z * sin, o[1] + y, o[2] + z * cos + x * sin };
            default -> new double[] { o[0] + x * cos + y * sin, o[1] + y * cos - x * sin, o[2] + z };
        };
    }

    /** Writes the clipboard (read from {@code box}) through a mapping given in both directions. */
    private static void draw(Clipboard clip, Box box, UnaryOperator<double[]> to, UnaryOperator<double[]> from, BlockCodec.TransformCache turn,
                             boolean air, Plans.MapPlan plan) {
        double[] lo = { Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE }, hi = { -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE };
        for (int i = 0; i < 8; i++) {
            double[] q = to.apply(new double[] { (i & 1) == 0 ? box.min().x() : box.max().x() + 1, (i & 2) == 0 ? box.min().y() : box.max().y() + 1,
                    (i & 4) == 0 ? box.min().z() : box.max().z() + 1 });
            for (int k = 0; k < 3; k++) {
                lo[k] = Math.min(lo[k], q[k]);
                hi[k] = Math.max(hi[k], q[k]);
            }
        }
        for (int y = (int) Math.floor(lo[1] + 1e-6); y < hi[1] - 1e-6; y++) {
            for (int z = (int) Math.floor(lo[2] + 1e-6); z < hi[2] - 1e-6; z++) {
                for (int x = (int) Math.floor(lo[0] + 1e-6); x < hi[0] - 1e-6; x++) {
                    BlockData d = sample(clip, box, from.apply(new double[] { x + 0.5, y + 0.5, z + 0.5 }));
                    if (d != null && (air || !d.getMaterial().isAir())) {
                        plan.put(new BlockPos(x, y, z), Target.of(turn == null ? d : turn.apply(d)));
                    }
                }
            }
        }
    }

    private static BlockData sample(Clipboard clip, Box box, double[] p) {
        int x = (int) Math.floor(p[0] + 1e-9), y = (int) Math.floor(p[1] + 1e-9), z = (int) Math.floor(p[2] + 1e-9);
        return box.contains(x, y, z) ? clip.block(clip.index(x - box.min().x(), y - box.min().y(), z - box.min().z())) : null;
    }

    private static int axis(ActionArgs a) {
        return Math.max(0, List.of("x", "y", "z").indexOf(a.string("axis", "y")));
    }

    private static Region selection(Ctx c, Editor ed, long copies) {
        Region reg = ed.selection(c.session());
        if (copies > MAX_COPIES) {
            throw new IllegalArgumentException(Tr.t("edit.the_edit_of_blocks_exceeds_the", copies * reg.bounds().volume(), ed.settings().maxVolume()));
        }
        ed.checkVolume(c.player(), reg.bounds().volume() * copies);
        return reg;
    }

    /**
     * Copies turned around a point: {@code count} of them {@code angle} degrees in all, or, when revolving, so many
     * that they touch. {@code tx,ty,tz} is how far the last one is moved along.
     */
    private static void turned(Ctx ctx, Editor ed, boolean revolve) {
        ActionArgs a = ctx.args();
        int axis = axis(a);
        double angle = Math.clamp(a.decimal("angle", 360), -36000, 36000);
        Box box = ed.selection(ctx.session()).bounds();
        double[] o = { a.decimal("cx", 0), a.decimal("cy", 0), a.decimal("cz", 0) };
        double[] move = { a.decimal("tx", 0), a.decimal("ty", 0), a.decimal("tz", 0) };
        double far = 0;
        for (int i = 0; i < 8; i++) {
            double dx = ((i & 1) == 0 ? box.min().x() : box.max().x() + 1) - o[0], dy = ((i & 2) == 0 ? box.min().y() : box.max().y() + 1) - o[1],
                    dz = ((i & 4) == 0 ? box.min().z() : box.max().z() + 1) - o[2];
            far = Math.max(far, axis == 0 ? Math.hypot(dy, dz) : axis == 1 ? Math.hypot(dx, dz) : Math.hypot(dx, dy));
        }
        boolean custom = a.string("type", "equidistant").equals("custom");
        int count = revolve ? (int) Math.clamp(Math.ceil(Math.toRadians(Math.abs(angle)) * far * 1.5 + Math.abs(move[0]) + Math.abs(move[1]) + Math.abs(move[2])), 1, MAX_COPIES)
                : Math.clamp(a.integer("count", 4), 1, MAX_COPIES);
        // A full circle meets itself again: its last copy would lie on the original.
        double step = custom && !revolve ? angle : angle / count;
        Region reg = selection(ctx, ed, count);
        ed.read(ctx, box, box.min(), false, false, (c, read) -> {
            Clipboard clip = ClipboardModule.only(c, ed, read, reg);
            Map<Integer, BlockCodec.TransformCache> turns = new HashMap<>();
            Plans.MapPlan plan = new Plans.MapPlan();
            for (int i = 1; i <= count; i++) {
                double deg = step * i, f = (double) i / count;
                double[] m = { move[0] * f, move[1] * f, move[2] * f };
                int quarter = axis == 1 ? Math.floorMod(Math.round(deg / 90), 4) : 0;
                draw(clip, box, p -> add(turn(p, o, axis, deg), m, 1), p -> turn(add(p, m, -1), o, axis, -deg),
                        quarter == 0 ? null : turns.computeIfAbsent(quarter, q -> ed.codec().new TransformCache(new Transform(q, false, false))),
                        a.bool("air", false), plan);
            }
            finish(c, ed, revolve ? "modify.revolve" : "modify.rotate_copies", plan);
        });
    }

    private static double[] add(double[] p, double[] d, int sign) {
        return new double[] { p[0] + sign * d[0], p[1] + sign * d[1], p[2] + sign * d[2] };
    }

    private static void finish(Ctx c, Editor ed, String label, Plans.MapPlan all) {
        Plans.MapPlan plan = all;
        if (c.args().bool("keep", false)) {
            Plans.MapPlan kept = new Plans.MapPlan();
            all.forEach((p, t) -> {
                if (c.view().data(p.x(), p.y(), p.z()).getMaterial().isAir()) {
                    kept.put(p, t);
                }
            });
            plan = kept;
        }
        ed.apply(c, Tr.t(label), plan, List.of());
    }

    /** Copies at equal offsets; {@code relative} ones count in sizes of the selection. */
    private static void translate(Ctx ctx, Editor ed) {
        ActionArgs a = ctx.args();
        int count = Math.clamp(a.integer("count", 4), 1, MAX_COPIES);
        Region reg = selection(ctx, ed, count);
        Box box = reg.bounds();
        boolean relative = a.bool("relative", true);
        double ox = a.decimal("tx", 0) * (relative ? box.sizeX() : 1), oy = a.decimal("ty", 0) * (relative ? box.sizeY() : 1),
                oz = a.decimal("tz", 0) * (relative ? box.sizeZ() : 1);
        ed.read(ctx, box, box.min(), false, false, (c, read) -> {
            Clipboard clip = ClipboardModule.only(c, ed, read, reg);
            Plans.MapPlan plan = new Plans.MapPlan();
            for (int i = 1; i <= count; i++) {
                ed.placeClipboard(clip, box.min().offset((int) Math.round(ox * i), (int) Math.round(oy * i), (int) Math.round(oz * i)), a.bool("air", false), false,
                        plan, new ArrayList<>());
            }
            finish(c, ed, "modify.translate_copies", plan);
        });
    }

    /** Every layer along the axis is turned a little further, the last one by the whole angle. */
    private static void twist(Ctx ctx, Editor ed) {
        ActionArgs a = ctx.args();
        int axis = axis(a);
        double angle = Math.clamp(a.decimal("angle", 90), -3600, 3600);
        Region reg = selection(ctx, ed, 2);
        Box box = reg.bounds();
        double[] mid = { (box.min().x() + box.max().x() + 1) / 2.0, (box.min().y() + box.max().y() + 1) / 2.0, (box.min().z() + box.max().z() + 1) / 2.0 };
        int length = axis == 0 ? box.sizeX() : axis == 1 ? box.sizeY() : box.sizeZ();
        int from = axis == 0 ? box.min().x() : axis == 1 ? box.min().y() : box.min().z();
        int side = (int) Math.ceil(Math.sqrt(3) * Math.max(box.sizeX(), Math.max(box.sizeY(), box.sizeZ())) / 2) + 1;
        ed.read(ctx, box, box.min(), false, false, (c, read) -> {
            Clipboard clip = ClipboardModule.only(c, ed, read, reg);
            Plans.MapPlan plan = new Plans.MapPlan();
            for (int i = 0; i < clip.volume(); i++) {
                if (clip.block(i) != null && !clip.block(i).getMaterial().isAir()) {
                    plan.put(box.min().offset(clip.relative(i)), Target.of(BlockCodec.AIR));
                }
            }
            for (int l = 0; l < length; l++) {
                double deg = length == 1 ? angle : angle * l / (length - 1);
                int quarter = axis == 1 ? Math.floorMod(Math.round(deg / 90), 4) : 0;
                BlockCodec.TransformCache turn = quarter == 0 ? null : ed.codec().new TransformCache(new Transform(quarter, false, false));
                for (int u = -side; u <= side; u++) {
                    for (int v = -side; v <= side; v++) {
                        int x = axis == 0 ? from + l : (int) Math.floor(mid[0]) + u;
                        int y = axis == 1 ? from + l : (int) Math.floor(mid[1]) + (axis == 0 ? u : v);
                        int z = axis == 2 ? from + l : (int) Math.floor(mid[2]) + v;
                        BlockData d = sample(clip, box, turn(new double[] { x + 0.5, y + 0.5, z + 0.5 }, mid, axis, -deg));
                        if (d != null && !d.getMaterial().isAir()) {
                            plan.put(new BlockPos(x, y, z), Target.of(turn == null ? d : turn.apply(d)));
                        }
                    }
                }
            }
            ed.apply(c, Tr.t("modify.twist"), plan, List.of());
        });
    }

    /** Pours blocks into the air around a point, nearest cells first, until there are {@code limit}. */
    private static void floodfill(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        BlockPos start = OperationsModule.requirePos(c);
        int limit = (int) Math.min(ed.settings().maxVolume(), Math.clamp(a.integer("limit", 1000), 1, 1_000_000));
        boolean up = a.bool("up", false), down = a.bool("down", true), level = a.bool("horizontal", true), corners = level && a.bool("corners", false);
        Editor.Fill fill = ed.fill(c, a.require("pattern"));
        Plans.MapPlan plan = new Plans.MapPlan();
        Set<BlockPos> seen = new HashSet<>(Set.of(start));
        ArrayDeque<BlockPos> queue = new ArrayDeque<>(seen);
        while (!queue.isEmpty() && plan.size() < limit) {
            BlockPos p = queue.poll();
            if (!c.view().inWorld(p.y()) || !c.view().isLoaded(p.x(), p.z()) || !c.view().data(p.x(), p.y(), p.z()).isReplaceable()) {
                continue;
            }
            plan.put(p, fill.at(p.x(), p.y(), p.z()));
            for (int dy = down ? -1 : 0; dy <= (up ? 1 : 0); dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        boolean straight = dx == 0 && dz == 0, side = Math.abs(dx) + Math.abs(dz) == 1 && dy == 0;
                        BlockPos q = p.offset(dx, dy, dz);
                        if ((straight || level && side || corners) && seen.add(q)) {
                            queue.add(q);
                        }
                    }
                }
            }
        }
        ed.apply(c, Tr.t("tool.flood_fill"), plan, List.of());
    }

    /**
     * Selects what is seen through a loop drawn on the screen: rays from {@code eye} through the loop, each taking
     * {@code depth} blocks from where it hits. {@code right} and {@code up} span half the screen at distance 1.
     */
    private static void lasso(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        List<double[]> loop = a.points("points");
        double[] eye = a.points("eye").getFirst(), fwd = a.points("forward").getFirst(), right = a.points("right").getFirst(), up = a.points("up").getFirst();
        int depth = Math.clamp(a.integer("depth", 1), 1, 256);
        double reach = Math.clamp(a.decimal("range", 192), 1, 512);
        boolean plants = a.bool("non_solid", false);
        if (loop.size() < 3) {
            throw new IllegalArgumentException(Tr.t("selection.a_lasso_needs_at_least_3"));
        }
        double x0 = 1, x1 = -1, y0 = 1, y1 = -1;
        for (double[] p : loop) {
            x0 = Math.min(x0, p[0]);
            x1 = Math.max(x1, p[0]);
            y0 = Math.min(y0, p[1]);
            y1 = Math.max(y1, p[1]);
        }
        Set<BlockPos> hit = new HashSet<>();
        int w = MAX_RAYS, h = MAX_RAYS;
        for (int i = 0; i < w; i++) {
            for (int k = 0; k < h; k++) {
                double sx = x0 + (x1 - x0) * (i + 0.5) / w, sy = y0 + (y1 - y0) * (k + 0.5) / h;
                if (inside(loop, sx, sy)) {
                    double dx = fwd[0] + right[0] * sx + up[0] * sy, dy = fwd[1] + right[1] * sx + up[1] * sy, dz = fwd[2] + right[2] * sx + up[2] * sy;
                    double n = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    ray(c, eye, new double[] { dx / n, dy / n, dz / n }, reach, depth, plants, hit);
                }
            }
        }
        if (hit.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("selection.nothing_in_the_loop"));
        }
        Box b = null;
        for (BlockPos p : hit) {
            b = b == null ? new Box(p, p) : Box.of(new BlockPos(Math.min(b.min().x(), p.x()), Math.min(b.min().y(), p.y()), Math.min(b.min().z(), p.z())),
                    new BlockPos(Math.max(b.max().x(), p.x()), Math.max(b.max().y(), p.y()), Math.max(b.max().z(), p.z())));
        }
        VoxelSet set = new VoxelSet(b);
        hit.forEach(p -> set.add(p.x(), p.y(), p.z()));
        SelectionModule.commit(c, ed, Region.of(set), Tr.t("selection.lasso_selection"));
    }

    private static void ray(Ctx c, double[] o, double[] d, double reach, int depth, boolean plants, Set<BlockPos> out) {
        int[] p = { (int) Math.floor(o[0]), (int) Math.floor(o[1]), (int) Math.floor(o[2]) }, step = new int[3];
        double[] next = new double[3], delta = new double[3];
        for (int k = 0; k < 3; k++) {
            step[k] = d[k] > 0 ? 1 : -1;
            delta[k] = d[k] == 0 ? Double.MAX_VALUE : Math.abs(1 / d[k]);
            next[k] = d[k] == 0 ? Double.MAX_VALUE : (d[k] > 0 ? p[k] + 1 - o[k] : o[k] - p[k]) * delta[k];
        }
        double t = 0, end = reach;
        boolean inside = false;
        while (t <= end) {
            if (c.view().inWorld(p[1]) && c.view().isLoaded(p[0], p[2])) {
                BlockData b = c.view().data(p[0], p[1], p[2]);
                if (!b.getMaterial().isAir() && (plants || b.getMaterial().isSolid())) {
                    if (!inside) {
                        inside = true;
                        end = Math.min(reach, t + depth - 1e-6);
                    }
                    out.add(new BlockPos(p[0], p[1], p[2]));
                }
            }
            int k = next[0] < next[1] ? next[0] < next[2] ? 0 : 2 : next[1] < next[2] ? 1 : 2;
            p[k] += step[k];
            t = next[k];
            next[k] += delta[k];
        }
    }

    private static boolean inside(List<double[]> loop, double x, double y) {
        boolean in = false;
        for (int i = 0, j = loop.size() - 1; i < loop.size(); j = i++) {
            double[] a = loop.get(i), b = loop.get(j);
            if (a[1] > y != b[1] > y && x < (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]) + a[0]) {
                in = !in;
            }
        }
        return in;
    }

    /** {@code blocks}: {@code id=rrggbb;…}, measured by the mod from its textures. Lightness along x, red–green y, yellow–blue z. */
    private static void colorField(Ctx c, Editor ed) {
        Box b = ed.selectionBox(c.session());
        record Colour(BlockData data, double[] lab) {
        }
        List<Colour> all = new ArrayList<>();
        if (!c.args().has("blocks")) {
            dev.seraphicness.linkbuilder.paper.world.BlockColors.of(c.player().getUniqueId(), ed.codec()).all(c.args().integer("flags", 127))
                    .forEach((d, rgb) -> all.add(new Colour(d, lab(rgb))));
        }
        for (String s : c.args().string("blocks", "").split(";")) {
            int eq = s.lastIndexOf('=');
            if (eq > 0) {
                all.add(new Colour(ed.codec().decode(s.substring(0, eq)), lab(Integer.parseInt(s.substring(eq + 1), 16))));
            }
        }
        double[] lo = { 100, 128, 128 }, hi = { 0, -128, -128 };
        for (Colour k : all) {
            for (int i = 0; i < 3; i++) {
                lo[i] = Math.min(lo[i], k.lab[i]);
                hi[i] = Math.max(hi[i], k.lab[i]);
            }
        }
        int[] size = { b.sizeX(), b.sizeY(), b.sizeZ() };
        Plans.MapPlan plan = new Plans.MapPlan();
        all.sort(Comparator.comparingDouble(k -> k.lab[0]));
        for (Colour k : all) {
            int[] p = new int[3];
            for (int i = 0; i < 3; i++) {
                p[i] = (int) Math.round((k.lab[i] - lo[i]) / Math.max(1e-6, hi[i] - lo[i]) * (size[i] - 1));
            }
            BlockPos at = b.min().offset(p[0], p[1], p[2]), free = null;
            // Similar colours want the same cell: the nearest free one is taken.
            for (int r = 0; r <= 12 && free == null; r++) {
                double best = Double.MAX_VALUE;
                for (BlockPos q : new Box(at, at).expand(r, r, r)) {
                    if (b.contains(q.x(), q.y(), q.z()) && !plan.has(q) && q.distanceSq(at) < best) {
                        best = q.distanceSq(at);
                        free = q;
                    }
                }
            }
            if (free != null) {
                plan.put(free, Target.of(k.data));
            }
        }
        ed.apply(c, Tr.t("modify.color_field"), plan, List.of());
    }

    private static double[] lab(int rgb) {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = (rgb >> 16 - 8 * i & 0xFF) / 255.0;
            c[i] = v > 0.04045 ? Math.pow((v + 0.055) / 1.055, 2.4) : v / 12.92;
        }
        double x = curve((c[0] * 0.4124 + c[1] * 0.3576 + c[2] * 0.1805) / 0.95047), y = curve(c[0] * 0.2126 + c[1] * 0.7152 + c[2] * 0.0722),
                z = curve((c[0] * 0.0193 + c[1] * 0.1192 + c[2] * 0.9505) / 1.08883);
        return new double[] { 116 * y - 16, 500 * (x - y), 200 * (y - z) };
    }

    private static double curve(double t) {
        return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16.0 / 116;
    }
}
