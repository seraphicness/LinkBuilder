package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.expr.Expression;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.Biomes;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.SideWorlds;
import net.minecraft.world.level.block.state.properties.Property;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * One-click tools ({@code /tool}, the super pickaxe, the editor's quick tool), getting around
 * ({@code /up}, {@code /thru}…) and small questions ({@code //calc}, {@code /chunkinfo}).
 */
public final class ToolModule {

    private ToolModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        r.compute("tool", "tool", c -> tool(c, ed));
        r.register("camera", "navigate", c -> navigate(c, ed));
        r.compute("selection", "global_mask", c -> {
            String m = c.args().string("mask", "").trim();
            ed.mask(c, m);
            c.session().setGlobalMask(m);
            c.reply().ok(m.isEmpty() ? Tr.t("command.global_mask_cleared") : Tr.t("command.global_mask", m), 0);
        });
        r.compute("history", "edit_limit", c -> {
            long n = (long) c.args().decimal("max", -1);
            ed.setLimit(c.player(), n);
            c.reply().ok(n < 0 ? Tr.t("tool.limit_reset") : Tr.t("tool.limit_set", String.format("%,d", n)), 0);
        });
        r.compute("info", "calculate", c -> {
            double v = Expression.parse(c.args().require("expression")).eval();
            String text = v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : Double.toString(v);
            ed.sync().listing(c.player(), "calc", List.of(Map.of("id", text)));
            c.reply().ok(c.args().require("expression") + " = " + text, 0);
        });
        r.compute("info", "biome_list", c -> {
            List<String> all = Biomes.all();
            ed.sync().listing(c.player(), "biomes", all.stream().map(b -> Map.of("id", b)).toList());
            c.reply().ok(c.args().bool("quiet", false) ? "" : String.join(", ", all.stream().map(b -> b.replace("minecraft:", "")).toList()), all.size());
        });
        r.compute("info", "biome_info", c -> {
            Set<String> found = new java.util.TreeSet<>();
            if (c.args().has("x") || c.args().bool("here", false)) {
                BlockPos p = c.args().blockPos(Editor.blockPos(c.player().getLocation()));
                found.add(c.view().biome(p.x(), p.y(), p.z()));
            } else {
                var reg = ed.target(c);
                c.view().preload(reg.bounds());
                Biomes.cells(c.view(), reg).forEach(p -> found.add(c.view().biome(p[0], p[1], p[2])));
            }
            c.reply().ok(Tr.t("tool.biomes", String.join(", ", found)), found.size());
        });
        r.compute("info", "chunk_info", c -> {
            if (c.args().bool("list", false)) {
                var b = ed.selectionBox(c.session());
                List<String> all = new ArrayList<>();
                for (int x = b.min().x() >> 4; x <= b.max().x() >> 4 && all.size() < 200; x++) {
                    for (int z = b.min().z() >> 4; z <= b.max().z() >> 4 && all.size() < 200; z++) {
                        all.add(x + "," + z);
                    }
                }
                c.reply().ok(Tr.t("tool.chunks", all.size()) + "\n" + String.join("  ", all), all.size());
                return;
            }
            BlockPos p = c.args().blockPos(Editor.blockPos(c.player().getLocation()));
            int cx = p.x() >> 4, cz = p.z() >> 4;
            c.reply().ok(Tr.t("tool.chunk", cx, cz, "r." + (cx >> 5) + "." + (cz >> 5) + ".mca", SideWorlds.path(c.world()).resolve("region")), 0);
        });
        r.compute("info", "search_item", c -> {
            String q = c.args().require("query").toLowerCase(java.util.Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (PaletteEntry e : ed.ce().palette()) {
                if (e.id().contains(q)) {
                    out.add(e.id());
                }
            }
            for (Material m : Material.values()) {
                if (!m.isLegacy() && m.getKey().getKey().contains(q)) {
                    out.add(m.getKey().getKey());
                }
            }
            c.reply().ok(Tr.t("tool.found", out.size()) + "\n" + String.join(", ", out.stream().limit(60).toList()), out.size());
        });
    }

    // ---------------------------------------------------------------- tools

    private static Direction face(ActionArgs a) {
        return a.has("face") ? Direction.byId(a.require("face")) : Direction.UP;
    }

    private static boolean wood(Material m) {
        return Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m) || m == Material.MUSHROOM_STEM || m == Material.RED_MUSHROOM_BLOCK
                || m == Material.BROWN_MUSHROOM_BLOCK || m == Material.NETHER_WART_BLOCK || m == Material.WARPED_WART_BLOCK
                || m == Material.SHROOMLIGHT || m == Material.VINE || m == Material.BEE_NEST || m == Material.COCOA || m == Material.MANGROVE_ROOTS
                || m == Material.CHORUS_PLANT || m == Material.CHORUS_FLOWER;
    }

    /**
     * {@code kind}: tree, deltree, repl, cycler, floodfill, stacker, pick, build. {@code left=true}
     * is the other mouse button.
     */
    private static void tool(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        BlockPos p = OperationsModule.requirePos(c);
        boolean left = a.bool("left", false);
        int range = Math.clamp(a.integer("range", 5), 0, 128);
        BlockData here = c.view().data(p.x(), p.y(), p.z());
        Plans.MapPlan plan = new Plans.MapPlan();
        String kind = a.require("kind"), label;
        switch (kind) {
            case "tree" -> {
                WorldEditModule.plant(c, ed, p, a.string("type", "tree"));
                return;
            }
            case "deltree" -> {
                label = Tr.t("tool.remove_tree");
                if (!wood(here.getMaterial())) {
                    throw new IllegalArgumentException(Tr.t("tool.not_a_tree"));
                }
                boolean floating = a.bool("floating", false);
                for (BlockPos q : connected(c, ed, p, 24, 48, 26, x -> wood(c.view().type(x.x(), x.y(), x.z())))) {
                    Material below = c.view().type(q.x(), q.y() - 1, q.z());
                    if (floating && Tag.LOGS.isTagged(c.view().type(q.x(), q.y(), q.z())) && below.isSolid() && !wood(below)) {
                        throw new IllegalArgumentException(Tr.t("tool.tree_stands"));
                    }
                    plan.put(q, Target.of(BlockCodec.AIR));
                }
            }
            case "repl" -> {
                label = Tr.t("tool.replace_block");
                plan.put(p, ed.fill(c, a.require("pattern")).at(p.x(), p.y(), p.z()));
            }
            case "cycler" -> {
                cycle(c, ed, p, here, left);
                return;
            }
            case "floodfill" -> {
                label = Tr.t("tool.flood_fill");
                if (here.getMaterial().isAir()) {
                    throw new IllegalArgumentException(Tr.t("command.you_are_not_looking_at_a"));
                }
                String id = BlockStateString.parse(ed.codec().encode(here)).id();
                Editor.Fill fill = ed.fill(c, a.require("pattern"));
                for (BlockPos q : connected(c, ed, p, range, range, 6, same(c, ed, id))) {
                    plan.put(q, fill.at(q.x(), q.y(), q.z()));
                }
            }
            case "stacker" -> {
                label = Tr.t("clipboard.stack_x", range);
                Direction d = face(a);
                Editor.BoundMask mask = ed.mask(c, a.string("mask", "").isBlank() ? "#air" : a.string("mask", ""));
                for (int i = 1; i <= range; i++) {
                    BlockPos q = p.offset(d.dx * i, d.dy * i, d.dz * i);
                    if (!c.view().inWorld(q.y()) || !mask.test(q.x(), q.y(), q.z())) {
                        break;
                    }
                    plan.put(q, Target.of(here));
                }
            }
            case "pick" -> {
                label = Tr.t("tool.super_pickaxe");
                String id = BlockStateString.parse(ed.codec().encode(here)).id();
                Predicate<BlockPos> same = same(c, ed, id);
                switch (a.string("mode", "single")) {
                    case "area" -> {
                        for (BlockPos q : new dev.seraphicness.linkbuilder.common.math.Box(p, p).expand(range, range, range)) {
                            if (c.view().inWorld(q.y()) && same.test(q)) {
                                plan.put(q, Target.of(BlockCodec.AIR));
                            }
                        }
                    }
                    case "recursive" -> connected(c, ed, p, range, range, 6, same).forEach(q -> plan.put(q, Target.of(BlockCodec.AIR)));
                    default -> plan.put(p, Target.of(BlockCodec.AIR));
                }
            }
            case "build" -> {
                label = Tr.t("tool.long_range_build");
                Direction d = face(a);
                BlockPos q = left ? p : p.offset(d.dx, d.dy, d.dz);
                plan.put(q, ed.fill(c, left ? a.string("secondary", "minecraft:air") : a.require("pattern")).at(q.x(), q.y(), q.z()));
            }
            default -> throw new IllegalArgumentException(Tr.t("tool.unknown_tool", kind));
        }
        ed.apply(c, label, plan, List.of());
    }

    private static Predicate<BlockPos> same(Ctx c, Editor ed, String id) {
        return q -> BlockStateString.parse(ed.codec().encode(c.view().data(q.x(), q.y(), q.z()))).id().equals(id);
    }

    /** Cells connected to {@code start} over {@code sides} (6 or 26) neighbours. */
    private static List<BlockPos> connected(Ctx c, Editor ed, BlockPos start, int radius, int height, int sides, Predicate<BlockPos> pass) {
        List<BlockPos> out = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>(Set.of(start));
        ArrayDeque<BlockPos> q = new ArrayDeque<>(List.of(start));
        while (!q.isEmpty()) {
            BlockPos p = q.poll();
            out.add(p);
            ed.checkVolume(c.player(), out.size());
            for (BlockPos n : new dev.seraphicness.linkbuilder.common.math.Box(p, p).expand(1, 1, 1)) {
                if ((sides == 26 || n.manhattan(p) == 1) && c.view().inWorld(n.y()) && Math.abs(n.x() - start.x()) <= radius
                        && Math.abs(n.z() - start.z()) <= radius && Math.abs(n.y() - start.y()) <= height && seen.add(n) && pass.test(n)) {
                    q.add(n);
                }
            }
        }
        return out;
    }

    /** Every property of a block and its values, CraftEngine's included. */
    static Map<String, List<String>> properties(Editor ed, BlockData d) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        String id = BlockStateString.parse(ed.codec().encode(d)).id();
        for (PaletteEntry e : ed.ce().palette()) {
            if (e.isBlock() && e.id().equals(id)) {
                e.properties().forEach((k, v) -> out.put(k, List.copyOf(v)));
                return out;
            }
        }
        for (Property<?> p : ((CraftBlockData) d).getState().getProperties()) {
            out.put(p.getName(), values(p));
        }
        return out;
    }

    private static <T extends Comparable<T>> List<String> values(Property<T> p) {
        Collection<T> all = p.getPossibleValues();
        return all.stream().map(p::getName).toList();
    }

    /** Left click chooses the property, right click its next value. */
    private static void cycle(Ctx c, Editor ed, BlockPos p, BlockData here, boolean left) {
        BlockStateString s = BlockStateString.parse(ed.codec().encode(here));
        Map<String, List<String>> all = properties(ed, here);
        if (all.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("tool.no_properties"));
        }
        List<String> names = List.copyOf(all.keySet());
        Map<String, String> chosen = c.session().cycled();
        String prop = chosen.getOrDefault(s.id(), names.getFirst());
        if (left) {
            prop = names.get((names.indexOf(prop) + 1) % names.size());
            chosen.put(s.id(), prop);
            c.reply().ok(Tr.t("tool.cycling", prop, s.properties().getOrDefault(prop, "?")), 0);
            return;
        }
        List<String> values = all.get(prop);
        String to = values.get((values.indexOf(s.properties().get(prop)) + 1) % values.size());
        Plans.MapPlan plan = new Plans.MapPlan();
        plan.put(p, Target.of(ed.codec().decode(s.with(prop, to).toString())));
        ed.apply(c, prop + " = " + to, plan, List.of());
    }

    // ----------------------------------------------------------- navigation

    private static boolean free(World w, int x, int y, int z) {
        return w.getBlockAt(x, y, z).isPassable() && w.getBlockAt(x, y + 1, z).isPassable();
    }

    private static void go(Ctx c, double x, double y, double z) {
        Location l = c.player().getLocation();
        l.set(x, y, z);
        c.player().teleportAsync(l);
        c.reply().ok(Tr.t("tool.moved", (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)), 0);
    }

    /** Puts glass under the feet (undoable) and stands on it. */
    private static void platform(Ctx c, Editor ed, BlockPos p, int y) {
        if (y - 1 >= c.view().minY() && y - 1 < c.view().maxY() && c.view().isAir(p.x(), y - 1, p.z())) {
            Plans.MapPlan plan = new Plans.MapPlan();
            plan.put(new BlockPos(p.x(), y - 1, p.z()), Target.of(Material.GLASS.createBlockData()));
            ed.apply(c.with((ok, m, n) -> {
            }), Tr.t("tool.platform"), plan, List.of());
        }
        go(c, p.x() + 0.5, y, p.z() + 0.5);
    }

    private static void navigate(Ctx c, Editor ed) {
        Player player = c.player();
        World w = c.world();
        BlockPos p = Editor.blockPos(player.getLocation());
        int n = c.args().integer("distance", 1);
        String to = c.args().require("to");
        switch (to) {
            case "up" -> {
                int y = p.y(), goal = p.y() + Math.max(1, n);
                while (y < goal && free(w, p.x(), y + 1, p.z())) {
                    y++;
                }
                if (y == p.y()) {
                    throw new IllegalStateException(Tr.t("command.the_way_up_is_blocked"));
                }
                platform(c, ed, p, y);
            }
            case "ascend", "descend" -> {
                int dir = to.equals("ascend") ? 1 : -1, left = Math.max(1, n), found = Integer.MIN_VALUE;
                for (int y = p.y() + dir; left > 0 && y > w.getMinHeight() && y <= w.getMaxHeight(); y += dir) {
                    if (free(w, p.x(), y, p.z()) && !w.getBlockAt(p.x(), y - 1, p.z()).isPassable()) {
                        found = y;
                        left--;
                    }
                }
                if (found == Integer.MIN_VALUE) {
                    throw new IllegalStateException(dir > 0 ? Tr.t("command.there_is_nowhere_to_stand_above") : Tr.t("command.there_is_nowhere_to_stand_below"));
                }
                go(c, p.x() + 0.5, found, p.z() + 0.5);
            }
            case "ceil" -> {
                for (int y = p.y() + 2; y < w.getMaxHeight(); y++) {
                    if (!w.getBlockAt(p.x(), y, p.z()).isPassable()) {
                        int feet = y - 2 - Math.max(0, c.args().integer("clearance", 0));
                        if (feet <= p.y()) {
                            break;
                        }
                        platform(c, ed, p, feet);
                        return;
                    }
                }
                throw new IllegalStateException(Tr.t("command.there_is_no_ceiling_above_you"));
            }
            case "thru" -> thru(c);
            case "jumpto" -> {
                BlockPos b = c.args().blockPos(null);
                if (b == null) {
                    Block t = player.getTargetBlockExact(300);
                    if (t == null) {
                        throw new IllegalArgumentException(Tr.t("command.you_are_not_looking_at_a"));
                    }
                    b = new BlockPos(t.getX(), t.getY(), t.getZ());
                }
                int y = b.y() + 1;
                while (y < w.getMaxHeight() && !free(w, b.x(), y, b.z())) {
                    y++;
                }
                go(c, b.x() + 0.5, y, b.z() + 0.5);
            }
            case "unstuck" -> {
                for (int y = p.y(); y <= w.getMaxHeight(); y++) {
                    if (free(w, p.x(), y, p.z())) {
                        go(c, p.x() + 0.5, y, p.z() + 0.5);
                        return;
                    }
                }
            }
            default -> throw new IllegalArgumentException(Tr.t("tool.unknown_tool", to));
        }
    }

    /** Goes through the wall looked at, to the first free space behind it. */
    private static void thru(Ctx c) {
        Location eye = c.player().getEyeLocation();
        World w = c.world();
        boolean wall = false;
        for (double d = 0; d < 64; d += 0.2) {
            Location at = eye.clone().add(eye.getDirection().multiply(d));
            int x = at.getBlockX(), y = at.getBlockY(), z = at.getBlockZ();
            if (!w.getBlockAt(x, y, z).isPassable()) {
                wall = true;
            } else if (wall) {
                for (int feet : new int[] { y - 1, y }) {
                    if (free(w, x, feet, z)) {
                        go(c, x + 0.5, feet, z + 0.5);
                        return;
                    }
                }
            }
        }
        throw new IllegalStateException(Tr.t("command.there_is_no_free_space_behind"));
    }
}
