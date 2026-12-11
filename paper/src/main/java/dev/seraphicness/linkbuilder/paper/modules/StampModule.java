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
import dev.seraphicness.linkbuilder.paper.world.EntityEdit;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** The stamp tool: several blueprints in one edit, wherever the mod's brush put them. */
public final class StampModule {

    private static final int MAX_STAMPS = 512, MAX_KINDS = 64;

    /** Blueprints a player stamps with; {@code ""} is a copy of the clipboard. */
    private static final Map<UUID, Map<String, Clipboard>> SETS = new ConcurrentHashMap<>();

    private StampModule() {
    }

    public static void forget(UUID player) {
        SETS.remove(player);
    }

    public static void register(ActionRegistry r, Editor ed) {
        r.compute("clipboard", "stamp_add", c -> {
            Map<String, Clipboard> set = SETS.computeIfAbsent(c.player().getUniqueId(), k -> new ConcurrentHashMap<>());
            for (String name : c.args().require("names").split("\\|")) {
                if (set.size() >= MAX_KINDS) {
                    throw new IllegalArgumentException(Tr.t("stamp.too_many", MAX_KINDS));
                }
                if (name.startsWith("#")) { // the clipboard as it is now
                    set.put(name, ClipboardModule.clipboard(c.session()).copy());
                } else {
                    set.put(name, BlueprintModule.read(ed, name));
                }
            }
            List<Map<String, String>> rows = new ArrayList<>();
            set.forEach((n, clip) -> {
                Box b = clip.sourceBox();
                rows.add(Map.of("name", n, "x", Integer.toString(b.sizeX()), "y", Integer.toString(b.sizeY()), "z", Integer.toString(b.sizeZ())));
            });
            ed.sync().listing(c.player(), "stamps", rows);
            c.reply().result(true, "", rows.size());
        });
        r.compute("clipboard", "stamp_place", c -> place(c, ed));
    }

    /** {@code names} a|b|c; {@code items} kind,x,y,z,turns,flipX,flipZ[,direction];… with the middle of the footprint's bottom at x,y,z.
     * With a direction (its ordinal) other than up, the side against that wall or ceiling takes the bottom's place. */
    private static void place(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        Map<String, Clipboard> set = SETS.getOrDefault(c.player().getUniqueId(), Map.of());
        String[] names = a.require("names").split("\\|"), items = a.require("items").split(";");
        if (items.length > MAX_STAMPS) {
            throw new IllegalArgumentException(Tr.t("stamp.too_many", MAX_STAMPS));
        }
        boolean air = a.bool("air", false), keep = a.bool("keep", false), ground = a.bool("foundation", false), gravity = a.bool("gravity", false);
        Editor.BoundMask mask = ed.mask(c, a.string("mask", ""));
        WorldView view = c.view();
        Plans.MapPlan plan = new Plans.MapPlan();
        List<FurnitureOp> ops = new ArrayList<>();
        EntityEdit entities = new EntityEdit(c.world());
        long volume = 0;
        for (String item : items) {
            int[] v = java.util.Arrays.stream(item.split(",")).mapToInt(Integer::parseInt).toArray();
            Clipboard clip = v.length >= 7 && v[0] >= 0 && v[0] < names.length ? set.get(names[v[0]]) : null;
            if (clip == null) {
                throw new IllegalArgumentException(Tr.t("stamp.not_loaded"));
            }
            ed.checkVolume(c.player(), volume += clip.volume());
            Transform t = clip.transform().rotate(v[4]);
            t = v[5] != 0 ? t.flipX() : t;
            t = v[6] != 0 ? t.flipZ() : t;
            Box b = clip.sourceBox();
            BlockPos base = new BlockPos(b.min().x() + b.sizeX() / 2, b.min().y(), b.min().z() + b.sizeZ() / 2).subtract(clip.anchor());
            BlockPos at = new BlockPos(v[1], v[2], v[3]), origin = at.subtract(v.length > 7 && v[7] != Direction.UP.ordinal()
                    ? side(Box.of(t.apply(b.min().subtract(clip.anchor())), t.apply(b.max().subtract(clip.anchor()))), Direction.values()[v[7]]) : t.apply(base));
            view.preload(clip.placedBox(origin));
            Plans.MapPlan one = new Plans.MapPlan();
            ed.placeClipboard(clip, origin, t, air, a.bool("furniture", true), one, ops, null);
            if (a.bool("entities", true)) {
                entities.place(clip, origin, t);
            }
            Map<Long, Target> cells = new HashMap<>();
            one.forEach((p, d) -> cells.put(p.pack(), d));
            if (ground) {
                foundation(view, cells, at.y());
            }
            if (gravity) {
                settle(view, cells, plan).forEach((p, d) -> plan.put(BlockPos.unpack(p), d));
            } else {
                cells.forEach((p, d) -> plan.put(BlockPos.unpack(p), d));
            }
        }
        ed.apply(c, Tr.t("clipboard.stamp"), Plans.filter(plan, (x, y, z, cur) -> (!keep || cur.isReplaceable()) && mask.test(x, y, z)), ops, entities);
    }

    /** The middle of the side that lies against the wall or ceiling when {@code out} points away from it. */
    private static BlockPos side(Box b, Direction out) {
        return new BlockPos(out.dx > 0 ? b.min().x() : out.dx < 0 ? b.max().x() : b.min().x() + b.sizeX() / 2,
                out.dy > 0 ? b.min().y() : out.dy < 0 ? b.max().y() : b.min().y() + b.sizeY() / 2,
                out.dz > 0 ? b.min().z() : out.dz < 0 ? b.max().z() : b.min().z() + b.sizeZ() / 2);
    }

    /** The lowest blocks go on downwards until they meet the ground. */
    private static void foundation(WorldView view, Map<Long, Target> cells, int bottom) {
        for (Map.Entry<Long, Target> e : List.copyOf(cells.entrySet())) {
            BlockPos p = BlockPos.unpack(e.getKey());
            BlockData d = e.getValue().data();
            if (p.y() != bottom || !d.getMaterial().isSolid()) {
                continue;
            }
            for (int y = p.y() - 1; y >= view.minY() && p.y() - y <= 64 && !view.type(p.x(), y, p.z()).isSolid(); y--) {
                cells.putIfAbsent(new BlockPos(p.x(), y, p.z()).pack(), Target.of(d));
            }
        }
    }

    /** Every block falls in its column until something carries it. */
    private static Map<Long, Target> settle(WorldView view, Map<Long, Target> cells, Plans.MapPlan before) {
        Map<Long, Target> out = new HashMap<>();
        cells.entrySet().stream().filter(e -> !e.getValue().data().getMaterial().isAir()).sorted(Comparator.comparingInt(e -> BlockPos.unpack(e.getKey()).y())).forEach(e -> {
            BlockPos p = BlockPos.unpack(e.getKey());
            while (p.y() > view.minY()) {
                BlockPos q = p.offset(0, -1, 0);
                if (view.type(q.x(), q.y(), q.z()).isSolid() || out.containsKey(q.pack()) || before.has(q)) {
                    break;
                }
                p = q;
            }
            out.put(p.pack(), e.getValue());
        });
        return out;
    }
}
