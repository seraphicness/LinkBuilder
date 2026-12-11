package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseBlocks;
import dev.seraphicness.linkbuilder.common.noise.NoiseOptions;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.voxel.Field;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.HeldBlock;
import org.bukkit.block.data.BlockData;

import java.util.List;

/**
 * Block-level manipulation (smooth, roughen, melt, grow, weld, distort, displace, shatter,
 * extrude, blend) and painting brushes (paint, noise, gradient, sculpt, rock).
 * All read a snapshot of the target (+1 margin) and write only cells inside it.
 */
public final class SculptModule {

    private SculptModule() {
    }

    @FunctionalInterface
    interface CellRule {
        /** @return new block, {@code null} to keep */
        BlockData apply(Snapshot s, int x, int y, int z, BlockData cur, double weight);
    }

    /** Towards the edge of the brush ever fewer cells are touched. */
    private static void run(Ctx c, Editor ed, String label, int margin, CellRule rule) {
        run(c, ed, label, margin, false, rule);
    }

    /** @param soft the rule itself fades out with the weight */
    private static void run(Ctx c, Editor ed, String label, int margin, boolean soft, CellRule rule) {
        Region reg = ed.target(c);
        ed.checkVolume(c.player(), reg.bounds().volume());
        Snapshot snap = new Snapshot(c.view(), reg.bounds().expand(margin, margin, margin));
        long seed = c.args().integer("seed", (int) Editor.seed(c));
        Editor.Weight weight = Editor.weight(c);
        double strength = Math.clamp(c.args().decimal("strength", 1), 0, 1);
        Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
        ed.apply(c, label, Plans.region(reg, (x, y, z, cur) -> {
            if (!mask.test(x, y, z)) {
                return null;
            }
            double w = weight.at(x, y, z) * strength;
            if (w <= 0 || !soft && !Editor.chance(w, x, y, z, seed)) {
                return null;
            }
            BlockData out = rule.apply(snap, x, y, z, snap.get(x, y, z), w);
            return out == null || out.equals(cur) ? null : Target.of(out);
        }), List.of());
    }

