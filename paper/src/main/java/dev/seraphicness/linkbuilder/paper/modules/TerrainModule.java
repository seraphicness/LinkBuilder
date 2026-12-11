package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.block.data.BlockData;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Heightmap tools. Each works column by column on the target (brush or selection):
 * find the surface, compute a new height, then move the column's top layers up or down
 * so the surface material is kept.
 */
public final class TerrainModule {

    /** How far above/below the target box the surface may be searched for. */
    private static final int SEARCH = 48;

    private TerrainModule() {
    }

    @FunctionalInterface
    interface HeightFn {
        /** @return new surface height for a column ({@code h} = current; NaN = keep) */
        double height(int x, int z, int h, double weight);
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "terrain";
        r.compute(cat, "height_raise", c -> {
            double amt = c.args().decimal("amount", 1);
            apply(c, ed, Tr.t("terrain.raise_terrain"), (x, z, h, w) -> h + amt * w);
        });
        r.compute(cat, "height_lower", c -> {
            double amt = c.args().decimal("amount", 1);
            apply(c, ed, Tr.t("terrain.lower_terrain"), (x, z, h, w) -> h - amt * w);
        });
        r.compute(cat, "height_flatten", c -> {
            double target = c.args().decimal("height", c.args().integer("by", c.player().getLocation().getBlockY()));
            String dir = c.args().string("direction", "both");
            apply(c, ed, Tr.t("terrain.flatten"), (x, z, h, w) -> {
                if (dir.equals("up") && h >= target || dir.equals("down") && h <= target) {
                    return Double.NaN;
                }
                return h + (target - h) * w;
            });
        });
        r.compute(cat, "height_smooth", c -> smooth(c, ed));
        r.compute(cat, "height_slope", c -> {
            // Linear ramp between two points (x1,y1,z1)→(x2,y2,z2).
            ActionArgs a = c.args();
            double x1 = a.decimal("x1", 0), y1 = a.decimal("y1", 0), z1 = a.decimal("z1", 0);
            double x2 = a.decimal("x2", 0), y2 = a.decimal("y2", 0), z2 = a.decimal("z2", 0);
            double dx = x2 - x1, dz = z2 - z1, len2 = Math.max(1e-6, dx * dx + dz * dz);
            boolean cone = a.string("type", "plane").equals("cone");
            apply(c, ed, Tr.t("terrain.slope"), (x, z, h, w) -> {
                double t = cone ? Math.min(1, Math.sqrt(((x - x1) * (x - x1) + (z - z1) * (z - z1)) / len2)) : Math.clamp(((x - x1) * dx + (z - z1) * dz) / len2, 0, 1);
                return h + (y1 + (y2 - y1) * t - h) * w;
            });
        });
        r.compute(cat, "height_cone", c -> {
            // Cone slope: peak at the centre, falling by `slope` blocks per block of distance.
            ActionArgs a = c.args();
            Region reg = ed.target(c);
            BlockPos ctr = ed.centre(c, reg);
            double peak = a.decimal("height", ctr.y()), slope = a.decimal("slope", 1);
            boolean onlyRaise = a.bool("only_raise", true);
            apply(c, ed, Tr.t("terrain.cone_slope"), (x, z, h, w) -> {
                double d = Math.hypot(x - ctr.x(), z - ctr.z());
                double target = peak - d * slope;
                if (onlyRaise && target <= h) {
                    return Double.NaN;
                }
                return h + (target - h) * w;
            });
        });
        r.compute(cat, "height_plane", c -> {
            // Plane through three points.
            List<double[]> p = c.args().points("points");
            if (p.size() < 3) {
                throw new IllegalArgumentException(Tr.t("terrain.a_plane_slope_needs_3_points"));
            }
            double[] a0 = p.get(0), b0 = p.get(1), c0 = p.get(2);
            double ux = b0[0] - a0[0], uy = b0[1] - a0[1], uz = b0[2] - a0[2];
            double vx = c0[0] - a0[0], vy = c0[1] - a0[1], vz = c0[2] - a0[2];
            double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            if (Math.abs(ny) < 1e-9) {
                throw new IllegalArgumentException(Tr.t("terrain.the_three_points_form_a_vertical"));
            }
            apply(c, ed, Tr.t("terrain.plane_slope"), (x, z, h, w) -> {
                double y = a0[1] - (nx * (x + 0.5 - a0[0]) + nz * (z + 0.5 - a0[2])) / ny;
                return h + (y - h) * w;
            });
        });
        r.compute(cat, "heightmap_image", c -> image(c, ed));
        r.compute(cat, "heightmap_list", c -> {
            File dir = new File(ed.plugin().getDataFolder(), "heightmaps");
            dir.mkdirs();
            String[] names = dir.list((d, n) -> n.toLowerCase().endsWith(".png"));
            List<Map<String, String>> rows = new java.util.ArrayList<>();
            if (names != null) {
                for (String n : names) {
                    rows.add(Map.of("name", n));
                }
            }
            ed.sync().listing(c.player(), "heightmaps", rows);
            c.reply().ok(Tr.t("terrain.heightmaps", rows.size(), dir.getPath()), rows.size());
        });
    }

