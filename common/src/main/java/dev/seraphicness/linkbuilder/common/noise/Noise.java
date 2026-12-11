package dev.seraphicness.linkbuilder.common.noise;

/**
 * Deterministic 3D noise functions, all returning values in {@code [0, 1]}.
 *
 * <p>Seeded and pure, so the client preview and the server result agree and undo/redo
 * replays exactly.
 */
public final class Noise {

    private static final int[][] GRAD3 = {
            { 1, 1, 0 }, { -1, 1, 0 }, { 1, -1, 0 }, { -1, -1, 0 }, { 1, 0, 1 }, { -1, 0, 1 },
            { 1, 0, -1 }, { -1, 0, -1 }, { 0, 1, 1 }, { 0, -1, 1 }, { 0, 1, -1 }, { 0, -1, -1 } };

    private final NoiseType type;
    private final NoiseOptions o;
    private final long seed;
    private final short[] perm = new short[512];

    /** @param scale feature size in blocks */
    public Noise(NoiseType type, double scale, long seed) {
        this(type, NoiseOptions.of(scale), seed);
    }

    public Noise(NoiseType type, NoiseOptions options, long seed) {
        this.type = type;
        this.o = options;
        this.seed = seed;
        short[] p = new short[256];
        for (short i = 0; i < 256; i++) {
            p[i] = i;
        }
        long s = seed;
        for (int i = 255; i > 0; i--) {
            s = s * 6364136223846793005L + 1442695040888963407L;
            int j = (int) Math.floorMod(s >>> 33, i + 1);
            short t = p[i];
            p[i] = p[j];
            p[j] = t;
        }
        for (int i = 0; i < 512; i++) {
            perm[i] = p[i & 255];
        }
    }

    public double sample(double x, double y, double z) {
        if (!o.volume()) {
            y = 0;
        }
        double sx = x / Math.max(0.01, o.scaleX()), sy = y / Math.max(0.01, o.scaleY()), sz = z / Math.max(0.01, o.scaleZ());
        if (o.octaves() <= 1 || type == NoiseType.WHITE) {
            return layer(x, y, z, sx, sy, sz);
        }
        double sum = 0, norm = 0, amp = 1, f = 1;
        for (int i = 0; i < o.octaves(); i++) {
            // Shifted, so that the octaves do not meet in the origin.
            sum += amp * layer(x, y, z, sx * f + i * 17.3, sy * f + (o.volume() ? i * 31.7 : 0), sz * f - i * 11.9);
            norm += amp;
            amp *= o.gain();
            f *= o.lacunarity();
        }
        return sum / norm;
    }

    private double layer(double x, double y, double z, double sx, double sy, double sz) {
        return switch (type) {
            case SIMPLEX -> Math.clamp(simplex(sx, sy, sz) * 0.5 + 0.5, 0, 1);
            case PERLIN -> Math.clamp(perlin(sx, sy, sz) * 0.5 + 0.5, 0, 1);
            case WHITE -> hash01((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), 0);
            case SPLATTER -> {
                // Thresholded fractal noise: sharp-edged blobs.
                double v = fbm(sx, sy, sz, 3) * 0.5 + 0.5;
                yield v > 0.55 ? 1 : v < 0.45 ? 0 : (v - 0.45) * 10;
            }
            case VORONOI -> cell(sx, sy, sz, true);
            case VORONOI_EDGES -> Math.clamp(1 - edge(sx, sy, sz) * 2, 0, 1);
            case WORLEY -> cell(sx, sy, sz, false);
            case METABALL -> metaball(sx, sy, sz);
        };
    }

    public double fbm(double x, double y, double z, int octaves) {
        double sum = 0, amp = 1, norm = 0, f = 1;
        for (int i = 0; i < octaves; i++) {
            sum += amp * simplex(x * f, y * f, z * f);
            norm += amp;
            amp *= 0.5;
            f *= 2;
        }
        return sum / norm;
    }

