package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.edit.FurnitureOp;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.StepJob;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.Biomes;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;

import java.util.ArrayDeque;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Bulk operations on the selection (or a brush stamp): fills, replace, hollow, fluids, gravity… */
public final class OperationsModule {

    private OperationsModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "operations";
        r.compute(cat, "set", c -> {
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            ed.region(c, Tr.t("operations.fill"), (x, y, z, cur) -> fill.at(x, y, z));
        });
        r.compute(cat, "replace", c -> {
            Editor.BoundMask from = ed.mask(c, c.args().require("from"));
            Editor.Fill fill = ed.fill(c, c.args().require("to"));
            ed.region(c, Tr.t("operations.replace"), (x, y, z, cur) -> from.test(x, y, z) ? fill.at(x, y, z) : null);
        });
        r.compute(cat, "type_replace", c -> typeReplace(c, ed));
        r.compute(cat, "convert", c -> convert(c, ed));
        r.compute(cat, "walls", c -> {
            Box box = ed.target(c).bounds();
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            ed.region(c, Tr.t("operations.fill_walls"), (x, y, z, cur) -> box.isWall(x, z) ? fill.at(x, y, z) : null);
        });
        r.compute(cat, "outline", c -> {
            Region reg = ed.target(c);
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            var vox = reg.isBox() ? null : reg.cells();
            Box box = reg.bounds();
            ed.region(c, Tr.t("operations.fill_outline"), (x, y, z, cur) ->
                    (vox == null ? box.isFace(x, y, z) : vox.isSurface(x, y, z)) ? fill.at(x, y, z) : null);
        });
        r.compute(cat, "fill_top", c -> {
            Box box = ed.target(c).bounds();
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            ed.region(c, Tr.t("operations.fill_top"), (x, y, z, cur) -> y == box.max().y() ? fill.at(x, y, z) : null);
        });
        r.compute(cat, "fill_bottom", c -> {
            Box box = ed.target(c).bounds();
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            ed.region(c, Tr.t("operations.fill_bottom"), (x, y, z, cur) -> y == box.min().y() ? fill.at(x, y, z) : null);
        });
        r.compute(cat, "fill_air", c -> {
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            ed.region(c, Tr.t("operations.fill_air"), (x, y, z, cur) -> cur.getMaterial().isAir() ? fill.at(x, y, z) : null);
        });
        r.compute(cat, "fill_nearest", c -> fillNearest(c, ed));
        r.compute(cat, "fill_gaps", c -> fillGaps(c, ed));
        r.compute(cat, "fill_unreachable", c -> fillUnreachable(c, ed));
        r.compute(cat, "hollow", c -> {
            Region reg = ed.target(c);
            int t = Math.max(1, c.args().integer("thickness", 1));
            var inner = reg.asVoxels().erode(t);
            if (inner.isEmpty()) {
                throw new IllegalArgumentException(Tr.t("operations.the_area_is_too_small_to", t));
            }
            Editor.Fill fill = ed.fill(c, c.args().string("pattern", "minecraft:air"));
            ed.region(c, Tr.t("operations.hollow"), (x, y, z, cur) -> inner.contains(x, y, z) ? fill.at(x, y, z) : null);
        });
        r.compute(cat, "drain", c -> ed.region(c, Tr.t("operations.remove_fluids"), (x, y, z, cur) -> {
            Material m = cur.getMaterial();
            if (m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN) {
                return Target.of(BlockCodec.AIR);
            }
            if (cur instanceof Waterlogged w && w.isWaterlogged()) {
                Waterlogged dry = (Waterlogged) w.clone();
                dry.setWaterlogged(false);
                return Target.of(dry);
            }
            return null;
        }));
        r.compute(cat, "waterlog", c -> {
            boolean value = c.args().bool("value", true);
            ed.region(c, value ? Tr.t("operations.waterlog") : Tr.t("operations.remove_waterlogging"), (x, y, z, cur) -> {
                if (cur instanceof Waterlogged w && w.isWaterlogged() != value) {
                    Waterlogged d = (Waterlogged) w.clone();
                    d.setWaterlogged(value);
                    return Target.of(d);
                }
                return null;
            });
        });
        r.compute(cat, "clear", c -> {
            Region reg = ed.target(c);
            List<FurnitureOp> furniture = c.args().bool("furniture", true) ? ed.removeFurnitureOps(c.world(), reg) : List.of();
            Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
            ed.apply(c, Tr.t("operations.clear"), Plans.region(reg, (x, y, z, cur) -> mask.test(x, y, z) ? Target.of(BlockCodec.AIR) : null), furniture);
        });
        r.compute(cat, "gravity", c -> gravity(c, ed));
        r.register(cat, "trigger_updates", c -> triggerUpdates(c, ed, false));
        r.register(cat, "trigger_updates_tick", c -> triggerUpdates(c, ed, true));
        r.compute(cat, "set_biome", c -> setBiome(c, ed));
        r.register(cat, "analyze", c -> analyze(c, ed));
        r.register(cat, "read_blocks", c -> readBlocks(c, ed));
        r.register(cat, "place_block", c -> {
            BlockPos p = requirePos(c);
            BlockData data = ed.codec().decode(c.args().require("block"));
            if (c.args().bool("auto", false)) {
                // As the game would place it: facing, half and axis from the look and the clicked face.
                var a = c.args();
                BlockData placed = dev.seraphicness.linkbuilder.paper.world.HeldBlock.oriented(ed, c.player(), c.world(), a.require("block"), p,
                        dev.seraphicness.linkbuilder.common.math.Direction.byId(a.string("face", "up")), a.decimal("hx", 0.5), a.decimal("hy", 0), a.decimal("hz", 0.5),
                        (float) a.decimal("yaw", c.player().getLocation().getYaw()), (float) a.decimal("pitch", c.player().getLocation().getPitch()));
                if (placed != null) {
                    data = placed;
                }
            }
            // Symmetry copies arrive with the mirror/turn that maps the original onto them.
            dev.seraphicness.linkbuilder.common.math.Transform t = new dev.seraphicness.linkbuilder.common.math.Transform(
                    c.args().integer("turns", 0), c.args().bool("mirror_x", false), c.args().bool("mirror_z", false));
            if (!t.isIdentity()) {
                data = ed.codec().new TransformCache(t).apply(data);
            }
            if (c.args().bool("mirror_y", false)) {
                data = ClipboardModule.flipVertical(data);
            }
            Plans.MapPlan plan = new Plans.MapPlan();
            plan.put(p, Target.of(data));
            ed.apply(c, Tr.t("operations.place_block"), plan, List.of());
        });
        r.register(cat, "break_block", c -> {
            BlockPos p = requirePos(c);
            Plans.MapPlan plan = new Plans.MapPlan();
            plan.put(p, Target.of(BlockCodec.AIR));
            ed.apply(c, Tr.t("operations.break_block"), plan, List.of());
        });
        r.register(cat, "set_state", c -> {
            BlockPos p = requirePos(c);
            BlockData data = ed.codec().decode(c.args().require("block"));
            Plans.MapPlan plan = new Plans.MapPlan();
            plan.put(p, Target.of(data));
            ed.apply(c, Tr.t("operations.change_block_state"), plan, List.of());
        });
        r.compute(cat, "modify", c -> modify(c, ed));
        r.register(cat, "tinker", c -> tinker(c, ed));
        r.register(cat, "furniture_place", c -> furniturePlace(c, ed));
        r.compute(cat, "furniture_remove", c -> {
            List<FurnitureOp> ops = ed.removeFurnitureOps(c.world(), ed.target(c));
            if (ops.isEmpty()) {
                c.reply().fail(Tr.t("operations.there_is_no_furniture_in_the"));
                return;
            }
            ed.apply(c, Tr.t("operations.remove_furniture"), new Plans.MapPlan(), ops);
        });
    }

    static BlockPos requirePos(Ctx c) {
        BlockPos p = c.args().blockPos(null);
        if (p == null) {
            throw new IllegalArgumentException(Tr.t("command.coordinates_x_y_z_required"));
        }
        return p;
    }

    // ------------------------------------------------------------------

    /** Swaps a word in block ids (oak→spruce, stone→deepslate…) keeping every property. */
    /** One block of {@code from}: its id and only the properties written there. */
    private record Wanted(String id, Map<String, String> props, BlockData data) {
        boolean is(BlockStateString cur) {
            return cur.id().equals(id) && props.entrySet().stream().allMatch(e -> e.getValue().equals(cur.properties().get(e.getKey())));
        }
    }

    /**
     * Several blocks into others in one edit: {@code pairs} is {@code from>to;from>to}, {@code from} blocks separated by commas,
     * {@code to} a pattern. With {@code shape} the stairs, slabs, walls and the like of a {@code from} block take the same shape
     * of the new one; {@code props} keeps facing, half and the like.
     */
    private static void convert(Ctx c, Editor ed) {
        BlockCodec codec = ed.codec();
        boolean shape = c.args().bool("shape", true), props = c.args().bool("props", true);
        List<List<Wanted>> froms = new ArrayList<>();
        List<Editor.Fill> tos = new ArrayList<>();
        for (String pair : c.args().require("pairs").split(";")) {
            int arrow = pair.indexOf('>');
            if (pair.isBlank()) {
                continue;
            }
            if (arrow < 0 || pair.substring(0, arrow).isBlank() || pair.substring(arrow + 1).isBlank()) {
                throw new IllegalArgumentException(Tr.t("operations.convert_bad_pair", pair.trim()));
            }
            List<Wanted> from = new ArrayList<>();
            for (var e : dev.seraphicness.linkbuilder.common.pattern.Pattern.parse(pair.substring(0, arrow).trim()).entries()) {
                BlockStateString written = BlockStateString.parse(e.state());
                BlockData d = codec.decode(written.id());
                from.add(new Wanted(BlockStateString.parse(codec.encode(d)).id(), written.properties(), d));
            }
            froms.add(from);
            tos.add(ed.fill(c, pair.substring(arrow + 1).trim()));
        }
        if (froms.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("operations.convert_none"));
        }
        // Which pair a state belongs to, and whether only through its shape: -1 none, i pair i, -2-i pair i by shape.
        Map<BlockData, Integer> which = new java.util.concurrent.ConcurrentHashMap<>();
        Map<List<BlockData>, BlockData> made = new java.util.concurrent.ConcurrentHashMap<>();
        ed.region(c, Tr.t("operations.convert"), (x, y, z, cur) -> {
            int k = which.computeIfAbsent(cur, d -> {
                BlockStateString now = BlockStateString.parse(codec.encode(d));
                for (int i = 0; i < froms.size(); i++) {
                    for (Wanted w : froms.get(i)) {
                        if (w.is(now)) {
                            return i;
                        }
                    }
                }
                if (shape) {
                    for (int i = 0; i < froms.size(); i++) {
                        for (Wanted w : froms.get(i)) {
                            BlockData v = dev.seraphicness.linkbuilder.paper.world.HeldBlock.variant(codec, d, w.data());
                            if (v != null && v.getMaterial() == d.getMaterial() && BlockStateString.parse(codec.encode(v)).id().equals(now.id())) {
                                return -2 - i;
                            }
                        }
                    }
                }
                return -1;
            });
            if (k == -1) {
                return null;
            }
            boolean byShape = k < -1;
            Target picked = tos.get(byShape ? -2 - k : k).at(x, y, z);
            if (picked == null || picked.tile() != null && !byShape) {
                return picked;
            }
            BlockData out = made.computeIfAbsent(List.of(cur, picked.data()), key -> {
                BlockData d = byShape ? dev.seraphicness.linkbuilder.paper.world.HeldBlock.variant(codec, cur, picked.data()) : picked.data();
                if (d == null) {
                    return cur;
                }
                return props ? dev.seraphicness.linkbuilder.paper.world.HeldBlock.inherit(codec, d, cur) : d;
            });
            return out.equals(cur) ? null : Target.of(out);
        });
    }

    private static void typeReplace(Ctx c, Editor ed) {
        String from = c.args().require("from").toLowerCase();
        String to = c.args().require("to").toLowerCase();
        Map<BlockData, BlockData> cache = new java.util.concurrent.ConcurrentHashMap<>();
        ed.region(c, Tr.t("operations.replace_material"), (x, y, z, cur) -> {
            BlockData out = cache.computeIfAbsent(cur, d -> {
                BlockStateString s = BlockStateString.parse(ed.codec().encode(d));
                if (!s.id().contains(from)) {
                    return d;
                }
                BlockStateString swapped = new BlockStateString(s.id().replace(from, to), s.properties());
                try {
                    return ed.codec().decode(swapped.toString());
                } catch (IllegalArgumentException e) {
                    try {
                        return ed.codec().decode(swapped.id());
                    } catch (IllegalArgumentException e2) {
                        return d;
                    }
                }
            });
            return out.equals(cur) ? null : Target.of(out);
        });
    }

    /** Air cells take the block of the nearest non-air cell (BFS from all solids in the region). */
    private static void fillNearest(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        ed.checkVolume(c.player(), reg.volume());
        WorldView w = c.view();
        Map<Long, BlockData> nearest = new HashMap<>();
        ArrayDeque<long[]> queue = new ArrayDeque<>();
        Box b = reg.bounds().expand(1, 1, 1);
        for (BlockPos p : b) {
            BlockData d = w.data(p.x(), p.y(), p.z());
            if (!d.getMaterial().isAir()) {
                nearest.put(p.pack(), d);
                queue.add(new long[] { p.pack() });
            }
        }
        int[][] dirs = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
        while (!queue.isEmpty()) {
            long cur = queue.poll()[0];
            BlockPos p = BlockPos.unpack(cur);
            for (int[] d : dirs) {
                BlockPos n = p.offset(d[0], d[1], d[2]);
                if (reg.contains(n.x(), n.y(), n.z()) && !nearest.containsKey(n.pack())) {
                    nearest.put(n.pack(), nearest.get(cur));
                    queue.add(new long[] { n.pack() });
                }
            }
        }
        ed.region(c, Tr.t("operations.fill_with_nearest_block"), (x, y, z, cur) -> {
            if (!cur.getMaterial().isAir()) {
                return null;
            }
            BlockData d = nearest.get(new BlockPos(x, y, z).pack());
            return d == null ? null : Target.of(d);
        });
    }

    /** Fills air cells enclosed on at least 4 of 6 sides, repeated a few passes. */
    private static void fillGaps(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        ed.checkVolume(c.player(), reg.volume());
        WorldView w = c.view();
        int passes = Math.clamp(c.args().integer("passes", 2), 1, 8);
        int need = Math.clamp(c.args().integer("sides", 4), 3, 6);
        Map<Long, BlockData> filled = new HashMap<>();
        java.util.function.Function<BlockPos, BlockData> at = p -> {
            BlockData f = filled.get(p.pack());
            return f != null ? f : w.data(p.x(), p.y(), p.z());
        };
        int[][] dirs = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
        for (int pass = 0; pass < passes; pass++) {
            Map<Long, BlockData> add = new HashMap<>();
            for (long packed : reg.packedPositions()) {
                BlockPos p = BlockPos.unpack(packed);
                if (!at.apply(p).getMaterial().isAir()) {
                    continue;
                }
                int solid = 0;
                Map<BlockData, Integer> votes = new HashMap<>();
                for (int[] d : dirs) {
                    BlockData n = at.apply(p.offset(d[0], d[1], d[2]));
                    if (!n.getMaterial().isAir()) {
                        solid++;
                        votes.merge(n, 1, Integer::sum);
                    }
                }
                if (solid >= need) {
                    add.put(packed, votes.entrySet().stream().max(Map.Entry.comparingByValue()).get().getKey());
                }
            }
            filled.putAll(add);
        }
        Plans.MapPlan plan = new Plans.MapPlan();
        filled.forEach((k, v) -> plan.put(BlockPos.unpack(k), Target.of(v)));
        ed.apply(c, Tr.t("operations.fill_gaps"), plan, List.of());
    }

    /** Air not reachable from the region's boundary (sealed cavities) gets the pattern. */
    private static void fillUnreachable(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        Box box = reg.bounds();
        ed.checkVolume(c.player(), box.volume());
        WorldView w = c.view();
        Editor.Fill fill = ed.fill(c, c.args().string("pattern", "minecraft:stone"));
        java.util.Set<Long> reached = new java.util.HashSet<>();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        for (BlockPos p : box) {
            if (box.isFace(p.x(), p.y(), p.z()) && w.isAir(p.x(), p.y(), p.z())) {
                reached.add(p.pack());
                q.add(p);
            }
        }
        int[][] dirs = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
        while (!q.isEmpty()) {
            BlockPos p = q.poll();
            for (int[] d : dirs) {
                BlockPos n = p.offset(d[0], d[1], d[2]);
                if (box.contains(n) && !reached.contains(n.pack()) && w.isAir(n.x(), n.y(), n.z())) {
                    reached.add(n.pack());
                    q.add(n);
                }
            }
        }
        ed.region(c, Tr.t("operations.fill_enclosed_space"), (x, y, z, cur) ->
                cur.getMaterial().isAir() && !reached.contains(new BlockPos(x, y, z).pack()) ? fill.at(x, y, z) : null);
    }

    /** Compacts every column of the region downwards, like sand. */
    private static void gravity(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        Box b = reg.bounds();
        ed.checkVolume(c.player(), b.volume());
        WorldView w = c.view();
        Plans.MapPlan plan = new Plans.MapPlan();
        for (int x = b.min().x(); x <= b.max().x(); x++) {
            for (int z = b.min().z(); z <= b.max().z(); z++) {
                List<BlockData> column = new ArrayList<>();
                List<Integer> ys = new ArrayList<>();
                for (int y = b.min().y(); y <= b.max().y(); y++) {
                    if (!reg.contains(x, y, z)) {
                        continue;
                    }
                    ys.add(y);
                    BlockData d = w.data(x, y, z);
                    if (!d.getMaterial().isAir() && !(d.getMaterial() == Material.WATER || d.getMaterial() == Material.LAVA)) {
                        column.add(d);
                    }
                }
                for (int i = 0; i < ys.size(); i++) {
                    plan.put(new BlockPos(x, ys.get(i), z), Target.of(i < column.size() ? column.get(i) : BlockCodec.AIR));
                }
            }
        }
        ed.apply(c, Tr.t("operations.gravity"), plan, List.of());
    }

    /** Re-applies physics to every block (optionally a scheduled + random tick). Not recorded. */
    private static void triggerUpdates(Ctx c, Editor ed, boolean tick) {
        Region reg = ed.target(c);
        ed.checkVolume(c.player(), reg.volume());
        ed.busyCheck(c.player());
        World w = c.world();
        ed.async(c, () -> {
            c.view().preload(reg.bounds());
            return java.util.Arrays.stream(reg.packedPositions()).parallel().filter(packed -> {
                BlockPos p = BlockPos.unpack(packed);
                return !c.view().isAir(p.x(), p.y(), p.z());
            }).toArray();
        }, cells -> ed.runner().submit(c.player().getUniqueId(), new StepJob(w, cells, 0, (i, x, y, z) -> {
            Block b = w.getBlockAt(x, y, z);
            b.getState().update(true, true);
            if (tick) {
                b.tick();
                b.randomTick();
                if (b.isLiquid()) {
                    b.fluidTick();
                }
            }
        }, err -> {
            if (err != null) {
                c.reply().fail(Tr.t("operations.block_update_failed", err.getMessage()));
            } else {
                c.reply().ok(Tr.t("operations.block_updates", tick ? Tr.t("operations.tick") : "", cells.length), cells.length);
            }
        })));
    }

    private static void setBiome(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        if (c.args().bool("vertical", false)) {
            Box b = reg.bounds();
            java.util.Set<Long> columns = new java.util.HashSet<>();
            for (long packed : reg.packedPositions()) {
                BlockPos p = BlockPos.unpack(packed);
                columns.add(new BlockPos(p.x(), 0, p.z()).pack());
            }
            dev.seraphicness.linkbuilder.common.voxel.VoxelSet all = new dev.seraphicness.linkbuilder.common.voxel.VoxelSet(
                    new Box(new BlockPos(b.min().x(), c.view().minY(), b.min().z()), new BlockPos(b.max().x(), c.view().maxY() - 1, b.max().z())));
            for (long packed : columns) {
                BlockPos p = BlockPos.unpack(packed);
                for (int y = c.view().minY(); y < c.view().maxY(); y += 4) {
                    all.add(p.x(), y, p.z());
                }
            }
            reg = Region.of(all);
        }
        ed.checkVolume(c.player(), reg.bounds().volume());
        Biome biome = Biomes.parse(c.args().require("biome"));
        c.view().preload(reg.bounds());
        biome(c, ed, biome.getKey().getKey(), Biomes.cells(c.view(), reg), i -> biome);
    }

    static void biome(Ctx c, Editor ed, String name, List<int[]> cells, java.util.function.IntFunction<Biome> to) {
        ChangeSet.Extra change = Biomes.change(c.world(), cells, to);
        ed.main(() -> ed.guard(c, () -> {
            change.redo();
            ed.recordExtra(c, Tr.t("operations.biome", name), change);
            c.reply().ok(Tr.t("operations.biome_changed_cells", name, cells.size()), cells.size());
        }));
    }

    /** At most this many cells are read at once: the answer must fit in one packet. */
    private static final int READ_MAX = 65_536;

    /**
     * Every block of {@code area=x1,y1,z1,x2,y2,z2} (or the selection's bounds) as the server has it, CraftEngine states included:
     * listing {@code blocks} with {@code min}, {@code size}, {@code palette} (states separated by newlines), {@code data}
     * (base64 of one varint palette index per cell, x fastest, then z, then y) and {@code furniture}.
     */
    private static void readBlocks(Ctx c, Editor ed) {
        Box box = ed.target(c).bounds();
        if (box.volume() > READ_MAX) {
            throw new IllegalArgumentException(Tr.t("operations.read_too_large", box.volume(), READ_MAX));
        }
        ed.read(c, box, box.min(), true, false, (wc, clip) -> {
            Map<String, Integer> ids = new java.util.LinkedHashMap<>();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            for (int y = 0; y < box.sizeY(); y++) {
                for (int z = 0; z < box.sizeZ(); z++) {
                    for (int x = 0; x < box.sizeX(); x++) {
                        BlockData d = clip.block(clip.index(x, y, z));
                        int id = ids.computeIfAbsent(d == null ? "minecraft:air" : ed.codec().encode(d), k -> ids.size());
                        while (id >= 0x80) {
                            out.write(id & 0x7F | 0x80);
                            id >>>= 7;
                        }
                        out.write(id);
                    }
                }
            }
            String furniture = clip.furniture().stream().map(f -> String.format(java.util.Locale.ROOT, "%s@%.2f,%.2f,%.2f,%.1f", f.id(),
                    f.x() + box.min().x(), f.y() + box.min().y(), f.z() + box.min().z(), f.yaw())).collect(Collectors.joining(";"));
            ed.sync().listing(c.player(), "blocks", List.of(Map.of("min", box.min().x() + "," + box.min().y() + "," + box.min().z(),
                    "size", box.sizeX() + "," + box.sizeY() + "," + box.sizeZ(), "palette", String.join("\n", ids.keySet()),
                    "data", java.util.Base64.getEncoder().encodeToString(out.toByteArray()), "furniture", furniture)));
            wc.reply().ok(Tr.t("operations.read_blocks", box.volume(), ids.size()), 0);
        });
    }

    private static void analyze(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        Box box = reg.bounds();
        ed.read(c, box, box.min(), true, false, (wc, clip) -> {
            Map<String, Integer> counts = new HashMap<>();
            int total = 0;
            for (int i = 0; i < clip.volume(); i++) {
                BlockPos rel = clip.relative(i);
                BlockPos wp = box.min().offset(rel);
                if (!reg.contains(wp.x(), wp.y(), wp.z())) {
                    continue;
                }
                BlockData d = clip.block(i);
                if (d == null || d.getMaterial().isAir()) {
                    continue;
                }
                total++;
                String text = ed.codec().encode(d);
                int br = text.indexOf('[');
                counts.merge(br < 0 ? text : text.substring(0, br), 1, Integer::sum);
            }
            for (FurnitureSnapshot f : clip.furniture()) {
                counts.merge(Tr.t("operations.furniture", f.id()), 1, Integer::sum);
            }
            List<Map<String, String>> rows = new ArrayList<>();
            counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                    .forEach(e -> rows.add(Map.of("id", e.getKey(), "count", Integer.toString(e.getValue()))));
            ed.sync().listing(c.player(), "analyze", rows);
            String top = rows.stream().limit(15).map(m -> String.format("%,d × %s", Integer.parseInt(m.get("count")), m.get("id")))
                    .collect(Collectors.joining("\n"));
            wc.reply().ok(Tr.t("operations.analysis_blocks_types", total, counts.size()) + top, total);
        });
    }

    /** Sets listed properties on every block that has them: {@code props=waterlogged=true;facing=north}. */
    private static void modify(Ctx c, Editor ed) {
        Map<String, String> props = new HashMap<>();
        for (String kv : c.args().require("props").split("[;,]")) {
            int eq = kv.indexOf('=');
            if (eq > 0) {
                props.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
            }
        }
        Map<BlockData, BlockData> cache = new java.util.concurrent.ConcurrentHashMap<>();
        ed.region(c, Tr.t("operations.edit_block_states"), (x, y, z, cur) -> {
            BlockData out = cache.computeIfAbsent(cur, d -> {
                BlockStateString s = BlockStateString.parse(ed.codec().encode(d));
                Map<String, String> p = new java.util.LinkedHashMap<>(s.properties());
                boolean changed = false;
                for (Map.Entry<String, String> e : props.entrySet()) {
                    if (p.containsKey(e.getKey()) && !p.get(e.getKey()).equals(e.getValue())) {
                        p.put(e.getKey(), e.getValue());
                        changed = true;
                    }
                }
                if (!changed) {
                    return d;
                }
                try {
                    return ed.codec().decode(s.withProperties(p).toString());
                } catch (IllegalArgumentException ex) {
                    return d;
                }
            });
            return out.equals(cur) ? null : Target.of(out);
        });
    }

    /** Cycles one property of the targeted block (Axiom's Tinker). */
    private static void tinker(Ctx c, Editor ed) {
        BlockPos p = requirePos(c);
        Block b = c.world().getBlockAt(p.x(), p.y(), p.z());
        BlockStateString s = BlockStateString.parse(ed.codec().encode(b.getBlockData()));
        if (s.properties().isEmpty()) {
            throw new IllegalArgumentException(Tr.t("operations.this_block_has_no_property_to"));
        }
        String prop = c.args().string("property", s.properties().keySet().iterator().next());
        // Try successive values by asking the codec which states exist.
        List<String> candidates = candidates(prop, s.properties().get(prop));
        for (String v : candidates) {
            try {
                BlockData next = ed.codec().decode(s.with(prop, v).toString());
                Plans.MapPlan plan = new Plans.MapPlan();
                plan.put(p, Target.of(next));
                ed.apply(c, Tr.t("operations.property_changed", prop, v), plan, List.of());
                return;
            } catch (IllegalArgumentException ignored) {
                // Not a valid value for this block; try the next.
            }
        }
        throw new IllegalArgumentException(Tr.t("operations.no_other_value_found_for", prop));
    }

    private static List<String> candidates(String prop, String current) {
        List<String> order = switch (prop) {
            case "facing" -> List.of("north", "east", "south", "west", "up", "down");
            case "axis" -> List.of("x", "y", "z");
            case "half" -> List.of("bottom", "top", "lower", "upper");
            case "type" -> List.of("bottom", "top", "double", "single", "left", "right");
            case "shape" -> List.of("straight", "inner_left", "inner_right", "outer_left", "outer_right");
            default -> {
                List<String> l = new ArrayList<>();
                if (current.equals("true") || current.equals("false")) {
                    l.add(current.equals("true") ? "false" : "true");
                } else {
                    try {
                        int i = Integer.parseInt(current);
                        for (int k = 1; k <= 25; k++) {
                            l.add(Integer.toString(i + k));
                        }
                        l.add("0");
                        l.add("1");
                    } catch (NumberFormatException e) {
                        // unknown enum: nothing to cycle generically
                    }
                }
                yield l;
            }
        };
        List<String> out = new ArrayList<>();
        int idx = order.indexOf(current);
        for (int i = 1; i <= order.size(); i++) {
            String v = order.get((Math.max(idx, 0) + i) % order.size());
            if (!v.equals(current)) {
                out.add(v);
            }
        }
        return out;
    }

    private static void furniturePlace(Ctx c, Editor ed) {
        if (!ed.ce().present()) {
            throw new IllegalStateException(Tr.t("operations.craftengine_is_not_installed"));
        }
        String id = c.args().require("id");
        if (!ed.ce().isFurnitureId(id)) {
            throw new IllegalArgumentException(Tr.t("operations.unknown_furniture", id));
        }
        var loc = c.player().getLocation();
        double x = c.args().decimal("x", loc.getX()), y = c.args().decimal("y", loc.getY()), z = c.args().decimal("z", loc.getZ());
        float yaw = (float) c.args().decimal("yaw", 0);
        var placed = ed.ce().placeFurniture(c.world(), id, c.args().string("variant", ""), x, y, z, yaw);
        if (placed == null) {
            c.reply().fail(Tr.t("operations.could_not_place_the_furniture"));
            return;
        }
        var snap = ed.ce().snapshot(placed);
        var set = new dev.seraphicness.linkbuilder.paper.edit.ChangeSet(Tr.t("operations.place_furniture"), c.world().getUID());
        set.furniture().add(new FurnitureOp(FurnitureOp.Kind.ADD, snap, placed));
        c.session().history().record(set);
        ed.sync().history(c.player(), c.session());
        c.reply().ok(Tr.t("operations.furniture_placed", id), 1);
    }
}
