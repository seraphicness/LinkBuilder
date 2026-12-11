package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.mask.Mask;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.voxel.Grid;
import dev.seraphicness.linkbuilder.common.voxel.Resample;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.clipboard.Turn;
import dev.seraphicness.linkbuilder.paper.edit.FurnitureOp;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.ops.Ghosts;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.Biomes;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.EntityEdit;
import dev.seraphicness.linkbuilder.paper.world.WorldMaskContext;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Copy, cut, paste (plain, masked, tiled, stamped, scattered), stack, move, rotate, flip, scale. */
public final class ClipboardModule {

    private ClipboardModule() {
    }

    static Clipboard clipboard(PlayerSession s) {
        if (s.clipboard() == null) {
            throw new IllegalStateException(Tr.t("command.the_clipboard_is_empty"));
        }
        return s.clipboard();
    }

    /** The clipboard, or with {@code slot=placement} the blocks being positioned. */
    private static Clipboard slot(Ctx c) {
        return c.args().string("slot", "").equals("placement") ? BuilderModule.placement(c).clip() : clipboard(c.session());
    }

    private static void store(Ctx c, Editor ed, Clipboard clip) {
        if (c.args().string("slot", "").equals("placement")) {
            c.session().setPlacement(BuilderModule.placement(c).with(clip));
            ed.sync().placement(c.player(), c.session());
        } else {
            c.session().replaceClipboard(clip);
            ed.sync().clipboard(c.player(), c.session());
        }
    }

    /** What an action with a {@code mask} argument takes from a region just read. */
    static Clipboard only(Ctx c, Editor ed, Clipboard read, Region reg) {
        Cells cells = cells(c, ed, reg);
        return cells.all() ? read : maskOut(read, cells);
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "clipboard";
        r.register(cat, "copy", c -> copy(c, ed, false));
        r.register(cat, "cut", c -> copy(c, ed, true));
        r.compute(cat, "paste", c -> paste(c, ed));
        r.register(cat, "stack", c -> stack(c, ed));
        r.register(cat, "move", c -> move(c, ed));
        r.register(cat, "clipboard_rotate", c -> {
            Clipboard clip = slot(c).copy();
            clip.setTransform(clip.transform().rotate(c.args().integer("turns", 1)));
            store(c, ed, clip);
            c.reply().ok(Tr.t("clipboard.clipboard_rotated", clip.transform().quarterTurns() * 90), 0);
        });
        r.compute(cat, "clipboard_flip", c -> {
            Clipboard clip = slot(c).copy();
            String axis = c.args().string("axis", "x").toLowerCase();
            if (axis.equals("y")) {
                clip = flipY(clip);
            } else {
                clip.setTransform(axis.equals("x") ? clip.transform().flipX() : clip.transform().flipZ());
            }
            store(c, ed, clip);
            c.reply().ok(Tr.t("clipboard.clipboard_flipped_axis", axis.toUpperCase()), 0);
        });
        r.register(cat, "clipboard_history", c -> {
            history(c, ed);
            c.reply().result(true, "", 0);
        });
        r.register(cat, "clipboard_restore", c -> {
            int i = c.args().integer("index", 0);
            Clipboard clip = c.session().restoreClip(i);
            if (clip == null) {
                throw new IllegalArgumentException(Tr.t("clipboard.history_none", i));
            }
            ed.sync().clipboard(c.player(), c.session());
            history(c, ed);
            c.reply().ok(Tr.t("clipboard.history_restored", clip.nonAirCount()), clip.volume());
        });
        r.register(cat, "clipboard_forget", c -> {
            c.session().forgetClip(c.args().integer("index", 0));
            history(c, ed);
            c.reply().result(true, "", 0);
        });
        r.register(cat, "clipboard_clear", c -> {
            c.session().replaceClipboard(null);
            ed.sync().clipboard(c.player(), c.session());
            c.reply().ok(Tr.t("clipboard.clipboard_cleared"), 0);
        });
        r.compute(cat, "clipboard_transform", c -> transform(c, ed));
        r.register(cat, "selection_transform", c -> selectionTransform(c, ed));
        r.compute(cat, "paste_tiled", c -> tiled(c, ed));
        r.compute(cat, "paste_stamp", c -> stamp(c, ed));
        r.compute(cat, "scatter", c -> scatter(c, ed));
    }

    /** The clipboard history as the listing {@code clip_history}: newest first. */
    private static void history(Ctx c, Editor ed) {
        List<java.util.Map<String, String>> rows = new java.util.ArrayList<>();
        Clipboard now = c.session().clipboard();
        int i = 0;
        for (var e : c.session().clipHistory()) {
            String[] l = e.label().split("\\|", 2);
            BlockPos s = e.clip().size();
            java.util.Map<String, String> r = new java.util.LinkedHashMap<>();
            r.put("index", String.valueOf(i++));
            r.put("action", l[0]);
            r.put("name", l.length > 1 ? l[1] : "");
            r.put("size", s.x() + "x" + s.y() + "x" + s.z());
            r.put("blocks", String.valueOf(e.blocks()));
            r.put("time", String.valueOf(e.time()));
            // The newest entry is the clipboard, perhaps turned since, unless it was cleared.
            r.put("current", String.valueOf(now != null && i == 1));
            rows.add(r);
        }
        ed.sync().listing(c.player(), "clip_history", rows);
    }

