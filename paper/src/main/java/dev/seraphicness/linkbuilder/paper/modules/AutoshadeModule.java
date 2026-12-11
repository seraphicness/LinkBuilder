package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import org.bukkit.Color;
import org.bukkit.block.data.BlockData;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Autoshade: recolours exposed blocks by simulated lighting.
 *
 * <ul>
 *   <li>{@code ao}: ambient occlusion (open neighbourhood fraction)</li>
 *   <li>{@code sun}: Lambert term against a sun direction + shadow ray</li>
 *   <li>{@code gi}: sky visibility from a hemisphere of rays (cheap global illumination)</li>
 * </ul>
 * The {@code palette} (dark → light, or sorted automatically with {@code sort=true}) is indexed
 * by the resulting light value, with Bayer dithering. Sorting uses {@code colors}: the colour the
 * client actually renders for each palette entry (texture average × tint, CraftEngine blocks by
 * their own texture), sent by the mod. Entries it could not sample fall back to the map colour.
 */
public final class AutoshadeModule {

    private AutoshadeModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        r.compute("autoshade", "autoshade", c -> shade(c, ed));
        r.compute("autoshade", "palette_sort", c -> {
            BlockData[] blocks = sorted(ed, c.args().require("pattern"), c.args().string("colors", ""));
            StringBuilder sb = new StringBuilder();
            for (BlockData b : blocks) {
                sb.append(sb.isEmpty() ? "" : ",").append(ed.codec().encode(b));
            }
            c.reply().ok(Tr.t("autoshade.palette_by_brightness", sb), blocks.length);
        });
    }

    static double brightness(BlockData d) {
        try {
            Color col = d.getMapColor();
            return luma(col.getRed(), col.getGreen(), col.getBlue());
        } catch (Throwable t) {
            return 128;
        }
    }

    private static double luma(int r, int g, int b) {
        return r * 0.299 + g * 0.587 + b * 0.114;
    }

    /** Brightness per pattern entry: client texture colour when given ({@code rrggbb}), else map colour. */
    static double[] brightness(BlockData[] blocks, String colors) {
        String[] parts = colors == null || colors.isBlank() ? new String[0] : colors.split(",");
        double[] out = new double[blocks.length];
        for (int i = 0; i < blocks.length; i++) {
            String p = i < parts.length ? parts[i].trim() : "-";
            if (p.matches("[0-9a-fA-F]{6}")) {
                int rgb = Integer.parseInt(p, 16);
                out[i] = luma((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
            } else {
                out[i] = brightness(blocks[i]);
            }
        }
        return out;
    }

    private static BlockData[] sorted(Editor ed, String pattern, String colors) {
        BlockData[] blocks = ed.codec().resolve(Pattern.parse(pattern));
        double[] light = brightness(blocks, colors);
        Integer[] order = new Integer[blocks.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, Comparator.comparingDouble(i -> light[i]));
        BlockData[] out = new BlockData[blocks.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = blocks[order[i]];
        }
        return out;
    }

    private static void shade(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        boolean auto = a.bool("automatic", false);
        BlockData[] palette = auto ? new BlockData[] { dev.seraphicness.linkbuilder.paper.world.BlockCodec.AIR } : a.bool("sort", false) ? sorted(ed, a.require("palette"), a.string("colors", "")) : ed.codec().resolve(Pattern.parse(a.require("palette")));
        String mode = a.string("mode", "combined");
        double sunYaw = Math.toRadians(a.decimal("sun_yaw", 135)), sunPitch = Math.toRadians(a.decimal("sun_pitch", 50));
        double sx = -Math.sin(sunYaw) * Math.cos(sunPitch), sy = Math.sin(sunPitch), sz = Math.cos(sunYaw) * Math.cos(sunPitch);
        int aoRadius = Math.clamp(a.integer("ao_radius", 2), 1, 4);
        int rays = Math.clamp(a.integer("gi_rays", 24), 4, 96);
        int maxDist = Math.clamp(a.integer("ray_length", 24), 4, 64);
        double contrast = Math.clamp(a.decimal("contrast", 1), 0.1, 4);
        boolean dither = a.bool("dither", true);
        boolean filter = a.bool("palette_filter", false); // only recolour blocks already in the palette
        java.util.Set<BlockData> inPalette = new java.util.HashSet<>(Arrays.asList(palette));
        int margin = Math.max(aoRadius, maxDist);
        var reg = ed.target(c);
        ed.checkVolume(c.player(), reg.bounds().volume());
        Snapshot s = new Snapshot(c.view(), reg.bounds().expand(margin, margin, margin));
        double[][] dirs = hemisphere(rays);
        // Lamps: x,y,z,strength
        List<double[]> lamps = new java.util.ArrayList<>();
        for (String l : a.string("lights", "").split(";")) {
            if (!l.isBlank()) {
                lamps.add(Arrays.stream(l.split(",")).mapToDouble(Double::parseDouble).toArray());
            }
        }
        double wAo = Math.clamp(a.decimal("ao", 0.35), 0, 1), wSun = Math.clamp(a.decimal("sun", 0.4), 0, 1), wGi = Math.clamp(a.decimal("gi", 0.25), 0, 1);
        double total = Math.max(1e-6, wAo + wSun + wGi);
        var colors = dev.seraphicness.linkbuilder.paper.world.BlockColors.of(c.player().getUniqueId(), ed.codec());
        int flags = a.integer("flags", 127);
        ed.region(c, Tr.t("autoshade.autoshade"), (x, y, z, cur) -> {
            if (!s.solid(x, y, z) || s.solidFaces(x, y, z) == 6) {
                return null;
            }
            if (filter && !inPalette.contains(cur)) {
                return null;
            }
            double light;
            double ao = ao(s, x, y, z, aoRadius);
            switch (mode) {
                case "ao" -> light = ao;
                case "sun" -> light = direct(s, x, y, z, sx, sy, sz, maxDist, lamps);
                case "gi" -> light = gi(s, x, y, z, dirs, maxDist);
                default -> light = (wAo * ao + (wSun > 0 ? wSun * direct(s, x, y, z, sx, sy, sz, maxDist, lamps) : 0)
                        + (wGi > 0 ? wGi * gi(s, x, y, z, dirs, maxDist) : 0)) / total;
            }
            light = Math.clamp((light - 0.5) * contrast + 0.5, 0, 1);
            if (auto) {
                int rgb = colors.rgb(ed.codec(), cur);
                if (rgb < 0) {
                    return null;
                }
                var lab = dev.seraphicness.linkbuilder.common.math.Lab.of(rgb);
                double shade = 0.6 + 0.55 * (light + (dither ? (SculptModule.bayer(x, y, z) - 0.5) * 0.25 : 0));
                BlockData d = colors.nearest(new dev.seraphicness.linkbuilder.common.math.Lab(Math.clamp(lab.l() * shade, 0, 1), lab.a(), lab.b()).rgb(), flags, 1);
                return d == null || d.equals(cur) ? null : dev.seraphicness.linkbuilder.paper.edit.Target.of(d);
            }
            double t = light * (palette.length - 1);
            int i = (int) Math.floor(t) + (dither && (t - Math.floor(t)) > SculptModule.bayer(x, y, z) ? 1 : 0)
                    + (!dither && (t - Math.floor(t)) >= 0.5 ? 1 : 0);
            return dev.seraphicness.linkbuilder.paper.edit.Target.of(palette[Math.clamp(i, 0, palette.length - 1)]);
        });
    }

    private static double ao(Snapshot s, int x, int y, int z, int r) {
        int open = 0, total = 0;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    if ((dx | dy | dz) == 0) {
                        continue;
                    }
                    total++;
                    if (!s.solid(x + dx, y + dy, z + dz)) {
                        open++;
                    }
                }
            }
        }
        // A flat open surface has ~half its neighbourhood open → map 0.5 to 1.
        return Math.clamp(open / (total * 0.5), 0, 1);
    }

    /** Normal estimated from open faces. */
    private static double[] normal(Snapshot s, int x, int y, int z) {
        double nx = 0, ny = 0, nz = 0;
        for (int[] f : Snapshot.FACES) {
            if (!s.solid(x + f[0], y + f[1], z + f[2])) {
                nx += f[0];
                ny += f[1];
                nz += f[2];
            }
        }
        double l = Math.sqrt(nx * nx + ny * ny + nz * nz);
        return l == 0 ? new double[] { 0, 1, 0 } : new double[] { nx / l, ny / l, nz / l };
    }

    private static boolean blocked(Snapshot s, int x, int y, int z, double dx, double dy, double dz, int maxDist) {
        double px = x + 0.5, py = y + 0.5, pz = z + 0.5;
        for (int i = 1; i <= maxDist * 2; i++) {
            px += dx * 0.5;
            py += dy * 0.5;
            pz += dz * 0.5;
            int bx = (int) Math.floor(px), by = (int) Math.floor(py), bz = (int) Math.floor(pz);
            if ((bx != x || by != y || bz != z) && s.solid(bx, by, bz)) {
                return true;
            }
        }
        return false;
    }

    private static double sun(Snapshot s, int x, int y, int z, double sx, double sy, double sz, int maxDist) {
        double[] n = normal(s, x, y, z);
        double lambert = Math.max(0, n[0] * sx + n[1] * sy + n[2] * sz);
        if (lambert > 0 && blocked(s, x, y, z, sx, sy, sz, maxDist)) {
            lambert *= 0.25;
        }
        return 0.2 + 0.8 * lambert;
    }

    /** Light of the lamps, or of the sun if there are none. */
    private static double direct(Snapshot s, int x, int y, int z, double sx, double sy, double sz, int maxDist, List<double[]> lamps) {
        if (lamps.isEmpty()) {
            return sun(s, x, y, z, sx, sy, sz, maxDist);
        }
        double[] n = normal(s, x, y, z);
        double sum = 0;
        for (double[] l : lamps) {
            double dx = l[0] - x - 0.5, dy = l[1] - y - 0.5, dz = l[2] - z - 0.5, d = Math.max(0.5, Math.sqrt(dx * dx + dy * dy + dz * dz));
            double lambert = Math.max(0, (n[0] * dx + n[1] * dy + n[2] * dz) / d), reach = 16 * (l.length > 3 ? Math.max(0.01, l[3]) : 1);
            if (lambert > 0 && blocked(s, x, y, z, dx / d, dy / d, dz / d, Math.min(maxDist, (int) d))) {
                lambert *= 0.25;
            }
            sum += lambert / (1 + d * d / (reach * reach));
        }
        return Math.min(1, 0.1 + 0.9 * sum);
    }

    private static double gi(Snapshot s, int x, int y, int z, double[][] dirs, int maxDist) {
        double[] n = normal(s, x, y, z);
        int open = 0, used = 0;
        for (double[] d : dirs) {
            // Rotate the upward hemisphere towards the normal by flipping rays that face away.
            double dot = d[0] * n[0] + d[1] * n[1] + d[2] * n[2];
            double dx = dot < 0 ? -d[0] : d[0], dy = dot < 0 ? -d[1] : d[1], dz = dot < 0 ? -d[2] : d[2];
            used++;
            if (!blocked(s, x, y, z, dx, dy, dz, maxDist)) {
                open++;
            }
        }
        return used == 0 ? 1 : (double) open / used;
    }

    /** Fibonacci-sphere directions in the upper hemisphere. */
    private static double[][] hemisphere(int n) {
        double[][] out = new double[n][];
        double golden = Math.PI * (3 - Math.sqrt(5));
        for (int i = 0; i < n; i++) {
            double y = 1 - (i + 0.5) / n;
            double r = Math.sqrt(1 - y * y);
            double t = golden * i;
            out[i] = new double[] { Math.cos(t) * r, y, Math.sin(t) * r };
        }
        return out;
    }
}
