package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.path.PathRasterizer;
import dev.seraphicness.linkbuilder.common.path.PathSpec;
import dev.seraphicness.linkbuilder.common.path.PathType;
import dev.seraphicness.linkbuilder.common.shape.PointShapes;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;

import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shapes, paths, control-point shapes/surfaces and 3D text. */
public final class GeneratorModule {

    private GeneratorModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "generate";
        r.compute(cat, "shape", c -> shape(c, ed));
        r.compute(cat, "path", c -> path(c, ed));
        r.compute(cat, "point_shape", c -> pointShape(c, ed));
        r.compute(cat, "text", c -> text(c, ed));
    }

    /** Writes a voxel set with pattern + mask; {@code mode=remove} carves instead. */
    static void place(Ctx c, Editor ed, String label, VoxelSet set, int ox, int oy, int oz) {
        Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
        boolean remove = c.args().string("mode", "add").equalsIgnoreCase("remove");
        Editor.Fill fill = ed.fill(c, remove ? "minecraft:air" : c.args().require("pattern"));
        boolean keep = c.args().bool("keep", false);
        ed.apply(c, label, Plans.voxels(set, ox, oy, oz,
                (x, y, z, cur) -> (!keep || cur.getMaterial().isAir()) && mask.test(x, y, z) ? fill.at(x, y, z) : null), List.of());
    }

    private static void shape(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        ShapeType type = ShapeType.byId(a.require("type"));
        double max = ed.settings().maxShapeRadius();
        double rx = Math.min(max, a.decimal("rx", 5)), ry = Math.min(max, a.decimal("ry", rx)), rz = Math.min(max, a.decimal("rz", rx));
        ShapeSpec spec = new ShapeSpec(type, rx, ry, rz, a.decimal("param", 0), a.integer("thickness", 0),
                a.decimal("yaw", 0), a.decimal("pitch", 0), a.decimal("roll", 0));
        BlockPos p = OperationsModule.requirePos(c);
        // Symmetry copies: an exact mirror/rotation of the generated voxels about the centre.
        var t = new dev.seraphicness.linkbuilder.common.math.Transform(a.integer("turns", 0), a.bool("mirror_x", false),
                a.bool("mirror_z", false));
        VoxelSet set = ShapeGenerator.generate(spec, Math.clamp(a.decimal("melt", 0), 0, 8)).transform(t);
        place(c, ed, Tr.t("generator.create", type.label()), a.bool("mirror_y", false) ? set.flipY() : set, p.x(), p.y(), p.z());
    }

    private static void path(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        PathSpec spec = new PathSpec(PathType.byId(a.string("type", "catmull_rom")), a.points("points"),
                Math.min(16, a.decimal("radius", 0)), a.bool("loop", false), a.decimal("sag", 0), a.bool("ground", false),
                Math.min(16, a.decimal("radius_end", -1)), PathSpec.Easing.byId(a.string("easing", "linear")), a.bool("invert", false));
        if (spec.points().size() > 256) {
            throw new IllegalArgumentException(Tr.t("generator.too_many_control_points_at_most"));
        }
        if (a.has("stairs")) {
            stairPath(c, ed, spec);
            return;
        }
        if (a.has("node_radius") || a.has("node_blocks") || a.bool("smooth", false) || !a.string("profile", "sphere").equals("sphere")) {
            nodePath(c, ed, spec);
            return;
        }
        VoxelSet set = PathRasterizer.rasterize(spec);
        if (spec.extendToGround()) {
            set = extendToGround(c.view(), set);
        }
        if (a.bool("hollow", false)) {
            set = set.shell(1);
        }
        place(c, ed, Tr.t("generator.create_path"), set, 0, 0, 0);
    }

    /**
     * A path whose points have their own radius ({@code node_radius} r;r;…, empty = the path's) and blocks ({@code node_blocks} p;p;…),
     * {@code smooth} with stairs and slabs, and {@code profile} sphere, flat or clipboard.
     */
    private static void nodePath(Ctx c, Editor ed, PathSpec spec) {
        ActionArgs a = c.args();
        String profile = a.string("profile", "sphere"), pattern = a.require("pattern");
        int n = spec.points().size();
        String[] r = a.string("node_radius", "").split(";", -1), b = a.string("node_blocks", "").split("\\|", -1);
        double[] radii = new double[n];
        Editor.Fill[] fills = new Editor.Fill[n];
        Editor.Fill own = ed.fill(c, pattern);
        for (int i = 0; i < n; i++) {
            radii[i] = i < r.length && !r[i].isBlank() ? Math.clamp(Double.parseDouble(r[i]), 0, 16) : Double.NaN;
            fills[i] = i < b.length && !b[i].isBlank() ? ed.fill(c, b[i]) : own;
        }
        List<double[]> samples = PathRasterizer.sampleNodes(spec);
        if (profile.equals("clipboard")) {
            alongPath(c, ed, samples);
            return;
        }
        boolean flat = profile.equals("flat"), smooth = a.bool("smooth", false);
        // Per cell the nearest part of the curve and which of its eight corners the path fills.
        Map<Long, double[]> near = new HashMap<>();
        Map<Long, Integer> corners = new HashMap<>();
        double[] last = null;
        for (int i = 0; i < samples.size(); i++) {
            double[] s = samples.get(i);
            if (last != null && i < samples.size() - 1 && Math.abs(s[0] - last[0]) + Math.abs(s[1] - last[1]) + Math.abs(s[2] - last[2]) < 0.3) {
                continue;
            }
            last = s;
            double base = samples.size() < 2 ? spec.radius() : spec.radiusAt((double) i / (samples.size() - 1));
            double rad = PathRasterizer.between(radii, base, s[3]) + 0.5;
            int cx = (int) Math.floor(s[0]), cy = (int) Math.floor(s[1]), cz = (int) Math.floor(s[2]), k = (int) Math.ceil(rad);
            for (int y = flat ? 0 : -k; y <= (flat ? 0 : k); y++) {
                for (int z = -k; z <= k; z++) {
                    for (int x = -k; x <= k; x++) {
                        double ox = smooth ? s[0] : cx + 0.5, oy = smooth ? s[1] : cy + 0.5, oz = smooth ? s[2] : cz + 0.5;
                        double mx = cx + x + 0.5 - ox, my = cy + y + 0.5 - oy, mz = cz + z + 0.5 - oz;
                        int bits;
                        if (!smooth) {
                            bits = x * x + y * y + z * z <= rad * rad ? 255 : 0;
                        } else {
                            bits = dev.seraphicness.linkbuilder.paper.world.Shaped.corners(q -> {
                                double dx = mx + ((q & 1) == 0 ? -0.25 : 0.25), dy = my + ((q & 2) == 0 ? -0.25 : 0.25), dz = mz + ((q & 4) == 0 ? -0.25 : 0.25);
                                return dx * dx + dz * dz + (flat ? 0 : dy * dy) <= rad * rad && (!flat || dy <= 0);
                            });
                        }
                        if (bits == 0) {
                            continue;
                        }
                        long key = new BlockPos(cx + x, cy + y, cz + z).pack();
                        corners.merge(key, bits, (p, q) -> p | q);
                        double d = mx * mx + my * my + mz * mz;
                        double[] old = near.get(key);
                        if (old == null || d < old[0]) {
                            near.put(key, new double[] { d, s[3] });
                        }
                    }
                }
            }
            ed.checkVolume(c.player(), near.size());
        }
        Map<BlockData, dev.seraphicness.linkbuilder.paper.world.Shaped> forms = new HashMap<>();
        Editor.BoundMask mask = ed.mask(c, a.string("mask", ""));
        boolean keep = a.bool("keep", false), remove = a.string("mode", "add").equalsIgnoreCase("remove");
        Plans.MapPlan plan = new Plans.MapPlan();
        Map<Long, Integer> lowest = new HashMap<>();
        near.forEach((key, v) -> {
            BlockPos p = BlockPos.unpack(key);
            int i = (int) Math.floor(v[1]);
            double t = v[1] - i, w = t * t * (3 - 2 * t);
            // From one node's blocks to the next one's, dithered.
            Editor.Fill fill = fills[Math.floorMod(w > SculptModule.bayer(p.x(), p.y(), p.z()) ? i + 1 : i, n)];
            Target target = fill.at(p.x(), p.y(), p.z());
            if (smooth && corners.get(key) != 255) {
                BlockData d = forms.computeIfAbsent(target.data(), k -> new dev.seraphicness.linkbuilder.paper.world.Shaped(ed.codec(), k)).of(corners.get(key));
                if (d.getMaterial().isAir()) {
                    return;
                }
                target = Target.of(d);
            }
            plan.put(p, remove ? Target.of(dev.seraphicness.linkbuilder.paper.world.BlockCodec.AIR) : target);
            lowest.merge(new BlockPos(p.x(), 0, p.z()).pack(), p.y(), Math::min);
        });
        if (spec.extendToGround()) {
            WorldView view = c.view();
            lowest.forEach((key, y) -> {
                BlockPos p = BlockPos.unpack(key);
                for (int q = y - 1; q >= view.minY() && y - q <= 64 && !view.type(p.x(), q, p.z()).isSolid(); q--) {
                    plan.put(new BlockPos(p.x(), q, p.z()), own.at(p.x(), q, p.z()));
                }
                plan.put(new BlockPos(p.x(), y, p.z()), own.at(p.x(), y, p.z()));
            });
        }
        ed.apply(c, Tr.t("generator.create_path"), Plans.filter(plan, (x, y, z, cur) -> (!keep || cur.isReplaceable()) && mask.test(x, y, z)), List.of());
    }

    /** The clipboard, its middle on the curve, again and again. */
    private static void alongPath(Ctx c, Editor ed, List<double[]> samples) {
        ActionArgs a = c.args();
        var clip = ClipboardModule.clipboard(c.session());
        Box b = clip.sourceBox();
        var t = clip.transform();
        BlockPos middle = t.apply(new BlockPos(b.min().x() + b.sizeX() / 2, b.min().y() + b.sizeY() / 2, b.min().z() + b.sizeZ() / 2).subtract(clip.anchor()));
        Plans.MapPlan plan = new Plans.MapPlan();
        java.util.Set<BlockPos> centres = new java.util.LinkedHashSet<>();
        samples.forEach(s -> centres.add(new BlockPos((int) Math.floor(s[0]), (int) Math.floor(s[1]), (int) Math.floor(s[2]))));
        ed.checkVolume(c.player(), (long) centres.size() * clip.nonAirCount());
        for (BlockPos p : centres) {
            ed.placeClipboard(clip, p.subtract(middle), t, false, false, plan, new ArrayList<>(), null);
        }
        boolean keep = a.bool("keep", false);
        Editor.BoundMask mask = ed.mask(c, a.string("mask", ""));
        ed.apply(c, Tr.t("generator.create_path"), Plans.filter(plan, (x, y, z, cur) -> (!keep || cur.isReplaceable()) && mask.test(x, y, z)), List.of());
    }

    /**
     * Walkable path: stairs where the centreline climbs, slabs on half steps (when {@code slab}
     * is given), the pattern elsewhere; widened sideways by {@code radius}.
     */
    private static void stairPath(Ctx c, Editor ed, PathSpec spec) {
        ActionArgs a = c.args();
        BlockData stairBase = ed.palette(a.require("stairs"))[0];
        BlockData slabBase = a.has("slab") ? ed.palette(a.require("slab"))[0] : null;
        Editor.Fill fill = ed.fill(c, a.require("pattern"));
        List<BlockPos> line = PathRasterizer.centreline(spec);
        int width = (int) Math.round(spec.radius());
        Plans.MapPlan plan = new Plans.MapPlan();
        for (int i = 0; i < line.size(); i++) {
            BlockPos p = line.get(i);
            BlockPos next = i + 1 < line.size() ? line.get(i + 1) : null;
            BlockPos prev = i > 0 ? line.get(i - 1) : null;
            int dirX = 0, dirZ = 0, climb = 0;
            if (next != null) {
                dirX = Integer.signum(next.x() - p.x());
                dirZ = Integer.signum(next.z() - p.z());
                climb = next.y() - p.y();
            }
            if (next == null && prev != null) {
                dirX = Integer.signum(p.x() - prev.x());
                dirZ = Integer.signum(p.z() - prev.z());
            }
            BlockData block = null;
            if (climb > 0 && (dirX != 0 || dirZ != 0)) {
                Stairs s = (Stairs) stairBase.clone();
                s.setFacing(face(dirX, dirZ));
                block = s;
            } else if (prev != null && prev.y() > p.y() && (dirX != 0 || dirZ != 0)) {
                Stairs s = (Stairs) stairBase.clone();
                s.setFacing(face(-dirX, -dirZ));
                block = s;
            } else if (slabBase != null && next != null && climb == 0 && prev != null && prev.y() != p.y()) {
                Slab s = (Slab) slabBase.clone();
                s.setType(Slab.Type.BOTTOM);
                block = s;
            }
            // Perpendicular widening.
            int px = -dirZ, pz = dirX;
            for (int w = -width; w <= width; w++) {
                BlockPos q = p.offset(px * w, 0, pz * w);
                plan.put(q, block != null ? Target.of(block) : fill.at(q.x(), q.y(), q.z()));
                // Clear headroom.
                for (int h = 1; h <= a.integer("headroom", 0); h++) {
                    plan.putIfAbsent(q.offset(0, h, 0), Target.of(dev.seraphicness.linkbuilder.paper.world.BlockCodec.AIR));
                }
            }
        }
        ed.apply(c, Tr.t("generator.create_stair_path"), plan, List.of());
    }

    private static org.bukkit.block.BlockFace face(int dx, int dz) {
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx > 0 ? org.bukkit.block.BlockFace.EAST : org.bukkit.block.BlockFace.WEST;
        }
        return dz > 0 ? org.bukkit.block.BlockFace.SOUTH : org.bukkit.block.BlockFace.NORTH;
    }

    /** Adds the air column under every lowest path block down to the first solid block (max 64). */
    static VoxelSet extendToGround(WorldView world, VoxelSet set) {
        Map<Long, Integer> lowest = new HashMap<>();
        set.forEach((x, y, z) -> lowest.merge(((long) x << 32) | (z & 0xFFFFFFFFL), y, Math::min));
        List<int[]> extra = new ArrayList<>();
        int floor = Integer.MAX_VALUE;
        for (Map.Entry<Long, Integer> e : lowest.entrySet()) {
            int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
            for (int y = e.getValue() - 1, n = 0; y >= world.minY() && n < 64; y--, n++) {
                if (!world.isAir(x, y, z) && !world.isLiquid(x, y, z)) {
                    break;
                }
                extra.add(new int[] { x, y, z });
                floor = Math.min(floor, y);
            }
        }
        if (extra.isEmpty()) {
            return set;
        }
        Box sb = set.bounds();
        Box b = sb.union(new Box(new BlockPos(sb.min().x(), floor, sb.min().z()), new BlockPos(sb.min().x(), floor, sb.min().z())));
        VoxelSet out = set.withBounds(b);
        for (int[] p : extra) {
            out.add(p[0], p[1], p[2]);
        }
        return out;
    }

    private static void pointShape(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        PointShapes.Kind kind = PointShapes.Kind.byId(a.require("kind"));
        List<double[]> pts = a.points("points");
        if (pts.size() > 256) {
            throw new IllegalArgumentException(Tr.t("generator.too_many_control_points_at_most"));
        }
        VoxelSet set = a.has("rows") ? dev.seraphicness.linkbuilder.common.shape.Loft.generate(kind, pts,
                java.util.Arrays.stream(a.require("rows").split(",")).mapToInt(Integer::parseInt).toArray(), Math.min(32, a.decimal("param", 0)))
                : PointShapes.generate(kind, pts, Math.min(32, a.decimal("param", 0)), a.integer("columns", 0));
        place(c, ed, Tr.t("generator.create", kind.name().toLowerCase()), set, 0, 0, 0);
    }

    /**
     * Renders text with a system font into blocks: {@code text}, {@code size} (pixel height),
     * {@code font}, {@code depth}, {@code facing} (north/east/south/west/up), {@code bold}.
     */
    private static void text(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        String text = a.require("text");
        if (text.length() > 128) {
            throw new IllegalArgumentException(Tr.t("generator.the_text_is_too_long_at"));
        }
        boolean detail = !a.bool("full_blocks", true);
        int size = Math.clamp(a.integer("size", 12), 4, 128) * (detail ? 2 : 1);
        int depth = Math.clamp(a.integer("depth", 1), 1, 32);
        BufferedImage img = a.has("picture") ? drawn(a) : render(a, text, size);
        int w = img.getWidth(), h = img.getHeight();
        if ((long) w * h * depth > 4_000_000) {
            throw new IllegalArgumentException(Tr.t("generator.the_text_is_too_large"));
        }
        BlockPos o = OperationsModule.requirePos(c);
        String facing = a.string("facing", "south").toLowerCase();
        if (detail) {
            detailedText(c, ed, text, img, facing, o, depth);
            return;
        }
        place(c, ed, Tr.t("generator.text", text), cells(img, o, facing, depth), 0, 0, 0);
    }

    /** Text the player's own computer has drawn, with a font the server does not have: one bit per pixel, deflated. */
    private static BufferedImage drawn(ActionArgs a) {
        int w = a.integer("picture_w", 0), h = a.integer("picture_h", 0);
        if (w < 1 || h < 1 || (long) w * h > 4_000_000) {
            throw new IllegalArgumentException(Tr.t("generator.the_text_is_too_large"));
        }
        byte[] bits = new byte[(w * h + 7) / 8];
        var inflater = new java.util.zip.Inflater();
        try {
            inflater.setInput(java.util.Base64.getDecoder().decode(a.require("picture")));
            for (int n = 0, k; n < bits.length; n += k) {
                k = inflater.inflate(bits, n, bits.length - n);
                if (k <= 0) {
                    break;
                }
            }
        } catch (java.util.zip.DataFormatException e) {
            throw new IllegalArgumentException(Tr.t("generator.the_text_is_too_large"), e);
        } finally {
            inflater.end();
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        for (int i = 0; i < w * h; i++) {
            if ((bits[i >> 3] >> (i & 7) & 1) != 0) {
                img.getRaster().setSample(i % w, i / w, 0, 255);
            }
        }
        return img;
    }

    private static BufferedImage render(ActionArgs a, String text, int size) {
        Font font = new Font(a.string("font", Font.SANS_SERIF), a.bool("bold", false) ? Font.BOLD : Font.PLAIN, size);
        FontRenderContext frc = new FontRenderContext(null, false, false);
        var bounds = font.getStringBounds(text, frc);
        int w = Math.max(1, (int) Math.ceil(bounds.getWidth())), h = Math.max(1, (int) Math.ceil(bounds.getHeight()));
        if ((long) w * h > 4_000_000) {
            throw new IllegalArgumentException(Tr.t("generator.the_text_is_too_large"));
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        var g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.setFont(font);
        g.drawString(text, (float) -bounds.getX(), (float) -bounds.getY());
        g.dispose();
        return img;
    }

    private static VoxelSet cells(BufferedImage img, BlockPos o, String facing, int depth) {
        int w = img.getWidth(), h = img.getHeight();
        VoxelSet set = new VoxelSet(new Box(o.offset(-w - depth, -h - depth, -w - depth), o.offset(w + depth, h + depth, w + depth)));
        for (int py = 0; py < h; py++) {
            for (int px = 0; px < w; px++) {
                if ((img.getRaster().getSample(px, py, 0)) < 128) {
                    continue;
                }
                int up = h - 1 - py;
                for (int d = 0; d < depth; d++) {
                    switch (facing) {
                        // Text reads left→right for a viewer looking at the given face.
                        case "north" -> set.add(o.x() - px, o.y() + up, o.z() - d);
                        case "east" -> set.add(o.x() + d, o.y() + up, o.z() - px);
                        case "west" -> set.add(o.x() - d, o.y() + up, o.z() + px);
                        case "up" -> set.add(o.x() + px, o.y() + d, o.z() + py);
                        case "down" -> set.add(o.x() + px, o.y() - d, o.z() + up);
                        default -> set.add(o.x() + px, o.y() + up, o.z() + d);
                    }
                }
            }
        }
        return set;
    }

    /** Text drawn at twice the size, every 2×2 pixels one block: full, slab or stairs. */
    private static void detailedText(Ctx c, Editor ed, String text, BufferedImage img, String facing, BlockPos o, int depth) {
        int h = (img.getHeight() + 1) / 2, w = (img.getWidth() + 1) / 2;
        Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
        Map<BlockData, dev.seraphicness.linkbuilder.paper.world.Shaped> forms = new HashMap<>();
        Plans.MapPlan plan = new Plans.MapPlan();
        for (int row = 0; row < h; row++) {
            for (int col = 0; col < w; col++) {
                for (int d = 0; d < depth; d++) {
                    int up = h - 1 - row, px = col, pz = row;
                    BlockPos p = switch (facing) {
                        case "north" -> o.offset(-px, up, -d);
                        case "east" -> o.offset(d, up, -px);
                        case "west" -> o.offset(-d, up, px);
                        case "up" -> o.offset(px, d, pz);
                        case "down" -> o.offset(px, -d, up);
                        default -> o.offset(px, up, d);
                    };
                    int bits = dev.seraphicness.linkbuilder.paper.world.Shaped.corners(i -> {
                        int x = i & 1, y = i >> 1 & 1, z = i >> 2 & 1;
                        int u = switch (facing) {
                            case "north" -> 1 - x;
                            case "east" -> 1 - z;
                            case "west" -> z;
                            default -> x;
                        };
                        int v = facing.equals("up") ? z : facing.equals("down") ? 1 - z : 1 - y;
                        int ix = px * 2 + u, iy = pz * 2 + v;
                        return ix < img.getWidth() && iy < img.getHeight() && img.getRaster().getSample(ix, iy, 0) >= 128;
                    });
                    if (bits == 0) {
                        continue;
                    }
                    Target full = fill.at(p.x(), p.y(), p.z());
                    BlockData b = forms.computeIfAbsent(full.data(), k -> new dev.seraphicness.linkbuilder.paper.world.Shaped(ed.codec(), k)).of(bits);
                    if (!b.getMaterial().isAir()) {
                        plan.put(p, bits == 255 ? full : Target.of(b));
                    }
                }
            }
        }
        boolean keep = c.args().bool("keep", false);
        Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
        ed.apply(c, Tr.t("generator.text", text), Plans.filter(plan, (x, y, z, cur) -> (!keep || cur.isReplaceable()) && mask.test(x, y, z)), List.of());
    }
}