    private static Noise noise(Ctx c, String defType, double defScale) {
        return new Noise(NoiseType.byId(c.args().string("noise", defType)), NoiseOptions.read(c.args(), defScale), c.args().integer("seed", 1337));
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "sculpt";
        // ---------------------------------------------------- manipulation
        r.compute(cat, "smooth", c -> smooth(c, ed));
        r.compute(cat, "roughen", c -> {
            // Cells that already show `faces` sides go or come, so ever more of them show.
            Noise n = new Noise(NoiseType.WHITE, 1, c.args().integer("seed", (int) Editor.seed(c)));
            double amt = Math.clamp(c.args().decimal("amount", 0.35), 0, 1) / 2;
            int need = Math.clamp(c.args().integer("faces", 1), 1, 4);
            run(c, ed, Tr.t("sculpt.roughen"), 1, (s, x, y, z, cur, w) -> {
                boolean solid = s.solid(x, y, z);
                int faces = s.solidFaces(x, y, z);
                double v = n.sample(x, y, z);
                if (solid && 6 - faces >= need && v < amt) {
                    return s.emptyNeighbour(x, y, z);
                }
                if (!solid && cur.isReplaceable() && faces >= need && v > 1 - amt) {
                    return s.commonNeighbour(x, y, z);
                }
                return null;
            });
        });
        r.compute(cat, "melt", c -> {
            double dev = deviation(c), limit = Math.clamp(c.args().decimal("threshold", 0.5), 0, 1);
            Field[] f = new Field[1];
            blurred(c, ed, Tr.t("sculpt.melt"), dev, f, (s, x, y, z, cur, w) ->
                    s.solid(x, y, z) && 1 - (1 - f[0].at(x, y, z)) * w < limit ? s.emptyNeighbour(x, y, z) : null);
        });
        r.compute(cat, "grow", c -> {
            int need = Math.clamp(c.args().integer("neighbours", 1), 1, 6);
            run(c, ed, Tr.t("sculpt.grow"), 1, (s, x, y, z, cur, w) ->
                    cur.getMaterial().isAir() && s.solidFaces(x, y, z) >= need ? s.commonNeighbour(x, y, z) : null);
        });
        // Smear: drags material from the previous brush position (fx,fy,fz) to the current one.
        r.compute(cat, "smear", c -> {
            ActionArgs a = c.args();
            if (!a.has("bx") || !a.has("fx")) {
                throw new IllegalArgumentException(Tr.t("sculpt.smear_is_used_by_dragging_the"));
            }
            int lim = Math.max(1, (int) Math.ceil(a.decimal("radius", 4)));
            int dx = Math.clamp(a.integer("bx", 0) - a.integer("fx", 0), -lim, lim);
            int dy = Math.clamp(a.integer("by", 0) - a.integer("fy", 0), -lim, lim);
            int dz = Math.clamp(a.integer("bz", 0) - a.integer("fz", 0), -lim, lim);
            if (dx == 0 && dy == 0 && dz == 0) {
                return;
            }
            boolean keepAir = a.bool("air", false);
            int margin = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
            run(c, ed, Tr.t("sculpt.smear"), margin, (s, x, y, z, cur, w) -> {
                BlockData src = s.get(x - dx, y - dy, z - dz);
                return src.getMaterial().isAir() && !keepAir ? null : src;
            });
        });
        r.compute(cat, "weld", c -> {
            double dev = deviation(c), limit = Math.clamp(c.args().decimal("threshold", 0.5), 0, 1);
            boolean replace = c.args().bool("replace_solid", false);
            Editor.Fill fill = c.args().bool("existing", false) || !c.args().has("pattern") ? null : ed.fill(c, c.args().require("pattern"));
            Field[] f = new Field[1];
            blurred(c, ed, Tr.t("sculpt.weld"), dev, f, (s, x, y, z, cur, w) -> {
                if (f[0].at(x, y, z) * w <= limit || s.solid(x, y, z) && !replace) {
                    return null;
                }
                return fill != null ? fill.at(x, y, z).data() : s.commonNeighbour(x, y, z);
            });
        });
        r.compute(cat, "distort", c -> {
            ActionArgs a = c.args();
            double amp = Math.clamp(a.decimal("amount", 3), 0, 16);
            boolean each = a.bool("each_axis", false), fade = a.bool("smooth_edges", true);
            double ax = each ? Math.clamp(a.decimal("amount_x", amp), 0, 16) : amp, ay = each ? Math.clamp(a.decimal("amount_y", amp), 0, 16) : amp,
                    az = each ? Math.clamp(a.decimal("amount_z", amp), 0, 16) : amp;
            Noise n = noise(c, "simplex", 10);
            run(c, ed, Tr.t("sculpt.distort"), (int) Math.ceil(Math.max(ax, Math.max(ay, az))) + 1, true, (s, x, y, z, cur, weight) -> {
                double w = fade ? weight : 1;
                int ox = (int) Math.round((n.sample(x, y, z) - 0.5) * 2 * ax * w);
                int oy = (int) Math.round((n.sample(x + 913, y, z) - 0.5) * 2 * ay * w);
                int oz = (int) Math.round((n.sample(x, y, z + 913) - 0.5) * 2 * az * w);
                return s.get(x + ox, y + oy, z + oz);
            });
        });
        r.compute(cat, "displace", c -> {
            double amp = Math.clamp(c.args().decimal("amount", 4), 0, 32);
            Noise n = noise(c, "simplex", 16);
            int m = (int) Math.ceil(amp) + 1;
            run(c, ed, Tr.t("sculpt.displace"), m, (s, x, y, z, cur, w) -> {
                int oy = (int) Math.round((n.sample(x, 0, z) - 0.5) * 2 * amp * w);
                return s.get(x, y - oy, z);
            });
        });
        r.compute(cat, "shatter", c -> {
            ActionArgs a = c.args();
            double width = Math.clamp(a.decimal("width", 1), 0.1, 16) / 2;
            String along = a.string("dims", "3d");
            Noise v = new Noise(NoiseType.VORONOI_EDGES, NoiseOptions.read(a, 6), a.integer("seed", 7));
            Editor.Fill fill = a.bool("active", false) ? ed.fill(c, a.require("pattern")) : null;
            run(c, ed, Tr.t("sculpt.shatter"), 1, (s, x, y, z, cur, w) -> {
                if (!s.solid(x, y, z) || v.crack(along.equals("x") ? 0 : x + 0.5, along.equals("y") ? 0 : y + 0.5, along.equals("z") ? 0 : z + 0.5) >= width * w) {
                    return null;
                }
                return fill != null ? fill.at(x, y, z).data() : s.emptyNeighbour(x, y, z);
            });
        });
        r.compute(cat, "extrude", c -> {
            ActionArgs a = c.args();
            Direction d = Direction.byId(a.string("dir", "up"));
            int len = Math.clamp(a.integer("amount", 1), 1, 64);
            run(c, ed, Tr.t("sculpt.extrude"), len + 1, (s, x, y, z, cur, w) -> {
                if (!cur.getMaterial().isAir()) {
                    return null;
                }
                for (int i = 1; i <= len; i++) {
                    int sx = x - d.dx * i, sy = y - d.dy * i, sz = z - d.dz * i;
                    if (s.solid(sx, sy, sz)) {
                        // Only extrude from the original surface facing the direction.
                        for (int j = 1; j < i; j++) {
                            if (s.solid(x - d.dx * j, y - d.dy * j, z - d.dz * j)) {
                                return null;
                            }
                        }
                        return s.get(sx, sy, sz);
                    }
                }
                return null;
            });
        });
        r.compute(cat, "blend", c -> {
            // Dithered mixing across material borders: each solid cell may take a random neighbour's block.
            double amt = Math.clamp(c.args().decimal("amount", 0.5), 0, 1);
            Noise n = noise(c, "white", 1);
            run(c, ed, Tr.t("sculpt.blend"), 1, (s, x, y, z, cur, w) -> {
                if (!s.solid(x, y, z) || n.sample(x, y, z) > amt) {
                    return null;
                }
                int k = (int) (n.hash01(x, y, z, 9) * 6);
                int[] f = Snapshot.FACES[k];
                return s.solid(x + f[0], y + f[1], z + f[2]) ? s.get(x + f[0], y + f[1], z + f[2]) : null;
            });
        });

        // ------------------------------------------------------ painting
        r.compute(cat, "paint", c -> {
            String source = c.args().string("source", "active");
            if (source.equals("gradient")) {
                ActionArgs a = c.args();
                gradient(c.with(new ActionArgs(new java.util.HashMap<>(a.asMap())).put("axis", "radial").put("surface", a.bool("surface", true))), ed);
                return;
            }
            Editor.Fill fill = source.equals("active") ? ed.fill(c, c.args().require("pattern")) : ClipboardModule.cells(c, ed, source.equals("stamped"));
            Restyle style = new Restyle(c, ed);
            int depth = Math.clamp(c.args().integer("depth", 1), 1, 16);
            boolean surface = c.args().bool("surface", true);
            run(c, ed, Tr.t("sculpt.paint"), depth, (s, x, y, z, cur, w) -> {
                if (!s.solid(x, y, z)) {
                    return null;
                }
                for (int d = 1; d <= depth && surface; d++) {
                    for (int[] f : Snapshot.FACES) {
                        if (!s.solid(x + f[0] * d, y + f[1] * d, z + f[2] * d)) {
                            return styled(style, cur, fill.at(x, y, z));
                        }
                    }
                }
                return surface ? null : styled(style, cur, fill.at(x, y, z));
            });
        });
        r.compute(cat, "noise_paint", c -> {
            // The pattern's blocks in order: by their shares, or by the limits in `limits`.
            ActionArgs a = c.args();
            Pattern p = Pattern.parse(a.require("pattern"));
            BlockData[] blocks = ed.codec().resolve(p);
            Noise n = noise(c, "simplex", 8);
            double threshold = Math.clamp(a.decimal("threshold", 0), 0, 1);
            boolean surface = a.bool("surface", true);
            NoiseBlocks which = a.string("spread", "share").equals("limit") ? NoiseBlocks.limits(blocks.length, a.string("limits", ""))
                    : NoiseBlocks.shares(n, p.entries().stream().mapToDouble(Pattern.Entry::weight).toArray());
            Restyle style = new Restyle(c, ed);
            run(c, ed, Tr.t("sculpt.noise_paint"), 1, (s, x, y, z, cur, w) -> {
                if (!s.solid(x, y, z) || (surface && s.solidFaces(x, y, z) == 6)) {
                    return null;
                }
                double v = n.sample(x, y, z);
                return v < threshold ? null : style.of(cur, blocks[which.at(v)]);
            });
        });
        r.compute(cat, "gradient", c -> gradient(c, ed));
        r.compute(cat, "sculpt_add", c -> sculpt(c, ed, false));
        r.compute(cat, "sculpt_remove", c -> sculpt(c, ed, true));
        r.compute(cat, "rock", c -> rock(c, ed));
    }

