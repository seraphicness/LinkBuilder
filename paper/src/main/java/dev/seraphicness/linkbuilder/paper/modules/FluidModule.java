package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import org.bukkit.Material;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Fluid tools: basin flood fill and fluid balls. Placed fluid is static (no flow updates). */
public final class FluidModule {

    private FluidModule() {
    }

    private static BlockData fluid(Ctx c) {
        String f = c.args().string("fluid", "water").toLowerCase();
        return (f.contains("lava") ? Material.LAVA : Material.WATER).createBlockData();
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "fluid";
        r.compute(cat, "fluid_fill", c -> floodFill(c, ed));
        r.compute(cat, "fluid_ball", c -> ball(c, ed));
    }

    /**
     * A ball of sources whose fluid runs off over the ground: {@code fluid} water, lava or snow, {@code length} blocks to the side,
     * {@code quality} rounds of evening out, {@code fill_edges} closes corners of basins, {@code infinite} keeps the ball as sources,
     * {@code support} only runs where the ground carries it, {@code remove_loose} takes away running fluid that has no source.
     */
    private static void ball(Ctx c, Editor ed) {
        var a = c.args();
        WorldView view = c.view();
        BlockPos p = a.has("bx") ? new BlockPos(a.integer("bx", 0), a.integer("by", 0), a.integer("bz", 0)) : OperationsModule.requirePos(c);
        double rad = Math.clamp(a.decimal("radius", 3), 0, ed.settings().maxBrushRadius());
        boolean snow = a.string("fluid", "water").contains("snow");
        Material kind = snow ? Material.SNOW : fluid(c).getMaterial();
        int length = Math.clamp(a.integer("length", 0), 0, 64), quality = Math.clamp(a.integer("quality", 4), 1, 16);
        boolean edges = a.bool("fill_edges", true), infinite = a.bool("infinite", true), support = a.bool("support", false);
        boolean waterlog = a.bool("waterlog", true) && kind == Material.WATER;
        Editor.BoundMask mask = ed.mask(c, a.string("mask", ""));
        Plans.MapPlan plan = new Plans.MapPlan();
        // How full each cell is, 0 to 1; 1 falls or is a source.
        java.util.Map<Long, Double> level = new java.util.HashMap<>();
        Set<Long> source = new HashSet<>(), falling = new HashSet<>();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        var shape = ShapeGenerator.generate(new ShapeSpec(ShapeType.byId(a.string("brush_shape", "sphere")), rad, rad, rad, 0, 0, 0, 0, 0));
        int far = (int) Math.ceil(rad) + length + 1;
        view.preload(new dev.seraphicness.linkbuilder.common.math.Box(p, p).expand(far, 0, far));
        java.util.function.Predicate<BlockPos> open = o -> {
            BlockData d = view.data(o.x(), o.y(), o.z());
            return view.inWorld(o.y()) && view.isLoaded(o.x(), o.z()) && (d.isReplaceable() || d.getMaterial() == kind) && mask.test(o.x(), o.y(), o.z());
        };
        shape.forEach((x, y, z) -> {
            BlockPos o = new BlockPos(p.x() + x, p.y() + y, p.z() + z);
            if (!view.inWorld(o.y())) {
                return;
            }
            BlockData cur = view.data(o.x(), o.y(), o.z());
            if (open.test(o)) {
                level.put(o.pack(), 1.0);
                source.add(o.pack());
                q.add(o);
            } else if (waterlog && cur instanceof Waterlogged wl && !wl.isWaterlogged() && mask.test(o.x(), o.y(), o.z())) {
                Waterlogged d = (Waterlogged) wl.clone();
                d.setWaterlogged(true);
                plan.put(o, Target.of(d));
            }
        });
        long limit = Math.min(ed.settings().maxVolume(), 500_000);
        while (!q.isEmpty() && (length > 0 || snow)) {
            BlockPos o = q.poll();
            double v = level.get(o.pack());
            BlockPos under = o.offset(0, -1, 0);
            boolean wet = level.containsKey(under.pack());
            if (!wet && open.test(under) && !(support && !carries(view, under.offset(0, -1, 0)))) {
                level.put(under.pack(), 1.0);
                falling.add(under.pack());
                q.add(under);
                continue;
            }
            if (wet && !source.contains(o.pack()) || length == 0) {
                continue; // runs down instead of spreading
            }
            double next = v - 1.0 / (length + 1);
            if (next <= 1e-6) {
                continue;
            }
            for (int[] d : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
                BlockPos n = o.offset(d[0], 0, d[1]);
                if (level.getOrDefault(n.pack(), 0.0) < next - 1e-9 && open.test(n) && !(support && !carries(view, n.offset(0, -1, 0)) && !level.containsKey(n.offset(0, -1, 0).pack()))) {
                    level.put(n.pack(), next);
                    q.add(n);
                }
            }
            if (level.size() > limit) {
                throw new IllegalArgumentException(Tr.t("fluid.the_fluid_fill_exceeds_the_limit"));
            }
        }
        for (int i = 0; i < quality; i++) {
            java.util.Map<Long, Double> next = new java.util.HashMap<>();
            boolean grew = false;
            for (var e : level.entrySet()) {
                BlockPos o = BlockPos.unpack(e.getKey());
                if (source.contains(e.getKey()) || falling.contains(e.getKey())) {
                    continue;
                }
                double sum = e.getValue();
                int n = 1, walls = 0, full = 0;
                for (int[] d : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
                    BlockPos b = o.offset(d[0], 0, d[1]);
                    Double v = level.get(b.pack());
                    if (v != null) {
                        sum += v;
                        n++;
                        full += source.contains(b.pack()) ? 1 : 0;
                    } else if (!open.test(b)) {
                        walls++;
                    }
                }
                if (edges && full > 0 && full + walls >= (full >= 2 ? 2 : 4)) {
                    next.put(e.getKey(), 1.0);
                    grew = true;
                } else {
                    next.put(e.getKey(), sum / n);
                }
            }
            level.putAll(next);
            if (grew) {
                next.forEach((k, v) -> {
                    if (v >= 1) {
                        source.add(k);
                    }
                });
            }
        }
        for (var e : level.entrySet()) {
            BlockPos o = BlockPos.unpack(e.getKey());
            boolean src = source.contains(e.getKey());
            if (snow) {
                if (carries(view, o.offset(0, -1, 0)) || level.containsKey(o.offset(0, -1, 0).pack()) && src) {
                    org.bukkit.block.data.type.Snow s = (org.bukkit.block.data.type.Snow) Material.SNOW.createBlockData();
                    s.setLayers(level.containsKey(o.offset(0, 1, 0).pack()) ? 8 : Math.clamp((int) Math.ceil(e.getValue() * 8), 1, 8));
                    plan.put(o, Target.of(s));
                }
                continue;
            }
            org.bukkit.block.data.Levelled d = (org.bukkit.block.data.Levelled) kind.createBlockData();
            d.setLevel(src && infinite ? 0 : falling.contains(e.getKey()) ? 8 : Math.clamp(8 - (int) Math.ceil(e.getValue() * 8), src ? 0 : 1, 7));
            plan.put(o, Target.of(d));
        }
        if (a.bool("remove_loose", false) && !snow) {
            for (BlockPos o : new dev.seraphicness.linkbuilder.common.math.Box(p, p).expand(far, far, far)) {
                if (!plan.has(o) && view.inWorld(o.y()) && view.data(o.x(), o.y(), o.z()) instanceof org.bukkit.block.data.Levelled l
                        && l.getMaterial() == kind && l.getLevel() != 0 && mask.test(o.x(), o.y(), o.z())) {
                    plan.put(o, Target.of(dev.seraphicness.linkbuilder.paper.world.BlockCodec.AIR));
                }
            }
        }
        ed.apply(c, Tr.t("fluid.fluid_ball"), plan, List.of());
    }