    /** Surface y of a column: the highest solid block in the search range, or {@code min-1}. */
    static int surface(WorldView w, int x, int z, int top, int bottom) {
        for (int y = top; y >= bottom; y--) {
            if (w.type(x, y, z).isSolid()) {
                return y;
            }
        }
        return bottom - 1;
    }

    static void apply(Ctx c, Editor ed, String label, HeightFn fn) {
        Region reg = ed.target(c);
        Box b = reg.bounds();
        WorldView w = c.view();
        ActionArgs a = c.args();
        int top = Math.min(w.maxY() - 1, b.max().y() + SEARCH), bottom = Math.max(w.minY(), b.min().y() - SEARCH);
        int maxH = a.integer("max_height", w.maxY() - 1), minH = a.integer("min_height", w.minY());
        ed.checkVolume(c.player(), (long) b.sizeX() * b.sizeZ() * (top - bottom + 1) / 4);
        int by = a.integer("by", Integer.MIN_VALUE);
        Editor.Weight weight = columnWeight(a);
        int limit = a.has("by") ? Math.clamp(a.integer("y_limit", 0), 0, 384) : 0;
        Smooth soft = a.decimal("smoothing", 0) > 0 ? new Smooth(w, b, top, bottom, Math.clamp(a.decimal("smoothing", 0), 0, 8)) : null;
        w.preload(b);
        // One plan per x row in parallel; rows never share a position.
        List<Plans.MapPlan> rows = IntStream.rangeClosed(b.min().x(), b.max().x()).parallel().mapToObj(x -> {
            Plans.MapPlan row = new Plans.MapPlan();
            for (int z = b.min().z(); z <= b.max().z(); z++) {
                if (!columnIn(reg, x, z)) {
                    continue;
                }
                int h = surface(w, x, z, top, bottom);
                if (h < bottom || limit > 0 && Math.abs(h - by) > limit) {
                    continue;
                }
                double wt = weight.at(x, h, z), nh = fn.height(x, z, h, wt);
                if (!Double.isNaN(nh) && soft != null) {
                    nh += (soft.at(x, z) - h) * Math.min(1, wt);
                }
                if (!Double.isNaN(nh)) {
                    moveColumn(w, row, x, z, h, (int) Math.round(Math.clamp(nh, minH, maxH)));
                }
            }
            return row;
        }).toList();
        ed.apply(c, label, Plans.concat(rows), List.of());
    }

    /** The terrain around each column, blurred. */
    private static final class Smooth {
        private final dev.seraphicness.linkbuilder.common.voxel.Field f;
        private final int y;

        Smooth(WorldView w, Box b, int top, int bottom, double deviation) {
            int m = dev.seraphicness.linkbuilder.common.voxel.Field.reach(deviation);
            y = b.min().y();
            Box flat = new Box(new BlockPos(b.min().x() - m, y, b.min().z() - m), new BlockPos(b.max().x() + m, y, b.max().z() + m));
            w.preload(flat);
            f = new dev.seraphicness.linkbuilder.common.voxel.Field(flat, (x, o, z) -> surface(w, x, z, top, bottom)).blur(deviation);
        }

