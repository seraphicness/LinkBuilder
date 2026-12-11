package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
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
import dev.seraphicness.linkbuilder.paper.world.HeldBlock;
import dev.seraphicness.linkbuilder.paper.world.Tinker;
import org.bukkit.GameMode;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Placements (blocks that float at the cursor until confirmed), the builder tools of the tenth
 * hotbar slot, and building with the held item under the mod's capabilities.
 */
public final class BuilderModule {

    private static final int MAX_COPIES = 65536;

    private BuilderModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "builder";
        r.register(cat, "placement_begin", c -> begin(c, ed));
        r.compute(cat, "placement_commit", c -> commit(c, ed));
        r.register(cat, "placement_cancel", c -> {
            c.session().setPlacement(null);
            c.reply().ok("", 0);
        });
        r.register(cat, "builder_stack", c -> stack(c, ed));
        r.register(cat, "builder_smear", c -> smear(c, ed));
        r.compute(cat, "extrude_face", c -> extrudeFace(c, ed));
        r.compute(cat, "erase_connected", c -> eraseConnected(c, ed));
        r.register(cat, "use_block", c -> useBlock(c, ed));
        r.register(cat, "use_break", c -> useBreak(c, ed));
        r.register(cat, "use_tinker", c -> useTinker(c, ed));
        r.register(cat, "copy_state", c -> copyState(c, ed));
        r.register(cat, "give_blocks", c -> giveBlocks(c, ed));
        r.register(cat, "gamemode", c -> {
            c.player().setGameMode(GameMode.valueOf(c.args().require("mode").toUpperCase(Locale.ROOT)));
            c.reply().ok("", 0);
        });
    }

    // ------------------------------------------------------------------ placements

    private static void begin(Ctx ctx, Editor ed) {
        String source = ctx.args().string("source", "clipboard");
        if (source.equals("clipboard")) {
            start(ctx, ed, ClipboardModule.clipboard(ctx.session()).copy(), null);
            return;
        }
        Region reg = ed.selection(ctx.session());
        boolean cut = source.equals("cut");
        ed.read(ctx, reg.bounds(), reg.bounds().min(), ctx.args().bool("furniture", true), ctx.args().bool("entities", false), (c, read) -> {
            Clipboard clip = ClipboardModule.only(c, ed, read, reg);
            if (c.args().bool("biomes", false)) {
                clip.setBiomes(Biomes.read(c.view(), reg.bounds()));
            }
            start(c, ed, clip, cut ? reg : null);
        });
    }

    private static void start(Ctx c, Editor ed, Clipboard clip, Region cut) {
        c.session().setPlacement(new PlayerSession.Placement(clip, cut, clip, c.world().getUID()));
        ed.sync().placement(c.player(), c.session());
        c.reply().ok("", 0);
    }

    static PlayerSession.Placement placement(Ctx c) {
        PlayerSession.Placement p = c.session().placement();
        if (p == null || !p.world().equals(c.world().getUID())) {
            throw new IllegalStateException(Tr.t("builder.no_placement"));
        }
        return p;
    }

    private static void commit(Ctx c, Editor ed) {
        PlayerSession.Placement pl = placement(c);
        Clipboard clip = pl.clip(), from = pl.original();
        Region cut = pl.cut();
        ActionArgs a = c.args();
        BlockPos at = OperationsModule.requirePos(c);
        boolean furniture = a.bool("furniture", true);
        ed.checkVolume(c.player(), clip.volume() + (cut == null ? 0L : from.volume()));
        Plans.MapPlan plan = new Plans.MapPlan();
        List<FurnitureOp> ops = new ArrayList<>();
        Set<BlockPos> emptied = new HashSet<>();
        EntityEdit entities = a.bool("entities", true) ? new EntityEdit(c.world()).place(clip, at, clip.transform()) : null;
        if (cut != null) {
            Editor.Fill leave = ed.fill(c, a.string("leave", "minecraft:air"));
            for (int i = 0; i < from.volume(); i++) {
                if (from.block(i) != null) {
                    BlockPos p = from.anchor().offset(from.relative(i));
                    plan.put(p, leave.at(p.x(), p.y(), p.z()));
                    emptied.add(p);
                }
            }
            if (furniture) {
                ops.addAll(ed.removeFurnitureOps(c.world(), cut));
            }
            if (entities != null && !Ghosts.wanted(c)) {
                entities = ClipboardModule.take(ed, entities, from);
            }
        }
        put(c, ed, clip, at, a.bool("air", false), furniture, plan, ops, emptied::contains);
        if (!Ghosts.wanted(c)) {
            // After the first copy the source is gone: what follows are plain copies.
            c.session().setPlacement(a.bool("again", false) ? new PlayerSession.Placement(clip, null, clip, pl.world()) : null);
            if (a.bool("select", false)) {
                c.session().setSelection(Region.box(clip.placedBox(at)));
                ed.sync().selection(c.player(), c.session());
            }
        }
        ed.apply(c, cut != null ? Tr.t("camera.move") : Tr.t("clipboard.paste"), plan, ops, entities,
                a.bool("biomes", false) ? Biomes.paste(c.view(), clip, at, clip.transform()) : null);
    }

    /**
     * Places a clipboard with the options {@code keep} (existing blocks stay) and {@code merge}.
     *
     * @param free cells that count as empty although there is still a block
     */
    private static void put(Ctx c, Editor ed, Clipboard clip, BlockPos at, boolean air, boolean furniture,
                            Plans.MapPlan plan, List<FurnitureOp> ops, Predicate<BlockPos> free) {
        boolean keep = c.args().bool("keep", false), merge = c.args().bool("merge", false);
        if (!keep && !merge) {
            ed.placeClipboard(clip, at, air, furniture, plan, ops);
            return;
        }
        Plans.MapPlan raw = new Plans.MapPlan();
        ed.placeClipboard(clip, at, air, furniture, raw, ops);
        raw.forEach((p, target) -> {
            BlockData cur = free.test(p) ? BlockCodec.AIR : c.view().data(p.x(), p.y(), p.z());
            if (!keep || cur.getMaterial().isAir()) {
                plan.put(p, merge ? HeldBlock.merge(cur, target) : target);
            }
        });
    }

    // --------------------------------------------------------------- builder tools

    /** A row, a wall or a block of copies: {@code nx, ny, nz} further ones along each axis. */
    private static void stack(Ctx ctx, Editor ed) {
        Region reg = ed.selection(ctx.session());
        Box box = reg.bounds();
        ActionArgs a = ctx.args();
        int nx = a.integer("nx", 0), ny = a.integer("ny", 0), nz = a.integer("nz", 0);
        long copies = (Math.abs((long) nx) + 1) * (Math.abs((long) ny) + 1) * (Math.abs((long) nz) + 1) - 1;
        if (copies == 0) {
            throw new IllegalArgumentException(Tr.t("clipboard.the_distance_is_0"));
        }
        if (copies > MAX_COPIES) {
            throw new IllegalArgumentException(Tr.t("edit.the_edit_of_blocks_exceeds_the", copies * box.volume(), ed.settings().maxVolume()));
        }
        ed.checkVolume(ctx.player(), box.volume() * copies);
        boolean furniture = a.bool("furniture", true);
        ed.read(ctx, box, box.min(), furniture, a.bool("entities", false), (c, read) -> {
            Clipboard clip = ClipboardModule.only(c, ed, read, reg);
            Plans.MapPlan plan = new Plans.MapPlan();
            List<FurnitureOp> ops = new ArrayList<>();
            EntityEdit entities = new EntityEdit(c.world());
            for (int y = 0; y <= Math.abs(ny); y++) {
                for (int z = 0; z <= Math.abs(nz); z++) {
                    for (int x = 0; x <= Math.abs(nx); x++) {
                        if (x + y + z > 0) {
                            BlockPos to = box.min().offset(Integer.signum(nx) * x * box.sizeX(), Integer.signum(ny) * y * box.sizeY(),
                                    Integer.signum(nz) * z * box.sizeZ());
                            put(c, ed, clip, to, a.bool("air", false), furniture, plan, ops, p -> false);
                            entities.place(clip, to, Transform.IDENTITY);
                        }
                    }
                }
            }
            ed.apply(c, Tr.t("clipboard.stack_x", copies), plan, ops, entities);
        });
    }

    /** Leaves a copy at every block on the way to the offset. */
    private static void smear(Ctx ctx, Editor ed) {
        Region reg = ed.selection(ctx.session());
        Box box = reg.bounds();
        ActionArgs a = ctx.args();
        int dx = a.integer("dx", 0), dy = a.integer("dy", 0), dz = a.integer("dz", 0);
        int n = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        if (n == 0) {
            throw new IllegalArgumentException(Tr.t("clipboard.the_distance_is_0"));
        }
        ed.checkVolume(ctx.player(), box.volume() * n);
        ed.read(ctx, box, box.min(), false, false, (c, read) -> {
            Clipboard clip = ClipboardModule.only(c, ed, read, reg);
            Plans.MapPlan plan = new Plans.MapPlan();
            boolean air = a.bool("air", false), keep = a.bool("keep", false);
            for (int k = 0; k < clip.volume(); k++) {
                BlockData d = clip.block(k);
                if (d == null || !air && d.getMaterial().isAir()) {
                    continue;
                }
                // Each block runs until something outside the selection is in its way.
                for (int i = 1; i <= n; i++) {
                    double f = (double) i / n;
                    BlockPos q = box.min().offset(clip.relative(k)).offset((int) Math.round(dx * f), (int) Math.round(dy * f), (int) Math.round(dz * f));
                    BlockData cur = c.view().data(q.x(), q.y(), q.z());
                    if (!reg.contains(q.x(), q.y(), q.z()) && cur.getMaterial().isSolid()) {
                        break;
                    }
                    if (!keep || cur.getMaterial().isAir()) {
                        plan.put(q, Target.of(d));
                    }
                }
            }
            ed.apply(c, Tr.t("builder.smear"), plan, List.of());
        });
    }

    /** Pulls out (or pushes in) the flat face of equal blocks around the one clicked. */
    private static void extrudeFace(Ctx c, Editor ed) {
        BlockPos start = OperationsModule.requirePos(c);
        ActionArgs a = c.args();
        Direction f = Direction.byId(a.require("face"));
        boolean shrink = a.bool("shrink", false), displace = a.bool("displace", false);
        int count = Math.clamp(a.integer("count", 1), 1, 64);
        String compare = a.string("compare", "type");
        int limit = Math.clamp(a.integer("limit", 4096), 1, 65536);
        BlockData kind = c.view().data(start.x(), start.y(), start.z());
        Set<BlockPos> seen = new HashSet<>(Set.of(start));
        ArrayDeque<BlockPos> queue = new ArrayDeque<>(seen);
        Plans.MapPlan plan = new Plans.MapPlan();
        while (!queue.isEmpty() && plan.size() < limit) {
            BlockPos p = queue.poll();
            BlockData d = c.view().data(p.x(), p.y(), p.z()), out = c.view().data(p.x() + f.dx, p.y() + f.dy, p.z() + f.dz);
            if (d.getMaterial().isAir() || out.isOccluding() || !switch (compare) {
                case "same" -> d.equals(kind);
                case "solid" -> d.getMaterial().isSolid();
                case "any" -> true;
                default -> same(ed, d, kind);
            }) {
                continue;
            }
            BlockPos back = p.offset(-f.dx, -f.dy, -f.dz);
            boolean thin = displace && c.view().data(back.x(), back.y(), back.z()).getMaterial().isAir();
            if (thin) {
                int n = shrink ? -count : count;
                plan.putIfAbsent(p, Target.of(BlockCodec.AIR));
                plan.put(p.offset(f.dx * n, f.dy * n, f.dz * n), Target.of(d));
            } else {
                for (int i = 0; i < count; i++) {
                    int n = shrink ? -i : i + 1;
                    plan.put(p.offset(f.dx * n, f.dy * n, f.dz * n), Target.of(shrink ? BlockCodec.AIR : d));
                }
            }
            for (Direction s : Direction.values()) {
                BlockPos n = p.offset(s.dx, s.dy, s.dz);
                if (s.dx * f.dx + s.dy * f.dy + s.dz * f.dz == 0 && seen.add(n)) {
                    queue.add(n);
                }
            }
        }
        ed.apply(c, Tr.t("builder.extrude"), plan, List.of());
    }

    private static String id(Editor ed, BlockData d) {
        return ed.codec().encode(d).split("\\[", 2)[0];
    }

    private static boolean same(Editor ed, BlockData a, BlockData b) {
        return a.equals(b) || id(ed, a).equals(id(ed, b));
    }

    /** The nearest blocks of one kind that touch each other. */
    private static void eraseConnected(Ctx c, Editor ed) {
        BlockPos start = OperationsModule.requirePos(c);
        int limit = Math.clamp(c.args().integer("limit", 128), 1, 65536);
        BlockData kind = c.view().data(start.x(), start.y(), start.z());
        if (kind.getMaterial().isAir()) {
            c.reply().ok("", 0);
            return;
        }
        Set<BlockPos> seen = new HashSet<>(Set.of(start));
        ArrayDeque<BlockPos> queue = new ArrayDeque<>(seen);
        Plans.MapPlan plan = new Plans.MapPlan();
        while (!queue.isEmpty() && plan.size() < limit) {
            BlockPos p = queue.poll();
            if (!same(ed, c.view().data(p.x(), p.y(), p.z()), kind)) {
                continue;
            }
            plan.put(p, Target.of(BlockCodec.AIR));
            for (BlockPos n : new Box(p, p).expand(1, 1, 1)) {
                if (seen.add(n)) {
                    queue.add(n);
                }
            }
        }
        ed.apply(c, Tr.t("builder.erase"), plan, List.of());
    }

    // ----------------------------------------------------------- with the held item

    /** A symmetry image of the block placed: where, and how it is turned. */
    private record Copy(BlockPos pos, Transform turn, boolean flipY) {
    }

    /** {@code x,y,z,turns,mirrorX,mirrorZ,mirrorY;…}: the mod works out where the images are. */
    private static List<Copy> copies(Ctx c) {
        List<Copy> out = new ArrayList<>();
        for (String s : c.args().string("copies", "").split(";")) {
            String[] v = s.split(",");
            if (v.length == 7 && out.size() < 64) {
                out.add(new Copy(new BlockPos(Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2])),
                        new Transform(Integer.parseInt(v[3]), v[4].equals("1"), v[5].equals("1")), v[6].equals("1")));
            }
        }
        return out;
    }

    private static void useBlock(Ctx c, Editor ed) {
        BlockPos hit = OperationsModule.requirePos(c);
        ActionArgs a = c.args();
        Direction face = Direction.byId(a.require("face"));
        EquipmentSlot hand = a.bool("offhand", false) ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND;
        boolean replace = a.bool("replace", false), angel = a.bool("angel", false), force = a.bool("force", false);
        BlockData old = c.world().getBlockAt(hit.x(), hit.y(), hit.z()).getBlockData();
        BlockPos at = replace || angel || old.isReplaceable() ? hit : hit.offset(face.dx, face.dy, face.dz);
        Target target = HeldBlock.target(ed, c.player(), hand, c.player().getInventory().getItem(hand), at, face,
                a.decimal("hx", 0.5), a.decimal("hy", 0.5), a.decimal("hz", 0.5), force || replace || angel);
        if (target == null || !replace && !force && !c.world().getBlockAt(at.x(), at.y(), at.z()).isReplaceable()) {
            c.reply().ok("", 0);
            return;
        }
        if (replace) {
            BlockData typed = a.bool("type", false) ? HeldBlock.variant(ed.codec(), old, target.data()) : null;
            target = new Target(HeldBlock.inherit(ed.codec(), typed == null ? target.data() : typed, old), typed == null ? target.tile() : null);
        }
        Plans.MapPlan plan = new Plans.MapPlan();
        put(plan, at, target);
        for (Copy k : copies(c)) {
            BlockData d = ed.codec().new TransformCache(k.turn).apply(target.data());
            put(plan, k.pos, new Target(k.flipY ? ClipboardModule.flipVertical(d) : d, target.tile()));
        }
        finish(c, ed, Tr.t("operations.place_block"), plan);
    }

    private static void put(Plans.MapPlan plan, BlockPos p, Target t) {
        plan.put(p, t);
        HeldBlock.otherHalf(t.data(), (dx, dy, dz, d) -> plan.put(p.offset(dx, dy, dz), Target.of(d)));
    }

    private static void useBreak(Ctx c, Editor ed) {
        Plans.MapPlan plan = new Plans.MapPlan();
        plan.put(OperationsModule.requirePos(c), Target.of(BlockCodec.AIR));
        copies(c).forEach(k -> plan.put(k.pos, Target.of(BlockCodec.AIR)));
        finish(c, ed, Tr.t("operations.break_block"), plan);
    }

    /** Neighbours take their new shape in the same edit, so undo also brings back a torch that fell off. */
    private static void finish(Ctx c, Editor ed, String label, Plans.MapPlan plan) {
        if (c.args().bool("updates", true)) {
            HeldBlock.reshape(c.world(), plan);
        }
        ed.apply(c, label, plan, List.of());
    }

    private static void useTinker(Ctx c, Editor ed) {
        BlockPos p = OperationsModule.requirePos(c);
        ActionArgs a = c.args();
        BlockData now = c.world().getBlockAt(p.x(), p.y(), p.z()).getBlockData();
        BlockData next = Tinker.next(ed.codec(), now, Direction.byId(a.string("face", "up")), a.decimal("hx", 0.5), a.decimal("hy", 0.5), a.decimal("hz", 0.5),
                c.player().getInventory().getItemInMainHand().getType());
        if (next == null || next.equals(now)) {
            c.reply().ok("", 0);
            return;
        }
        Plans.MapPlan plan = new Plans.MapPlan();
        plan.put(p, Target.of(next));
        ed.apply(c, Tr.t("builder.tinker"), plan, List.of());
    }

    /** Items of blocks ({@code a|b|c}) into the hotbar from {@code slot} on; blocks without an item are left out. */
    private static void giveBlocks(Ctx c, Editor ed) {
        Player player = c.player();
        if (player.getGameMode() != GameMode.CREATIVE) {
            throw new IllegalStateException(Tr.t("builder.creative_only"));
        }
        int slot = Math.clamp(c.args().integer("slot", 0), 0, 8), n = 0;
        for (String state : c.args().require("blocks").split("\\|")) {
            var item = slot > 8 ? null : HeldBlock.plain(ed.ce(), state);
            if (item != null) {
                player.getInventory().setItem(slot++, item);
                n++;
            }
        }
        c.reply().ok(Tr.t("builder.items_given", n), 0);
    }

    private static void copyState(Ctx c, Editor ed) {
        BlockPos p = OperationsModule.requirePos(c);
        Player player = c.player();
        if (player.getGameMode() != GameMode.CREATIVE) {
            throw new IllegalStateException(Tr.t("builder.creative_only"));
        }
        String state = ed.codec().encode(c.world().getBlockAt(p.x(), p.y(), p.z()).getBlockData());
        var item = HeldBlock.withState(ed.ce(), state);
        if (item == null) {
            throw new IllegalArgumentException(Tr.t("builder.no_item_for", state));
        }
        player.getInventory().setItemInMainHand(item);
        c.reply().ok(Tr.t("builder.state_copied", state), 0);
    }
}
