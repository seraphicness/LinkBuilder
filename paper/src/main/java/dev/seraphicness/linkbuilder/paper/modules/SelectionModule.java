package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.shape.ConvexHull;
import dev.seraphicness.linkbuilder.common.voxel.Field;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.block.data.BlockData;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

/** Every way to build or reshape a selection. */
public final class SelectionModule {

    /** Hard cap on a non-box selection's cells, independent of edit limits. */
    private static final int MAX_CELLS = 4_000_000;

    private SelectionModule() {
    }

    public static int mode(String m) {
        return switch (m == null ? "" : m.toLowerCase(Locale.ROOT)) {
            case "add", "union" -> C2S.SetSelection.ADD;
            case "subtract", "remove" -> C2S.SetSelection.SUBTRACT;
            case "intersect" -> C2S.SetSelection.INTERSECT;
            default -> C2S.SetSelection.REPLACE;
        };
    }

    /** Applies {@code incoming} to the session's selection with a combine mode. */
    public static Region combine(Region current, Region incoming, int mode) {
        return switch (mode) {
            case C2S.SetSelection.ADD -> Region.union(current, incoming);
            case C2S.SetSelection.SUBTRACT -> Region.subtract(current, incoming);
            case C2S.SetSelection.INTERSECT -> Region.intersect(current, incoming);
            default -> incoming;
        };
    }