        double at(int x, int z) {
            return f.at(x, y, z);
        }
    }

    /**
     * How much of the change a column gets: {@code curve} smooth, linear, sphere, sharp or flat over the outer {@code falloff} of the
     * radius, times a square picture of grey values in {@code picture} (base64) if there is one.
     */
    static Editor.Weight columnWeight(ActionArgs a) {
        if (!a.has("bx")) {
            return (x, y, z) -> 1;
        }
        double r = Math.max(0.5, a.decimal("radius", 3) + 0.5), start = 1 - Math.clamp(a.decimal("falloff", 0), 0, 1), strength = Math.clamp(a.decimal("strength", 1), 0, 1);
        int bx = a.integer("bx", 0), bz = a.integer("bz", 0);
        boolean square = a.string("brush_shape", "sphere").equals("cuboid");
        String curve = a.string("curve", "smooth");
        byte[] picture = a.has("picture") ? java.util.Base64.getDecoder().decode(a.require("picture")) : null;
        int side = picture == null ? 0 : (int) Math.sqrt(picture.length);
        if (picture != null && (side < 2 || side * side != picture.length)) {
            throw new IllegalArgumentException(Tr.t("terrain.cannot_read_the_heightmap_image", "brush"));
        }
        return (x, y, z) -> {
            double dx = (x - bx) / r, dz = (z - bz) / r, d = square ? Math.max(Math.abs(dx), Math.abs(dz)) : Math.sqrt(dx * dx + dz * dz);
            if (d > 1) {
                return 0;
            }
            double t = d <= start ? 1 : (1 - d) / Math.max(1e-6, 1 - start);
            double w = strength * switch (curve) {
                case "linear" -> t;
                case "sphere" -> Math.sqrt(1 - (1 - t) * (1 - t));
                case "sharp" -> t * t;
                case "flat" -> 1;
                default -> t * t * (3 - 2 * t);
            };
            if (picture == null) {
                return w;
            }
            double u = (dx + 1) / 2 * (side - 1), v = (dz + 1) / 2 * (side - 1);
            int i = Math.clamp((int) u, 0, side - 2), j = Math.clamp((int) v, 0, side - 2);
            double fu = u - i, fv = v - j;
            double top = (picture[j * side + i] & 255) * (1 - fu) + (picture[j * side + i + 1] & 255) * fu;
            double low = (picture[(j + 1) * side + i] & 255) * (1 - fu) + (picture[(j + 1) * side + i + 1] & 255) * fu;
            return w * (top * (1 - fv) + low * fv) / 255;
        };
    }