    // --------------------------------------------------------------------

    private static void copy(Ctx ctx, Editor ed, boolean cut) {
        Region reg = ed.selection(ctx.session());
        Box box = reg.bounds();
        BlockPos anchor = ctx.args().blockPos(box.min());
        boolean furniture = ctx.args().bool("furniture", true);
        boolean entities = ctx.args().bool("entities", false);
        ed.read(ctx, box, anchor, furniture, entities, (c, read) -> {
            if (ctx.args().bool("biomes", false)) {
                read.setBiomes(Biomes.read(c.view(), box));
            }
            Cells cells = cells(c, ed, reg);
            Clipboard clip = cells.all() ? read : maskOut(read, cells);
            c.session().setClipboard(clip);
            ed.sync().clipboard(c.player(), c.session());
            if (!cut) {
                c.reply().ok(Tr.t("clipboard.copied_blocks_furniture_entities", clip.nonAirCount(), clip.furniture().size(), clip.entities().size()), clip.volume());
                return;
            }
            List<FurnitureOp> ops = furniture ? ed.removeFurnitureOps(c.world(), reg) : List.of();
            Editor.Fill leave = ed.fill(c, ctx.args().string("leave", "minecraft:air"));
            ed.apply(c, Tr.t("clipboard.cut"), Plans.region(reg, (x, y, z, cur) -> cells.has(x, y, z) ? leave.at(x, y, z) : null), ops,
                    take(ed, new EntityEdit(c.world()), clip));
        });
    }

    /** The cells of a region an operation picks up: all, or those passing the {@code mask} argument. */
    private record Cells(Region reg, Editor.BoundMask mask) {
        boolean all() {
            return reg.isBox() && mask.all();
        }

        boolean has(int x, int y, int z) {
            return reg.contains(x, y, z) && mask.test(x, y, z);
        }
    }

    private static Cells cells(Ctx c, Editor ed, Region reg) {
        return new Cells(reg, ed.mask(c, c.args().string("mask", "")));
    }

    static EntityEdit take(Editor ed, EntityEdit edit, Clipboard clip) {
        return clip.entities().isEmpty() ? edit : ed.onMain(() -> edit.take(clip));
    }

    /** Cells outside a non-box selection become "skip" (null) so pastes leave them alone. */
    private static Clipboard maskOut(Clipboard clip, Cells cells) {
        Box box = clip.sourceBox();
        BlockData[] blocks = new BlockData[clip.volume()];
        Map<Integer, BlockState> tiles = new HashMap<>();
        int i = 0;
        for (BlockPos p : box) {
            if (cells.has(p.x(), p.y(), p.z())) {
                blocks[i] = clip.block(i);
                if (clip.tile(i) != null) {
                    tiles.put(i, clip.tile(i));
                }
            }
            i++;
        }
        BlockPos a = clip.anchor();
        Clipboard out = new Clipboard(box, a, blocks, tiles,
                clip.furniture().stream().filter(f -> inside(cells.reg(), a, f.x(), f.y(), f.z())).toList(),
                clip.entities().stream().filter(e -> inside(cells.reg(), a, e.x(), e.y(), e.z())).toList());
        out.setBiomes(clip.biomes());
        out.setTransform(clip.transform());
        return out;
    }

    private static boolean inside(Region reg, BlockPos anchor, double x, double y, double z) {
        return reg.contains((int) Math.floor(anchor.x() + x), (int) Math.floor(anchor.y() + y), (int) Math.floor(anchor.z() + z));
    }

    private static java.util.function.BiPredicate<BlockPos, BlockData> pasteMask(Ctx c, Editor ed) {
        String text = c.args().string("mask", "");
        Mask m = Mask.parse(text);
        if (m.isAll()) {
            return null;
        }
        WorldMaskContext mc = ed.maskContext(c);
        return (pos, src) -> {
            mc.setSource(pos.x(), pos.y(), pos.z(), ed.codec().encode(src));
            return m.test(mc, pos.x(), pos.y(), pos.z());
        };
    }

    private static void paste(Ctx c, Editor ed) {
        Clipboard clip = clipboard(c.session());
        BlockPos at = c.args().blockPos(Editor.blockPos(c.player().getLocation()));
        Plans.MapPlan plan = new Plans.MapPlan();
        List<FurnitureOp> ops = new ArrayList<>();
        ed.placeClipboard(clip, at, clip.transform(), c.args().bool("air", false), c.args().bool("furniture", true),
                plan, ops, pasteMask(c, ed));
        if (c.args().bool("select", false)) {
            Region after = Region.box(clip.placedBox(at));
            select(c, ed, after);
        }
        boolean entities = c.args().bool("entities", true);
        ed.apply(c, Tr.t("clipboard.paste"), plan, ops, entities ? new EntityEdit(c.world()).place(clip, at, clip.transform()) : null,
                c.args().bool("biomes", false) ? Biomes.paste(c.view(), clip, at, clip.transform()) : null);
    }