    static void commit(Ctx c, Editor ed, Region incoming, String what) {
        PlayerSession s = c.session();
        Region next = combine(s.selection(), incoming, mode(c.args().string("selmode", "replace")));
        if (next != null && !next.isBox() && next.volume() > MAX_CELLS) {
            throw new IllegalArgumentException(Tr.t("selection.the_selection_is_too_large"));
        }
        s.setSelection(next);
        ed.sync().selection(c.player(), s);
        c.reply().ok(what + (next == null ? Tr.t("selection.nothing_selected") : Tr.t("selection.blocks", next.volume())), next == null ? 0 : next.volume());
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "selection";
        r.compute(cat, "select_box", c -> {
            ActionArgs a = c.args();
            Box b = Box.of(new BlockPos(a.integer("x1", 0), a.integer("y1", 0), a.integer("z1", 0)),
                    new BlockPos(a.integer("x2", 0), a.integer("y2", 0), a.integer("z2", 0)));
            commit(c, ed, Region.box(b), Tr.t("selection.box_selection"));
        });
        r.register(cat, "select_clear", c -> {
            c.session().setSelection(null);
            ed.sync().selection(c.player(), c.session());
            c.reply().ok(Tr.t("command.selection_cleared"), 0);
        });
        r.compute(cat, "select_point", c -> point(c, ed));
        r.compute(cat, "select_chunk", c -> {
            Region cur = c.args().bool("selection", false) ? ed.selection(c.session()) : null;
            BlockPos p = c.args().blockPos(Editor.blockPos(c.player().getLocation()));
            Box from = cur == null ? new Box(p, p) : cur.bounds();
            commit(c, ed, Region.box(new Box(new BlockPos(from.min().x() & ~15, c.view().minY(), from.min().z() & ~15),
                    new BlockPos(from.max().x() | 15, c.view().maxY() - 1, from.max().z() | 15))), Tr.t("command.chunk_selected"));
        });
        r.compute(cat, "select_vertical", c -> {
            Region cur = ed.selection(c.session());
            Box b = cur.bounds(), full = new Box(new BlockPos(b.min().x(), c.view().minY(), b.min().z()),
                    new BlockPos(b.max().x(), c.view().maxY() - 1, b.max().z()));
            if (cur.isBox()) {
                replaceWith(c, ed, Region.box(full), Tr.t("command.selection_expanded"));
                return;
            }
            if (full.volume() > MAX_CELLS * 4L) {
                throw new IllegalArgumentException(Tr.t("selection.the_selection_is_too_large"));
            }
            // Every column the selection has a block in.
            boolean[] in = new boolean[b.sizeX() * b.sizeZ()];
            cur.cells().forEach((x, y, z) -> in[(z - b.min().z()) * b.sizeX() + x - b.min().x()] = true);
            replaceWith(c, ed, Region.of(parallel(full, (x, y, z) -> in[(z - b.min().z()) * b.sizeX() + x - b.min().x()])), Tr.t("command.selection_expanded"));
        });
        r.compute(cat, "select_trim", c -> {
            Region cur = ed.selection(c.session());
            ed.checkVolume(c.player(), cur.volume());
            Editor.BoundMask mask = ed.mask(c, c.args().string("mask", "").isBlank() ? "#existing" : c.args().string("mask", ""));
            c.view().preload(cur.bounds());
            VoxelSet hit = parallel(cur.bounds(), (x, y, z) -> cur.contains(x, y, z) && mask.test(x, y, z));
            if (hit.isEmpty()) {
                throw new IllegalArgumentException(Tr.t("selection.nothing_to_trim"));
            }
            Box b = hit.tightBounds();
            replaceWith(c, ed, cur.isBox() ? Region.box(b) : Region.intersect(cur, Region.box(b)), Tr.t("selection.trimmed"));
        });
        r.compute(cat, "magic_select", c -> magic(c, ed));
        r.compute(cat, "brush_select", c -> {
            // Freehand selection: each stroke stamp is added (or subtracted with selmode).
            Region stamp = ed.target(c);
            commit(c, ed, stamp, Tr.t("selection.brush_selection"));
        });
        r.compute(cat, "lasso_select", c -> lasso(c, ed));
        r.compute(cat, "shape_select", c -> {
            ActionArgs a = c.args();
            ShapeType type = ShapeType.byId(a.require("type"));
            double rx = Math.min(ed.settings().maxShapeRadius(), a.decimal("rx", 5));
            ShapeSpec spec = new ShapeSpec(type, rx, a.decimal("ry", rx), a.decimal("rz", rx), a.decimal("param", 0),
                    a.integer("thickness", 0), a.decimal("yaw", 0), a.decimal("pitch", 0), a.decimal("roll", 0));
            BlockPos p = OperationsModule.requirePos(c);
            Region reg = Region.of(ShapeGenerator.generate(spec).translate(p.x(), p.y(), p.z()));
            commit(c, ed, reg, Tr.t("selection.shape_selection"));
        });
        r.compute(cat, "select_expand", c -> {
            Region cur = ed.selection(c.session());
            int n = c.args().integer("amount", 1);
            String face = c.args().string("face", "all");
            Region next;
            if (!cur.isBox() && !face.equals("all")) {
                next = sweep(cur, dev.seraphicness.linkbuilder.common.math.Direction.byId(face), n);
            } else if (cur.isBox() && !face.equals("all")) {
                next = Region.box(cur.bounds().expandFace(dev.seraphicness.linkbuilder.common.math.Direction.byId(face).ordinal(), n));
            } else if (cur.isBox()) {
                next = Region.box(n >= 0 ? cur.bounds().expand(n, n, n) : shrinkBox(cur.bounds(), -n));
            } else {
                next = Region.of(n >= 0 ? grow(cur.asVoxels(), n) : cur.asVoxels().erode(-n));
            }
            replaceWith(c, ed, next, n >= 0 ? Tr.t("command.selection_expanded") : Tr.t("command.selection_contracted"));
        });
        r.compute(cat, "select_smooth", c -> {
            Region cur = ed.selection(c.session());
            if (c.args().has("deviation")) {
                double dev = Math.clamp(c.args().decimal("deviation", 2), 0.3, 8), limit = Math.clamp(c.args().decimal("threshold", 0.5), 0.01, 1);
                int m = Field.reach(dev);
                Box b = cur.bounds().expand(m, m, m), wide = b.expand(1, 1, 1);
                if (wide.volume() > MAX_CELLS * 4L) {
                    throw new IllegalArgumentException(Tr.t("selection.the_selection_is_too_large"));
                }
                Field f = new Field(wide, (x, y, z) -> cur.contains(x, y, z) ? 1 : 0).blur(dev);
                VoxelSet out = parallel(b, (x, y, z) -> f.at(x, y, z) >= limit);
                replaceWith(c, ed, Region.of(out), Tr.t("selection.smooth_selection"));
                return;
            }
            replaceWith(c, ed, Region.of(grow(cur.asVoxels(), 1).smooth(Math.clamp(c.args().integer("passes", 1), 1, 5))
                    .withBounds(cur.bounds().expand(1, 1, 1))), Tr.t("selection.smooth_selection"));
        });
        r.compute(cat, "select_hull", c -> {
            Region cur = ed.selection(c.session());
            if (cur.isBox()) {
                replaceWith(c, ed, cur, Tr.t("selection.convex_hull"));
                return;
            }
            if (cur.bounds().volume() > MAX_CELLS * 4L) {
                throw new IllegalArgumentException(Tr.t("selection.the_selection_is_too_large"));
            }
            replaceWith(c, ed, Region.of(ConvexHull.of(cur.asVoxels())), Tr.t("selection.convex_hull"));
        });
        // The selection, not its blocks, stretched to the box x1..z2.
        r.compute(cat, "select_scale", c -> {
            ActionArgs a = c.args();
            Region cur = ed.selection(c.session());
            Box from = cur.bounds(), to = Box.of(new BlockPos(a.integer("x1", 0), a.integer("y1", 0), a.integer("z1", 0)),
                    new BlockPos(a.integer("x2", 0), a.integer("y2", 0), a.integer("z2", 0)));
            if (cur.isBox()) {
                replaceWith(c, ed, Region.box(to), Tr.t("selection.scaled"));
                return;
            }
            if (to.volume() > MAX_CELLS * 4L) {
                throw new IllegalArgumentException(Tr.t("selection.the_selection_is_too_large"));
            }
            replaceWith(c, ed, Region.of(parallel(to, (x, y, z) -> cur.contains(
                    from.min().x() + (int) ((x - to.min().x() + 0.5) * from.sizeX() / to.sizeX()),
                    from.min().y() + (int) ((y - to.min().y() + 0.5) * from.sizeY() / to.sizeY()),
                    from.min().z() + (int) ((z - to.min().z() + 0.5) * from.sizeZ() / to.sizeZ())))), Tr.t("selection.scaled"));
        });
        r.compute(cat, "select_distort", c -> {
            Region cur = ed.selection(c.session());
            double amp = Math.clamp(c.args().decimal("strength", 2), 0, 16);
            Noise n = new Noise(NoiseType.SIMPLEX, c.args().decimal("scale", 8), c.args().integer("seed", 1));
            int pad = (int) Math.ceil(amp);
            Box nb = cur.bounds().expand(pad, pad, pad);
            VoxelSet src = cur.asVoxels();
            VoxelSet out = parallel(nb, (x, y, z) -> {
                int ox = (int) Math.round((n.sample(x, y, z) - 0.5) * 2 * amp);
                int oy = (int) Math.round((n.sample(x + 1000, y, z) - 0.5) * 2 * amp);
                int oz = (int) Math.round((n.sample(x, y, z + 1000) - 0.5) * 2 * amp);
                return src.contains(x + ox, y + oy, z + oz);
            });
            replaceWith(c, ed, Region.of(out), Tr.t("selection.distort_selection"));
        });
        r.compute(cat, "select_filter", c -> {
            Region cur = ed.selection(c.session());
            ed.checkVolume(c.player(), cur.volume());
            Editor.BoundMask mask = ed.mask(c, c.args().require("mask"));
            c.view().preload(cur.bounds());
            VoxelSet out = parallel(cur.bounds(), (x, y, z) -> cur.contains(x, y, z) && mask.test(x, y, z));
            replaceWith(c, ed, Region.of(out), Tr.t("selection.filter_selection"));
        });
        r.compute(cat, "select_bounding_box", c -> replaceWith(c, ed, Region.box(ed.selectionBox(c.session())), Tr.t("selection.convert_to_bounding_box")));
        r.compute(cat, "select_invert", c -> {
            Region cur = ed.selection(c.session());
            VoxelSet out = VoxelSet.ofBox(cur.bounds());
            out.removeAll(cur.asVoxels());
            replaceWith(c, ed, Region.of(out), Tr.t("selection.invert_selection"));
        });
        r.compute(cat, "select_shift", c -> {
            Region cur = ed.selection(c.session());
            replaceWith(c, ed, cur.offset(c.args().integer("dx", 0), c.args().integer("dy", 0), c.args().integer("dz", 0)), Tr.t("selection.move_selection"));
        });
    }