    private static boolean carries(WorldView w, BlockPos p) {
        return w.inWorld(p.y()) && w.type(p.x(), p.y(), p.z()).isSolid();
    }

    /**
     * Fills the basin reachable from a point: spreads sideways and downwards through air
     * (never up), so it fills up to the start level like a poured lake. Stops at {@code radius}.
     */
    private static void floodFill(Ctx c, Editor ed) {
        BlockPos start = OperationsModule.requirePos(c);
        WorldView w = c.view();
        int radius = Math.clamp(c.args().integer("radius", 32), 1, 128);
        long limit = Math.min(ed.settings().maxVolume(), 2_000_000);
        BlockData f = fluid(c);
        boolean waterlog = c.args().bool("waterlog", true) && f.getMaterial() == Material.WATER;
        Set<Long> seen = new HashSet<>();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        Plans.MapPlan plan = new Plans.MapPlan();
        q.add(start);
        seen.add(start.pack());
        int[][] dirs = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 0, 1 }, { 0, 0, -1 }, { 0, -1, 0 } };
        while (!q.isEmpty()) {
            BlockPos p = q.poll();
            BlockData cur = w.data(p.x(), p.y(), p.z());
            if (cur.getMaterial().isAir()) {
                plan.put(p, Target.of(f));
            } else if (waterlog && cur instanceof Waterlogged wl && !wl.isWaterlogged()) {
                Waterlogged d = (Waterlogged) wl.clone();
                d.setWaterlogged(true);
                plan.put(p, Target.of(d));
                continue;
            } else if (!p.equals(start)) {
                continue;
            }
            if (plan.size() > limit) {
                throw new IllegalArgumentException(Tr.t("fluid.the_fluid_fill_exceeds_the_limit"));
            }
            for (int[] d : dirs) {
                BlockPos n = p.offset(d[0], d[1], d[2]);
                if (Math.abs(n.x() - start.x()) > radius || Math.abs(n.z() - start.z()) > radius
                        || start.y() - n.y() > radius || n.y() < w.minY() || !seen.add(n.pack())) {
                    continue;
                }
                if (!w.isLoaded(n.x(), n.z())) {
                    continue;
                }
                BlockData nd = w.data(n.x(), n.y(), n.z());
                if (nd.getMaterial().isAir() || (waterlog && nd instanceof Waterlogged)) {
                    q.add(n);
                }
            }
        }
        if (plan.size() == 0) {
            throw new IllegalArgumentException(Tr.t("fluid.there_is_no_free_space_to"));
        }
        ed.apply(c, Tr.t("fluid.fluid_fill"), plan, List.of());
    }
}