    private static BlockData styled(Restyle style, BlockData cur, Target t) {
        return t == null ? null : style.of(cur, t.data());
    }

    /**
     * Gradient through the pattern's blocks (in order) along an axis ({@code axis=y|x|z}) or
     * the brush radius ({@code axis=radial}), dithered with ordered (Bayer) or random noise.
     */
    private static void gradient(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        Box b = reg.bounds();
        BlockData[] blocks = ed.codec().resolve(Pattern.parse(c.args().require("pattern")));
        String axis = c.args().string("axis", "y");
        String dither = c.args().string("dither", "bayer");
        boolean onlySolid = c.args().bool("only_solid", true);
        BlockPos ctr = ed.centre(c, reg);
        double radius = Math.max(1, c.args().decimal("radius", Math.max(b.sizeX(), b.sizeZ()) / 2.0));
        Noise white = new Noise(NoiseType.WHITE, 1, 99);
        ActionArgs g = c.args();
        double x1 = g.decimal("x1", 0), y1 = g.decimal("y1", 0), z1 = g.decimal("z1", 0);
        double vx = g.decimal("x2", 0) - x1, vy = g.decimal("y2", 0) - y1, vz = g.decimal("z2", 0) - z1, len2 = Math.max(1e-6, vx * vx + vy * vy + vz * vz);
        String curve = g.string("interpolation", "linear");
        boolean clamp = g.bool("clamp", false), surface = g.bool("surface", false);
        Restyle style = new Restyle(c, ed);
        java.util.Set<BlockData> own = g.bool("merge", false) ? java.util.Set.of(java.util.Arrays.stream(blocks).distinct().toArray(BlockData[]::new)) : java.util.Set.of();
        run(c, ed, Tr.t("sculpt.gradient"), 1, (s, x, y, z, cur, w) -> {
            if (onlySolid && !s.solid(x, y, z) || surface && s.solidFaces(x, y, z) == 6 || own.contains(cur)) {
                return null;
            }
            double t = switch (axis) {
                case "x" -> (x - b.min().x()) / (double) Math.max(1, b.sizeX() - 1);
                case "z" -> (z - b.min().z()) / (double) Math.max(1, b.sizeZ() - 1);
                case "plane" -> ((x + 0.5 - x1) * vx + (y + 0.5 - y1) * vy + (z + 0.5 - z1) * vz) / len2;
                case "sphere" -> Math.sqrt(((x + 0.5 - x1) * (x + 0.5 - x1) + (y + 0.5 - y1) * (y + 0.5 - y1) + (z + 0.5 - z1) * (z + 0.5 - z1)) / len2);
                case "radial" -> Math.sqrt((x - ctr.x()) * (x - ctr.x()) + (y - ctr.y()) * (y - ctr.y()) + (z - ctr.z()) * (z - ctr.z())) / radius;
                default -> (y - b.min().y()) / (double) Math.max(1, b.sizeY() - 1);
            };
            if (clamp && (t < 0 || t > 1)) {
                return null;
            }
            t = Math.clamp(t, 0, 1);
            if (curve.equals("nearest")) {
                return style.of(cur, blocks[Math.min(blocks.length - 1, (int) (t * blocks.length))]);
            }
            t *= blocks.length - 1;
            double frac = t - Math.floor(t);
            if (curve.equals("bezier")) {
                t = Math.floor(t) + frac * frac * (3 - 2 * frac);
                frac = t - Math.floor(t);
            }
            double thr = switch (dither) {
                case "none" -> 0.5;
                case "random" -> white.sample(x, y, z);
                default -> bayer(x, y, z);
            };
            int i = (int) Math.floor(t) + (frac > thr ? 1 : 0);
            return style.of(cur, blocks[Math.clamp(i, 0, blocks.length - 1)]);
        });
    }