    /** Moves one side of a free-form selection outwards (or inwards for a negative amount), keeping its outline. */
    private static Region sweep(Region cur, dev.seraphicness.linkbuilder.common.math.Direction d, int n) {
        VoxelSet src = cur.asVoxels();
        int k = Math.abs(n);
        Box b = cur.bounds();
        if (n > 0) {
            b = b.union(b.offset(d.dx * k, d.dy * k, d.dz * k));
            if (b.volume() > MAX_CELLS * 4L) {
                throw new IllegalArgumentException(Tr.t("selection.the_selection_is_too_large"));
            }
        }
        return Region.of(parallel(b, (x, y, z) -> {
            for (int i = n > 0 ? 0 : 1; i <= k; i++) {
                int s = n > 0 ? -i : i;
                if (src.contains(x + d.dx * s, y + d.dy * s, z + d.dz * s) == n > 0) {
                    return n > 0;
                }
            }
            return n <= 0 && src.contains(x, y, z);
        }));
    }

    /**
     * One click of a WorldEdit selection shape. {@code type}: cuboid, extend, poly, ellipsoid,
     * sphere, cyl, convex; {@code first=true} starts a new one.
     */
    private static void point(Ctx c, Editor ed) {
        PlayerSession s = c.session();
        ActionArgs a = c.args();
        BlockPos p = OperationsModule.requirePos(c);
        boolean first = a.bool("first", false);
        if (a.has("type") && !a.require("type").equals(s.selectionType())) {
            s.setSelectionType(a.require("type"));
        }
        List<BlockPos> pts = s.shape();
        if (first || pts.isEmpty()) {
            pts.clear();
            s.setShapeBase(s.selection());
        } else if (pts.getLast().equals(p)) {
            return;
        }
        pts.add(p);
        if (pts.size() > 64) {
            throw new IllegalArgumentException(Tr.t("selection.too_many_points"));
        }
        if (s.selectionType().equals("cuboid") && pts.size() > 2) {
            pts.remove(1);
        }
        Region shape = shape(ed, c, s.selectionType(), pts);
        Region next = combine(s.shapeBase(), shape, mode(a.string("selmode", "replace")));
        s.setSelection(next);
        ed.sync().listing(c.player(), "shape_points", pts.stream().map(q -> java.util.Map.of("id", q.x() + "," + q.y() + "," + q.z())).toList());
        ed.sync().selection(c.player(), s);
        c.reply().ok(Tr.t("selection.point", pts.size(), p.x(), p.y(), p.z()) + (next == null ? Tr.t("selection.nothing_selected")
                : Tr.t("selection.blocks", next.volume())), next == null ? 0 : next.volume());
    }