    private static void stack(Ctx ctx, Editor ed) {
        Box box = ed.selectionBox(ctx.session());
        ActionArgs a = ctx.args();
        int count = Math.clamp(a.integer("count", 1), 1, 1024);
        Direction dir = a.has("dir") ? Direction.byId(a.require("dir"))
                : Direction.fromLook(ctx.player().getLocation().getYaw(), ctx.player().getLocation().getPitch());
        int gap = a.integer("gap", 0);
        int step = gap + switch (dir) {
            case UP, DOWN -> box.sizeY();
            case NORTH, SOUTH -> box.sizeZ();
            default -> box.sizeX();
        };
        ed.checkVolume(ctx.player(), box.volume() * (count + 1));
        boolean air = a.bool("air", false), furniture = a.bool("furniture", true);
        ed.read(ctx, box, box.min(), furniture, a.bool("entities", true), (c, read) -> {
            Cells cells = cells(c, ed, Region.box(box));
            Clipboard clip = cells.all() ? read : maskOut(read, cells);
            Plans.MapPlan plan = new Plans.MapPlan();
            List<FurnitureOp> ops = new ArrayList<>();
            EntityEdit entities = new EntityEdit(c.world());
            for (int i = 1; i <= count; i++) {
                BlockPos to = box.min().offset(dir.dx * step * i, dir.dy * step * i, dir.dz * step * i);
                ed.placeClipboard(clip, to, air, furniture, plan, ops);
                entities.place(clip, to, clip.transform());
            }
            ed.apply(c, Tr.t("clipboard.stack_x", count), plan, ops, entities);
        });
    }

    private static void move(Ctx ctx, Editor ed) {
        Region reg = ed.selection(ctx.session());
        Box box = reg.bounds();
        ActionArgs a = ctx.args();
        int dx = a.integer("dx", 0), dy = a.integer("dy", 0), dz = a.integer("dz", 0);
        if (dx == 0 && dy == 0 && dz == 0) {
            throw new IllegalArgumentException(Tr.t("clipboard.the_distance_is_0"));
        }
        ed.checkVolume(ctx.player(), box.volume() * 2);
        boolean furniture = a.bool("furniture", true);
        boolean copyMode = a.bool("copy", false);
        ed.read(ctx, box, box.min(), furniture, a.bool("entities", true), (c, read) -> {
            Cells cells = cells(c, ed, reg);
            Clipboard clip = cells.all() ? read : maskOut(read, cells);
            Plans.MapPlan plan = new Plans.MapPlan();
            List<FurnitureOp> ops = new ArrayList<>();
            if (!copyMode) {
                Editor.Fill leave = ed.fill(c, a.string("leave", "minecraft:air"));
                for (long packed : reg.packedPositions()) {
                    BlockPos p = BlockPos.unpack(packed);
                    if (cells.has(p.x(), p.y(), p.z())) {
                        plan.put(p, leave.at(p.x(), p.y(), p.z()));
                    }
                }
                if (furniture) {
                    ops.addAll(ed.removeFurnitureOps(c.world(), reg));
                }
            }
            ed.placeClipboard(clip, box.min().offset(dx, dy, dz), Transform.IDENTITY, a.bool("air", true), furniture, plan, ops, null);
            Region after = reg.offset(dx, dy, dz);
            select(c, ed, after);
            EntityEdit entities = new EntityEdit(c.world()).place(clip, box.min().offset(dx, dy, dz), Transform.IDENTITY);
            ed.apply(c, copyMode ? Tr.t("clipboard.move_copy") : Tr.t("camera.move"), plan, ops, copyMode ? entities : take(ed, entities, clip),
                    follow(c, ed, reg, after));
        });
    }

    private static void select(Ctx c, Editor ed, Region r) {
        if (!Ghosts.wanted(c)) {
            c.session().setSelection(r);
            ed.sync().selection(c.player(), c.session());
        }
    }

    // ---------------------------------------------------- arbitrary transforms

