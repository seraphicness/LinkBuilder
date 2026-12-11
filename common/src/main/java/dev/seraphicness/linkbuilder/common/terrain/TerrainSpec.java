package dev.seraphicness.linkbuilder.common.terrain;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/**
 * A generated landscape. The client draws its preview and the server builds from the same numbers.
 *
 * @param size    width of the large features, in blocks
 * @param height  height of the highest parts over the ground
 * @param detail  noise octaves
 * @param warp    how much the features are bent, 0 to 1
 * @param edge    part of the area that blends into the surroundings, 0 to 1
 * @param sharp   ridges: round (0) to sharp (1)
 * @param erosion passes of rain and frost
 */
public record TerrainSpec(Style style, long seed, double size, double height, int detail, double warp, double edge, double sharp, int erosion) {

    public enum Style {
        MOUNTAINS, ALPS, HILLS, PLATEAU, MESA, CLIFFS, DUNES, CANYON, VALLEY, VOLCANO, CRATER, ISLANDS;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static List<String> ids() {
            return Arrays.stream(values()).map(Style::id).toList();
        }

        public static Style byId(String id) {
            return valueOf(id.trim().toUpperCase(Locale.ROOT));
        }
    }

    public TerrainSpec {
        size = Math.clamp(size, 4, 2048);
        height = Math.clamp(height, 0, 2048);
        detail = Math.clamp(detail, 1, 8);
        warp = Math.clamp(warp, 0, 1);
        edge = Math.clamp(edge, 0, 1);
        sharp = Math.clamp(sharp, 0, 1);
        erosion = Math.clamp(erosion, 0, 10);
    }

    public ActionArgs write(ActionArgs a) {
        return a.put("style", style.id()).put("seed", seed).put("size", size).put("height", height).put("detail", detail).put("warp", warp)
                .put("edge", edge).put("sharp", sharp).put("erosion", erosion);
    }

    public static TerrainSpec read(ActionArgs a) {
        return new TerrainSpec(Style.byId(a.string("style", "mountains")), (long) a.decimal("seed", 1), a.decimal("size", 64), a.decimal("height", 40),
                a.integer("detail", 5), a.decimal("warp", 0.3), a.decimal("edge", 0.35), a.decimal("sharp", 0.5), a.integer("erosion", 2));
    }

