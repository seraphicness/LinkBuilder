package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.path.PathRasterizer;
import dev.seraphicness.linkbuilder.common.path.PathSpec;
import dev.seraphicness.linkbuilder.common.path.PathType;
import dev.seraphicness.linkbuilder.common.terrain.Erosion;
import dev.seraphicness.linkbuilder.common.terrain.TerrainSpec;
import dev.seraphicness.linkbuilder.paper.edit.Plan;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Landscape tools that work on the ground as a height field: generating, erosion, terraces, material
 * layers, rivers, roads and caves. Trees and plants do not count as ground.
 */
public final class LandscapeModule {

    /** How far above/below the area the ground is searched for. */
    private static final int SEARCH = 48;
    /** Plants follow the ground over this many blocks; on larger changes they are removed. */
    private static final int CARRY = 3;
    private static final int NONE = Integer.MIN_VALUE;
    private static final BlockData STONE = Material.STONE.createBlockData();
    private static final Target AIR = Target.of(BlockCodec.AIR), WATER = Target.of(Material.WATER.createBlockData());

    private LandscapeModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "terrain";
        r.compute(cat, "terrain_generate", c -> generate(c, ed));
        r.compute(cat, "terrain_erode", c -> erode(c, ed));
        r.compute(cat, "terrain_terrace", c -> terrace(c, ed));
        r.compute(cat, "terrain_layers", c -> {
            Field f = new Field(c, ed, true);
            f.layers = new Layers(c, ed);
            f.apply(c, ed, Tr.t("terrain.material_layers"));
        });
        r.compute(cat, "terrain_river", c -> path(c, ed, true));
        r.compute(cat, "terrain_road", c -> path(c, ed, false));
        r.compute(cat, "terrain_caves", c -> caves(c, ed));
    }

    // --------------------------------------------------------------- ground

    private static boolean plant(Material m) {
        return Tag.LOGS.isTagged(m) || Tag.LEAVES.isTagged(m) || m == Material.BAMBOO || m == Material.CACTUS
                || m == Material.MANGROVE_ROOTS || m == Material.BROWN_MUSHROOM_BLOCK || m == Material.RED_MUSHROOM_BLOCK
                || m == Material.MUSHROOM_STEM || m == Material.BEE_NEST;
    }

    /** Highest solid block that is not part of a plant, or {@code bottom - 1}. */
    static int ground(WorldView w, int x, int z, int top, int bottom) {
        for (int y = top; y >= bottom; y--) {
            Material m = w.type(x, y, z);
            if (m.isSolid() && !plant(m)) {
                return y;
            }
        }
        return bottom - 1;
    }

    /** Materials by depth, slope and height. */
    private static final class Layers {
        final Editor.Fill surface, under, rock, snow, beach;
        final int depth, snowFrom, beachTo;
        final double slope;

        Layers(Ctx c, Editor ed) {
            ActionArgs a = c.args();
            surface = ed.fill(c, a.string("surface", "minecraft:grass_block"));
            under = ed.fill(c, a.string("under", "minecraft:dirt"));
            rock = ed.fill(c, a.string("rock", "minecraft:stone"));
            snow = ed.fill(c, a.string("snow", "minecraft:snow_block"));
            beach = ed.fill(c, a.string("beach", "minecraft:sand"));
            depth = Math.clamp(a.integer("depth", 3), 0, 64);
            slope = a.decimal("slope", 50);
            snowFrom = a.string("snow_from", "").isBlank() ? Integer.MAX_VALUE : a.integer("snow_from", 0);
            beachTo = a.string("beach_to", "").isBlank() ? NONE : a.integer("beach_to", 0);
        }

        Target at(int x, int y, int z, int top, double steep, boolean flooded) {
            int below = top - y;
            if (below > depth || steep > slope) {
                return rock.at(x, y, z);
            }
            if (top <= beachTo) {
                return beach.at(x, y, z);
            }
            if (below > 0 || flooded) {
                return under.at(x, y, z);
            }
            return (top >= snowFrom ? snow : surface).at(x, y, z);
        }
    }

    /** The columns of an area: their ground now and as it should become. */
    private static final class Field {
        final WorldView view;
        final Box box;
        final int w, d;
        /** Columns to change; the others are only read. */
        final boolean[] in;
        /** Whether the column has any ground at all. */
        final boolean[] solid;
        final double[] now;
        double[] next;
        /** Water surface per column ({@link #NONE} = none). */
        int[] water;
        Layers layers;
        /** Replaces the top block in the {@link #paved} columns, and clears plants there. */
        Editor.Fill paving;
        boolean[] paved;

        Field(Ctx c, Editor ed, boolean skipEmpty) {
            this(c, ed, ed.target(c), skipEmpty);
        }

        Field(Ctx c, Editor ed, Region reg, boolean skipEmpty) {
            view = c.view();
            box = reg.bounds();
            w = box.sizeX();
            d = box.sizeZ();
            ed.checkVolume(c.player(), (long) w * d);
            in = new boolean[Math.multiplyExact(w, d)];
            solid = new boolean[w * d];
            now = new double[w * d];
            int top = Math.min(view.maxY() - 1, box.max().y() + SEARCH), bottom = Math.max(view.minY(), box.min().y() - SEARCH);
            view.preload(box);
            IntStream.range(0, d).parallel().forEach(k -> {
                for (int i = 0; i < w; i++) {
                    int x = box.min().x() + i, z = box.min().z() + k, h = ground(view, x, z, top, bottom);
                    solid[i + k * w] = h >= bottom;
                    now[i + k * w] = h >= bottom ? h : box.min().y() - 1;
                    in[i + k * w] = (h >= bottom || !skipEmpty) && columnIn(reg, x, z);
                }
            });
            next = now.clone();
        }

        private static boolean columnIn(Region reg, int x, int z) {
            if (reg.isBox()) {
                return true;
            }
            for (int y = reg.bounds().min().y(); y <= reg.bounds().max().y(); y++) {
                if (reg.contains(x, y, z)) {
                    return true;
                }
            }
            return false;
        }

        /** Limits the change by the brush's soft edge, or near the border of a selection. */
        void soften(Ctx c, int border) {
            ActionArgs a = c.args();
            boolean brush = a.has("bx");
            Editor.Weight weight = Editor.weight(c);
            int by = a.integer("by", 0);
            double strength = brush ? Math.clamp(a.decimal("strength", 1), 0, 1) : 1;
            for (int k = 0; k < d; k++) {
                for (int i = 0; i < w; i++) {
                    double m = brush ? strength * weight.at(box.min().x() + i, by, box.min().z() + k)
                            : border == 0 ? 1 : Math.min(1, (Math.min(Math.min(i, w - 1 - i), Math.min(k, d - 1 - k)) + 1.0) / border);
                    next[i + k * w] = now[i + k * w] + (next[i + k * w] - now[i + k * w]) * m;
                }
            }
        }

        private double steep(int i, int k) {
            double dx = (next[Math.min(w - 1, i + 1) + k * w] - next[Math.max(0, i - 1) + k * w]) / Math.max(1, Math.min(w - 1, i + 1) - Math.max(0, i - 1));
            double dz = (next[i + Math.min(d - 1, k + 1) * w] - next[i + Math.max(0, k - 1) * w]) / Math.max(1, Math.min(d - 1, k + 1) - Math.max(0, k - 1));
            return Math.toDegrees(Math.atan(Math.hypot(dx, dz)));
        }

        void apply(Ctx c, Editor ed, String label) {
            int lo = Math.max(view.minY(), c.args().integer("min_height", view.minY())), hi = Math.min(view.maxY() - 1, c.args().integer("max_height", view.maxY() - 1));
            long volume = 0;
            for (int i = 0; i < next.length; i++) {
                next[i] = Math.clamp(next[i], Math.min(lo, now[i]), Math.max(hi, now[i]));
                volume += in[i] ? (long) Math.abs(next[i] - now[i]) : 0;
            }
            ed.checkVolume(c.player(), volume);
            // One plan per row in parallel; rows never share a position.
            List<Row> rows = IntStream.range(0, d).parallel().mapToObj(k -> {
                Row row = new Row(view.minY(), view.maxY());
                for (int i = 0; i < w; i++) {
                    if (in[i + k * w]) {
                        column(row, i, k);
                        row.flush(box.min().x() + i, box.min().z() + k);
                    }
                }
                return row;
            }).toList();
            Plan plan = Plans.concat(rows);
            Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
            ed.apply(c, label, mask.all() ? plan : Plans.filter(plan, (x, y, z, cur) -> mask.test(x, y, z)), List.of());
        }

        private void column(Row row, int i, int k) {
            int n = i + k * w, x = box.min().x() + i, z = box.min().z() + k;
            int h = (int) now[n], to = (int) Math.round(next[n]), delta = to - h, level = water == null ? NONE : water[n];
            boolean pave = paved != null && paved[n];
            if (delta == 0 && layers == null && !pave && level <= to) {
                return;
            }
            boolean steepOrBare = layers != null && steep(i, k) > layers.slope;
            BlockData top = view.data(x, h, z), under = view.data(x, h - 1, z), over = view.data(x, h + 1, z);
            if (!solid[n]) {
                top = under = STONE;
            } else if (!under.getMaterial().isSolid()) {
                under = top;
            }
            // Lowering below a lake leaves water, not a hole in it.
            Target gap = over.getMaterial() == Material.WATER ? WATER : AIR;
            for (int y = to + 1; y <= h; y++) {
                row.put(y, gap);
            }
            // After the gap: plants that sink with the ground stand in it.
            if (delta != 0 || pave || steepOrBare || level > to) {
                plants(row, x, z, h, delta, !pave && level <= to && layers == null && Math.abs(delta) <= CARRY);
            }
            boolean flooded = level > to || gap == WATER;
            if (layers != null) {
                double steep = steep(i, k);
                // The old surface too: buried grass would turn to dirt by itself, which undo could not know about.
                for (int y = Math.min(solid[n] ? h : to, to - layers.depth); y <= to; y++) {
                    if (y >= h || to - y <= layers.depth) {
                        row.put(y, layers.at(x, y, z, to, steep, flooded));
                    }
                }
            } else if (delta != 0) {
                Target fill = Target.of(under);
                for (int y = h; y < to; y++) {
                    row.put(y, fill);
                }
                row.put(to, flooded && top.getMaterial() == Material.GRASS_BLOCK ? fill : Target.of(top));
            }
            if (pave) {
                row.put(to, paving.at(x, to, z));
            }
            for (int y = to + 1; y <= level; y++) {
                if (y <= h || !view.type(x, y, z).isSolid() || plant(view.type(x, y, z))) {
                    row.put(y, WATER);
                }
            }
        }

        private void plants(Row row, int x, int z, int h, int delta, boolean carry) {
            List<BlockData> moved = new ArrayList<>();
            for (int y = h + 1; y < Math.min(view.maxY(), h + 1 + SEARCH); y++) {
                BlockData b = view.data(x, y, z);
                Material m = b.getMaterial();
                boolean liquid = m == Material.WATER || m == Material.LAVA || m == Material.BUBBLE_COLUMN;
                if (m.isAir() || liquid) {
                    moved.add(null);
                    continue;
                }
                boolean wet = m == Material.KELP || m == Material.KELP_PLANT || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS
                        || b instanceof Waterlogged l && l.isWaterlogged();
                row.put(y, wet ? WATER : AIR);
                moved.add(b);
            }
            if (carry) {
                for (int i = 0; i < moved.size(); i++) {
                    if (moved.get(i) != null) {
                        row.put(h + 1 + i + delta, Target.of(moved.get(i)));
                    }
                }
            }
        }
    }

    /** Targets of one row of columns, stored flat: a large landscape is tens of millions of blocks. */
    private static final class Row implements Plan {
        private final int minY;
        private final Target[] column;
        private int lo = Integer.MAX_VALUE, hi = -1, size;
        private long[] positions = new long[256];
        private Target[] targets = new Target[256];

        Row(int minY, int maxY) {
            this.minY = minY;
            column = new Target[maxY - minY];
        }

        void put(int y, Target t) {
            int i = y - minY;
            if (i >= 0 && i < column.length) {
                column[i] = t;
                lo = Math.min(lo, i);
                hi = Math.max(hi, i);
            }
        }

        void flush(int x, int z) {
            for (int i = lo; i <= hi; i++) {
                if (column[i] == null) {
                    continue;
                }
                if (size == positions.length) {
                    positions = Arrays.copyOf(positions, size * 2);
                    targets = Arrays.copyOf(targets, size * 2);
                }
                positions[size] = new BlockPos(x, minY + i, z).pack();
                targets[size++] = column[i];
                column[i] = null;
            }
            lo = Integer.MAX_VALUE;
            hi = -1;
        }

        public long size() {
            return size;
        }

        public long pos(long i) {
            return positions[(int) i];
        }

        public Target target(long i, int x, int y, int z, BlockData current) {
            return targets[(int) i];
        }
    }

    // ---------------------------------------------------------------- tools

    private static void generate(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        TerrainSpec spec = TerrainSpec.read(a);
        Field f = new Field(c, ed, false);
        f.next = spec.apply(f.now, f.w, f.d, a.string("mode", "blend"), dev.seraphicness.linkbuilder.common.terrain.TerrainEdits.parse(a.string("edits", "")));
        f.soften(c, 0);
        int water = a.integer("water", 0);
        if (water > 0) {
            f.water = new int[f.now.length];
            Arrays.fill(f.water, (int) TerrainSpec.base(f.now, f.w, f.d) + water);
        }
        if (a.has("surface")) {
            f.layers = new Layers(c, ed);
        }
        f.apply(c, ed, Tr.t("terrain.generate_terrain"));
    }

    private static void erode(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        Field f = new Field(c, ed, true);
        int passes = Math.clamp(a.integer("passes", 3), 1, 20);
        double amount = Math.clamp(a.decimal("amount", 0.5), 0, 1);
        String type = a.string("type", "hydraulic");
        long seed = f.box.min().x() * 31L + f.box.min().z();
        if (!type.equals("thermal")) {
            Erosion.hydraulic(f.next, f.w, f.d, passes, amount, seed);
        }
        if (!type.equals("hydraulic")) {
            Erosion.thermal(f.next, f.w, f.d, passes * 4, 1, amount);
        }
        f.soften(c, 6);
        f.apply(c, ed, Tr.t("terrain.erode_terrain"));
    }

    private static void terrace(Ctx c, Editor ed) {
        double step = Math.clamp(c.args().decimal("step", 5), 2, 64), soft = Math.clamp(c.args().decimal("soft", 0.3), 0, 1);
        Field f = new Field(c, ed, true);
        for (int i = 0; i < f.next.length; i++) {
            double v = f.now[i] / step, t = v - Math.floor(v);
            double up = soft < 0.01 ? 0 : Math.clamp((t - (1 - soft)) / soft, 0, 1);
            f.next[i] = (Math.floor(v) + up) * step;
        }
        f.soften(c, 0);
        f.apply(c, ed, Tr.t("terrain.terraces"));
    }

    /** A river bed or a road along a curve, blended into the land on both sides. Needs no selection. */
    private static void path(Ctx c, Editor ed, boolean river) {
        ActionArgs a = c.args();
        double half = Math.clamp(a.decimal("width", 6), 1, 128) / 2, bank = Math.clamp(a.decimal("bank", 8), 0, 128);
        double depth = Math.clamp(a.decimal("depth", 4), 1, 64);
        List<double[]> points = a.points("points");
        if (points.size() < 2) {
            throw new IllegalArgumentException(Tr.t("terrain.a_path_needs_2_points"));
        }
        List<double[]> line = new ArrayList<>();
        for (double[] p : PathRasterizer.sample(new PathSpec(PathType.byId(a.string("type", "catmull_rom")), points, 0, false, 0, false))) {
            if (line.isEmpty() || Math.hypot(p[0] - line.getLast()[0], p[2] - line.getLast()[2]) >= 0.5) {
                line.add(p);
            }
        }
        double reach = half + bank + 1;
        double[] lo = { 1e9, 1e9, 1e9 }, hi = { -1e9, -1e9, -1e9 };
        for (double[] p : line) {
            for (int i = 0; i < 3; i++) {
                lo[i] = Math.min(lo[i], p[i]);
                hi[i] = Math.max(hi[i], p[i]);
            }
        }
        Box box = new Box(new BlockPos((int) Math.floor(lo[0] - reach), (int) lo[1], (int) Math.floor(lo[2] - reach)),
                new BlockPos((int) Math.ceil(hi[0] + reach), (int) hi[1], (int) Math.ceil(hi[2] + reach)));
        Field f = new Field(c, ed, Region.box(box), false);

        int n = line.size();
        double[] level = new double[n];
        for (int i = 0; i < n; i++) {
            int at = (int) Math.floor(line.get(i)[0]) - box.min().x() + ((int) Math.floor(line.get(i)[2]) - box.min().z()) * f.w;
            level[i] = f.solid[at] ? f.now[at] : Math.floor(line.get(i)[1]);
        }
        level = smooth(level, (int) (river ? half * 2 : half * 4 + 8));
        if (river) {
            if (level[0] < level[n - 1]) { // it flows down, whichever end was clicked first
                java.util.Collections.reverse(line);
                for (int i = 0; i < n / 2; i++) {
                    double t = level[i];
                    level[i] = level[n - 1 - i];
                    level[n - 1 - i] = t;
                }
            }
            for (int i = 0; i < n; i++) {
                level[i] = Math.min(i == 0 ? 1e9 : level[i - 1], Math.rint(level[i] - 1));
            }
        }

        double[] dist = new double[f.now.length];
        int[] nearest = new int[f.now.length];
        Arrays.fill(dist, Double.MAX_VALUE);
        int r = (int) Math.ceil(reach);
        for (int i = 0; i < n; i++) {
            double px = line.get(i)[0] - box.min().x(), pz = line.get(i)[2] - box.min().z();
            for (int k = Math.max(0, (int) pz - r); k <= Math.min(f.d - 1, (int) pz + r); k++) {
                for (int j = Math.max(0, (int) px - r); j <= Math.min(f.w - 1, (int) px + r); j++) {
                    double dd = Math.hypot(j + 0.5 - px, k + 0.5 - pz);
                    if (dd < dist[j + k * f.w]) {
                        dist[j + k * f.w] = dd;
                        nearest[j + k * f.w] = i;
                    }
                }
            }
        }
        boolean fill = river && a.bool("water", true);
        f.paved = new boolean[f.now.length];
        f.paving = ed.fill(c, river ? a.string("bed", "minecraft:gravel") : a.require("pattern"));
        f.water = new int[f.now.length];
        Arrays.fill(f.water, NONE);
        for (int i = 0; i < f.now.length; i++) {
            double away = dist[i];
            f.in[i] = away <= half + bank;
            if (!f.in[i]) {
                continue;
            }
            double l = level[nearest[i]];
            if (away <= half) {
                f.paved[i] = true;
                f.next[i] = river ? l - Math.max(1, depth * (1 - away * away / (half * half))) : l;
                if (fill) {
                    f.water[i] = (int) l;
                }
            } else {
                double t = (away - half) / bank, rim = river ? l + 1 : l;
                f.next[i] = rim + (f.now[i] - rim) * t * t * (3 - 2 * t);
                f.in[i] = f.solid[i] || f.next[i] > f.now[i];
            }
        }
        f.apply(c, ed, river ? Tr.t("terrain.river") : Tr.t("terrain.road"));
    }

    private static double[] smooth(double[] v, int half) {
        double[] out = new double[v.length], sum = new double[v.length + 1];
        for (int i = 0; i < v.length; i++) {
            sum[i + 1] = sum[i] + v[i];
        }
        for (int i = 0; i < v.length; i++) {
            int h = Math.min(half, Math.min(i, v.length - 1 - i)); // keeps both ends where they are
            out[i] = (sum[i + h + 1] - sum[i - h]) / (2 * h + 1);
        }
        return out;
    }

    /** Winding tunnels where two noise sheets cross, and halls where a third is high. */
    private static void caves(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        double size = Math.clamp(a.decimal("size", 24), 6, 256), density = Math.clamp(a.decimal("density", 0.4), 0, 1);
        int cover = Math.clamp(a.integer("cover", 6), 0, 256);
        long seed = a.integer("seed", 1);
        Field f = new Field(c, ed, true);
        ed.checkVolume(c.player(), f.box.volume());
        Noise one = new Noise(NoiseType.SIMPLEX, 1, seed), two = new Noise(NoiseType.SIMPLEX, 1, seed ^ 0x5DEECE66DL);
        double tunnel = 0.05 + 0.13 * density, hall = 0.92 - 0.42 * density;
        BlockPos min = f.box.min();
        ed.region(c, Tr.t("terrain.caves"), (x, y, z, cur) -> {
            int n = x - min.x() + (z - min.z()) * f.w;
            if (!f.solid[n] || y > f.now[n] - cover || !cur.getMaterial().isSolid() || cur.getMaterial() == Material.BEDROCK) {
                return null;
            }
            double px = x / size, py = y / size * 1.4, pz = z / size;
            double u = one.fbm(px, py, pz, 2), v = two.fbm(px, py, pz, 2);
            return u * u + v * v < tunnel * tunnel || one.simplex(px * 0.6 + 50, py, pz * 0.6) > hall ? AIR : null;
        });
    }
}
