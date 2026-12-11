package dev.seraphicness.linkbuilder.common.voxel;

import dev.seraphicness.linkbuilder.common.math.Rotation3;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Clipboard resampling: arbitrary yaw rotation and per-axis scaling.
 *
 * <ul>
 *   <li>{@link Algorithm#NEAREST}: inverse-mapped nearest neighbour.</li>
 *   <li>{@link Algorithm#SCALE2X} / {@link Algorithm#SCALE3X}: EPX pixel-art upscaling applied
 *       to every horizontal layer (and layers repeated vertically), then nearest for the rest.</li>
 *   <li>{@link Algorithm#ROTSPRITE}: upscale ×8 with Scale2x thrice, rotate nearest, then
 *       downsample by taking the most common value of each 8×8 block — keeps thin lines
 *       intact under odd angles.</li>
 * </ul>
 */
public final class Resample {

    public enum Algorithm {
        NEAREST, SCALE2X, SCALE3X, ROTSPRITE;

        public static Algorithm byId(String id) {
            return valueOf(id.trim().toUpperCase(Locale.ROOT));
        }
    }

    private Resample() {
    }

    public static Grid transform(Grid src, double yawDeg, double scaleX, double scaleY, double scaleZ, Algorithm algo) {
        return switch (algo) {
            case NEAREST -> nearest(src, yawDeg, scaleX, scaleY, scaleZ);
            case SCALE2X -> nearest(epx(src, 2), yawDeg, scaleX / 2, scaleY / 2, scaleZ / 2);
            case SCALE3X -> nearest(epx(src, 3), yawDeg, scaleX / 3, scaleY / 3, scaleZ / 3);
            case ROTSPRITE -> {
                Grid big = epx(epx(epx(src, 2), 2), 2);
                Grid rotated = nearest(big, yawDeg, scaleX, scaleY, scaleZ);
                yield downsampleMode(rotated, 8);
            }
        };
    }

    /** Inverse mapping about the grid centre; output grid is the rotated/scaled bounding box. */
    public static Grid nearest(Grid src, double yawDeg, double kx, double ky, double kz) {
        double rad = Math.toRadians(yawDeg);
        double cos = Math.cos(rad), sin = Math.sin(rad);
        double hx = src.sx * kx / 2.0, hz = src.sz * kz / 2.0;
        double ox = Math.abs(hx * cos) + Math.abs(hz * sin), oz = Math.abs(hx * sin) + Math.abs(hz * cos);
        int nx = Math.max(1, (int) Math.round(ox * 2)), nz = Math.max(1, (int) Math.round(oz * 2));
        int ny = Math.max(1, (int) Math.round(src.sy * ky));
        Grid out = new Grid(nx, ny, nz);
        for (int y = 0; y < ny; y++) {
            int syi = (int) Math.floor((y + 0.5) / ky);
            for (int z = 0; z < nz; z++) {
                for (int x = 0; x < nx; x++) {
                    double dx = x + 0.5 - nx / 2.0, dz = z + 0.5 - nz / 2.0;
                    // Inverse rotate, then inverse scale.
                    double rx = dx * cos + dz * sin, rz = -dx * sin + dz * cos;
                    int sxi = (int) Math.floor(rx / kx + src.sx / 2.0);
                    int szi = (int) Math.floor(rz / kz + src.sz / 2.0);
                    out.set(x, y, z, src.get(sxi, syi, szi));
                }
            }
        }
        return out;
    }

    /**
     * Any rotation plus per-axis scale about the grid centre; the output is the bounding box of the
     * turned grid. Upscaling algorithms smooth the source first, as in {@link #transform}.
     */
    public static Grid rotate(Grid src, Rotation3 r, double kx, double ky, double kz, Algorithm algo) {
        return switch (algo) {
            case NEAREST -> nearest(src, r, kx, ky, kz);
            case SCALE2X -> nearest(epx(src, 2), r, kx / 2, ky / 2, kz / 2);
            case SCALE3X -> nearest(epx(src, 3), r, kx / 3, ky / 3, kz / 3);
            case ROTSPRITE -> downsampleMode(nearest(epx(epx(src, 2), 2), r, kx, ky, kz), 4);
        };
    }

    private static Grid nearest(Grid src, Rotation3 r, double kx, double ky, double kz) {
        double[] m = r.matrix(), h = { src.sx * kx / 2, src.sy * ky / 2, src.sz * kz / 2 };
        int[] n = new int[3];
        for (int i = 0; i < 3; i++) {
            n[i] = (int) Math.max(1, Math.round(2 * (Math.abs(m[i * 3]) * h[0] + Math.abs(m[i * 3 + 1]) * h[1] + Math.abs(m[i * 3 + 2]) * h[2])));
        }
        Grid out = new Grid(n[0], n[1], n[2]);
        java.util.stream.IntStream.range(0, n[1]).parallel().forEach(y -> {
            for (int z = 0; z < n[2]; z++) {
                for (int x = 0; x < n[0]; x++) {
                    double[] p = r.applyInverse(x + 0.5 - n[0] / 2.0, y + 0.5 - n[1] / 2.0, z + 0.5 - n[2] / 2.0);
                    out.set(x, y, z, src.get((int) Math.floor(p[0] / kx + src.sx / 2.0), (int) Math.floor(p[1] / ky + src.sy / 2.0),
                            (int) Math.floor(p[2] / kz + src.sz / 2.0)));
                }
            }
        });
        return out;
    }

    /** EPX / Scale2x (factor 2) or Scale3x (factor 3) on every XZ layer; layers repeated in Y. */
    public static Grid epx(Grid s, int f) {
        Grid out = new Grid(s.sx * f, s.sy * f, s.sz * f);
        for (int y = 0; y < s.sy; y++) {
            for (int z = 0; z < s.sz; z++) {
                for (int x = 0; x < s.sx; x++) {
                    int e = s.get(x, y, z);
                    int b = z > 0 ? s.get(x, y, z - 1) : e, h = z < s.sz - 1 ? s.get(x, y, z + 1) : e;
                    int d = x > 0 ? s.get(x - 1, y, z) : e, fR = x < s.sx - 1 ? s.get(x + 1, y, z) : e;
                    int[][] cell = new int[f][f];
                    for (int[] row : cell) {
                        java.util.Arrays.fill(row, e);
                    }
                    if (b != h && d != fR) {
                        if (f == 2) {
                            cell[0][0] = d == b ? d : e;
                            cell[0][1] = b == fR ? fR : e;
                            cell[1][0] = d == h ? d : e;
                            cell[1][1] = h == fR ? fR : e;
                        } else {
                            int a = z > 0 && x > 0 ? s.get(x - 1, y, z - 1) : e, c = z > 0 && x < s.sx - 1 ? s.get(x + 1, y, z - 1) : e;
                            int g = z < s.sz - 1 && x > 0 ? s.get(x - 1, y, z + 1) : e, i = z < s.sz - 1 && x < s.sx - 1 ? s.get(x + 1, y, z + 1) : e;
                            cell[0][0] = d == b ? d : e;
                            cell[0][1] = (d == b && e != c) || (b == fR && e != a) ? b : e;
                            cell[0][2] = b == fR ? fR : e;
                            cell[1][0] = (d == b && e != g) || (d == h && e != a) ? d : e;
                            cell[1][2] = (b == fR && e != i) || (h == fR && e != c) ? fR : e;
                            cell[2][0] = d == h ? d : e;
                            cell[2][1] = (d == h && e != i) || (h == fR && e != g) ? h : e;
                            cell[2][2] = h == fR ? fR : e;
                        }
                    }
                    for (int yy = 0; yy < f; yy++) {
                        for (int zz = 0; zz < f; zz++) {
                            for (int xx = 0; xx < f; xx++) {
                                out.set(x * f + xx, y * f + yy, z * f + zz, cell[zz][xx]);
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    /** Most common value per {@code f}³ block (air only wins if it is the majority). */
    public static Grid downsampleMode(Grid s, int f) {
        Grid out = new Grid(Math.max(1, (s.sx + f - 1) / f), Math.max(1, (s.sy + f - 1) / f), Math.max(1, (s.sz + f - 1) / f));
        Map<Integer, Integer> counts = new HashMap<>();
        for (int y = 0; y < out.sy; y++) {
            for (int z = 0; z < out.sz; z++) {
                for (int x = 0; x < out.sx; x++) {
                    counts.clear();
                    int total = 0;
                    for (int yy = 0; yy < f; yy++) {
                        for (int zz = 0; zz < f; zz++) {
                            for (int xx = 0; xx < f; xx++) {
                                int ax = x * f + xx, ay = y * f + yy, az = z * f + zz;
                                if (ax < s.sx && ay < s.sy && az < s.sz) {
                                    counts.merge(s.get(ax, ay, az), 1, Integer::sum);
                                    total++;
                                }
                            }
                        }
                    }
                    int best = 0, bestN = -1;
                    for (Map.Entry<Integer, Integer> e : counts.entrySet()) {
                        if (e.getKey() != 0 && e.getValue() > bestN) {
                            best = e.getKey();
                            bestN = e.getValue();
                        }
                    }
                    int air = counts.getOrDefault(0, 0);
                    out.set(x, y, z, air * 2 > total ? 0 : best);
                }
            }
        }
        return out;
    }
}