    /**
     * Gizmo rotate/scale/move of the selection's contents in place: pivot is the bottom centre of
     * the selection. Quarter turns rotate exactly; other angles and scales resample the blocks and
     * carry block entities, furniture and orientation across (see {@link #resample}).
     */
    private static void selectionTransform(Ctx ctx, Editor ed) {
        Region reg = ed.selection(ctx.session());
        Box box = reg.bounds();
        ActionArgs a = ctx.args();
        double yaw = a.decimal("yaw", 0);
        double s = a.decimal("scale", 1);
        double sx = a.decimal("sx", s), sy = a.decimal("sy", s), sz = a.decimal("sz", s);
        int dx = a.integer("dx", 0), dy = a.integer("dy", 0), dz = a.integer("dz", 0);
        if (sx <= 0 || sy <= 0 || sz <= 0 || sx > 8 || sy > 8 || sz > 8) {
            throw new IllegalArgumentException(Tr.t("clipboard.the_scale_must_be_above_0"));
        }
        double turnsD = yaw / 90.0;
        boolean quarter = Math.abs(turnsD - Math.rint(turnsD)) < 1e-6 && sx == 1 && sy == 1 && sz == 1;
        long newVolume = (long) Math.ceil(box.volume() * sx * sy * sz * (quarter ? 1 : 2));
        ed.checkVolume(ctx.player(), box.volume() + newVolume);
        boolean furniture = a.bool("furniture", true);
        Rotation3 tilt = Rotation3.of(yaw, a.decimal("rx", 0), a.decimal("rz", 0));
        boolean tilted = a.decimal("rx", 0) % 360 != 0 || a.decimal("rz", 0) % 360 != 0;
        // Tipping over turns about the middle, turning on the spot about the middle of the floor.
        BlockPos pivot = new BlockPos(Math.floorDiv(box.min().x() + box.max().x(), 2), tilted ? Math.floorDiv(box.min().y() + box.max().y(), 2) : box.min().y(),
                Math.floorDiv(box.min().z() + box.max().z(), 2));
        ed.read(ctx, box, pivot, furniture, a.bool("entities", true), (c, read) -> {
            Clipboard clip = reg.isBox() ? read : maskOut(read, new Cells(reg, ed.mask(c, "")));
            Transform t = Transform.IDENTITY;
            if (tilted) {
                clip = Turn.apply(clip, tilt, sx, sy, sz, Resample.Algorithm.byId(a.string("algorithm", "nearest")), ed.codec());
            } else if (quarter) {
                t = t.rotate((int) Math.rint(turnsD));
            } else {
                clip = resample(clip, yaw, sx, sy, sz, Resample.Algorithm.byId(a.string("algorithm", "nearest")), ed);
                clip.setTransform(Transform.IDENTITY);
            }
            Plans.MapPlan plan = new Plans.MapPlan();
            List<FurnitureOp> ops = new ArrayList<>();
            for (long p : reg.packedPositions()) {
                plan.put(BlockPos.unpack(p), Target.of(BlockCodec.AIR));
            }
            if (furniture) {
                ops.addAll(ed.removeFurnitureOps(c.world(), reg));
            }
            BlockPos at = pivot.offset(dx, dy, dz);
            ed.placeClipboard(clip, at, t, false, furniture, plan, ops, null);
            clip.setTransform(t);
            Box placed = clip.placedBox(at);
            Region after = Region.box(placed);
            select(c, ed, after);
            ed.apply(c, Tr.t("clipboard.transform_selection"), plan, ops, take(ed, new EntityEdit(c.world()).place(clip, at, t), clip),
                    follow(c, ed, reg, after));
        });
    }

    /** Undo and redo take the selection along, unless something else was selected since. */
    private static dev.seraphicness.linkbuilder.paper.edit.ChangeSet.Extra follow(Ctx c, Editor ed, Region before, Region after) {
        PlayerSession s = c.session();
        return new dev.seraphicness.linkbuilder.paper.edit.ChangeSet.Extra() {
            @Override
            public void undo() {
                swap(after, before);
            }

            @Override
            public void redo() {
                swap(before, after);
            }

            private void swap(Region from, Region to) {
                Region now = s.selection();
                if (now != null && now.bounds().equals(from.bounds()) && now.volume() == from.volume()) {
                    s.setSelection(to);
                    ed.sync().selection(c.player(), s);
                }
            }
        };
    }

    /** Bakes yaw (any angle) + per-axis scale into a new clipboard using a resampling algorithm. */
    private static void transform(Ctx c, Editor ed) {
        Clipboard clip = slot(c).copy();
        ActionArgs a = c.args();
        double yaw = a.decimal("yaw", 0);
        double s = a.decimal("scale", 1);
        double sx = a.decimal("sx", s), sy = a.decimal("sy", s), sz = a.decimal("sz", s);
        if (sx <= 0 || sy <= 0 || sz <= 0 || sx > 8 || sy > 8 || sz > 8) {
            throw new IllegalArgumentException(Tr.t("clipboard.the_scale_must_be_above_0"));
        }
        Resample.Algorithm algo = Resample.Algorithm.byId(a.string("algorithm", "nearest"));
        double rx = a.decimal("rx", 0), rz = a.decimal("rz", 0);
        Clipboard out;
        if (rx % 360 != 0 || rz % 360 != 0) {
            out = Turn.apply(clip, Rotation3.of(yaw, rx, rz), sx, sy, sz, algo, ed.codec());
        } else if (yaw % 90 == 0 && sx == 1 && sy == 1 && sz == 1) {
            clip.setTransform(clip.transform().rotate((int) (yaw / 90)));
            out = clip;
        } else {
            out = resample(clip, yaw, sx, sy, sz, algo, ed);
        }
        store(c, ed, out);
        c.reply().ok(Tr.t("clipboard.clipboard_transformed_xx_blocks", rx, yaw, rz, sx, sy, sz, algo.name().toLowerCase(), out.nonAirCount()), out.volume());
    }

