package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.model.Bevel;
import dev.seraphicness.linkbuilder.common.model.Bisect;
import dev.seraphicness.linkbuilder.common.model.Falloff;
import dev.seraphicness.linkbuilder.common.model.ImageQuant;
import dev.seraphicness.linkbuilder.common.model.Inset;
import dev.seraphicness.linkbuilder.common.model.Lattice;
import dev.seraphicness.linkbuilder.common.model.Modifiers;
import dev.seraphicness.linkbuilder.common.model.NodeGraph;
import dev.seraphicness.linkbuilder.common.model.Params;
import dev.seraphicness.linkbuilder.common.model.Projection;
import dev.seraphicness.linkbuilder.common.model.SculptField;
import dev.seraphicness.linkbuilder.common.model.SoftMove;
import dev.seraphicness.linkbuilder.common.model.StateOps;
import dev.seraphicness.linkbuilder.common.model.Sweep;
import dev.seraphicness.linkbuilder.common.model.VoxelGrid;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.FurnitureOp;
import dev.seraphicness.linkbuilder.paper.edit.Plan;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.BlockColors;
import dev.seraphicness.linkbuilder.paper.world.HeldBlock;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.block.data.BlockData;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Blender-style modelling on the blocks of the world: modifier stacks, booleans, bevel, inset, bisect, lattice, proportional moves, field
 * sculpting, linked copies, image projection, sweeps and geometry nodes. The algorithms are in {@code common.model}; here the world is read
 * into a {@link VoxelGrid} of palette indices and the difference is written back as one undoable edit.
 */
public final class ModelModule {

    /** Folders under the plugin's data folder that {@code image_upload} may write to. */
    private static final List<String> FOLDERS = List.of("images", "heightmaps");
    private static final int MAX_UPLOAD = 16 << 20;
    private static final Map<UUID, ByteArrayOutputStream> UPLOADS = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> UPLOAD_NEXT = new ConcurrentHashMap<>();

    private ModelModule() {
    }

    public static void forget(UUID player) {
        UPLOADS.remove(player);
        UPLOAD_NEXT.remove(player);
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "model";
        r.compute(cat, "modifiers", c -> modifiers(c, ed));
        r.compute(cat, "boolean", c -> booleanOp(c, ed));
        r.compute(cat, "bevel", c -> bevel(c, ed));
        r.compute(cat, "inset", c -> inset(c, ed));
        r.compute(cat, "bisect", c -> bisect(c, ed));
        r.compute(cat, "lattice", c -> lattice(c, ed));
        r.compute(cat, "soft_move", c -> softMove(c, ed));
        r.compute(cat, "sculpt_field", c -> sculptField(c, ed));
        r.register(cat, "clone", c -> cloneCopies(c, ed));
        r.compute(cat, "project_image", c -> projectImage(c, ed));
        r.compute(cat, "image_list", c -> imageList(c, ed));
        r.register(cat, "image_upload", c -> imageUpload(c, ed));
        r.compute(cat, "sweep", c -> sweep(c, ed));
        r.compute(cat, "nodes", c -> nodes(c, ed));
    }

    // ------------------------------------------------------------ palette

    /** Block states as indices, and what the algorithms ask of them. One worker uses it at a time. */
    static final class Palette implements StateOps {
        private final Ctx c;
        private final Editor ed;
        private final BlockCodec codec;
        private final List<BlockData> list = new ArrayList<>();
        private final Map<BlockData, Integer> ids = new HashMap<>();
        private final Map<String, Integer> derived = new HashMap<>();
        private BlockData stairs, slab;

        Palette(Ctx c, Editor ed) {
            this.c = c;
            this.ed = ed;
            this.codec = ed.codec();
        }

        synchronized int id(BlockData d) {
            Integer i = ids.get(d);
            if (i == null) {
                i = list.size();
                list.add(d);
                ids.put(d, i);
            }
            return i;
        }

        synchronized BlockData data(int i) {
            return list.get(i);
        }

        private synchronized int derive(String key, int state, java.util.function.Supplier<BlockData> make) {
            Integer have = derived.get(key + "|" + state);
            if (have != null) {
                return have;
            }
            BlockData d;
            try {
                d = make.get();
            } catch (IllegalArgumentException e) {
                d = null;
            }
            int out = d == null ? -1 : id(d);
            derived.put(key + "|" + state, out);
            return out;
        }

        @Override
        public int rotate(int state, Rotation3 r) {
            int[] q = r.quarters();
            return derive("r" + q[0] + q[1] + q[2], state, () -> q[1] == 0 && q[2] == 0 ? codec.transform(data(state), new Transform(q[0], false, false))
                    : codec.turn(data(state), Rotation3.of(q[0] * 90, q[1] * 90, q[2] * 90)));
        }