    private static final int[][] BAYER4 = { { 0, 8, 2, 10 }, { 12, 4, 14, 6 }, { 3, 11, 1, 9 }, { 15, 7, 13, 5 } };

    static double bayer(int x, int y, int z) {
        return (BAYER4[Math.floorMod(x + y, 4)][Math.floorMod(z + y * 2, 4)] + 0.5) / 16.0;
    }

    /**
     * A ball of rock, made uneven by noise, smoothed, and melded into what is around it:
     * {@code noise_radius}, {@code roughness}, {@code seed}, {@code deviation}, {@code meld} (0 to 3).
     */
    private static void rock(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        BlockPos p = a.has("bx") ? new BlockPos(a.integer("bx", 0), a.integer("by", 0), a.integer("bz", 0)) : OperationsModule.requirePos(c);
        double r = Math.clamp(a.decimal("radius", 4), 1, ed.settings().maxBrushRadius());
        double rough = Math.clamp(a.decimal("roughness", 0.35), 0, 1), flat = Math.clamp(a.decimal("flatten", 1), 0.1, 2), dev = Math.clamp(a.decimal("deviation", 1), 0, 8);
        double meld = Math.clamp(a.decimal("meld", 1), 0, 6) / 3;
        Noise n = new Noise(NoiseType.SIMPLEX, Math.max(1, a.decimal("noise_radius", Math.max(1.5, r / 2))), a.integer("seed", (int) Editor.seed(c)));
        int out = (int) Math.ceil(r * (1 + rough)) + 1 + (dev > 0 ? 1 : 0);
        int wider = Field.reach(Math.max(1, dev));
        Box cells = new Box(p, p).expand(out, (int) Math.ceil(out * Math.max(1, flat)), out), wide = cells.expand(wider, wider, wider);
        ed.checkVolume(c.player(), cells.volume());
        Snapshot s = new Snapshot(c.view(), wide);
        Field ball = new Field(wide, (x, y, z) -> {
            double dx = (x - p.x()) / r, dy = (y - p.y()) / (r * flat), dz = (z - p.z()) / r;
            return Math.sqrt(dx * dx + dy * dy + dz * dz) + (n.sample(x, y, z) - 0.5) * 2 * rough <= 1 ? 1 : 0;
        });
        // Corners between the rock and what is there already are fuller than flat ground.
        Field both = new Field(wide, (x, y, z) -> s.solid(x, y, z) || ball.at(x, y, z) > 0 ? 1 : 0).blur(Math.max(1, dev));
        Field rock = new Field(wide, ball::at).blur(dev);
        VoxelSet set = new VoxelSet(cells);
        boolean replace = a.bool("replace_solid", false);
        for (BlockPos q : cells) {
            double v = rock.at(q.x(), q.y(), q.z());
            if ((v > 0.5 || meld > 0 && v > 0.02 && both.at(q.x(), q.y(), q.z()) > 0.75 - 0.25 * meld) && (replace || !s.solid(q.x(), q.y(), q.z()))) {
                set.add(q.x(), q.y(), q.z());
            }
        }
        if (!a.has("pattern")) {
            a.put("pattern", "minecraft:stone,minecraft:andesite,minecraft:cobblestone");
        }
        GeneratorModule.place(c, ed, Tr.t("sculpt.rock"), set, 0, 0, 0);
    }

