package dev.seraphicness.linkbuilder.common.terrain;

import java.util.stream.IntStream;

/**
 * Wears down a height field ({@code h[x + z * w]}, in blocks). Seeded and pure: the client's preview
 * and the server's result are the same.
 */
public final class Erosion {

    private static final int STEPS = 48;

    private Erosion() {
    }

    /**
     * Rain: drops run downhill, cut where they speed up and leave their load where they slow down,
     * which makes gullies and fans.
     *
     * @param passes   drops per 2 columns
     * @param strength 0 to 1
     */
    public static void hydraulic(double[] h, int w, int d, int passes, double strength, long seed) {
        if (w < 4 || d < 4) {
            return;
        }
        long drops = (long) w * d * passes / 2, state = seed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
        double erode = 0.35 * strength, deposit = 0.3, capacity = 5;
        for (long n = 0; n < drops; n++) {
            state = mix(state + 0x9E3779B97F4A7C15L);
            double x = 1 + ((state >>> 40) * 0x1p-24) * (w - 3), z = 1 + ((state & 0xFFFFFF) * 0x1p-24) * (d - 3);
            double vx = 0, vz = 0, speed = 1, water = 1, load = 0;
            for (int step = 0; step < STEPS; step++) {
                int ix = (int) x, iz = (int) z, i = ix + iz * w;
                double fx = x - ix, fz = z - iz;
                double a = h[i], b = h[i + 1], c = h[i + w], e = h[i + w + 1];
                double gx = (b - a) * (1 - fz) + (e - c) * fz, gz = (c - a) * (1 - fx) + (e - b) * fx;
                double here = a * (1 - fx) * (1 - fz) + b * fx * (1 - fz) + c * (1 - fx) * fz + e * fx * fz;
                vx = vx * 0.1 - gx * 0.9;
                vz = vz * 0.1 - gz * 0.9;
                double len = Math.hypot(vx, vz);
                if (len < 1e-6) {
                    break;
                }
                vx /= len;
                vz /= len;
                double nx = x + vx, nz = z + vz;
                if (nx < 1 || nz < 1 || nx >= w - 2 || nz >= d - 2) {
                    break;
                }
                double dh = at(h, w, nx, nz) - here;
                double can = Math.max(-dh, 0.02) * speed * water * capacity;
                double change;
                if (load > can || dh > 0) {
                    // Fill a pit only up to its rim.
                    change = dh > 0 ? Math.min(dh, load) : (load - can) * deposit;
                } else {
                    change = -Math.min((can - load) * erode, -dh);
                }
                load -= change;
                h[i] += change * (1 - fx) * (1 - fz);
                h[i + 1] += change * fx * (1 - fz);
                h[i + w] += change * (1 - fx) * fz;
                h[i + w + 1] += change * fx * fz;
                speed = Math.sqrt(Math.max(0, speed * speed - dh * 0.5));
                speed = Math.min(speed, 4);
                water *= 0.96;
                x = nx;
                z = nz;
            }
        }
    }

    /**
     * Frost: material slides off slopes steeper than {@code talus} (blocks per block) to the foot.
     */
    public static void thermal(double[] h, int w, int d, int passes, double talus, double strength) {
        double k = 0.24 * strength;
        double[] cur = h;
        for (int p = 0; p < passes; p++) {
            double[] old = cur.clone(), next = cur;
            IntStream.range(0, d).parallel().forEach(z -> {
                for (int x = 0; x < w; x++) {
                    int i = x + z * w;
                    double sum = 0;
                    sum += x > 0 ? slide(old[i - 1] - old[i], talus) : 0;
                    sum += x < w - 1 ? slide(old[i + 1] - old[i], talus) : 0;
                    sum += z > 0 ? slide(old[i - w] - old[i], talus) : 0;
                    sum += z < d - 1 ? slide(old[i + w] - old[i], talus) : 0;
                    next[i] = old[i] + sum * k;
                }
            });
        }
    }

    private static double slide(double diff, double talus) {
        return diff > talus ? diff - talus : diff < -talus ? diff + talus : 0;
    }

    private static double at(double[] h, int w, double x, double z) {
        int ix = (int) x, iz = (int) z, i = ix + iz * w;
        double fx = x - ix, fz = z - iz;
        return (h[i] * (1 - fx) + h[i + 1] * fx) * (1 - fz) + (h[i + w] * (1 - fx) + h[i + w + 1] * fx) * fz;
    }

    private static long mix(long v) {
        v = (v ^ (v >>> 30)) * 0xBF58476D1CE4E5B9L;
        v = (v ^ (v >>> 27)) * 0x94D049BB133111EBL;
        return v ^ (v >>> 31);
    }
}