        @Override
        public int mirror(int state, int axis) {
            return derive("m" + axis, state, () -> switch (axis) {
                case 0 -> codec.transform(data(state), new Transform(0, true, false));
                case 2 -> codec.transform(data(state), new Transform(0, false, true));
                default -> ClipboardModule.flipVertical(data(state));
            });
        }

        @Override
        public int stairs(int state, Direction facing, boolean top) {
            return derive("s" + facing.ordinal() + top, state, () -> {
                if (stairs == null) {
                    stairs = codec.decode("minecraft:oak_stairs");
                }
                BlockData v = HeldBlock.variant(codec, stairs, data(state));
                if (v == null) {
                    return null;
                }
                BlockStateString s = BlockStateString.parse(codec.encode(v)).with("facing", facing.id()).with("half", top ? "top" : "bottom");
                return codec.decode(s.toString());
            });
        }

        @Override
        public int slab(int state, boolean top) {
            return derive("l" + top, state, () -> {
                if (slab == null) {
                    slab = codec.decode("minecraft:stone_slab");
                }
                BlockData v = HeldBlock.variant(codec, slab, data(state));
                if (v == null) {
                    return null;
                }
                return codec.decode(BlockStateString.parse(codec.encode(v)).with("type", top ? "top" : "bottom").toString());
            });
        }

        @Override
        public Filler filler(String pattern) {
            if (pattern == null || pattern.isBlank()) {
                return null;
            }
            Editor.Fill f = ed.fill(c, pattern);
            return (x, y, z) -> {
                Target t = f.at(x, y, z);
                return id(t == null ? BlockCodec.AIR : t.data());
            };
        }
    }

    // ------------------------------------------------------------ reading and writing

    private static boolean solid(BlockData d) {
        var m = d.getMaterial();
        return !m.isAir() && m != org.bukkit.Material.WATER && m != org.bukkit.Material.LAVA && m != org.bukkit.Material.BUBBLE_COLUMN;
    }

    /** The solid blocks of a region. */
    static VoxelGrid read(Ctx c, Editor ed, Region reg, Palette pal) {
        ed.checkVolume(c.player(), reg.volume());
        WorldView v = c.view();
        v.preload(reg.bounds());
        VoxelGrid g = new VoxelGrid((int) Math.min(1 << 20, reg.volume() / 2 + 16));
        if (reg.isBox()) {
            Box b = reg.bounds();
            for (int y = Math.max(b.min().y(), v.minY()); y <= Math.min(b.max().y(), v.maxY() - 1); y++) {
                for (int z = b.min().z(); z <= b.max().z(); z++) {
                    for (int x = b.min().x(); x <= b.max().x(); x++) {
                        BlockData d = v.data(x, y, z);
                        if (solid(d)) {
                            g.set(x, y, z, pal.id(d));
                        }
                    }
                }
            }
        } else {
            for (long k : reg.packedPositions()) {
                BlockPos p = BlockPos.unpack(k);
                BlockData d = v.data(p.x(), p.y(), p.z());
                if (solid(d)) {
                    g.set(p.x(), p.y(), p.z(), pal.id(d));
                }
            }
        }
        return g;
    }

    static VoxelGrid read(Ctx c, Editor ed, Box box, Palette pal) {
        return read(c, ed, Region.box(box), pal);
    }

    @FunctionalInterface
    interface Scope {
        boolean has(int x, int y, int z);
    }

    /** Writes what differs between {@code before} and {@code after} (within {@code scope}, if given), through the editor. */
    static void write(Ctx c, Editor ed, String label, Palette pal, VoxelGrid before, VoxelGrid after, Scope scope, List<FurnitureOp> furniture) {
        ed.checkVolume(c.player(), after.size());
        WorldView v = c.view();
        Plans.MapPlan plan = new Plans.MapPlan();
        before.forEach((x, y, z, s) -> {
            if (!after.has(x, y, z) && (scope == null || scope.has(x, y, z)) && v.inWorld(y)) {
                plan.put(new BlockPos(x, y, z), Target.of(BlockCodec.AIR));
            }
        });
        after.forEach((x, y, z, s) -> {
            if (s >= 0 && s != before.get(x, y, z) && (scope == null || scope.has(x, y, z)) && v.inWorld(y)) {
                plan.put(new BlockPos(x, y, z), Target.of(pal.data(s)));
            }
        });
        Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
        Plan p = mask.all() ? plan : Plans.filter(plan, (x, y, z, cur) -> mask.test(x, y, z));
        ed.apply(c, label, p, furniture);
    }

