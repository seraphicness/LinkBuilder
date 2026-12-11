package dev.seraphicness.linkbuilder.common.voxel;

import dev.seraphicness.linkbuilder.common.math.Box;

import java.util.stream.IntStream;

/** A number per block of a box, with a Gaussian blur: what the soft tools work on. */
public final class Field {

    @FunctionalInterface
    public interface Source {
        double at(int x, int y, int z);
    }

    public final Box box;
    private final int sx, sy, sz;
    private float[] v;

    public Field(Box box, Source source) {
        this.box = box;
        sx = box.sizeX();
        sy = box.sizeY();
        sz = box.sizeZ();
        v = new float[Math.toIntExact(box.volume())];
        IntStream.range(0, sy).parallel().forEach(y -> {
            int i = y * sz * sx;
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    v[i++] = (float) source.at(box.min().x() + x, box.min().y() + y, box.min().z() + z);
                }
            }
        });
    }

    /** Blocks around a place that still count for a blur. */
    public static int reach(double deviation) {
        return deviation <= 0 ? 0 : (int) Math.ceil(deviation * 2.5);
    }

    public double at(int x, int y, int z) {
        return v[((y - box.min().y()) * sz + (z - box.min().z())) * sx + (x - box.min().x())];
    }

    /** The edge of the box continues outwards. */
    public Field blur(double deviation) {
        int r = reach(deviation);
        if (r == 0) {
            return this;
        }
        float[] k = new float[2 * r + 1];
        float sum = 0;
        for (int i = -r; i <= r; i++) {
            k[i + r] = (float) Math.exp(-i * i / (2 * deviation * deviation));
            sum += k[i + r];
        }
        for (int i = 0; i < k.length; i++) {
            k[i] /= sum;
        }
        pass(k, r, sx, 1, sy * sz, i -> i * sx);
        pass(k, r, sz, sx, sy * sx, i -> i / sx * sz * sx + i % sx);
        pass(k, r, sy, sz * sx, sz * sx, i -> i);
        return this;
    }

    private void pass(float[] k, int r, int n, int step, int lines, java.util.function.IntUnaryOperator start) {
        float[] in = v, out = new float[v.length];
        IntStream.range(0, lines).parallel().forEach(l -> {
            int s = start.applyAsInt(l);
            for (int i = 0; i < n; i++) {
                float sum = 0;
                for (int j = -r; j <= r; j++) {
                    sum += k[j + r] * in[s + Math.clamp(i + j, 0, n - 1) * step];
                }
                out[s + i * step] = sum;
            }
        });
        v = out;
    }
}