    /**
     * Resamples the clipboard's blocks for any yaw and per-axis scale, and carries everything
     * else across exactly:
     * <ul>
     *   <li>block orientation: the nearest quarter turn through the codec (stairs, logs, CraftEngine
     *       states), plus the 22.5° remainder on 16-step rotatable blocks (signs, banners, skulls);</li>
     *   <li>block entities: each moves to the output cell its centre maps to (or the nearest cell
     *       with the same block), once — scaling up never duplicates chest contents;</li>
     *   <li>furniture and entities: positions mapped through the same rotation/scale, yaw turned by
     *       the exact angle.</li>
     * </ul>
     */
    static Clipboard resample(Clipboard clip, double yaw, double sx, double sy, double sz, Resample.Algorithm algo, Editor ed) {
        Box src = clip.sourceBox();
        int quarter = (int) Math.rint(yaw / 90.0);
        int sixteenths = (int) Math.rint((yaw - quarter * 90.0) / 22.5);
        BlockCodec.TransformCache turn = ed.codec().new TransformCache(Transform.IDENTITY.rotate(quarter));
        // Palette-index the clipboard (index 0 = air / skip).
        List<BlockData> palette = new ArrayList<>();
        palette.add(BlockCodec.AIR);
        Map<BlockData, Integer> ids = new HashMap<>();
        Grid g = new Grid(src.sizeX(), src.sizeY(), src.sizeZ());
        int i = 0;
        for (int y = 0; y < src.sizeY(); y++) {
            for (int z = 0; z < src.sizeZ(); z++) {
                for (int x = 0; x < src.sizeX(); x++) {
                    BlockData d = clip.block(i++);
                    if (d == null || d.getMaterial().isAir()) {
                        continue;
                    }
                    int id = ids.computeIfAbsent(d, k -> {
                        palette.add(k);
                        return palette.size() - 1;
                    });
                    g.set(x, y, z, id);
                }
            }
        }
        Grid out = Resample.transform(g, yaw, sx, sy, sz, algo);
        Box nb = new Box(src.min(), src.min().offset(out.sx - 1, out.sy - 1, out.sz - 1));
        List<BlockData> turned = new ArrayList<>(palette.size());
        for (BlockData d : palette) {
            turned.add(d.getMaterial().isAir() ? d : turnRotatable(turn.apply(d), sixteenths));
        }
        BlockData[] blocks = new BlockData[out.data.length];
        for (int k = 0; k < out.data.length; k++) {
            blocks[k] = turned.get(out.data[k]);
        }
        // Keep the anchor at the new grid's bottom centre relative to the old one.
        BlockPos oldCentre = new BlockPos(src.sizeX() / 2, 0, src.sizeZ() / 2);
        BlockPos anchorRel = clip.anchor().subtract(src.min());
        BlockPos newAnchorRel = new BlockPos(out.sx / 2 + (anchorRel.x() - oldCentre.x()), anchorRel.y(),
                out.sz / 2 + (anchorRel.z() - oldCentre.z()));
        Forward fwd = new Forward(yaw, sx, sy, sz, src.sizeX(), src.sizeZ(), out.sx, out.sz);

        // Block entities: one destination each, holding the same block.
        Map<Integer, BlockState> tiles = new HashMap<>();
        for (Map.Entry<Integer, BlockState> e : clip.tiles().entrySet()) {
            BlockPos rel = clip.relative(e.getKey()).offset(clip.anchor()).subtract(src.min());
            Integer id = ids.get(clip.block(e.getKey()));
            if (id == null) {
                continue;
            }
            double[] p = fwd.apply(rel.x() + 0.5, rel.y() + 0.5, rel.z() + 0.5);
            int to = nearestCell(out, (int) Math.floor(p[0]), (int) Math.floor(p[1]), (int) Math.floor(p[2]), id, tiles);
            if (to >= 0) {
                tiles.put(to, e.getValue());
            }
        }
        // Furniture and entities: exact positions and yaw.
        float dyaw = (float) yaw;
        List<FurnitureSnapshot> furniture = new ArrayList<>();
        for (FurnitureSnapshot f : clip.furniture()) {
            double[] p = fwd.apply(anchorRel.x() + f.x(), anchorRel.y() + f.y(), anchorRel.z() + f.z());
            furniture.add(f.at(p[0] - newAnchorRel.x(), p[1] - newAnchorRel.y(), p[2] - newAnchorRel.z(), f.yaw() + dyaw));
        }
        List<Clipboard.EntitySnapshot> entities = new ArrayList<>();
        for (Clipboard.EntitySnapshot en : clip.entities()) {
            double[] p = fwd.apply(anchorRel.x() + en.x(), anchorRel.y() + en.y(), anchorRel.z() + en.z());
            entities.add(new Clipboard.EntitySnapshot(en.data(), p[0] - newAnchorRel.x(), p[1] - newAnchorRel.y(),
                    p[2] - newAnchorRel.z(), en.yaw() + dyaw, en.pitch(), en.id(),
                    sx == sy && sy == sz ? (float) (en.scale() * sx) : en.scale()));
        }
        Clipboard result = new Clipboard(nb, nb.min().offset(newAnchorRel.x(), newAnchorRel.y(), newAnchorRel.z()),
                blocks, tiles, furniture, entities);
        result.setTransform(clip.transform());
        return result;
    }