    private static Region shape(Editor ed, Ctx c, String type, List<BlockPos> pts) {
        Box all = new Box(pts.getFirst(), pts.getFirst());
        for (BlockPos q : pts) {
            all = all.union(new Box(q, q));
        }
        BlockPos o = pts.getFirst();
        double rx = 0, ry = 0, rz = 0, flat = 0, r = 0;
        for (BlockPos q : pts) {
            rx = Math.max(rx, Math.abs(q.x() - o.x()));
            ry = Math.max(ry, Math.abs(q.y() - o.y()));
            rz = Math.max(rz, Math.abs(q.z() - o.z()));
            flat = Math.max(flat, Math.hypot(q.x() - o.x(), q.z() - o.z()));
            r = Math.max(r, Math.sqrt(q.distanceSq(o)));
        }
        switch (type) {
            case "cuboid", "extend" -> {
                return Region.box(all);
            }
            case "sphere", "ellipsoid" -> {
                if (type.equals("sphere")) {
                    rx = ry = rz = Math.rint(r);
                }
                double ax = rx + 0.5, ay = ry + 0.5, az = rz + 0.5;
                Box b = new Box(o, o).expand((int) rx, (int) ry, (int) rz);
                ed.checkVolume(c.player(), b.volume());
                return Region.of(parallel(b, (x, y, z) -> {
                    double dx = (x - o.x()) / ax, dy = (y - o.y()) / ay, dz = (z - o.z()) / az;
                    return dx * dx + dy * dy + dz * dz <= 1;
                }));
            }
            case "cyl" -> {
                int n = (int) Math.rint(flat);
                double rr = (n + 0.5) * (n + 0.5);
                Box b = new Box(new BlockPos(o.x() - n, all.min().y(), o.z() - n), new BlockPos(o.x() + n, all.max().y(), o.z() + n));
                ed.checkVolume(c.player(), b.volume());
                return Region.of(parallel(b, (x, y, z) -> (double) (x - o.x()) * (x - o.x()) + (double) (z - o.z()) * (z - o.z()) <= rr));
            }
            case "poly" -> {
                ed.checkVolume(c.player(), all.volume());
                List<double[]> poly = pts.stream().map(q -> new double[] { q.x() + 0.5, 0, q.z() + 0.5 }).toList();
                return Region.of(parallel(all, (x, y, z) -> inside(poly, x + 0.5, z + 0.5) || onEdge(poly, x + 0.5, z + 0.5)));
            }
            case "convex" -> {
                ed.checkVolume(c.player(), all.volume());
                List<double[]> at = pts.stream().distinct().map(q -> new double[] { q.x() + 0.5, q.y() + 0.5, q.z() + 0.5 }).toList();
                VoxelSet hull = new VoxelSet(all);
                // The hull of a few points can be flat: its edges are always part of it.
                for (int i = 0; i < at.size(); i++) {
                    for (int j = i; j < at.size(); j++) {
                        double[] u = at.get(i), v = at.get(j);
                        int steps = (int) Math.ceil(Math.max(Math.abs(u[0] - v[0]), Math.max(Math.abs(u[1] - v[1]), Math.abs(u[2] - v[2]))));
                        for (int k = 0; k <= steps; k++) {
                            double t = steps == 0 ? 0 : (double) k / steps;
                            hull.add((int) Math.floor(u[0] + (v[0] - u[0]) * t), (int) Math.floor(u[1] + (v[1] - u[1]) * t),
                                    (int) Math.floor(u[2] + (v[2] - u[2]) * t));
                        }
                    }
                }
                if (at.size() == 3) {
                    hull.addAll(dev.seraphicness.linkbuilder.common.shape.PointShapes.triangles(
                            List.<double[][]>of(at.toArray(double[][]::new)), 0).withBounds(all));
                } else if (at.size() > 3) {
                    hull.addAll(dev.seraphicness.linkbuilder.common.shape.PointShapes.generate(
                            dev.seraphicness.linkbuilder.common.shape.PointShapes.Kind.CONVEX_HULL, at, 0, 0).withBounds(all));
                }
                return Region.of(hull);
            }
            default -> throw new IllegalArgumentException(Tr.t("selection.unknown_type", type));
        }
    }