    /** The smoothing of weld, melt and smooth: the standard deviation of the blur, in blocks. */
    private static double deviation(Ctx c) {
        return Math.clamp(c.args().decimal("deviation", 2), 0.3, 8);
    }

    /** A rule on how full the surroundings of each cell are, 0 to 1. */
    private static void blurred(Ctx c, Editor ed, String label, double dev, Field[] f, CellRule rule) {
        Box b = ed.target(c).bounds();
        int m = Field.reach(dev);
        ed.checkVolume(c.player(), b.volume());
        Snapshot s = new Snapshot(c.view(), b.expand(m, m, m));
        f[0] = new Field(s.box, (x, y, z) -> s.solid(x, y, z) ? 1 : 0).blur(dev);
        run(c, ed, label, 1, true, rule);
    }

    /**
     * Gaussian smoothing that keeps the number of blocks: as many cells as were solid before (times {@code ratio}) stay
     * solid, the fullest ones. {@code mode=melt} never adds more than the blur alone would, {@code grow} never fewer.
     */
    private static void smooth(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        double dev = deviation(c), ratio = Math.clamp(a.decimal("ratio", 1), 0, 2), strength = Math.clamp(a.decimal("strength", 1), 0, 1);
        String mode = a.string("mode", "stable");
        Region reg = ed.target(c);
        Box b = reg.bounds();
        int m = Field.reach(dev);
        ed.checkVolume(c.player(), b.volume());
        Snapshot s = new Snapshot(c.view(), b.expand(m, m, m));
        Field f = new Field(s.box, (x, y, z) -> s.solid(x, y, z) ? 1 : 0).blur(dev);
        Editor.Weight weight = a.bool("fix_edges", true) ? Editor.weight(c) : (x, y, z) -> 1;
        Editor.BoundMask mask = ed.mask(c, a.string("mask", ""));
        record Cell(int x, int y, int z, boolean solid, double fill) {
        }
        List<Cell> cells = java.util.Arrays.stream(reg.packedPositions()).parallel().mapToObj(packed -> {
            BlockPos p = BlockPos.unpack(packed);
            double w = weight.at(p.x(), p.y(), p.z()) * strength;
            boolean solid = s.solid(p.x(), p.y(), p.z());
            if (w <= 0 || !solid && !s.get(p.x(), p.y(), p.z()).isReplaceable() || !mask.test(p.x(), p.y(), p.z())) {
                return null;
            }
            // A little in favour of how it is now: flat ground stays as it is.
            double now = solid ? 1 : 0;
            return new Cell(p.x(), p.y(), p.z(), solid, now + (f.at(p.x(), p.y(), p.z()) - now) * (w * 0.98));
        }).filter(java.util.Objects::nonNull).sorted(java.util.Comparator.comparingDouble(Cell::fill).reversed()).toList();
        long before = cells.stream().filter(Cell::solid).count(), full = cells.stream().filter(x -> x.fill > 0.5).count();
        long keep = Math.round(before * ratio);
        keep = mode.equals("melt") ? Math.min(keep, full) : mode.equals("grow") ? Math.max(keep, full) : keep;
        Plans.MapPlan plan = new Plans.MapPlan();
        for (int i = 0; i < cells.size(); i++) {
            Cell q = cells.get(i);
            if (i < keep == q.solid) {
                continue;
            }
            BlockData d = q.solid ? s.emptyNeighbour(q.x, q.y, q.z) : s.commonNeighbour(q.x, q.y, q.z);
            if (d != null) {
                plan.put(new BlockPos(q.x, q.y, q.z), Target.of(d));
            }
        }
        ed.apply(c, Tr.t("sculpt.smooth"), plan, List.of());
    }

