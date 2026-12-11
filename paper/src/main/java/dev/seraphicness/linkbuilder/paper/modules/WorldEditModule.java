package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.expr.Expression;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.EntityHistory;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.TreeType;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Snowable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Ambient;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Golem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.NPC;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.WaterMob;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * The WorldEdit operations Axiom-style tools do not cover. All work on the usual target (brush,
 * {@code area} or selection) and take CraftEngine blocks wherever they take a block.
 */
public final class WorldEditModule {

    private static final int[][] SIDES = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };

    private WorldEditModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "worldedit";
        r.compute(cat, "center", c -> {
            Box b = ed.target(c).bounds();
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            // Even sizes have two middle blocks per axis, as in WorldEdit.
            Box mid = new Box(half(b, 0), half(b, 1));
            ed.apply(c, Tr.t("worldedit.mark_center"), Plans.box(mid, (x, y, z, cur) -> fill.at(x, y, z)), List.of());
        });
        r.compute(cat, "overlay", c -> {
            Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
            columns(c, ed, Tr.t("worldedit.overlay"), (w, plan, x, z, top) -> {
                if (w.inWorld(top + 1)) {
                    plan.put(new BlockPos(x, top + 1, z), fill.at(x, top + 1, z));
                }
            });
        });
        r.compute(cat, "naturalize", c -> {
            Target grass = Target.of(ed.codec().decode("minecraft:grass_block")), dirt = Target.of(ed.codec().decode("minecraft:dirt")),
                    stone = Target.of(ed.codec().decode("minecraft:stone"));
            Region reg = ed.target(c);
            columns(c, ed, Tr.t("worldedit.naturalize"), (w, plan, x, z, top) -> {
                int depth = 0;
                for (int y = top; y >= reg.bounds().min().y(); y--) {
                    Material m = w.type(x, y, z);
                    if (!reg.contains(x, y, z) || !(m == Material.GRASS_BLOCK || m == Material.DIRT || m == Material.STONE)) {
                        continue;
                    }
                    plan.put(new BlockPos(x, y, z), depth == 0 ? grass : depth <= 3 ? dirt : stone);
                    depth++;
                }
            });
        });
        r.compute(cat, "deform", c -> deform(c, ed));
        r.compute(cat, "generate", c -> generate(c, ed));
        r.compute(cat, "generate_biome", c -> generateBiome(c, ed));
        r.compute(cat, "morph", c -> morph(c, ed));
        r.compute(cat, "snow_smooth", c -> snowSmooth(c, ed));
        r.compute(cat, "cone", c -> {
            double rx = radius(ed, c.args(), "rx", 5), rz = radius(ed, c.args(), "rz", rx);
            int h = Math.clamp(c.args().integer("height", 1), 1, 4096);
            BlockPos o = OperationsModule.requirePos(c);
            boolean hollow = c.args().bool("hollow", false);
            Box b = new Box(o.offset(-(int) Math.ceil(rx), 0, -(int) Math.ceil(rz)), o.offset((int) Math.ceil(rx), h - 1, (int) Math.ceil(rz)));
            ed.checkVolume(c.player(), b.volume());
            VoxelSet set = SelectionModule.parallel(b, (x, y, z) -> {
                double k = 1 - (double) (y - o.y()) / h;
                return disc(x - o.x(), z - o.z(), rx * k, rz * k);
            });
            GeneratorModule.place(c, ed, Tr.t("worldedit.create_cone"), hollow ? set.shell(1) : set, 0, 0, 0);
        });
        r.compute(cat, "cylinder", c -> {
            ActionArgs a = c.args();
            double rx = radius(ed, a, "rx", 5), rz = radius(ed, a, "rz", rx);
            int h = a.integer("height", 1);
            if (h == 0 || Math.abs(h) > 4096) {
                throw new IllegalArgumentException(Tr.t("worldedit.invalid_height"));
            }
            BlockPos o = OperationsModule.requirePos(c);
            int bx = (int) Math.ceil(rx), bz = (int) Math.ceil(rz);
            Box b = Box.of(o.offset(-bx, h < 0 ? h + 1 : 0, -bz), o.offset(bx, h < 0 ? 0 : h - 1, bz));
            ed.checkVolume(c.player(), b.volume());
            boolean hollow = a.bool("hollow", false);
            GeneratorModule.place(c, ed, Tr.t("worldedit.create_cylinder"), SelectionModule.parallel(b, (x, y, z) -> {
                int dx = x - o.x(), dz = z - o.z();
                return disc(dx, dz, rx, rz) && !(hollow && disc(dx + 1, dz, rx, rz) && disc(dx - 1, dz, rx, rz)
                        && disc(dx, dz + 1, rx, rz) && disc(dx, dz - 1, rx, rz));
            }), 0, 0, 0);
        });
        r.compute(cat, "pyramid", c -> {
            int size = (int) radius(ed, c.args(), "size", 5);
            BlockPos o = OperationsModule.requirePos(c);
            boolean hollow = c.args().bool("hollow", false);
            Box b = new Box(o.offset(-size, 0, -size), o.offset(size, size, size));
            ed.checkVolume(c.player(), b.volume());
            GeneratorModule.place(c, ed, Tr.t("worldedit.create_pyramid"), SelectionModule.parallel(b, (x, y, z) -> {
                int ring = Math.max(Math.abs(x - o.x()), Math.abs(z - o.z())), max = size - (y - o.y());
                return hollow ? ring == max : ring <= max;
            }), 0, 0, 0);
        });
        r.compute(cat, "forest", c -> forest(c, ed));
        r.compute(cat, "flora", c -> flora(c, ed));
        r.compute(cat, "fill_hole", c -> fillHole(c, ed));
        r.compute(cat, "drain_near", c -> drain(c, ed));
        r.compute(cat, "fix_fluid", c -> fixFluid(c, ed));
        r.compute(cat, "snow", c -> {
            BlockData snow = ed.codec().decode("minecraft:snow"), ice = ed.codec().decode("minecraft:ice");
            columns(c, ed, Tr.t("worldedit.snow"), (w, plan, x, z, top) -> {
                BlockData d = w.data(x, top, z);
                if (d.getMaterial() == Material.WATER) {
                    if (((Levelled) d).getLevel() == 0) {
                        plan.put(new BlockPos(x, top, z), Target.of(ice));
                    }
                } else if (d.getMaterial().isOccluding() || Tag.LEAVES.isTagged(d.getMaterial())) {
                    plan.put(new BlockPos(x, top + 1, z), Target.of(snow));
                    if (d instanceof Snowable) {
                        Snowable s = (Snowable) d.clone();
                        s.setSnowy(true);
                        plan.put(new BlockPos(x, top, z), Target.of(s));
                    }
                }
            });
        });
        r.compute(cat, "thaw", c -> {
            BlockData water = ed.codec().decode("minecraft:water");
            ed.region(c, Tr.t("worldedit.thaw"), (x, y, z, cur) -> {
                if (cur.getMaterial() == Material.ICE || cur.getMaterial() == Material.FROSTED_ICE) {
                    return Target.of(water);
                }
                if (cur.getMaterial() == Material.SNOW) {
                    return Target.of(BlockCodec.AIR);
                }
                if (cur instanceof Snowable s && s.isSnowy() && c.view().type(x, y + 1, z) == Material.SNOW) {
                    Snowable dry = (Snowable) s.clone();
                    dry.setSnowy(false);
                    return Target.of(dry);
                }
                return null;
            });
        });
        r.compute(cat, "green", c -> {
            BlockData grass = ed.codec().decode("minecraft:grass_block");
            boolean coarse = c.args().bool("coarse", false);
            columns(c, ed, Tr.t("worldedit.green"), (w, plan, x, z, top) -> {
                Material m = w.type(x, top, z);
                if (m == Material.DIRT || coarse && m == Material.COARSE_DIRT) {
                    plan.put(new BlockPos(x, top, z), Target.of(grass));
                }
            });
        });
        r.compute(cat, "count", c -> {
            Region reg = ed.target(c);
            ed.checkVolume(c.player(), reg.volume());
            Editor.BoundMask mask = ed.mask(c, c.args().require("mask"));
            c.view().preload(reg.bounds());
            long n = SelectionModule.parallel(reg.bounds(), (x, y, z) -> reg.contains(x, y, z) && mask.test(x, y, z)).size();
            c.reply().ok(Tr.t("worldedit.count", n), n);
        });
        r.register(cat, "butcher", c -> {
            ActionArgs a = c.args();
            boolean friendly = a.bool("friendly", false);
            removeEntities(c, ed, Tr.t("worldedit.remove_mobs"), e -> {
                if (!(e instanceof Mob) || e instanceof NPC && !(friendly || a.bool("npcs", false))
                        || e instanceof Golem && !(friendly || a.bool("golems", false))
                        || e instanceof Tameable t && t.isTamed() && !(friendly || a.bool("pets", false))
                        || (e instanceof Animals || e instanceof WaterMob) && !(friendly || a.bool("animals", false))
                        || e instanceof Ambient && !(friendly || a.bool("ambient", false))) {
                    return false;
                }
                return e.customName() == null || a.bool("named", false);
            });
        });
        r.register(cat, "remove_entities", c -> {
            String type = c.args().require("type").toLowerCase(Locale.ROOT);
            removeEntities(c, ed, Tr.t("worldedit.remove_entities"), switch (type) {
                case "all" -> e -> !(e instanceof LivingEntity) || e instanceof ArmorStand;
                case "items", "drops" -> e -> e instanceof org.bukkit.entity.Item;
                case "arrows", "projectiles" -> e -> e instanceof org.bukkit.entity.Projectile;
                case "boats" -> e -> e instanceof org.bukkit.entity.Boat;
                case "minecarts" -> e -> e instanceof org.bukkit.entity.Minecart;
                case "paintings" -> e -> e instanceof org.bukkit.entity.Painting;
                case "itemframes" -> e -> e instanceof org.bukkit.entity.ItemFrame;
                case "armorstands" -> e -> e instanceof ArmorStand;
                case "xp" -> e -> e instanceof org.bukkit.entity.ExperienceOrb;
                case "tnt" -> e -> e instanceof org.bukkit.entity.TNTPrimed;
                case "displays" -> e -> e instanceof org.bukkit.entity.Display;
                case "endercrystals" -> e -> e instanceof org.bukkit.entity.EnderCrystal;
                default -> e -> e.getType().getKey().asString().equals(type.contains(":") ? type : "minecraft:" + type);
            });
        });
    }

    private static BlockPos half(Box b, int up) {
        return new BlockPos(Math.floorDiv(b.min().x() + b.max().x() + up, 2), Math.floorDiv(b.min().y() + b.max().y() + up, 2),
                Math.floorDiv(b.min().z() + b.max().z() + up, 2));
    }

    private static double radius(Editor ed, ActionArgs a, String key, double def) {
        return Math.clamp(a.decimal(key, def), 0, ed.settings().maxShapeRadius());
    }

    private static boolean disc(int dx, int dz, double rx, double rz) {
        double qx = dx / (rx + 0.5), qz = dz / (rz + 0.5);
        return qx * qx + qz * qz <= 1;
    }

    // -------------------------------------------------------------- columns

    @FunctionalInterface
    private interface Column {
        void apply(WorldView w, Plans.MapPlan plan, int x, int z, int top);
    }

    /** Runs a rule on the topmost non-air block of every column of the target, rows in parallel. */
    private static void columns(Ctx c, Editor ed, String label, Column rule) {
        Region reg = ed.target(c);
        Box b = reg.bounds();
        ed.checkVolume(c.player(), b.volume());
        Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
        WorldView w = c.view();
        w.preload(b);
        List<Plans.MapPlan> rows = IntStream.rangeClosed(b.min().x(), b.max().x()).parallel().mapToObj(x -> {
            Plans.MapPlan row = new Plans.MapPlan();
            for (int z = b.min().z(); z <= b.max().z(); z++) {
                for (int y = Math.min(b.max().y(), w.maxY() - 1); y >= Math.max(b.min().y(), w.minY()); y--) {
                    if (reg.contains(x, y, z) && !w.isAir(x, y, z)) {
                        // A block on top outside the target means this is not the surface.
                        if (w.isAir(x, y + 1, z) && mask.test(x, y, z)) {
                            rule.apply(w, row, x, z, y);
                        }
                        break;
                    }
                }
            }
            return row;
        }).toList();
        ed.apply(c, label, Plans.concat(rows), List.of());
    }

    // ---------------------------------------------------------- expressions

    /** World ↔ expression coordinates: -1..1 across the region, or raw / relative to a point. */
    private record Space(double zx, double zy, double zz, double ux, double uy, double uz) {
        static Space of(Ctx c, Box b) {
            switch (c.args().string("space", "unit")) {
                case "raw" -> {
                    return new Space(0, 0, 0, 1, 1, 1);
                }
                case "offset" -> {
                    BlockPos p = OperationsModule.requirePos(c);
                    return new Space(p.x(), p.y(), p.z(), 1, 1, 1);
                }
                case "center" -> {
                    return new Space((b.min().x() + b.max().x()) / 2.0, (b.min().y() + b.max().y()) / 2.0,
                            (b.min().z() + b.max().z()) / 2.0, 1, 1, 1);
                }
                default -> {
                    double x = (b.min().x() + b.max().x()) / 2.0, y = (b.min().y() + b.max().y()) / 2.0,
                            z = (b.min().z() + b.max().z()) / 2.0;
                    return new Space(x, y, z, b.max().x() == x ? 1 : b.max().x() - x, b.max().y() == y ? 1 : b.max().y() - y,
                            b.max().z() == z ? 1 : b.max().z() - z);
                }
            }
        }

        double[] in(int x, int y, int z) {
            return new double[] { (x - zx) / ux, (y - zy) / uy, (z - zz) / uz };
        }

        BlockPos out(double[] v) {
            return new BlockPos((int) Math.floor(v[0] * ux + zx + 0.5), (int) Math.floor(v[1] * uy + zy + 0.5),
                    (int) Math.floor(v[2] * uz + zz + 0.5));
        }
    }

    /** Every block is replaced by the one at the position the expression turns its x, y, z into. */
    private static void deform(Ctx c, Editor ed) {
        Expression e = Expression.parse(c.args().require("expression"), "x", "y", "z");
        Space s = Space.of(c, ed.target(c).bounds());
        WorldView w = c.view();
        ed.region(c, Tr.t("worldedit.deform"), (x, y, z, cur) -> {
            double[] v = e.transform(s.in(x, y, z));
            BlockPos from = s.out(v);
            if (Double.isNaN(v[0] + v[1] + v[2]) || Math.abs((long) from.x() - x) > 1024 || Math.abs((long) from.z() - z) > 1024) {
                return Target.of(BlockCodec.AIR);
            }
            return Target.of(w.data(from.x(), from.y(), from.z()));
        });
    }

    /** Places the pattern where the expression is greater than zero. */
    private static void generate(Ctx c, Editor ed) {
        Expression e = Expression.parse(c.args().require("expression"), "x", "y", "z");
        Region reg = ed.target(c);
        ed.checkVolume(c.player(), reg.volume());
        Space s = Space.of(c, reg.bounds());
        VoxelSet set = SelectionModule.parallel(reg.bounds(), (x, y, z) -> reg.contains(x, y, z) && e.eval(s.in(x, y, z)) > 0);
        if (c.args().bool("hollow", false)) {
            set = set.shell(1);
        }
        GeneratorModule.place(c, ed, Tr.t("worldedit.generate_from_expression"), set, 0, 0, 0);
    }

    // --------------------------------------------------------------- plants

    private static final TreeType[] RANDOM_TREES = { TreeType.TREE, TreeType.BIG_TREE, TreeType.BIRCH, TreeType.REDWOOD, TreeType.TALL_REDWOOD };

    private static TreeType tree(String name, SplittableRandom rnd) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "", "tree", "oak" -> TreeType.TREE;
            case "big", "bigtree", "large_oak" -> TreeType.BIG_TREE;
            case "random", "rand" -> RANDOM_TREES[rnd.nextInt(RANDOM_TREES.length)];
            case "spruce", "redwood", "sequoia" -> TreeType.REDWOOD;
            case "tallspruce", "tallredwood" -> TreeType.TALL_REDWOOD;
            case "megaspruce", "megaredwood" -> TreeType.MEGA_REDWOOD;
            case "darkoak", "dark_oak" -> TreeType.DARK_OAK;
            case "smalljungle" -> TreeType.SMALL_JUNGLE;
            case "swamp" -> TreeType.SWAMP;
            default -> {
                try {
                    yield TreeType.valueOf(name.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(Tr.t("worldedit.unknown_tree", name));
                }
            }
        };
    }

    /** Surface cells of the target that pass a chance, in random order of evaluation but stable per seed. */
    private static List<BlockPos> sites(Ctx c, Editor ed, double density, long seed) {
        Region reg = ed.target(c);
        Box b = reg.bounds();
        ed.checkVolume(c.player(), b.volume());
        WorldView w = c.view();
        w.preload(b);
        return IntStream.rangeClosed(b.min().x(), b.max().x()).parallel().boxed().flatMap(x -> {
            List<BlockPos> out = new ArrayList<>();
            for (int z = b.min().z(); z <= b.max().z(); z++) {
                if (!Editor.chance(density, x, 0, z, seed)) {
                    continue;
                }
                for (int y = b.max().y(); y >= b.min().y(); y--) {
                    if (reg.contains(x, y, z) && !w.isAir(x, y, z)) {
                        if (w.isAir(x, y + 1, z)) {
                            out.add(new BlockPos(x, y, z));
                        }
                        break;
                    }
                }
            }
            return out.stream();
        }).toList();
    }

    /** The server grows each tree, but into our plan instead of the world, so it can be undone. */
    private static void forest(Ctx c, Editor ed) {
        double density = Math.clamp(c.args().decimal("density", 5), 0, 100) / 100;
        long seed = Editor.seed(c);
        SplittableRandom rnd = new SplittableRandom(seed);
        String type = c.args().string("type", "tree");
        tree(type, rnd);
        Plans.MapPlan plan = new Plans.MapPlan();
        java.util.Random treeRandom = new java.util.Random(seed);
        int trees = 0;
        for (BlockPos p : sites(c, ed, density, seed)) {
            Material m = c.view().type(p.x(), p.y(), p.z());
            if (!Tag.DIRT.isTagged(m) && m != Material.GRASS_BLOCK && !Tag.NYLIUM.isTagged(m) && m != Material.END_STONE) {
                continue;
            }
            TreeType t = tree(type, rnd);
            // One tree per main-thread visit: a large forest never holds up a tick.
            trees += ed.onMain(() -> {
                Plans.MapPlan grown = new Plans.MapPlan();
                int[] n = { 0 };
                c.world().generateTree(new Location(c.world(), p.x(), p.y() + 1, p.z()), treeRandom, t, state -> {
                    grown.put(new BlockPos(state.getX(), state.getY(), state.getZ()), Target.of(state.getBlockData()));
                    n[0]++;
                    return false;
                });
                grown.forEach(plan::putIfAbsent);
                return n[0] > 0 ? 1 : 0;
            });
        }
        if (trees == 0) {
            throw new IllegalArgumentException(Tr.t("worldedit.there_is_nowhere_to_plant_trees"));
        }
        ed.apply(c, Tr.t("worldedit.create_forest"), plan, List.of());
    }

    /** One tree on top of a block, whatever the ground. */
    static void plant(Ctx c, Editor ed, BlockPos p, String type) {
        TreeType t = tree(type, new SplittableRandom());
        Plans.MapPlan plan = new Plans.MapPlan();
        ed.onMain(() -> {
            // Growing is a matter of luck: some attempts give up.
            for (int i = 0; i < 10 && plan.size() == 0; i++) {
                c.world().generateTree(new Location(c.world(), p.x(), p.y() + 1, p.z()), new java.util.Random(), t, state -> {
                    plan.put(new BlockPos(state.getX(), state.getY(), state.getZ()), Target.of(state.getBlockData()));
                    return false;
                });
            }
            return null;
        });
        if (plan.size() == 0) {
            throw new IllegalArgumentException(Tr.t("worldedit.there_is_nowhere_to_plant_trees"));
        }
        ed.apply(c, Tr.t("worldedit.plant_tree"), plan, List.of());
    }

    /** {@code //generatebiome}: the biome where the expression is greater than zero. */
    private static void generateBiome(Ctx c, Editor ed) {
        Expression e = Expression.parse(c.args().require("expression"), "x", "y", "z");
        var biome = dev.seraphicness.linkbuilder.paper.world.Biomes.parse(c.args().require("biome"));
        Region reg = ed.target(c);
        Space s = Space.of(c, reg.bounds());
        c.view().preload(reg.bounds());
        List<int[]> cells = dev.seraphicness.linkbuilder.paper.world.Biomes.cells(c.view(), reg).stream()
                .filter(p -> e.eval(s.in(p[0] + 2, p[1] + 2, p[2] + 2)) > 0).toList();
        if (cells.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("worldedit.nothing_generated"));
        }
        OperationsModule.biome(c, ed, biome.getKey().getKey(), cells, i -> biome);
    }

    private static final int[][] FACES = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };

    /**
     * The morph brush: {@code erode} rounds removing blocks with at least {@code erode_faces} open
     * sides, then {@code dilate} rounds filling cells with at least {@code dilate_faces} closed ones.
     */
    private static void morph(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        Region reg = ed.target(c);
        Box b = reg.bounds().expand(1, 1, 1);
        ed.checkVolume(c.player(), b.volume());
        WorldView w = c.view();
        w.preload(b);
        int sx = b.sizeX(), sy = b.sizeY(), sz = b.sizeZ();
        BlockData[] cells = new BlockData[(int) b.volume()];
        IntStream.range(0, cells.length).parallel().forEach(i ->
                cells[i] = w.data(b.min().x() + i % sx, b.min().y() + i / sx / sz, b.min().z() + i / sx % sz));
        BlockData[] now = cells;
        int erode = Math.clamp(a.integer("erode", 1), 0, 20), dilate = Math.clamp(a.integer("dilate", 0), 0, 20);
        int erodeFaces = Math.clamp(a.integer("erode_faces", 3), 1, 6), dilateFaces = Math.clamp(a.integer("dilate_faces", 3), 1, 6);
        for (int round = 0; round < erode + dilate; round++) {
            boolean open = round < erode;
            int faces = open ? erodeFaces : dilateFaces;
            BlockData[] from = now, to = now.clone();
            IntStream.range(1, sy - 1).parallel().forEach(y -> {
                for (int z = 1; z < sz - 1; z++) {
                    for (int x = 1; x < sx - 1; x++) {
                        int i = (y * sz + z) * sx + x;
                        if (solid(from[i]) != open || !reg.contains(b.min().x() + x, b.min().y() + y, b.min().z() + z)) {
                            continue;
                        }
                        Map<BlockData, Integer> near = new java.util.HashMap<>();
                        int n = 0;
                        for (int[] f : FACES) {
                            BlockData d = from[i + (f[1] * sz + f[2]) * sx + f[0]];
                            if (solid(d) != open) {
                                near.merge(d, 1, Integer::sum);
                                n++;
                            }
                        }
                        if (n >= faces) {
                            to[i] = near.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
                        }
                    }
                }
            });
            now = to;
        }
        BlockData[] result = now;
        ed.region(c, Tr.t("worldedit.morph"), (x, y, z, cur) -> {
            int i = ((y - b.min().y()) * sz + z - b.min().z()) * sx + x - b.min().x();
            return result[i].equals(cells[i]) ? null : Target.of(result[i]);
        });
    }

    private static boolean solid(BlockData d) {
        return !d.getMaterial().isAir() && d.getMaterial() != Material.WATER && d.getMaterial() != Material.LAVA;
    }

    /** Smooths snow in steps of one layer instead of whole blocks; the ground below stays. */
    private static void snowSmooth(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        Box b = reg.bounds(), around = b.expand(2, 0, 2);
        WorldView w = c.view();
        w.preload(around);
        int sx = around.sizeX(), sz = around.sizeZ(), top = Math.min(w.maxY() - 2, b.max().y() + 8), low = Math.max(w.minY(), b.min().y() - 8);
        int[] ground = new int[sx * sz];
        double[] height = new double[sx * sz];
        IntStream.range(0, sx * sz).parallel().forEach(i -> {
            int x = around.min().x() + i % sx, z = around.min().z() + i / sx, y = top;
            while (y >= low && (!w.type(x, y, z).isSolid() || w.type(x, y, z) == Material.SNOW_BLOCK || w.type(x, y, z) == Material.SNOW)) {
                y--;
            }
            ground[i] = y;
            int s = y + 1;
            while (w.type(x, s, z) == Material.SNOW_BLOCK) {
                s++;
            }
            height[i] = s + (w.data(x, s, z) instanceof org.bukkit.block.data.type.Snow snow ? snow.getLayers() / 8.0 : 0);
        });
        for (int pass = Math.clamp(c.args().integer("passes", 1), 1, 20); pass > 0; pass--) {
            double[] old = height.clone();
            for (int z = 2; z < sz - 2; z++) {
                for (int x = 2; x < sx - 2; x++) {
                    double sum = 0, weight = 0;
                    for (int dz = -2; dz <= 2; dz++) {
                        for (int dx = -2; dx <= 2; dx++) {
                            double k = 1.0 / (1 + dx * dx + dz * dz);
                            sum += old[(z + dz) * sx + x + dx] * k;
                            weight += k;
                        }
                    }
                    height[z * sx + x] = sum / weight;
                }
            }
        }
        Target block = Target.of(Material.SNOW_BLOCK.createBlockData());
        Plans.MapPlan plan = new Plans.MapPlan();
        for (int z = b.min().z(); z <= b.max().z(); z++) {
            for (int x = b.min().x(); x <= b.max().x(); x++) {
                int i = (z - around.min().z()) * sx + x - around.min().x(), g = ground[i];
                if (g < low || !reg.contains(x, Math.clamp(g, b.min().y(), b.max().y()), z)) {
                    continue;
                }
                int eighths = (int) Math.max(0, Math.rint((height[i] - g - 1) * 8));
                for (int y = g + 1; y <= top && (y - g - 1 <= eighths / 8 || w.type(x, y, z) == Material.SNOW || w.type(x, y, z) == Material.SNOW_BLOCK); y++) {
                    Material is = w.type(x, y, z);
                    if (!is.isAir() && is != Material.SNOW && is != Material.SNOW_BLOCK) {
                        break;
                    }
                    int here = eighths - (y - g - 1) * 8;
                    if (here >= 8) {
                        plan.put(new BlockPos(x, y, z), block);
                    } else if (here > 0) {
                        var snow = (org.bukkit.block.data.type.Snow) Material.SNOW.createBlockData();
                        snow.setLayers(here);
                        plan.put(new BlockPos(x, y, z), Target.of(snow));
                    } else {
                        plan.put(new BlockPos(x, y, z), Target.of(BlockCodec.AIR));
                    }
                }
            }
        }
        ed.apply(c, Tr.t("worldedit.smooth_snow"), plan, List.of());
    }

    private static void flora(Ctx c, Editor ed) {
        double density = Math.clamp(c.args().decimal("density", 10), 0, 100) / 100;
        long seed = Editor.seed(c);
        Editor.Fill custom = c.args().has("pattern") ? ed.fill(c, c.args().require("pattern")) : null;
        Editor.Fill grass = ed.fill(c, "80%minecraft:short_grass,5%minecraft:dandelion,5%minecraft:poppy,3%minecraft:azure_bluet,3%minecraft:oxeye_daisy,4%minecraft:cornflower");
        Editor.Fill desert = ed.fill(c, "70%minecraft:dead_bush,30%minecraft:cactus");
        Plans.MapPlan plan = new Plans.MapPlan();
        for (BlockPos p : sites(c, ed, density, seed)) {
            Material m = c.view().type(p.x(), p.y(), p.z());
            Editor.Fill f = m == Material.GRASS_BLOCK ? grass : m == Material.SAND || m == Material.RED_SAND ? desert : null;
            if (f != null) {
                plan.put(p.offset(0, 1, 0), (custom != null ? custom : f).at(p.x(), p.y() + 1, p.z()));
            }
        }
        ed.apply(c, Tr.t("worldedit.create_flora"), plan, List.of());
    }

    // --------------------------------------------------------------- fluids

    /** Cells reachable from {@code start} through cells that pass, within a radius. */
    private static List<BlockPos> flood(Ctx c, Editor ed, List<BlockPos> start, int radius, int minY, int maxY, Predicate<BlockPos> pass) {
        long limit = Math.min(ed.settings().maxVolume(), 2_000_000);
        BlockPos o = start.getFirst();
        Set<Long> seen = new HashSet<>();
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : start) {
            if (seen.add(p.pack()) && pass.test(p)) {
                q.add(p);
            }
        }
        while (!q.isEmpty()) {
            BlockPos p = q.poll();
            out.add(p);
            if (out.size() > limit) {
                throw new IllegalArgumentException(Tr.t("worldedit.the_fill_exceeds_the_limit_use"));
            }
            for (int i = 0; i < 6; i++) {
                BlockPos n = i < 4 ? p.offset(SIDES[i][0], 0, SIDES[i][2]) : p.offset(0, i == 4 ? -1 : 1, 0);
                if (n.y() < minY || n.y() > maxY || !c.view().inWorld(n.y()) || n.distanceSq(o) > (double) radius * radius
                        || !seen.add(n.pack()) || !pass.test(n)) {
                    continue;
                }
                q.add(n);
            }
        }
        return out;
    }

    private static int floodRadius(Ctx c, Editor ed) {
        return Math.clamp(c.args().integer("radius", 10), 1, ed.settings().maxShapeRadius());
    }

    /**
     * {@code //fill}: the open area at the start level, each column filled down to the ground.
     * {@code recursive=true} ({@code //fillr}): everything connected at or below the start.
     */
    private static void fillHole(Ctx c, Editor ed) {
        BlockPos o = OperationsModule.requirePos(c);
        int r = floodRadius(c, ed);
        boolean recursive = c.args().bool("recursive", false);
        int depth = Math.max(1, c.args().integer("depth", recursive ? Integer.MAX_VALUE : 1));
        int floor = (int) Math.max(c.view().minY(), (long) o.y() - depth + 1);
        Editor.Fill fill = ed.fill(c, c.args().require("pattern"));
        WorldView w = c.view();
        Plans.MapPlan plan = new Plans.MapPlan();
        for (BlockPos p : flood(c, ed, List.of(o), r, recursive ? floor : o.y(), o.y(), p -> open(w, p))) {
            for (int y = p.y(); y >= (recursive ? p.y() : floor) && open(w, new BlockPos(p.x(), y, p.z())); y--) {
                plan.put(new BlockPos(p.x(), y, p.z()), fill.at(p.x(), y, p.z()));
            }
        }
        ed.apply(c, Tr.t("worldedit.fill_hole"), plan, List.of());
    }

    private static boolean open(WorldView w, BlockPos p) {
        return w.isAir(p.x(), p.y(), p.z()) || w.isLiquid(p.x(), p.y(), p.z());
    }

    private static List<BlockPos> around(BlockPos o) {
        List<BlockPos> out = new ArrayList<>();
        out.add(o);
        new Box(o, o).expand(1, 1, 1).forEach(out::add);
        return out;
    }

    private static void drain(Ctx c, Editor ed) {
        WorldView w = c.view();
        boolean waterlogged = c.args().bool("waterlogged", false);
        Plans.MapPlan plan = new Plans.MapPlan();
        for (BlockPos p : flood(c, ed, around(OperationsModule.requirePos(c)), floodRadius(c, ed), w.minY(), w.maxY() - 1, p ->
                w.isLiquid(p.x(), p.y(), p.z()) || Tag.UNDERWATER_BONEMEALS.isTagged(w.type(p.x(), p.y(), p.z()))
                        || waterlogged && w.data(p.x(), p.y(), p.z()) instanceof Waterlogged l && l.isWaterlogged())) {
            BlockData d = w.data(p.x(), p.y(), p.z());
            if (waterlogged && d instanceof Waterlogged && !Tag.UNDERWATER_BONEMEALS.isTagged(d.getMaterial())) {
                Waterlogged dry = (Waterlogged) d.clone();
                dry.setWaterlogged(false);
                plan.put(p, Target.of(dry));
            } else {
                plan.put(p, Target.of(BlockCodec.AIR));
            }
        }
        ed.apply(c, Tr.t("operations.remove_fluids"), plan, List.of());
    }

    /** Levels a pool: flowing fluid connected to the start becomes source blocks. */
    private static void fixFluid(Ctx c, Editor ed) {
        Material m = c.args().string("fluid", "water").equalsIgnoreCase("lava") ? Material.LAVA : Material.WATER;
        Target source = Target.of(m.createBlockData());
        BlockPos o = OperationsModule.requirePos(c);
        WorldView w = c.view();
        Plans.MapPlan plan = new Plans.MapPlan();
        for (BlockPos p : flood(c, ed, around(o), floodRadius(c, ed), w.minY(), o.y() + 1, p -> w.type(p.x(), p.y(), p.z()) == m)) {
            plan.put(p, source);
        }
        ed.apply(c, Tr.t("worldedit.level_fluid"), plan, List.of());
    }

    // ------------------------------------------------------------- entities

    /** Removes matching entities around a point ({@code radius}, -1 = all loaded) as one undoable step. */
    private static void removeEntities(Ctx c, Editor ed, String label, Predicate<Entity> which) {
        int r = c.args().integer("radius", -1);
        BlockPos p = c.args().blockPos(Editor.blockPos(c.player().getLocation()));
        Location o = new Location(c.world(), p.x() + 0.5, p.y() + 0.5, p.z() + 0.5);
        List<EntityHistory.Snap> gone = new ArrayList<>();
        for (Entity e : r < 0 ? c.world().getEntities() : c.world().getNearbyEntities(o, r, r, r)) {
            if (e instanceof Player || e.isInsideVehicle() || e.isDead() || ed.ce().furnitureOf(e) != null
                    || e.getPassengers().stream().anyMatch(Player.class::isInstance) || !which.test(e)) {
                continue;
            }
            try {
                EntityHistory.Snap s = EntityHistory.snap(e);
                EntityHistory.remove(e);
                gone.add(s);
            } catch (RuntimeException unsaved) {
                // What cannot be saved cannot be undone: leave it.
            }
        }
        if (!gone.isEmpty()) {
            ed.recordExtras(c, label, gone.stream().map(s -> EntityHistory.change(c.world(), s, null)).toList());
        }
        c.reply().ok(label + ": " + gone.size(), gone.size());
    }
}
