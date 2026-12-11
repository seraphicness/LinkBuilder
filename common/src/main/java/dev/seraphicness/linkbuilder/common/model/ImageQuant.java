package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.Lab;

/** An image stretched to a grid of cells, each cell the palette entry nearest in colour, optionally with Floyd–Steinberg dithering. */
public final class ImageQuant {

    private ImageQuant() {
    }

    /**
     * @param argb    the image, row by row from the top left
     * @param palette {@code 0xRRGGBB} per entry
     * @return palette index per cell (row by row, {@code w × h}), -1 where the image is mostly transparent
     */
    public static int[] quantize(int[] argb, int iw, int ih, int w, int h, int[] palette, boolean dither) {
        int[] out = new int[w * h];
        if (palette.length == 0) {
            java.util.Arrays.fill(out, -1);
            return out;
        }
        Lab[] labs = new Lab[palette.length];
        for (int i = 0; i < palette.length; i++) {
            labs[i] = Lab.of(palette[i]);
        }
        double[][] rgb = new double[w * h][];
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                rgb[v * w + u] = average(argb, iw, ih, (double) u / w * iw, (double) (u + 1) / w * iw, (double) v / h * ih, (double) (v + 1) / h * ih);
            }
        }
        java.util.Map<Integer, Integer> cache = new java.util.HashMap<>();
        for (int v = 0; v < h; v++) {
            for (int u = 0; u < w; u++) {
                double[] c = rgb[v * w + u];
                if (c == null) {
                    out[v * w + u] = -1;
                    continue;
                }
                int r = clamp(c[0]), g = clamp(c[1]), b = clamp(c[2]);
                int key = r << 16 | g << 8 | b;
                int best = cache.computeIfAbsent(key, k -> nearest(labs, Lab.of(k)));
                out[v * w + u] = best;
                if (dither) {
                    int p = palette[best];
                    double er = c[0] - (p >> 16 & 255), eg = c[1] - (p >> 8 & 255), eb = c[2] - (p & 255);
                    spread(rgb, w, h, u + 1, v, er, eg, eb, 7 / 16.0);
                    spread(rgb, w, h, u - 1, v + 1, er, eg, eb, 3 / 16.0);
                    spread(rgb, w, h, u, v + 1, er, eg, eb, 5 / 16.0);
                    spread(rgb, w, h, u + 1, v + 1, er, eg, eb, 1 / 16.0);
                }
            }
        }
        return out;
    }

    private static void spread(double[][] rgb, int w, int h, int u, int v, double er, double eg, double eb, double f) {
        if (u < 0 || u >= w || v >= h || rgb[v * w + u] == null) {
            return;
        }
        double[] c = rgb[v * w + u];
        c[0] += er * f;
        c[1] += eg * f;
        c[2] += eb * f;
    }

    private static int clamp(double v) {
        return (int) Math.clamp(Math.round(v), 0, 255);
    }

    static int nearest(Lab[] labs, Lab want) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < labs.length; i++) {
            double d = labs[i].distanceSq(want);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    /** Mean colour of the pixels the area covers (at least the one under its centre), {@code null} when they are mostly transparent. */
    private static double[] average(int[] argb, int iw, int ih, double x0, double x1, double y0, double y1) {
        int a0 = (int) Math.floor(x0), a1 = Math.max(a0 + 1, (int) Math.ceil(x1)), b0 = (int) Math.floor(y0), b1 = Math.max(b0 + 1, (int) Math.ceil(y1));
        double r = 0, g = 0, b = 0, alpha = 0;
        int n = 0;
        for (int y = Math.max(0, b0); y < Math.min(ih, b1); y++) {
            for (int x = Math.max(0, a0); x < Math.min(iw, a1); x++) {
                int p = argb[y * iw + x];
                double a = (p >>> 24) / 255.0;
                r += (p >> 16 & 255) * a;
                g += (p >> 8 & 255) * a;
                b += (p & 255) * a;
                alpha += a;
                n++;
            }
        }
        if (n == 0 || alpha / n < 0.5) {
            return null;
        }
        return new double[] { r / alpha, g / alpha, b / alpha };
    }
}