    /**
     * Pulls the surface out along its own direction ({@code remove}: pushes it in), most in the middle of the brush:
     * {@code power} blocks, {@code mask_y} only upwards, {@code denoise} without single blocks and holes.
     */
    private static void sculpt(Ctx c, Editor ed, boolean shiftDown) {
        ActionArgs a = c.args();
        boolean in = a.bool("invert", false) != shiftDown;
        Region reg = ed.target(c);
        Box b = reg.bounds();
        ed.checkVolume(c.player(), b.volume());
        double power = Math.clamp(a.decimal("power", 1.5), 0, 16) * Math.clamp(a.decimal("strength", 1), 0, 1);
        int m = (int) Math.ceil(power) + 2;
        Snapshot s = new Snapshot(c.view(), b.expand(m, m, m));
        BlockPos o = ed.centre(c, reg);
        double r = a.has("bx") ? Math.max(1, a.decimal("radius", 3)) + 0.5 : Math.max(b.sizeX(), Math.max(b.sizeY(), b.sizeZ())) / 2.0;
        double nx = 0, ny = 0, nz = 0;
        for (BlockPos p : b) {
            if (!s.solid(p.x(), p.y(), p.z())) {
                nx += p.x() - o.x();
                ny += p.y() - o.y();
                nz += p.z() - o.z();
            } else {
                nx -= p.x() - o.x();
                ny -= p.y() - o.y();
                nz -= p.z() - o.z();
            }
        }
        double l = Math.sqrt(nx * nx + ny * ny + nz * nz);
        double ux = l < 1e-6 || a.bool("mask_y", false) ? 0 : nx / l, uz = l < 1e-6 || a.bool("mask_y", false) ? 0 : nz / l;
        double uy = l < 1e-6 ? 1 : a.bool("mask_y", false) ? ny < 0 ? -1 : 1 : ny / l;
        double sign = in ? 1 : -1;
        Box around = b.expand(1, 1, 1);
        // Where each cell's block comes from: further in when pulling, further out when pushing.
        java.util.function.Function<BlockPos, BlockPos> from = p -> {
            double dx = p.x() - o.x(), dy = p.y() - o.y(), dz = p.z() - o.z(), up = dx * ux + dy * uy + dz * uz;
            double side = Math.max(0, dx * dx + dy * dy + dz * dz - up * up) / (r * r);
            double h = side >= 1 ? 0 : power * (1 - side) * (1 - side);
            return new BlockPos((int) Math.round(p.x() + sign * ux * h), (int) Math.round(p.y() + sign * uy * h), (int) Math.round(p.z() + sign * uz * h));
        };
        VoxelSet solid = new VoxelSet(around);
        for (BlockPos p : around) {
            BlockPos q = from.apply(p);
            boolean now = s.solid(p.x(), p.y(), p.z()), then = !reg.contains(p.x(), p.y(), p.z()) ? now : s.solid(q.x(), q.y(), q.z());
            if (in ? now && then : now || then) {
                solid.add(p.x(), p.y(), p.z());
            }
        }
        boolean denoise = a.bool("denoise", true);
        Editor.BoundMask mask = ed.mask(c, a.string("mask", ""));
        ed.apply(c, Tr.t(in ? "sculpt.sculpt_remove" : "sculpt.sculpt_add"), Plans.region(reg, (x, y, z, cur) -> {
            boolean then = solid.contains(x, y, z), now = s.solid(x, y, z);
            if (denoise) {
                int n = 0;
                for (int[] d : Snapshot.FACES) {
                    n += solid.contains(x + d[0], y + d[1], z + d[2]) ? 1 : 0;
                }
                then = n >= 5 || n > 1 && then;
            }
            if (then == now || !now && !cur.isReplaceable() || !mask.test(x, y, z)) {
                return null;
            }
            BlockPos q = from.apply(new BlockPos(x, y, z));
            BlockData d = !then ? s.emptyNeighbour(x, y, z) : s.solid(q.x(), q.y(), q.z()) ? s.get(q.x(), q.y(), q.z()) : s.commonNeighbour(x, y, z);
            return d == null ? null : Target.of(d);
        }), List.of());
    }

    /** What painting keeps of the old block: {@code copy_props} its properties, {@code type_replace} its shape as well. */
    static final class Restyle {
        private final boolean copy, type;
        private final BlockCodec codec;
        private final java.util.Map<List<BlockData>, BlockData> known = new java.util.concurrent.ConcurrentHashMap<>();

        Restyle(Ctx c, Editor ed) {
            copy = c.args().bool("copy_props", false);
            type = c.args().bool("type_replace", false);
            codec = ed.codec();
        }

        BlockData of(BlockData old, BlockData painted) {
            if (!copy && !type) {
                return painted;
            }
            return known.computeIfAbsent(List.of(old, painted), k -> {
                BlockData d = type ? HeldBlock.variant(codec, old, painted) : null;
                return HeldBlock.inherit(codec, d == null ? painted : d, old);
            });
        }
    }
}