    /** Within half a block of the outline, so that thin shapes and clicked corners are included. */
    private static boolean onEdge(List<double[]> poly, double x, double z) {
        for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
            double ax = poly.get(j)[0], az = poly.get(j)[2], dx = poly.get(i)[0] - ax, dz = poly.get(i)[2] - az, len = dx * dx + dz * dz;
            double t = len == 0 ? 0 : Math.clamp(((x - ax) * dx + (z - az) * dz) / len, 0, 1);
            if (Math.max(Math.abs(ax + dx * t - x), Math.abs(az + dz * t - z)) <= 0.5) {
                return true;
            }
        }
        return false;
    }

    /** Cells of a box that pass a test, evaluated one layer per worker. */
    static VoxelSet parallel(Box b, Editor.BoundMask test) {
        VoxelSet out = new VoxelSet(b);
        java.util.stream.IntStream.rangeClosed(b.min().y(), b.max().y()).parallel().forEach(y -> {
            VoxelSet layer = new VoxelSet(new Box(new BlockPos(b.min().x(), y, b.min().z()), new BlockPos(b.max().x(), y, b.max().z())));
            for (int z = b.min().z(); z <= b.max().z(); z++) {
                for (int x = b.min().x(); x <= b.max().x(); x++) {
                    if (test.test(x, y, z)) {
                        layer.add(x, y, z);
                    }
                }
            }
            synchronized (out) {
                out.addAll(layer);
            }
        });
        return out;
    }

    private static Box shrinkBox(Box b, int n) {
        BlockPos min = b.min().offset(n, n, n), max = b.max().offset(-n, -n, -n);
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException(Tr.t("command.the_selection_is_too_small_to"));
        }
        return new Box(min, max);
    }

    private static VoxelSet grow(VoxelSet v, int n) {
        return v.withBounds(v.bounds().expand(n, n, n)).dilate(n);
    }

    private static void replaceWith(Ctx c, Editor ed, Region next, String what) {
        c.session().setSelection(next);
        ed.sync().selection(c.player(), c.session());
        c.reply().ok(what + (next == null ? Tr.t("selection.nothing_selected") : Tr.t("selection.blocks", next.volume())), next == null ? 0 : next.volume());
    }

    /**
     * Flood fill from a block: {@code match=same|type|mask}, {@code mask}, {@code diagonal},
     * {@code radius} limit.
     */
    private static void magic(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        BlockPos start = OperationsModule.requirePos(c);
        WorldView w = c.view();
        int radius = Math.clamp(a.integer("radius", 64), 1, 256);
        boolean diagonal = a.bool("diagonal", false);
        String match = a.string("match", "type");
        BlockData origin = w.data(start.x(), start.y(), start.z());
        Editor.BoundMask mask = match.equals("mask") ? ed.mask(c, a.require("mask")) : null;
        long limit = Math.min(Math.min(ed.settings().maxVolume(), MAX_CELLS), a.integer("limit", Integer.MAX_VALUE));
        int range = Math.clamp(a.integer("range", 1), 1, 8);
        boolean up = a.bool("up", true), down = a.bool("down", true), level = a.bool("horizontal", true), surface = a.bool("surface", false);
        Box bounds = new Box(start, start).expand(radius, radius, radius);
        VoxelSet set = new VoxelSet(bounds);
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        q.add(start);
        set.add(start.x(), start.y(), start.z());
        int minY = w.minY(), maxY = w.maxY() - 1;
        long n = 1;
        while (!q.isEmpty() && n < limit) {
            BlockPos p = q.poll();
            for (int dx = -range; dx <= range; dx++) {
                for (int dy = down ? -range : 0; dy <= (up ? range : 0); dy++) {
                    for (int dz = -range; dz <= range; dz++) {
                        int manhattan = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                        if (manhattan == 0 || !diagonal && manhattan > range || !level && (dx != 0 || dz != 0)) {
                            continue;
                        }
                        int x = p.x() + dx, y = p.y() + dy, z = p.z() + dz;
                        if (y < minY || y > maxY || !bounds.contains(x, y, z) || set.contains(x, y, z)) {
                            continue;
                        }
                        if (!w.isLoaded(x, z)) {
                            continue;
                        }
                        BlockData d = w.data(x, y, z);
                        boolean ok = switch (match) {
                            case "same" -> d.equals(origin);
                            case "mask" -> mask.test(x, y, z);
                            case "solid" -> d.getMaterial().isSolid();
                            case "any" -> !d.getMaterial().isAir();
                            default -> d.getMaterial() == origin.getMaterial()
                                    && ed.codec().encode(d).split("\\[")[0].equals(ed.codec().encode(origin).split("\\[")[0]);
                        };
                        // The nearest blocks come first, so a limit leaves out the far ones.
                        if (ok && n < limit) {
                            set.add(x, y, z);
                            q.add(new BlockPos(x, y, z));
                            n++;
                        }
                    }
                }
            }
        }
        if (surface) {
            VoxelSet outer = new VoxelSet(bounds);
            set.forEach((x, y, z) -> {
                for (Direction d : Direction.values()) {
                    if (!w.inWorld(y + d.dy) || !w.data(x + d.dx, y + d.dy, z + d.dz).getMaterial().isSolid()) {
                        outer.add(x, y, z);
                        return;
                    }
                }
            });
            set = outer;
        }
        commit(c, ed, Region.of(set), Tr.t("selection.magic_selection"));
    }

    /**
     * Lasso: a polygon of points (XZ) extruded from {@code ymin} to {@code ymax}
     * (defaults: the points' Y range ± {@code depth}).
     */
    private static void lasso(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        List<double[]> pts = a.points("points");
        if (pts.size() < 3) {
            throw new IllegalArgumentException(Tr.t("selection.a_lasso_needs_at_least_3"));
        }
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[] p : pts) {
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
            minZ = Math.min(minZ, p[2]);
            maxZ = Math.max(maxZ, p[2]);
            minY = Math.min(minY, p[1]);
            maxY = Math.max(maxY, p[1]);
        }
        int depth = a.integer("depth", 0);
        int y0 = a.integer("ymin", (int) Math.floor(minY) - depth), y1 = a.integer("ymax", (int) Math.floor(maxY) + depth);
        Box b = Box.of(new BlockPos((int) Math.floor(minX), y0, (int) Math.floor(minZ)), new BlockPos((int) Math.floor(maxX), y1, (int) Math.floor(maxZ)));
        ed.checkVolume(c.player(), b.volume());
        VoxelSet set = new VoxelSet(b);
        for (int x = b.min().x(); x <= b.max().x(); x++) {
            for (int z = b.min().z(); z <= b.max().z(); z++) {
                if (inside(pts, x + 0.5, z + 0.5)) {
                    for (int y = b.min().y(); y <= b.max().y(); y++) {
                        set.add(x, y, z);
                    }
                }
            }
        }
        commit(c, ed, Region.of(set), Tr.t("selection.lasso_selection"));
    }

    private static boolean inside(List<double[]> poly, double x, double z) {
        boolean in = false;
        for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
            double xi = poly.get(i)[0], zi = poly.get(i)[2], xj = poly.get(j)[0], zj = poly.get(j)[2];
            if ((zi > z) != (zj > z) && x < (xj - xi) * (z - zi) / (zj - zi) + xi) {
                in = !in;
            }
        }
        return in;
    }
}