    /**
     * Forward form of {@link Resample#nearest}'s inverse mapping, in continuous grid coordinates:
     * about the horizontal centre, scale then rotate (x→z positive), Y scaled from the floor.
     */
    record Forward(double cos, double sin, double kx, double ky, double kz, double srcHx, double srcHz,
                   double outHx, double outHz) {
        Forward(double yaw, double kx, double ky, double kz, int srcX, int srcZ, int outX, int outZ) {
            this(Math.cos(Math.toRadians(yaw)), Math.sin(Math.toRadians(yaw)), kx, ky, kz, srcX / 2.0, srcZ / 2.0,
                    outX / 2.0, outZ / 2.0);
        }

        double[] apply(double x, double y, double z) {
            double rx = (x - srcHx) * kx, rz = (z - srcHz) * kz;
            return new double[]{rx * cos - rz * sin + outHx, y * ky, rx * sin + rz * cos + outHz};
        }
    }

    /** Index of the cell nearest (x,y,z) holding palette id {@code id} and no block entity yet, or -1. */
    private static int nearestCell(Grid g, int x, int y, int z, int id, Map<Integer, BlockState> taken) {
        int best = -1, bestD = Integer.MAX_VALUE;
        for (int r = 0; r <= 2 && best < 0; r++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dx = -r; dx <= r; dx++) {
                        int ax = x + dx, ay = y + dy, az = z + dz;
                        if (ax < 0 || ay < 0 || az < 0 || ax >= g.sx || ay >= g.sy || az >= g.sz || g.get(ax, ay, az) != id) {
                            continue;
                        }
                        int idx = (ay * g.sz + az) * g.sx + ax;
                        int d = dx * dx + dy * dy + dz * dz;
                        if (!taken.containsKey(idx) && d < bestD) {
                            best = idx;
                            bestD = d;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Bukkit's 16-step rotation order: index = rotation property = yaw / 22.5. */
    private static final org.bukkit.block.BlockFace[] SIXTEEN = {
            org.bukkit.block.BlockFace.SOUTH, org.bukkit.block.BlockFace.SOUTH_SOUTH_WEST, org.bukkit.block.BlockFace.SOUTH_WEST,
            org.bukkit.block.BlockFace.WEST_SOUTH_WEST, org.bukkit.block.BlockFace.WEST, org.bukkit.block.BlockFace.WEST_NORTH_WEST,
            org.bukkit.block.BlockFace.NORTH_WEST, org.bukkit.block.BlockFace.NORTH_NORTH_WEST, org.bukkit.block.BlockFace.NORTH,
            org.bukkit.block.BlockFace.NORTH_NORTH_EAST, org.bukkit.block.BlockFace.NORTH_EAST, org.bukkit.block.BlockFace.EAST_NORTH_EAST,
            org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.EAST_SOUTH_EAST, org.bukkit.block.BlockFace.SOUTH_EAST,
            org.bukkit.block.BlockFace.SOUTH_SOUTH_EAST};

    private static BlockData turnRotatable(BlockData d, int sixteenths) {
        if (sixteenths == 0 || !(d instanceof org.bukkit.block.data.Rotatable rot)) {
            return d;
        }
        int at = java.util.Arrays.asList(SIXTEEN).indexOf(rot.getRotation());
        if (at < 0) {
            return d;
        }
        BlockData copy = d.clone();
        ((org.bukkit.block.data.Rotatable) copy).setRotation(SIXTEEN[Math.floorMod(at + sixteenths, 16)]);
        return copy;
    }

    /** Mirrors the cell an object stands in, keeping its height within the cell (it stays upright). */
    private static double flipY(double y, int anchorY, int sizeY) {
        double local = y + anchorY, cell = Math.floor(local);
        return sizeY - 1 - cell + (local - cell) - (sizeY - 1 - anchorY);
    }

    private static Clipboard flipY(Clipboard clip) {
        Box b = clip.sourceBox();
        BlockData[] blocks = new BlockData[clip.volume()];
        Map<Integer, BlockState> tiles = new HashMap<>();
        for (int y = 0; y < b.sizeY(); y++) {
            for (int z = 0; z < b.sizeZ(); z++) {
                for (int x = 0; x < b.sizeX(); x++) {
                    int from = clip.index(x, y, z), to = clip.index(x, b.sizeY() - 1 - y, z);
                    blocks[to] = flipVertical(clip.block(from));
                    if (clip.tile(from) != null) {
                        tiles.put(to, clip.tile(from));
                    }
                }
            }
        }
        BlockPos rel = clip.anchor().subtract(b.min());
        Clipboard out = new Clipboard(b, b.min().offset(rel.x(), b.sizeY() - 1 - rel.y(), rel.z()), blocks, tiles,
                clip.furniture().stream().map(f -> f.at(f.x(), flipY(f.y(), rel.y(), b.sizeY()), f.z(), f.yaw())).toList(),
                clip.entities().stream().map(e -> new Clipboard.EntitySnapshot(e.data(), e.x(), flipY(e.y(), rel.y(), b.sizeY()), e.z(),
                        e.yaw(), e.pitch(), e.id(), e.scale())).toList());
        out.setBiomes(flipBiomes(clip));
        out.setTransform(clip.transform());
        return out;
    }

    private static org.bukkit.block.Biome[] flipBiomes(Clipboard clip) {
        if (clip.biomes() == null) {
            return null;
        }
        int layer = clip.sourceBox().sizeX() * clip.sourceBox().sizeZ(), h = clip.sourceBox().sizeY();
        org.bukkit.block.Biome[] out = new org.bukkit.block.Biome[clip.volume()];
        for (int y = 0; y < h; y++) {
            System.arraycopy(clip.biomes(), y * layer, out, (h - 1 - y) * layer, layer);
        }
        return out;
    }

    static BlockData flipVertical(BlockData d) {
        if (d == null) {
            return null;
        }
        String s = d.getAsString();
        String f = s.replace("half=top", "half=§").replace("half=bottom", "half=top").replace("half=§", "half=bottom")
                .replace("type=top", "type=§").replace("type=bottom", "type=top").replace("type=§", "type=bottom")
                .replace("facing=up", "facing=§").replace("facing=down", "facing=up").replace("facing=§", "facing=down")
                .replace("face=floor", "face=§").replace("face=ceiling", "face=floor").replace("face=§", "face=ceiling");
        if (f.equals(s)) {
            return d;
        }
        try {
            return org.bukkit.Bukkit.createBlockData(f);
        } catch (IllegalArgumentException e) {
            return d;
        }
    }

    // ------------------------------------------------------- brush pastes

    /** Paints the clipboard repeating as a 3D tile over the target region (Axiom's tiled clipboard brush). */
    private static void tiled(Ctx c, Editor ed) {
        Clipboard clip = clipboard(c.session());
        Box sb = clip.sourceBox();
        boolean air = c.args().bool("air", false);
        BlockPos origin = clip.anchor();
        ed.region(c, Tr.t("clipboard.tiled_paste"), (x, y, z, cur) -> {
            int lx = Math.floorMod(x - origin.x(), sb.sizeX()), ly = Math.floorMod(y - origin.y(), sb.sizeY()),
                    lz = Math.floorMod(z - origin.z(), sb.sizeZ());
            int i = clip.index(lx, ly, lz);
            BlockData d = clip.block(i);
            if (d == null || (!air && d.getMaterial().isAir())) {
                return null;
            }
            return new Target(d, clip.tile(i));
        });
    }

    /**
     * The clipboard as paint, turned as it would be pasted; {@code null} where it has nothing.
     *
     * @param stamped its middle is at the brush; otherwise it repeats from where it was copied
     */
    static Editor.Fill cells(Ctx c, Editor ed, boolean stamped) {
        Clipboard clip = clipboard(c.session());
        Plans.MapPlan plan = new Plans.MapPlan();
        ed.placeClipboard(clip, BlockPos.ZERO, clip.transform(), c.args().bool("air", false), false, plan, new ArrayList<>(), null);
        Map<Long, Target> cells = new HashMap<>();
        plan.forEach((p, t) -> cells.put(p.pack(), t));
        Box b = clip.placedBox(BlockPos.ZERO);
        BlockPos min = b.min();
        if (stamped) {
            BlockPos at = new BlockPos(c.args().integer("bx", 0), c.args().integer("by", 0), c.args().integer("bz", 0));
            int dx = min.x() + b.sizeX() / 2 - at.x(), dy = min.y() + b.sizeY() / 2 - at.y(), dz = min.z() + b.sizeZ() / 2 - at.z();
            return (x, y, z) -> cells.get(new BlockPos(x + dx, y + dy, z + dz).pack());
        }
        BlockPos o = clip.anchor();
        return (x, y, z) -> cells.get(new BlockPos(min.x() + Math.floorMod(x - o.x() - min.x(), b.sizeX()), min.y() + Math.floorMod(y - o.y() - min.y(), b.sizeY()),
                min.z() + Math.floorMod(z - o.z() - min.z(), b.sizeZ())).pack());
    }

    /** Pastes the clipboard centred at a brush point with optional random rotation (stamped clipboard / stamp). */
    private static void stamp(Ctx c, Editor ed) {
        Clipboard clip = clipboard(c.session());
        ActionArgs a = c.args();
        BlockPos at = OperationsModule.requirePos(c);
        Transform t = clip.transform();
        java.util.Random rnd = new java.util.Random(Editor.seed(c));
        if (a.bool("random_rotation", false)) {
            t = t.rotate(rnd.nextInt(4));
        }
        if (a.bool("random_flip", false) && rnd.nextBoolean()) {
            t = t.flipX();
        }
        // Centre the clipboard footprint on the stamp point (bottom at the point).
        Box sb = clip.sourceBox();
        BlockPos centreRel = new BlockPos(sb.min().x() + sb.sizeX() / 2, sb.min().y(), sb.min().z() + sb.sizeZ() / 2).subtract(clip.anchor());
        BlockPos shift = t.apply(centreRel);
        BlockPos origin = at.subtract(shift);
        Plans.MapPlan plan = new Plans.MapPlan();
        List<FurnitureOp> ops = new ArrayList<>();
        ed.placeClipboard(clip, origin, t, a.bool("air", false), a.bool("furniture", true), plan, ops, pasteMask(c, ed));
        ed.apply(c, Tr.t("clipboard.stamp"), plan, ops, a.bool("entities", true) ? new EntityEdit(c.world()).place(clip, origin, t) : null);
    }

    /**
     * Scatters clipboard copies over the surface inside the selection:
     * {@code count}, {@code spacing}, {@code chance}, random rotation/flip, optional foundation.
     */
    private static void scatter(Ctx c, Editor ed) {
        Clipboard clip = clipboard(c.session());
        Box box = ed.selectionBox(c.session());
        ActionArgs a = c.args();
        int count = Math.clamp(a.integer("count", 10), 1, 500);
        int spacing = Math.max(0, a.integer("spacing", 4));
        double chance = Math.clamp(a.decimal("chance", 1), 0, 1);
        boolean rotate = a.bool("random_rotation", true), flip = a.bool("random_flip", false);
        boolean foundation = a.bool("foundation", false);
        java.util.Random rnd = new java.util.Random(Editor.seed(c));
        var world = c.view();
        List<BlockPos> placed = new ArrayList<>();
        Plans.MapPlan plan = new Plans.MapPlan();
        List<FurnitureOp> ops = new ArrayList<>();
        EntityEdit entities = new EntityEdit(c.world());
        BlockData foundationBlock = foundation ? ed.palette(a.string("foundation_block", "minecraft:dirt"))[0] : null;
        for (int attempt = 0; attempt < count * 20 && placed.size() < count; attempt++) {
            int x = rnd.nextInt(box.min().x(), box.max().x() + 1), z = rnd.nextInt(box.min().z(), box.max().z() + 1);
            int y = -1;
            for (int yy = box.max().y(); yy >= box.min().y(); yy--) {
                if (!world.isAir(x, yy, z) && world.isAir(x, yy + 1, z)) {
                    y = yy + 1;
                    break;
                }
            }
            if (y < 0) {
                continue;
            }
            BlockPos p = new BlockPos(x, y, z);
            if (placed.stream().anyMatch(q -> q.distanceSq(p) < (double) spacing * spacing)) {
                continue;
            }
            placed.add(p);
            if (rnd.nextDouble() > chance) {
                continue;
            }
            Transform t = clip.transform();
            if (rotate) {
                t = t.rotate(rnd.nextInt(4));
            }
            if (flip && rnd.nextBoolean()) {
                t = t.flipX();
            }
            Box sb = clip.sourceBox();
            BlockPos baseRel = new BlockPos(sb.min().x() + sb.sizeX() / 2, sb.min().y(), sb.min().z() + sb.sizeZ() / 2).subtract(clip.anchor());
            BlockPos origin = p.subtract(t.apply(baseRel));
            ed.placeClipboard(clip, origin, t, false, a.bool("furniture", true), plan, ops, null);
            if (a.bool("entities", true)) {
                entities.place(clip, origin, t);
            }
            if (foundation) {
                // Fill air under the footprint down to the ground (max 16).
                for (int i = 0; i < clip.volume(); i++) {
                    BlockPos rel = clip.relative(i);
                    if (rel.y() != sb.min().y() - clip.anchor().y()) {
                        continue;
                    }
                    BlockData d = clip.block(i);
                    if (d == null || d.getMaterial().isAir()) {
                        continue;
                    }
                    BlockPos w = origin.offset(t.apply(rel));
                    for (int dy = 1; dy <= 16; dy++) {
                        if (!world.isAir(w.x(), w.y() - dy, w.z())) {
                            break;
                        }
                        plan.putIfAbsent(w.offset(0, -dy, 0), Target.of(foundationBlock));
                    }
                }
            }
        }
        if (plan.size() == 0 && ops.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("clipboard.no_ground_found_to_scatter_on"));
        }
        ed.apply(c, Tr.t("clipboard.scatter_x", placed.size()), plan, ops, entities);
    }
}