    /** The level the landscape stands on: the mean ground height along the border of the area. */
    public static double base(double[] ground, int w, int d) {
        double sum = 0;
        int n = 0;
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x += z == 0 || z == d - 1 ? 1 : Math.max(1, w - 1)) {
                sum += ground[x + z * w];
                n++;
            }
        }
        return Math.rint(sum / n);
    }

    /**
     * New ground heights.
     *
     * @param ground current heights, {@code [x + z * w]}
     * @param mode   blend (into the surroundings), add (on top of the ground), max (only raise), set (no blending)
     */
    public double[] apply(double[] ground, int w, int d, String mode) {
        return apply(ground, w, d, mode, TerrainEdits.NONE);
    }

    /** New ground heights, with the strokes made on the preview. */
    public double[] apply(double[] ground, int w, int d, String mode, TerrainEdits edits) {
        double[] shape = shape(w, d);
        edits.apply(shape, w, d);
        return blend(ground, shape, w, d, mode);
    }

    /** New ground heights from heights over the base level ({@link #shape}, perhaps changed). */
    public double[] blend(double[] ground, double[] shape, int w, int d, String mode) {
        double[] out = new double[w * d];
        double base = base(ground, w, d);
        for (int z = 0; z < d; z++) {
            double ez = edge(z, d);
            for (int x = 0; x < w; x++) {
                int i = x + z * w;
                double m = ez * edge(x, w), g = ground[i], to = base + shape[i];
                out[i] = switch (mode) {
                    case "add" -> g + shape[i] * m;
                    case "max" -> Math.max(g, g + (to - g) * m);
                    case "set" -> to;
                    default -> g + (to - g) * m;
                };
            }
        }
        return out;
    }

    private double edge(int i, int n) {
        double band = edge * n / 2;
        return band < 1 ? 1 : smooth((Math.min(i, n - 1 - i) + 0.5) / band);
    }

    /** Heights over the base level, in blocks. */
    public double[] shape(int w, int d) {
        double[] h = new double[w * d];
        Noise noise = new Noise(NoiseType.SIMPLEX, 1, seed);
        double radius = Math.max(2, Math.min(w, d) / 2.0);
        IntStream.range(0, d).parallel().forEach(z -> {
            for (int x = 0; x < w; x++) {
                h[x + z * w] = height * value(noise, x - w / 2.0, z - d / 2.0, w, radius);
            }
        });
        // The highest point reaches the chosen height, whatever part of the noise the area shows.
        double top = Arrays.stream(h).max().orElse(0);
        if (top > 1e-3 && style != Style.CRATER) {
            for (int i = 0; i < h.length; i++) {
                h[i] = h[i] > 0 ? h[i] * height / top : h[i];
            }
        }
        if (erosion > 0) {
            Erosion.hydraulic(h, w, d, erosion, 0.6, seed);
            Erosion.thermal(h, w, d, erosion * 2, 1.6, 0.5);
        }
        return h;
    }

    private double value(Noise n, double bx, double bz, int w, double radius) {
        double x = bx / size, z = bz / size;
        if (warp > 0) {
            double wx = n.fbm(x * 0.8 + 11.3, 7.7, z * 0.8, 3), wz = n.fbm(x * 0.8, 23.1, z * 0.8 + 5.2, 3);
            x += wx * warp * 0.6;
            z += wz * warp * 0.6;
        }
        double soft = n.fbm(x, 0.5, z, detail) * 0.5 + 0.5;
        double r = Math.hypot(bx, bz) / radius;
        return switch (style) {
            case MOUNTAINS -> 0.12 * soft + 0.88 * ridged(n, x * 0.7, z * 0.7) * (0.45 + 0.55 * soft);
            case ALPS -> Math.pow(ridged(n, x * 0.8, z * 0.8), 1.5) * 1.05;
            case HILLS -> smooth(n.fbm(x, 0.5, z, Math.min(detail, 3)) * 0.6 + 0.5);
            case PLATEAU -> step(soft, 0.5, 0.16 - 0.13 * sharp) * 0.92 + 0.08 * soft;
            case MESA -> {
                double v = step(soft, 0.5, 0.2) * 4;
                double f = Math.floor(v);
                yield (f + step(v - f, 0.5, 0.45 - 0.4 * sharp)) / 4;
            }
            case CLIFFS -> {
                double fault = n.fbm(x * 0.5 + 40, 3.3, z * 0.5, 4);
                yield 0.35 * soft + 0.65 * step(fault, 0, 0.12 - 0.11 * sharp) * (0.75 + 0.25 * soft);
            }
            case DUNES -> {
                // A wave with a long windward and a short lee side.
                double p = x * 2 + 0.35 * n.simplex(x, 9.1, z * 0.6), t = p - Math.floor(p);
                double lee = 0.7 + 0.2 * sharp;
                yield (t < lee ? smooth(t / lee) : smooth((1 - t) / (1 - lee))) * (0.35 + 0.65 * soft);
            }
            case CANYON -> {
                double river = Math.abs(n.fbm(x * 0.6, 3.3, z * 0.6, 3));
                double v = Math.clamp(river / 0.3, 0, 1) * 3, f = Math.floor(v);
                yield Math.min(1, (f + step(v - f, 0.4, 0.4 - 0.3 * sharp)) / 3) * 0.92 + 0.08 * soft;
            }
            case VALLEY -> {
                double side = Math.clamp((Math.abs(bx) / (w / 2.0) - 0.15) / 0.85, 0, 1);
                yield Math.pow(side, 1.6) * (0.55 + 0.6 * ridged(n, x * 0.8, z * 0.8));
            }
            case VOLCANO -> {
                double rr = r * (1 + 0.16 * n.fbm(x * 1.5, 1.7, z * 1.5, detail));
                double cone = Math.pow(Math.max(0, 1 - rr), 1.15 + 0.7 * sharp);
                double rim = 0.17, top = Math.pow(1 - rim, 1.15 + 0.7 * sharp);
                yield rr < rim ? top * (0.62 + 0.38 * smooth(rr / rim)) : cone;
            }
            case CRATER -> {
                double rr = r * (1 + 0.1 * n.fbm(x * 1.5, 1.7, z * 1.5, 3)), rim = 0.62;
                yield rr < rim ? -0.7 + 1.05 * Math.pow(rr / rim, 2 + 2 * sharp)
                        : 0.35 * Math.pow(Math.max(0, 1 - (rr - rim) / (1 - rim)), 2) + 0.03 * soft * Math.max(0, 1 - rr);
            }
            case ISLANDS -> {
                double v = soft - 0.5;
                yield v > 0 ? Math.pow(Math.min(1, v * 2.6), 1.1 + 0.6 * sharp) : v * 0.9;
            }
        };
    }

    private double ridged(Noise n, double x, double z) {
        double sum = 0, amp = 0.5, norm = 0, f = 1, weight = 1;
        for (int i = 0; i < detail; i++) {
            double v = 1 - Math.abs(n.simplex(x * f, 0.5 + i * 13.7, z * f));
            v = Math.pow(v, 1 + 1.6 * sharp);
            sum += v * amp * weight;
            norm += amp;
            weight = Math.clamp(v * 1.4, 0, 1);
            amp *= 0.5;
            f *= 2.05;
        }
        return Math.clamp(sum / norm, 0, 1);
    }

    private static double step(double v, double at, double half) {
        return smooth((v - at + half) / (2 * Math.max(1e-3, half)));
    }

    static double smooth(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
