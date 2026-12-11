package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;

import java.util.Arrays;

/**
 * Sparse voxels: position → state index (a palette index chosen by the caller). A position that is not stored is empty (air).
 * Coordinates may be anything from -2^20 to 2^20-1 on every axis. Open addressing; not thread safe.
 */
public final class VoxelGrid {

    @FunctionalInterface
    public interface Visitor {
        void visit(int x, int y, int z, int state);
    }

    private static final long EMPTY = Long.MIN_VALUE;
    private static final int OFF = 1 << 20, MASK = (1 << 21) - 1;

    private long[] keys;
    private int[] values;
    private int size;

    public VoxelGrid() {
        this(16);
    }

    public VoxelGrid(int expected) {
        int cap = Integer.highestOneBit(Math.max(16, expected * 2 - 1)) << 1;
        keys = new long[cap];
        Arrays.fill(keys, EMPTY);
        values = new int[cap];
    }

    public static long pack(int x, int y, int z) {
        return ((long) ((x + OFF) & MASK) << 42) | ((long) ((y + OFF) & MASK) << 21) | ((z + OFF) & MASK);
    }

    public static int unpackX(long k) {
        return (int) (k >>> 42 & MASK) - OFF;
    }

    public static int unpackY(long k) {
        return (int) (k >>> 21 & MASK) - OFF;
    }

    public static int unpackZ(long k) {
        return (int) (k & MASK) - OFF;
    }

    private static int mix(long k) {
        k ^= k >>> 33;
        k *= 0xFF51AFD7ED558CCDL;
        k ^= k >>> 33;
        return (int) k;
    }

    private int slot(long k) {
        int m = keys.length - 1, i = mix(k) & m;
        while (keys[i] != EMPTY && keys[i] != k) {
            i = (i + 1) & m;
        }
        return i;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public boolean has(int x, int y, int z) {
        return keys[slot(pack(x, y, z))] != EMPTY;
    }

    /** The state, or {@code def} when empty. */
    public int get(int x, int y, int z, int def) {
        int i = slot(pack(x, y, z));
        return keys[i] == EMPTY ? def : values[i];
    }

    /** The state, or -1 when empty. */
    public int get(int x, int y, int z) {
        return get(x, y, z, -1);
    }

    public void set(int x, int y, int z, int state) {
        long k = pack(x, y, z);
        int i = slot(k);
        if (keys[i] == EMPTY) {
            keys[i] = k;
            size++;
            values[i] = state;
            if (size * 2 > keys.length) {
                grow();
            }
        } else {
            values[i] = state;
        }
    }

    /** Sets only when empty. */
    public void setIfEmpty(int x, int y, int z, int state) {
        long k = pack(x, y, z);
        int i = slot(k);
        if (keys[i] == EMPTY) {
            set(x, y, z, state);
        }
    }

    public void remove(int x, int y, int z) {
        long k = pack(x, y, z);
        int i = slot(k);
        if (keys[i] == EMPTY) {
            return;
        }
        // Backward-shift deletion keeps probe chains intact.
        int m = keys.length - 1;
        int j = i;
        while (true) {
            j = (j + 1) & m;
            if (keys[j] == EMPTY) {
                break;
            }
            int home = mix(keys[j]) & m;
            boolean between = i <= j ? (i < home && home <= j) : (i < home || home <= j);
            if (!between) {
                keys[i] = keys[j];
                values[i] = values[j];
                i = j;
            }
        }
        keys[i] = EMPTY;
        size--;
    }

    private void grow() {
        long[] ok = keys;
        int[] ov = values;
        keys = new long[ok.length * 2];
        Arrays.fill(keys, EMPTY);
        values = new int[keys.length];
        size = 0;
        for (int i = 0; i < ok.length; i++) {
            if (ok[i] != EMPTY) {
                int s = slot(ok[i]);
                keys[s] = ok[i];
                values[s] = ov[i];
                size++;
            }
        }
    }

    public void forEach(Visitor v) {
        long[] k = keys;
        int[] val = values;
        for (int i = 0; i < k.length; i++) {
            if (k[i] != EMPTY) {
                v.visit(unpackX(k[i]), unpackY(k[i]), unpackZ(k[i]), val[i]);
            }
        }
    }

    /** Packed positions, see {@link #pack}. */
    public long[] keys() {
        long[] out = new long[size];
        int n = 0;
        for (long k : keys) {
            if (k != EMPTY) {
                out[n++] = k;
            }
        }
        return out;
    }

    public VoxelGrid copy() {
        VoxelGrid g = new VoxelGrid(1);
        g.keys = keys.clone();
        g.values = values.clone();
        g.size = size;
        return g;
    }

    /** Smallest box around every cell, or {@code null} when empty. */
    public Box bounds() {
        if (size == 0) {
            return null;
        }
        int[] b = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE };
        forEach((x, y, z, s) -> {
            b[0] = Math.min(b[0], x);
            b[1] = Math.min(b[1], y);
            b[2] = Math.min(b[2], z);
            b[3] = Math.max(b[3], x);
            b[4] = Math.max(b[4], y);
            b[5] = Math.max(b[5], z);
        });
        return new Box(new BlockPos(b[0], b[1], b[2]), new BlockPos(b[3], b[4], b[5]));
    }

    public VoxelGrid translate(int dx, int dy, int dz) {
        VoxelGrid g = new VoxelGrid(size);
        forEach((x, y, z, s) -> g.set(x + dx, y + dy, z + dz, s));
        return g;
    }

    /** Every cell of {@code other} written over this one. */
    public void putAll(VoxelGrid other) {
        other.forEach(this::set);
    }

    /** The state used most often, or -1 when empty. */
    public int mostCommon() {
        java.util.HashMap<Integer, Integer> n = new java.util.HashMap<>();
        forEach((x, y, z, s) -> n.merge(s, 1, Integer::sum));
        int best = -1, count = 0;
        for (var e : n.entrySet()) {
            if (e.getValue() > count || e.getValue() == count && e.getKey() < best) {
                best = e.getKey();
                count = e.getValue();
            }
        }
        return best;
    }

    /** Whether a face neighbour is empty. */
    public boolean isSurface(int x, int y, int z) {
        return !has(x + 1, y, z) || !has(x - 1, y, z) || !has(x, y + 1, z) || !has(x, y - 1, z) || !has(x, y, z + 1) || !has(x, y, z - 1);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof VoxelGrid g) || g.size != size) {
            return false;
        }
        boolean[] same = { true };
        forEach((x, y, z, s) -> {
            if (same[0] && g.get(x, y, z) != s) {
                same[0] = false;
            }
        });
        return same[0];
    }

    @Override
    public int hashCode() {
        long[] h = { 0 };
        forEach((x, y, z, s) -> h[0] += pack(x, y, z) * 31 + s);
        return Long.hashCode(h[0]);
    }
}