    /** {@code px,py,pz}, by default the centre of the box. */
    static double[] pivot(Ctx c, Box b) {
        ActionArgs a = c.args();
        double cx = (b.min().x() + b.max().x() + 1) / 2.0, cy = (b.min().y() + b.max().y() + 1) / 2.0, cz = (b.min().z() + b.max().z() + 1) / 2.0;
        return new double[] { a.decimal("px", cx), a.decimal("py", cy), a.decimal("pz", cz) };
    }

    private static Region selection(Ctx c, Editor ed) {
        return ed.selection(c.session());
    }

    private static void nonEmpty(VoxelGrid g) {
        if (g.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("model.nothing_solid"));
        }
    }

    // ------------------------------------------------------------ 1 modifiers

    /** {@code stack}: {@code name:k=v,…;…} (see {@link Modifiers}); {@code px,py,pz}: pivot, default the selection's centre. */
    private static void modifiers(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        String stack = a.require("stack");
        Region reg = selection(c, ed);
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, reg, pal);
        nonEmpty(src);
        VoxelGrid out = Modifiers.apply(src, stack, pivot(c, reg.bounds()), pal);
        write(c, ed, Tr.t("model.modifiers"), pal, src, out, null, List.of());
    }

    // ------------------------------------------------------------ 2 boolean

    /**
     * The selection (A) with B: {@code with=clipboard} placed at {@code x,y,z} like a paste, or {@code with=box} {@code bx1..bz2}.
     * {@code op=union} writes B's blocks, {@code difference} turns A's blocks where B is solid into {@code pattern} (air), {@code intersect}
     * clears A's blocks where B is not solid.
     */
    private static void booleanOp(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        String op = a.string("op", "difference").toLowerCase(Locale.ROOT);
        String with = a.string("with", "clipboard").toLowerCase(Locale.ROOT);
        Region reg = selection(c, ed);
        Palette pal = new Palette(c, ed);
        VoxelGrid A = read(c, ed, reg, pal);
        VoxelGrid B;
        switch (with) {
            case "clipboard" -> {
                Clipboard clip = ClipboardModule.clipboard(c.session());
                BlockPos at = a.blockPos(Editor.blockPos(c.player().getLocation()));
                B = clipGrid(clip, pal);
                B = B.translate(at.x(), at.y(), at.z());
            }
            case "box" -> {
                Box b = Box.of(new BlockPos(a.integer("bx1", 0), a.integer("by1", 0), a.integer("bz1", 0)),
                        new BlockPos(a.integer("bx2", 0), a.integer("by2", 0), a.integer("bz2", 0)));
                if (!a.has("bx1") || !a.has("bx2")) {
                    throw new IllegalArgumentException(Tr.t("model.boolean_box"));
                }
                B = read(c, ed, b, pal);
            }
            default -> throw new IllegalArgumentException(Tr.t("model.bad_choice", "with", with, "clipboard, box"));
        }
        VoxelGrid B2 = B, out = A.copy();
        switch (op) {
            case "union", "add" -> B2.forEach(out::set);
            case "difference", "subtract" -> {
                StateOps.Filler fill = pal.filler(a.string("pattern", ""));
                B2.forEach((x, y, z, s) -> {
                    if (A.has(x, y, z)) {
                        if (fill == null) {
                            out.remove(x, y, z);
                        } else {
                            out.set(x, y, z, fill.at(x, y, z));
                        }
                    }
                });
            }
            case "intersect", "intersection" -> A.forEach((x, y, z, s) -> {
                if (!B2.has(x, y, z)) {
                    out.remove(x, y, z);
                }
            });
            default -> throw new IllegalArgumentException(Tr.t("model.unknown_op", "boolean", op));
        }
        write(c, ed, Tr.t("model.boolean"), pal, A, out, null, List.of());
    }

    /** The clipboard's solid blocks as a paste with its anchor at 0,0,0 would place them. */
    static VoxelGrid clipGrid(Clipboard clip, Palette pal) {
        Transform t = clip.transform();
        BlockCodec.TransformCache turn = pal.codec.new TransformCache(t);
        VoxelGrid g = new VoxelGrid(clip.nonAirCount());
        for (int i = 0; i < clip.volume(); i++) {
            BlockData d = clip.block(i);
            if (d == null || !solid(d)) {
                continue;
            }
            BlockPos p = t.apply(clip.relative(i));
            g.set(p.x(), p.y(), p.z(), pal.id(turn.apply(d)));
        }
        return g;
    }

    // ------------------------------------------------------------ 3 bevel

    /** {@code radius} 1..8, {@code mode} cut|stairs|slabs, {@code edges} all|vertical|horizontal. */
    private static void bevel(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        int radius = Math.clamp(a.integer("radius", 1), 1, 8);
        Bevel.Mode mode = Bevel.mode(a.string("mode", "cut"));
        Bevel.Edges edges = Bevel.edges(a.string("edges", "all"));
        Region reg = selection(c, ed);
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, reg, pal);
        nonEmpty(src);
        write(c, ed, Tr.t("model.bevel"), pal, src, Bevel.apply(src, radius, mode, edges, pal), null, List.of());
    }

    // ------------------------------------------------------------ 4 inset

    /**
     * The flat face at {@code x,y,z} on side {@code face} (blocks of the same type, found like extrude_face; {@code limit} at most): a frame
     * of {@code margin} cells stays, the inside goes {@code depth} in (or out when negative). {@code pattern} fills the back of the recess,
     * {@code frame} repaints the frame.
     */
    private static void inset(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        BlockPos start = OperationsModule.requirePos(c);
        Direction f = Direction.byId(a.string("face", "up"));
        int margin = Math.clamp(a.integer("margin", 1), 0, 64), depth = Math.clamp(a.integer("depth", 1), -64, 64);
        int limit = Math.clamp(a.integer("limit", 4096), 1, 65536);
        WorldView v = c.view();
        BlockData kind = v.data(start.x(), start.y(), start.z());
        if (!solid(kind)) {
            throw new IllegalArgumentException(Tr.t("model.no_face"));
        }
        String kindId = BlockStateString.parse(ed.codec().encode(kind)).id();
        Set<Long> area = new HashSet<>();
        Set<BlockPos> seen = new HashSet<>(Set.of(start));
        ArrayDeque<BlockPos> queue = new ArrayDeque<>(seen);
        int x0 = start.x(), y0 = start.y(), z0 = start.z(), x1 = x0, y1 = y0, z1 = z0;
        while (!queue.isEmpty() && area.size() < limit) {
            BlockPos p = queue.poll();
            BlockData d = v.data(p.x(), p.y(), p.z()), out = v.data(p.x() + f.dx, p.y() + f.dy, p.z() + f.dz);
            if (!solid(d) || out.isOccluding() || !(d.equals(kind) || BlockStateString.parse(ed.codec().encode(d)).id().equals(kindId))) {
                continue;
            }
            area.add(VoxelGrid.pack(p.x(), p.y(), p.z()));
            x0 = Math.min(x0, p.x());
            y0 = Math.min(y0, p.y());
            z0 = Math.min(z0, p.z());
            x1 = Math.max(x1, p.x());
            y1 = Math.max(y1, p.y());
            z1 = Math.max(z1, p.z());
            for (Direction s : Direction.values()) {
                BlockPos n = p.offset(s.dx, s.dy, s.dz);
                if (s.dx * f.dx + s.dy * f.dy + s.dz * f.dz == 0 && seen.add(n)) {
                    queue.add(n);
                }
            }
        }
        if (area.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("model.no_face"));
        }
        int d = Math.abs(depth) + 1;
        Box box = new Box(new BlockPos(x0, y0, z0), new BlockPos(x1, y1, z1)).expand(Math.abs(f.dx) * d, Math.abs(f.dy) * d, Math.abs(f.dz) * d);
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, box, pal);
        Inset.Split split = Inset.split(area, f, margin);
        VoxelGrid out = Inset.apply(src, split, f, depth, pal.filler(a.string("pattern", "")), pal.filler(a.string("frame", "")));
        write(c, ed, Tr.t("model.inset"), pal, src, out, null, List.of());
    }

    // ------------------------------------------------------------ 5 bisect

    /** Plane through {@code px,py,pz} with normal {@code nx,ny,nz}; {@code mode} remove_front|remove_back|split, {@code gap}, {@code fill}. */
    private static void bisect(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        Region reg = selection(c, ed);
        double[] p = pivot(c, reg.bounds());
        double[] n = { a.decimal("nx", 0), a.decimal("ny", 1), a.decimal("nz", 0) };
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, reg, pal);
        nonEmpty(src);
        Bisect.Result r = Bisect.apply(src, p, n, a.string("mode", "remove_front"), Math.clamp(a.decimal("gap", 1), -256, 256));
        StateOps.Filler fill = pal.filler(a.string("fill", ""));
        if (fill != null) {
            for (long k : r.cut()) {
                int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
                r.grid().set(x, y, z, fill.at(x, y, z));
            }
        }
        write(c, ed, Tr.t("model.bisect"), pal, src, r.grid(), null, List.of());
    }

    // ------------------------------------------------------------ 6 lattice

    /** {@code res} 2..4, {@code points}: res³ offsets {@code dx,dy,dz} joined by {@code ;}, index i + res*(j + res*k). */
    private static void lattice(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        int res = a.integer("res", 2);
        if (res < 2 || res > 4) {
            throw new IllegalArgumentException(Tr.t("model.lattice_res"));
        }
        double[][] off = Lattice.parse(a.string("points", ""), res);
        Region reg = selection(c, ed);
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, reg, pal);
        nonEmpty(src);
        write(c, ed, Tr.t("model.lattice"), pal, src, Lattice.apply(src, reg.bounds(), res, off), null, List.of());
    }

    // ------------------------------------------------------------ 7 soft move

    /** The selection moves by {@code dx,dy,dz}; blocks within {@code radius} of it follow by the {@code falloff} of their distance. */
    private static void softMove(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        int dx = Math.clamp(a.integer("dx", 0), -256, 256), dy = Math.clamp(a.integer("dy", 0), -256, 256), dz = Math.clamp(a.integer("dz", 0), -256, 256);
        double radius = Math.clamp(a.decimal("radius", 4), 0, 64);
        Falloff f = Falloff.parse(a.string("falloff", ""));
        Box sel = selection(c, ed).bounds();
        Box area = SoftMove.area(sel, radius, dx, dy, dz);
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, area, pal);
        VoxelGrid out = SoftMove.apply(src, sel, dx, dy, dz, radius, f);
        write(c, ed, Tr.t("model.soft_move"), pal, src, out, area::contains, List.of());
    }

    // ------------------------------------------------------------ 8 sculpt

    /**
     * A sculpt stroke at block {@code x,y,z}: {@code kind} grab|inflate|deflate|pinch|crease|blob, {@code radius}, {@code strength},
     * {@code falloff}, {@code dx,dy,dz} the drag of grab. Strokes with the same {@code stroke} id are one undo step.
     */
    private static void sculptField(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        double[] centre = { a.decimal("x", 0) + 0.5, a.decimal("y", 0) + 0.5, a.decimal("z", 0) + 0.5 };
        if (!a.has("x") || !a.has("y") || !a.has("z")) {
            throw new IllegalArgumentException(Tr.t("command.coordinates_x_y_z_required"));
        }
        double radius = Math.clamp(a.decimal("radius", 4), 0.5, ed.settings().maxBrushRadius());
        double strength = Math.clamp(a.decimal("strength", 0.5), 0, 4);
        SculptField.Kind kind = SculptField.kind(a.string("kind", "inflate"));
        double[] d = { Math.clamp(a.decimal("dx", 0), -64, 64), Math.clamp(a.decimal("dy", 0), -64, 64), Math.clamp(a.decimal("dz", 0), -64, 64) };
        Falloff f = Falloff.parse(a.string("falloff", ""));
        Box area = SculptField.area(centre, radius, strength, (int) Math.ceil(Math.abs(d[0])), (int) Math.ceil(Math.abs(d[1])), (int) Math.ceil(Math.abs(d[2])));
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, area, pal);
        VoxelGrid out = SculptField.apply(src, centre, radius, strength, f, kind, d);
        write(c, ed, Tr.t("model.sculpt"), pal, src, out, (x, y, z) -> SculptField.inside(centre, radius, x, y, z), List.of());
    }

    // ------------------------------------------------------------ 9 clone

    /**
     * Copies of the box {@code x1,y1,z1,x2,y2,z2} with their low corner at each of {@code targets} ({@code x,y,z,turns;…}), turned
     * {@code turns} quarter turns clockwise; {@code air} copies air too; furniture comes along.
     */
    private static void cloneCopies(Ctx ctx, Editor ed) {
        ActionArgs a = ctx.args();
        for (String k : List.of("x1", "y1", "z1", "x2", "y2", "z2")) {
            if (!a.has(k)) {
                throw new IllegalArgumentException(Tr.t("model.clone_box"));
            }
        }
        Box box = Box.of(new BlockPos(a.integer("x1", 0), a.integer("y1", 0), a.integer("z1", 0)), new BlockPos(a.integer("x2", 0), a.integer("y2", 0), a.integer("z2", 0)));
        List<int[]> targets = new ArrayList<>();
        for (String t : a.require("targets").split(";")) {
            if (t.isBlank()) {
                continue;
            }
            String[] p = t.trim().split(",");
            try {
                if (p.length < 3 || p.length > 4) {
                    throw new NumberFormatException();
                }
                targets.add(new int[] { Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()),
                        p.length > 3 ? Integer.parseInt(p[3].trim()) : 0 });
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(Tr.t("model.clone_target", t.trim()));
            }
        }
        if (targets.isEmpty() || targets.size() > Modifiers.MAX_COPIES) {
            throw new IllegalArgumentException(Tr.t("model.clone_target", a.require("targets")));
        }
        boolean air = a.bool("air", true), furniture = a.bool("furniture", true);
        ed.checkVolume(ctx.player(), box.volume() * targets.size());
        ed.read(ctx, box, box.min(), furniture, false, (c, clip) -> {
            Plans.MapPlan plan = new Plans.MapPlan();
            List<FurnitureOp> ops = new ArrayList<>();
            for (int[] t : targets) {
                Transform turn = new Transform(t[3], false, false);
                BlockPos lo = Box.of(turn.apply(BlockPos.ZERO), turn.apply(box.max().subtract(box.min()))).min();
                ed.placeClipboard(clip, new BlockPos(t[0], t[1], t[2]).subtract(lo), turn, air, furniture, plan, ops, null);
            }
            Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
            ed.apply(c, Tr.t("model.clone", targets.size()), mask.all() ? plan : Plans.filter(plan, (x, y, z, cur) -> mask.test(x, y, z)), ops);
        });
    }

    // ------------------------------------------------------------ 10 image

    private static File folder(Editor ed, String name) {
        File dir = new File(ed.plugin().getDataFolder(), name);
        dir.mkdirs();
        return dir;
    }

    private static String fileName(String name) {
        String n = name.replaceAll("[^A-Za-z0-9_.\\-가-힣]", "");
        if (n.isEmpty() || n.startsWith(".")) {
            throw new IllegalArgumentException(Tr.t("blueprint.invalid_file_name", name));
        }
        String l = n.toLowerCase(Locale.ROOT);
        return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") ? n : n + ".png";
    }

    /**
     * {@code file} from {@code plugins/LinkBuilder/images/}, projected along {@code dir} onto the selection, stretched over its side;
     * {@code mode} surface (the first {@code depth} blocks seen) or fill; {@code palette} all|wool|concrete|terracotta|glass or blocks
     * separated by commas; {@code dither}.
     */
    private static void projectImage(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        File f = new File(folder(ed, "images"), fileName(a.require("file")));
        BufferedImage img;
        try {
            img = f.isFile() ? ImageIO.read(f) : null;
        } catch (Exception e) {
            img = null;
        }
        if (img == null) {
            throw new IllegalArgumentException(Tr.t("model.image_not_found", f.getName()));
        }
        Direction dir = Direction.byId(a.string("dir", "down"));
        boolean fill = a.string("mode", "surface").equalsIgnoreCase("fill");
        int depth = Math.clamp(a.integer("depth", 1), 1, 64);
        List<BlockData> blocks = new ArrayList<>();
        List<Integer> colours = new ArrayList<>();
        paletteOf(c, ed, a.string("palette", "all"), blocks, colours);
        Region reg = selection(c, ed);
        Box box = reg.bounds();
        int[] wh = Projection.size(box, dir);
        int[] argb = img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
        int[] idx = ImageQuant.quantize(argb, img.getWidth(), img.getHeight(), wh[0], wh[1], colours.stream().mapToInt(Integer::intValue).toArray(),
                a.bool("dither", false));
        Palette pal = new Palette(c, ed);
        VoxelGrid src = read(c, ed, reg, pal);
        nonEmpty(src);
        int[] states = new int[blocks.size()];
        for (int i = 0; i < states.length; i++) {
            states[i] = pal.id(blocks.get(i));
        }
        VoxelGrid paint = Projection.paint(src, box, dir, fill, depth, idx);
        VoxelGrid out = src.copy();
        paint.forEach((x, y, z, i) -> out.set(x, y, z, states[i]));
        write(c, ed, Tr.t("model.project_image"), pal, src, out, null, List.of());
    }

    private static void paletteOf(Ctx c, Editor ed, String which, List<BlockData> blocks, List<Integer> colours) {
        BlockColors bc = BlockColors.of(c.player().getUniqueId(), ed.codec());
        String w = which.trim().toLowerCase(Locale.ROOT);
        if (List.of("all", "wool", "concrete", "terracotta", "glass").contains(w)) {
            int flags = w.equals("glass") ? 0 : BlockColors.SOLID | BlockColors.FULL | BlockColors.ALL_SIDES | BlockColors.NO_ORES | BlockColors.NO_TILES;
            bc.all(flags).forEach((d, rgb) -> {
                String id = BlockStateString.parse(ed.codec().encode(d)).id();
                boolean keep = switch (w) {
                    case "wool" -> id.endsWith("_wool");
                    case "concrete" -> id.endsWith("_concrete");
                    case "terracotta" -> id.endsWith("terracotta") && !id.contains("glazed");
                    case "glass" -> id.endsWith("stained_glass") || id.equals("minecraft:glass");
                    default -> !id.contains("glazed") && !d.getMaterial().hasGravity() && !id.endsWith("_leaves") && !id.contains("spawner");
                };
                if (keep) {
                    blocks.add(d);
                    colours.add(rgb);
                }
            });
        } else {
            for (String s : which.split(",")) {
                if (s.isBlank()) {
                    continue;
                }
                BlockData d = ed.codec().decode(s.trim());
                int rgb = bc.rgb(ed.codec(), d);
                blocks.add(d);
                colours.add(rgb < 0 ? d.getMapColor().asRGB() : rgb);
            }
        }
        if (blocks.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("model.palette_empty", which));
        }
    }

    private static boolean isImage(String n) {
        String l = n.toLowerCase(Locale.ROOT);
        return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg");
    }

    /** Rows {@code name, width, height} of the images in a folder. */
    private static List<Map<String, String>> rows(File dir) {
        String[] names = dir.list((d, n) -> isImage(n));
        List<Map<String, String>> rows = new ArrayList<>();
        if (names != null) {
            java.util.Arrays.sort(names);
            for (String n : names) {
                int w = 0, h = 0;
                try (var in = ImageIO.createImageInputStream(new File(dir, n))) {
                    var readers = in == null ? null : ImageIO.getImageReaders(in);
                    if (readers != null && readers.hasNext()) {
                        var r = readers.next();
                        r.setInput(in);
                        w = r.getWidth(0);
                        h = r.getHeight(0);
                        r.dispose();
                    }
                } catch (java.io.IOException unreadable) {
                    // listed without a size
                }
                rows.add(Map.of("name", n, "width", Integer.toString(w), "height", Integer.toString(h)));
            }
        }
        return rows;
    }

    /** Images (png, jpg) in {@code plugins/LinkBuilder/images/}, sent as the listing {@code images} (rows name, width, height). */
    private static void imageList(Ctx c, Editor ed) {
        File dir = folder(ed, "images");
        List<Map<String, String>> rows = rows(dir);
        ed.sync().listing(c.player(), "images", rows);
        c.reply().ok(Tr.t("model.images", rows.size(), dir.getPath()), rows.size());
    }

    /**
     * A PNG or JPEG from the player's computer: {@code data} (base64) is part {@code part} of {@code parts}; the last one saves it as {@code name}
     * in {@code folder} (images or heightmaps) and refreshes that folder's listing.
     */
    private static void imageUpload(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        UUID id = c.player().getUniqueId();
        String folder = a.string("folder", "images").toLowerCase(Locale.ROOT);
        if (!FOLDERS.contains(folder)) {
            throw new IllegalArgumentException(Tr.t("model.bad_choice", "folder", folder, String.join(", ", FOLDERS)));
        }
        String name = fileName(a.require("name"));
        int part = a.integer("part", 0), parts = Math.max(1, a.integer("parts", 1));
        ByteArrayOutputStream buf = part == 0 ? new ByteArrayOutputStream() : UPLOADS.get(id);
        if (buf == null || UPLOAD_NEXT.getOrDefault(id, 0) != part) {
            forget(id);
            throw new IllegalArgumentException(Tr.t("blueprint.upload_incomplete"));
        }
        UPLOADS.put(id, buf);
        buf.writeBytes(Base64.getDecoder().decode(a.require("data")));
        UPLOAD_NEXT.put(id, part + 1);
        if (buf.size() > MAX_UPLOAD) {
            forget(id);
            throw new IllegalArgumentException(Tr.t("blueprint.file_too_large", MAX_UPLOAD >> 20));
        }
        if (part + 1 < parts) {
            c.reply().result(true, "", 0);
            return;
        }
        forget(id);
        byte[] bytes = buf.toByteArray();
        File out = new File(folder(ed, folder), name);
        ed.async(c, () -> {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            if (img == null) {
                throw new IllegalArgumentException(Tr.t("model.not_png", name));
            }
            Files.write(out.toPath(), bytes);
            return img.getWidth() + "x" + img.getHeight();
        }, size -> {
            ed.sync().listing(c.player(), folder, rows(out.getParentFile()));
            c.reply().ok(Tr.t("model.image_saved", folder + "/" + name, size), bytes.length);
        });
    }

    // ------------------------------------------------------------ 11 sweep

    /**
     * {@code profile} circle|square|clipboard of {@code radius} (blocks of {@code pattern}) pulled along a smooth curve through the blocks
     * {@code points} ({@code x/y/z|…}), {@code closed}, {@code twist} degrees over the length, {@code hollow}.
     */
    private static void sweep(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        List<double[]> pts = Params.points("sweep", a.require("points")).stream().map(p -> new double[] { p[0] + 0.5, p[1] + 0.5, p[2] + 0.5 }).toList();
        double radius = Math.clamp(a.decimal("radius", 2), 0, 64);
        boolean hollow = a.bool("hollow", false);
        Palette pal = new Palette(c, ed);
        String kind = a.string("profile", "circle").toLowerCase(Locale.ROOT);
        List<Sweep.Cell> profile = switch (kind) {
            case "circle" -> Sweep.circle(radius, hollow);
            case "square" -> Sweep.square(radius, hollow);
            case "clipboard" -> clipProfile(ClipboardModule.clipboard(c.session()), pal);
            default -> throw new IllegalArgumentException(Tr.t("model.bad_choice", "profile", kind, "circle, square, clipboard"));
        };
        StateOps.Filler fill = pal.filler(a.string("pattern", "minecraft:stone"));
        VoxelGrid out = Sweep.generate(pts, a.bool("closed", false), profile, Math.clamp(a.decimal("twist", 0), -36000, 36000), fill);
        write(c, ed, Tr.t("model.sweep"), pal, new VoxelGrid(), out, null, List.of());
    }

    /** The clipboard's X–Y slice at its middle Z, centred, as placed by a paste. */
    static List<Sweep.Cell> clipProfile(Clipboard clip, Palette pal) {
        VoxelGrid g = clipGrid(clip, pal);
        nonEmpty(g);
        Box b = g.bounds();
        int mid = (b.min().z() + b.max().z()) / 2;
        double cx = (b.min().x() + b.max().x()) / 2.0, cy = (b.min().y() + b.max().y()) / 2.0;
        List<Sweep.Cell> out = new ArrayList<>();
        g.forEach((x, y, z, s) -> {
            if (z == mid) {
                out.add(new Sweep.Cell(x - cx, y - cy, s));
            }
        });
        return out;
    }

    // ------------------------------------------------------------ 12 nodes

    /**
     * Evaluates {@code graph} (see {@link NodeGraph}) and writes its output with the pivot block at {@code px,py,pz} (default the selection's
     * centre, else where the player stands). {@code replace=true} also clears the selection's blocks the output does not keep.
     */
    private static void nodes(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        NodeGraph graph = NodeGraph.parse(a.require("graph"));
        Region sel = c.session().selection();
        double[] p = sel != null ? pivot(c, sel.bounds())
                : new double[] { a.decimal("px", c.player().getLocation().getX()), a.decimal("py", c.player().getLocation().getY()),
                        a.decimal("pz", c.player().getLocation().getZ()) };
        int ox = (int) Math.floor(p[0]), oy = (int) Math.floor(p[1]), oz = (int) Math.floor(p[2]);
        Palette pal = new Palette(c, ed);
        VoxelGrid[] selected = new VoxelGrid[1];
        VoxelGrid out = graph.evaluate(pal, new NodeGraph.Sources() {
            public VoxelGrid selection() {
                if (selected[0] == null) {
                    Region reg = ed.selection(c.session());
                    Box b = reg.bounds();
                    selected[0] = read(c, ed, reg, pal);
                    // Its centre as near the centre of the pivot block as cells allow.
                    selected[0] = selected[0].translate((int) Math.round(0.5 - (b.min().x() + b.max().x() + 1) / 2.0),
                            (int) Math.round(0.5 - (b.min().y() + b.max().y() + 1) / 2.0), (int) Math.round(0.5 - (b.min().z() + b.max().z() + 1) / 2.0));
                }
                return selected[0];
            }

            public VoxelGrid clipboard() {
                return clipGrid(ClipboardModule.clipboard(c.session()), pal);
            }
        }).translate(ox, oy, oz);
        VoxelGrid before = new VoxelGrid();
        if (a.bool("replace", false) && sel != null) {
            before = read(c, ed, sel, pal);
        }
        write(c, ed, Tr.t("model.nodes"), pal, before, out, null, List.of());
    }
}