    /** Signed simplex noise in roughly [-1, 1] (Gustavson). */
    public double simplex(double xin, double yin, double zin) {
        final double F3 = 1.0 / 3.0, G3 = 1.0 / 6.0;
        double s = (xin + yin + zin) * F3;
        int i = fastFloor(xin + s), j = fastFloor(yin + s), k = fastFloor(zin + s);
        double t = (i + j + k) * G3;
        double x0 = xin - (i - t), y0 = yin - (j - t), z0 = zin - (k - t);
        int i1, j1, k1, i2, j2, k2;
        if (x0 >= y0) {
            if (y0 >= z0) {
                i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
            } else if (x0 >= z0) {
                i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 0; k2 = 1;
            } else {
                i1 = 0; j1 = 0; k1 = 1; i2 = 1; j2 = 0; k2 = 1;
            }
        } else {
            if (y0 < z0) {
                i1 = 0; j1 = 0; k1 = 1; i2 = 0; j2 = 1; k2 = 1;
            } else if (x0 < z0) {
                i1 = 0; j1 = 1; k1 = 0; i2 = 0; j2 = 1; k2 = 1;
            } else {
                i1 = 0; j1 = 1; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
            }
        }
        double x1 = x0 - i1 + G3, y1 = y0 - j1 + G3, z1 = z0 - k1 + G3;
        double x2 = x0 - i2 + 2 * G3, y2 = y0 - j2 + 2 * G3, z2 = z0 - k2 + 2 * G3;
        double x3 = x0 - 1 + 3 * G3, y3 = y0 - 1 + 3 * G3, z3 = z0 - 1 + 3 * G3;
        int ii = i & 255, jj = j & 255, kk = k & 255;
        double n = corner(perm[ii + perm[jj + perm[kk]]] % 12, x0, y0, z0)
                + corner(perm[ii + i1 + perm[jj + j1 + perm[kk + k1]]] % 12, x1, y1, z1)
                + corner(perm[ii + i2 + perm[jj + j2 + perm[kk + k2]]] % 12, x2, y2, z2)
                + corner(perm[ii + 1 + perm[jj + 1 + perm[kk + 1]]] % 12, x3, y3, z3);
        return 32.0 * n;
    }

    private static double corner(int gi, double x, double y, double z) {
        double t = 0.6 - x * x - y * y - z * z;
        if (t < 0) {
            return 0;
        }
        t *= t;
        int[] g = GRAD3[gi];
        return t * t * (g[0] * x + g[1] * y + g[2] * z);
    }

