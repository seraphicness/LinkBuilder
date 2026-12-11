package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import dev.seraphicness.linkbuilder.paper.edit.ReplayJob;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import org.bukkit.Bukkit;
import dev.seraphicness.linkbuilder.paper.edit.StepJob;
import dev.seraphicness.linkbuilder.paper.edit.TimedJob;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Undo/redo (single and multi-step), history listing, animated rebuild. */
public final class HistoryModule {

    private HistoryModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "history";
        r.register(cat, "undo", c -> replay(c, ed, true, Math.clamp(c.args().integer("count", 1), 1, 100)));
        r.register(cat, "redo", c -> replay(c, ed, false, Math.clamp(c.args().integer("count", 1), 1, 100)));
        r.register(cat, "history_list", c -> {
            PlayerSession s = c.session();
            List<Map<String, String>> rows = new ArrayList<>();
            List<String> labels = s.history().labels(100);
            for (int i = 0; i < labels.size(); i++) {
                rows.add(Map.of("index", Integer.toString(i + 1), "label", labels.get(i), "kind", "undo"));
            }
            ed.sync().listing(c.player(), "history", rows);
            c.reply().ok(Tr.t("history.undo_steps_redo_steps", s.history().undoCount(), s.history().redoCount()), 0);
        });
        r.compute(cat, "history_preview", c -> preview(c, ed));
        r.register(cat, "history_clear", c -> {
            c.session().history().clear();
            ed.sync().history(c.player(), c.session());
            c.reply().ok(Tr.t("history.history_cleared"), 0);
        });
        r.compute(cat, "animated_rebuild", c -> animatedRebuild(c, ed));
    }

    /**
     * What undoing entries 1..index would touch: bounds plus a voxel mask (base64) of every changed
     * block, so the client can outline it before the user commits to the undo.
     */
    private static void preview(Ctx c, Editor ed) {
        int index = Math.max(1, c.args().integer("index", 1));
        PlayerSession s = c.session();
        List<ChangeSet> sets = new ArrayList<>();
        for (int i = 1; i <= index; i++) {
            ChangeSet set = s.history().undoAt(i);
            if (set == null) {
                break;
            }
            sets.add(set);
        }
        if (sets.isEmpty()) {
            ed.sync().listing(c.player(), "history_preview", List.of());
            c.reply().fail(Tr.t("history.no_such_history_entry"));
            return;
        }
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        long blocks = 0, furniture = 0, extras = 0;
        for (ChangeSet set : sets) {
            for (ChangeSet.Change ch : set.changes()) {
                BlockPos p = BlockPos.unpack(ch.pos());
                minX = Math.min(minX, p.x());
                minY = Math.min(minY, p.y());
                minZ = Math.min(minZ, p.z());
                maxX = Math.max(maxX, p.x());
                maxY = Math.max(maxY, p.y());
                maxZ = Math.max(maxZ, p.z());
            }
            blocks += set.changes().size();
            furniture += set.furniture().size();
            extras += set.extras().size();
        }
        Map<String, String> row = new java.util.HashMap<>();
        row.put("label", sets.getLast().label());
        row.put("index", Integer.toString(sets.size()));
        row.put("blocks", Long.toString(blocks));
        row.put("furniture", Long.toString(furniture));
        row.put("extras", Long.toString(extras));
        row.put("world", sets.getFirst().world().toString());
        if (blocks > 0) {
            dev.seraphicness.linkbuilder.common.math.Box box = new dev.seraphicness.linkbuilder.common.math.Box(
                    new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ));
            row.put("min", minX + "," + minY + "," + minZ);
            row.put("max", maxX + "," + maxY + "," + maxZ);
            if (box.volume() <= 2_000_000) {
                dev.seraphicness.linkbuilder.common.voxel.VoxelSet v = new dev.seraphicness.linkbuilder.common.voxel.VoxelSet(box);
                for (ChangeSet set : sets) {
                    for (ChangeSet.Change ch : set.changes()) {
                        BlockPos p = BlockPos.unpack(ch.pos());
                        v.add(p.x(), p.y(), p.z());
                    }
                }
                row.put("cells", java.util.Base64.getEncoder().encodeToString(v.toBytes()));
            }
        }
        ed.sync().listing(c.player(), "history_preview", List.of(row));
        c.reply().ok(Tr.t("history.preview_steps_blocks", sets.size(), blocks, (furniture > 0 ? Tr.t("history.furniture", furniture) : ""), (extras > 0 ? Tr.t("history.other", extras) : "")), 0);
    }

    /** Replays {@code count} entries one after another. */
    private static void replay(Ctx c, Editor ed, boolean undo, int count) {
        if (undo && REBUILDING.contains(c.player().getUniqueId())) {
            ed.runner().cancel(c.player().getUniqueId());
            c.reply().ok(Tr.t("history.animated_rebuild_finished"), 0);
            return;
        }
        ed.busyCheck(c.player());
        step(c, ed, undo, count, 0, 0);
    }

    private static void step(Ctx c, Editor ed, boolean undo, int remaining, int doneSteps, long affected) {
        PlayerSession s = c.session();
        ChangeSet set = undo ? s.history().popUndo() : s.history().popRedo();
        if (set == null) {
            if (doneSteps == 0) {
                c.reply().fail(undo ? Tr.t("history.nothing_to_undo") : Tr.t("history.nothing_to_redo"));
            } else {
                c.reply().ok(Tr.t("history.steps", (undo ? Tr.t("history.undone_steps") : Tr.t("history.redone_steps")), doneSteps), affected);
            }
            return;
        }
        World world = Bukkit.getWorld(set.world());
        if (world == null) {
            if (undo) {
                s.history().pushRedo(set);
            } else {
                s.history().pushUndoKeepRedo(set);
            }
            c.reply().fail(Tr.t("history.that_world_is_not_loaded"));
            return;
        }
        s.setLastStroke(null);
        ed.runner().submit(c.player().getUniqueId(), new ReplayJob(world, set, undo, ed.codec(), err -> {
            if (undo) {
                s.history().pushRedo(set);
            } else {
                s.history().pushUndoKeepRedo(set);
            }
            ed.sync().history(c.player(), s);
            if (err != null) {
                c.reply().fail(Tr.t("history.error_during", (undo ? Tr.t("history.undo") : Tr.t("history.redo")), err.getMessage()));
            } else if (remaining > 1) {
                step(c, ed, undo, remaining - 1, doneSteps + 1, affected + set.affected());
            } else if (doneSteps == 0) {
                c.reply().ok((undo ? Tr.t("history.undone") : Tr.t("history.redone")) + set.label(), set.affected());
            } else {
                c.reply().ok(Tr.t("history.steps", (undo ? Tr.t("history.undone_steps") : Tr.t("history.redone_steps")), (doneSteps + 1)), affected + set.affected());
            }
        }));
    }

    /** Players whose rebuild runs: undo ends it. Main thread. */
    private static final java.util.Set<java.util.UUID> REBUILDING = new java.util.HashSet<>();

    /**
     * Clears the selection and builds it again block by block, from its middle or from the structure blocks in it, spreading to
     * neighbours. Delays in seconds: {@code start}, {@code same}, {@code different}, {@code air_delay}, {@code random_delay}, all at most {@code max},
     * times {@code horizontal} or {@code vertical_delay}. With {@code speed} instead: from the bottom up, that many blocks per tick.
     * The end state equals the start state, so nothing is recorded.
     */
    private static void animatedRebuild(Ctx c, Editor ed) {
        var reg = ed.selection(c.session());
        var a = c.args();
        ed.checkVolume(c.player(), reg.bounds().volume());
        ed.busyCheck(c.player());
        World w = c.world();
        var view = c.view();
        view.preload(reg.bounds());
        // Block entities (chests, signs…) stay in place: clearing them would lose their contents.
        Map<Long, BlockData> data = new java.util.HashMap<>();
        List<BlockPos> origins = new ArrayList<>();
        int solid = 0;
        for (long packed : reg.packedPositions()) {
            BlockPos p = BlockPos.unpack(packed);
            BlockData d = view.data(p.x(), p.y(), p.z());
            if (d.getMaterial() == org.bukkit.Material.STRUCTURE_BLOCK) {
                origins.add(p);
            }
            if (!view.hasBlockEntity(p.x(), p.y(), p.z())) {
                data.put(packed, d);
                solid += d.getMaterial().isAir() ? 0 : 1;
            }
        }
        if (solid == 0) {
            c.reply().fail(Tr.t("history.the_area_is_empty"));
            return;
        }
        Map<Long, Double> time = new java.util.LinkedHashMap<>();
        if (a.has("speed")) {
            int perTick = Math.max(1, a.integer("speed", 40)), n = 0;
            for (long k : data.entrySet().stream().filter(e -> !e.getValue().getMaterial().isAir()).map(Map.Entry::getKey)
                    .sorted(java.util.Comparator.<Long>comparingInt(k -> BlockPos.unpack(k).y()).thenComparingLong(k -> k)).toList()) {
                time.put(k, (double) (n++ / perTick));
            }
        } else {
            spread(a, data, origins.isEmpty() ? nearest(data, ed.centre(c, reg)) : origins, new java.util.Random(Editor.seed(c)), time);
        }
        long[] blocks = time.keySet().stream().mapToLong(Long::longValue).toArray();
        double[] ticks = time.values().stream().mapToDouble(Double::doubleValue).toArray();
        java.util.UUID owner = c.player().getUniqueId();
        StepJob.Visitor put = (i, x, y, z) -> ed.codec().write(w.getBlockAt(x, y, z), data.get(blocks[i]), null);
        ed.main(() -> {
            TimedJob[] rebuild = new TimedJob[1];
            rebuild[0] = new TimedJob(blocks, ticks, put, err -> {
                // Interrupted (undo, quit, server stop): put the rest back at once.
                for (int i = rebuild[0].index(); i < blocks.length; i++) {
                    BlockPos p = BlockPos.unpack(blocks[i]);
                    put.visit(i, p.x(), p.y(), p.z());
                }
                REBUILDING.remove(owner);
                if (err == null) {
                    c.reply().ok(Tr.t("history.animated_rebuild_finished"), blocks.length);
                }
            });
            REBUILDING.add(owner);
            ed.runner().submit(owner, new StepJob(w, blocks, 0, (i, x, y, z) -> w.getBlockAt(x, y, z).setBlockData(BlockCodec.AIR, false), err -> {
            }));
            ed.runner().submit(owner, rebuild[0]);
        });
    }

    private static List<BlockPos> nearest(Map<Long, BlockData> data, BlockPos to) {
        return List.of(BlockPos.unpack(data.keySet().stream().min(java.util.Comparator.comparingDouble(k -> BlockPos.unpack(k).distanceSq(to))).orElseThrow()));
    }

    /** When each block comes, in ticks, in that order: every neighbour some time after the block it is reached from. */
    private static void spread(dev.seraphicness.linkbuilder.common.action.ActionArgs a, Map<Long, BlockData> data, List<BlockPos> origins, java.util.Random rnd,
                               Map<Long, Double> time) {
        double max = Math.max(0, a.decimal("max", 1)) * 20, same = a.decimal("same", 0.05) * 20, other = a.decimal("different", 0.1) * 20, air = a.decimal("air_delay", 0.1) * 20,
                random = a.decimal("random_delay", 0.05) * 20, horizontal = a.decimal("horizontal", 1), vertical = a.decimal("vertical_delay", 1);
        double start = Math.max(0, a.decimal("start", 1)) * 20;
        record Step(long at, double time) {
        }
        var queue = new java.util.PriorityQueue<Step>(java.util.Comparator.comparingDouble(Step::time));
        origins.forEach(p -> queue.add(new Step(p.pack(), start)));
        java.util.Set<Long> done = new java.util.HashSet<>();
        java.util.TreeSet<Long> left = new java.util.TreeSet<>(data.keySet());
        while (!queue.isEmpty()) {
            Step s = queue.poll();
            if (done.add(s.at)) {
                left.remove(s.at);
                BlockPos p = BlockPos.unpack(s.at);
                BlockData d = data.get(s.at);
                if (d != null && !d.getMaterial().isAir()) {
                    time.put(s.at, s.time);
                }
                for (int[] f : Snapshot.FACES) {
                    BlockPos q = p.offset(f[0], f[1], f[2]);
                    BlockData n = data.get(q.pack());
                    if (n != null && !done.contains(q.pack())) {
                        double wait = n.getMaterial().isAir() ? air : d != null && d.getMaterial() == n.getMaterial() ? same : other;
                        queue.add(new Step(q.pack(), s.time + Math.clamp((wait + rnd.nextDouble() * random) * (f[1] == 0 ? horizontal : vertical), 0, max)));
                    }
                }
            }
            if (queue.isEmpty() && !left.isEmpty()) { // selections of several parts
                queue.add(new Step(left.first(), s.time));
            }
        }
    }
}