    private static boolean columnIn(Region reg, int x, int z) {
        if (reg.isBox()) {
            return true;
        }
        Box b = reg.bounds();
        for (int y = b.min().y(); y <= b.max().y(); y++) {
            if (reg.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Moves the column surface from {@code h} to {@code target}: raising duplicates the
     * sub-surface material and keeps the top block on top; lowering removes from the top
     * and puts the old top block back on the new surface.
     */
    static void moveColumn(WorldView w, Plans.MapPlan plan, int x, int z, int h, int target) {
        if (target == h) {
            return;
        }
        BlockData topBlock = w.data(x, h, z);
        BlockData under = w.data(x, h - 1, z);
        if (under.getMaterial().isAir() || !under.getMaterial().isSolid()) {
            under = topBlock;
        }
        if (target > h) {
            for (int y = h; y < target; y++) {
                plan.put(new BlockPos(x, y, z), Target.of(under));
            }
            plan.put(new BlockPos(x, target, z), Target.of(topBlock));
            // Carry decorations (grass, flowers) up with the surface.
            BlockData deco = w.data(x, h + 1, z);
            if (!deco.getMaterial().isAir() && !deco.getMaterial().isSolid()) {
                plan.put(new BlockPos(x, h + 1 + (target - h), z), Target.of(deco));
                plan.putIfAbsent(new BlockPos(x, h + 1, z), Target.of(under));
            }
        } else {
            BlockData deco = w.data(x, h + 1, z);
            boolean carry = !deco.getMaterial().isAir() && !deco.getMaterial().isSolid();
            for (int y = h + (carry ? 1 : 0); y > target; y--) {
                plan.put(new BlockPos(x, y, z), Target.of(BlockCodec.AIR));
            }
            plan.put(new BlockPos(x, target, z), Target.of(topBlock));
            if (carry) {
                plan.put(new BlockPos(x, target + 1, z), Target.of(deco));
            }
        }
    }

    /** Gaussian-ish box blur of the heightmap, {@code passes} times. */
    private static void smooth(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        Box b = reg.bounds();
        WorldView w = c.view();
        int top = Math.min(w.maxY() - 1, b.max().y() + SEARCH), bottom = Math.max(w.minY(), b.min().y() - SEARCH);
        int k = Math.clamp(c.args().integer("kernel", 2), 1, 8);
        int passes = Math.clamp(c.args().integer("passes", 1), 1, 10);
        int pad = k * passes;
        int sx = b.sizeX() + pad * 2, sz = b.sizeZ() + pad * 2;
        double[][] hm0 = new double[sx][sz];
        w.preload(b.expand(pad, 0, pad));
        IntStream.range(0, sx).parallel().forEach(i -> {
            for (int j = 0; j < sz; j++) {
                hm0[i][j] = surface(w, b.min().x() - pad + i, b.min().z() - pad + j, top, bottom);
            }
        });
        double[][] hm = hm0;
        for (int p = 0; p < passes; p++) {
            double[][] next = new double[sx][sz], cur = hm;
            IntStream.range(0, sx).parallel().forEach(i -> {
                for (int j = 0; j < sz; j++) {
                    double sum = 0;
                    int n = 0;
                    for (int di = -k; di <= k; di++) {
                        for (int dj = -k; dj <= k; dj++) {
                            int ii = i + di, jj = j + dj;
                            if (ii >= 0 && jj >= 0 && ii < sx && jj < sz && cur[ii][jj] >= bottom) {
                                sum += cur[ii][jj];
                                n++;
                            }
                        }
                    }
                    next[i][j] = n == 0 ? cur[i][j] : sum / n;
                }
            });
            hm = next;
        }
        double[][] fin = hm;
        apply(c, ed, Tr.t("terrain.smooth_terrain"), (x, z, h, wgt) -> {
            int i = x - b.min().x() + pad, j = z - b.min().z() + pad;
            return h + (fin[i][j] - h) * wgt;
        });
    }

    /**
     * Custom heightmap from {@code plugins/LinkBuilder/heightmaps/<name>.png} stretched over
     * the target: black = {@code base}, white = {@code base + scale}; {@code mode=set|add|max}.
     */
    private static void image(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        String name = a.require("image").replaceAll("[^A-Za-z0-9_.\\-가-힣]", "");
        File f = new File(new File(ed.plugin().getDataFolder(), "heightmaps"), name.endsWith(".png") ? name : name + ".png");
        BufferedImage img;
        try {
            img = ImageIO.read(f);
        } catch (Exception e) {
            img = null;
        }
        if (img == null) {
            throw new IllegalArgumentException(Tr.t("terrain.cannot_read_the_heightmap_image", f.getName()));
        }
        BufferedImage image = img;
        Box b = ed.target(c).bounds();
        double base = a.decimal("base", b.min().y()), scale = a.decimal("scale", b.sizeY());
        String mode = a.string("mode", "set");
        apply(c, ed, Tr.t("terrain.apply_heightmap"), (x, z, h, w) -> {
            int px = (int) ((x - b.min().x()) / (double) b.sizeX() * image.getWidth());
            int pz = (int) ((z - b.min().z()) / (double) b.sizeZ() * image.getHeight());
            int rgb = image.getRGB(Math.clamp(px, 0, image.getWidth() - 1), Math.clamp(pz, 0, image.getHeight() - 1));
            double lum = (((rgb >> 16) & 255) * 0.299 + ((rgb >> 8) & 255) * 0.587 + (rgb & 255) * 0.114) / 255.0;
            double target = switch (mode) {
                case "add" -> h + lum * scale;
                case "max" -> Math.max(h, base + lum * scale);
                default -> base + lum * scale;
            };
            return h + (target - h) * w;
        });
    }
}