    /** Signed improved Perlin noise in roughly [-1, 1]. */
    public double perlin(double x, double y, double z) {
        int X = fastFloor(x) & 255, Y = fastFloor(y) & 255, Z = fastFloor(z) & 255;
        x -= Math.floor(x);
        y -= Math.floor(y);
        z -= Math.floor(z);
        double u = fade(x), v = fade(y), w = fade(z);
        int A = perm[X] + Y, AA = perm[A] + Z, AB = perm[A + 1] + Z, B = perm[X + 1] + Y, BA = perm[B] + Z, BB = perm[B + 1] + Z;
        return lerp(w, lerp(v, lerp(u, grad(perm[AA], x, y, z), grad(perm[BA], x - 1, y, z)),
                        lerp(u, grad(perm[AB], x, y - 1, z), grad(perm[BB], x - 1, y - 1, z))),
                lerp(v, lerp(u, grad(perm[AA + 1], x, y, z - 1), grad(perm[BA + 1], x - 1, y, z - 1)),
                        lerp(u, grad(perm[AB + 1], x, y - 1, z - 1), grad(perm[BB + 1], x - 1, y - 1, z - 1))));
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    private static double grad(int hash, double x, double y, double z) {
        int h = hash & 15;
        double u = h < 8 ? x : y, v = h < 4 ? y : h == 12 || h == 14 ? x : z;
        return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
    }

    /**
     * Cellular noise. {@code voronoi} → a random value per cell (flat regions);
     * otherwise the distance to the nearest feature point (Worley F1).
     */
    private double cell(double x, double y, double z, boolean voronoi) {
        int cx = fastFloor(x), cy = fastFloor(y), cz = fastFloor(z);
        double best = Double.MAX_VALUE, second = Double.MAX_VALUE, third = Double.MAX_VALUE;
        double bestValue = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int gx = cx + dx, gy = cy + dy, gz = cz + dz;
                    double px = point(gx, gy, gz, 1, gx), py = point(gx, gy, gz, 2, gy), pz = point(gx, gy, gz, 3, gz);
                    double d = (px - x) * (px - x) + (py - y) * (py - y) + (pz - z) * (pz - z);
                    if (d < best) {
                        third = second;
                        second = best;
                        best = d;
                        bestValue = hash01(gx, gy, gz, 4);
                    } else if (d < second) {
                        third = second;
                        second = d;
                    } else if (d < third) {
                        third = d;
                    }
                }
            }
        }
        return voronoi ? bestValue : Math.clamp((o.w1() * Math.sqrt(best) + o.w2() * Math.sqrt(second) + o.w3() * Math.sqrt(third)) / 1.2, 0, 1);
    }

    /** A coordinate of a cell's point: the middle of the cell, moved by at most half a cell. */
    private double point(int gx, int gy, int gz, int salt, int g) {
        return g + 0.5 + (hash01(gx, gy, gz, salt) - 0.5) * o.jitter();
    }

    /** Distance to the nearest border between two cells, in cells. */
    private double edge(double x, double y, double z) {
        int cx = fastFloor(x), cy = fastFloor(y), cz = fastFloor(z);
        double best = Double.MAX_VALUE, ax = 0, ay = 0, az = 0;
        for (int pass = 0; pass < 2; pass++) {
            double border = Double.MAX_VALUE;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        int gx = cx + dx, gy = cy + dy, gz = cz + dz;
                        double px = point(gx, gy, gz, 1, gx) - x, py = point(gx, gy, gz, 2, gy) - y, pz = point(gx, gy, gz, 3, gz) - z;
                        if (pass == 0) {
                            double d = px * px + py * py + pz * pz;
                            if (d < best) {
                                best = d;
                                ax = px;
                                ay = py;
                                az = pz;
                            }
                        } else {
                            double nx = px - ax, ny = py - ay, nz = pz - az, l = Math.sqrt(nx * nx + ny * ny + nz * nz);
                            if (l > 1e-9) {
                                border = Math.min(border, ((px + ax) * nx + (py + ay) * ny + (pz + az) * nz) / (2 * l));
                            }
                        }
                    }
                }
            }
            if (pass == 1) {
                return border;
            }
        }
        return 0;
    }

    /** Distance to the nearest crack of {@link NoiseType#VORONOI_EDGES}, in blocks. */
    public double crack(double x, double y, double z) {
        return edge(x / Math.max(0.01, o.scaleX()), y / Math.max(0.01, o.scaleY()), z / Math.max(0.01, o.scaleZ())) * o.scaleX();
    }

    /** {@code n} ascending values this noise takes, for shares that do not depend on its shape. */
    public double[] spread(int n) {
        double[] v = new double[n];
        for (int i = 0; i < n; i++) {
            v[i] = sample(i * 7.31 + 0.5, i * 3.77 % 97, i * 13.17 % 1013);
        }
        java.util.Arrays.sort(v);
        return v;
    }

    /** Sum of inverse-square fields of one random ball per cell, mapped to [0,1) by f/(f+1). */
    private double metaball(double x, double y, double z) {
        int cx = fastFloor(x), cy = fastFloor(y), cz = fastFloor(z);
        double field = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int gx = cx + dx, gy = cy + dy, gz = cz + dz;
                    double px = point(gx, gy, gz, 1, gx), py = point(gx, gy, gz, 2, gy), pz = point(gx, gy, gz, 3, gz);
                    double r = (0.15 + 0.2 * hash01(gx, gy, gz, 5)) * o.range();
                    double d = (px - x) * (px - x) + (py - y) * (py - y) + (pz - z) * (pz - z);
                    field += r * r / Math.max(1e-4, d);
                }
            }
        }
        return field / (field + 1);
    }

    public double hash01(int x, int y, int z, int salt) {
        long h = seed ^ (salt * 0x9E3779B97F4A7C15L);
        h ^= x * 0xBF58476D1CE4E5B9L;
        h = Long.rotateLeft(h, 31) ^ (y * 0x94D049BB133111EBL);
        h = Long.rotateLeft(h, 27) ^ (z * 0xD6E8FEB86659FD93L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }

    private static int fastFloor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }
}
