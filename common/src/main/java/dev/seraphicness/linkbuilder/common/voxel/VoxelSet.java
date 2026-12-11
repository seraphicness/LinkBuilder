package dev.seraphicness.linkbuilder.common.voxel;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;

import java.util.BitSet;

/** A set of block positions inside a fixed bounding box, stored as a bit per cell. */
public final class VoxelSet {

    @FunctionalInterface
    public interface Visitor {
        void visit(int x, int y, int z);
    }

    private final Box bounds;
    private final int sx, sy, sz;
    private final BitSet bits;

    public VoxelSet(Box bounds) {
        long volume = bounds.volume();
        if (volume > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("VoxelSet too large: " + volume);
        }
        this.bounds = bounds;
        this.sx = bounds.sizeX();
        this.sy = bounds.sizeY();
        this.sz = bounds.sizeZ();
        this.bits = new BitSet((int) volume);
    }

    public Box bounds() {
        return bounds;
    }

    private int index(int x, int y, int z) {
        return ((y - bounds.min().y()) * sz + (z - bounds.min().z())) * sx + (x - bounds.min().x());
    }

    public void add(int x, int y, int z) {
        if (bounds.contains(x, y, z)) {
            bits.set(index(x, y, z));
        }
    }

    public void remove(int x, int y, int z) {
        if (bounds.contains(x, y, z)) {
            bits.clear(index(x, y, z));
        }
    }

    public boolean contains(int x, int y, int z) {
        return bounds.contains(x, y, z) && bits.get(index(x, y, z));
    }

    public boolean contains(BlockPos p) {
        return contains(p.x(), p.y(), p.z());
    }

    public int size() {
        return bits.cardinality();
    }

    public boolean isEmpty() {
        return bits.isEmpty();
    }

    public void forEach(Visitor v) {
        int minX = bounds.min().x(), minY = bounds.min().y(), minZ = bounds.min().z();
        for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
            int x = i % sx;
            int rest = i / sx;
            int z = rest % sz;
            int y = rest / sz;
            v.visit(minX + x, minY + y, minZ + z);
        }
    }

    /**
     * The set mirrored/rotated about the origin column (x = z = 0), exactly as a
     * {@link dev.seraphicness.linkbuilder.common.math.Transform} maps block offsets — mirrored
     * copies keep their true handedness (spirals turn the other way) instead of being re-rotated.
     */
    public VoxelSet transform(dev.seraphicness.linkbuilder.common.math.Transform t) {
        if (t.isIdentity()) {
            return this;
        }
        VoxelSet out = new VoxelSet(Box.of(t.apply(bounds.min()), t.apply(bounds.max())));
        forEach((x, y, z) -> {
            int[] q = t.apply(x, z);
            out.add(q[0], y, q[1]);
        });
        return out;
    }

    /** Upside down about the layer y = 0. */
    public VoxelSet flipY() {
        VoxelSet out = new VoxelSet(Box.of(new BlockPos(bounds.min().x(), -bounds.max().y(), bounds.min().z()),
                new BlockPos(bounds.max().x(), -bounds.min().y(), bounds.max().z())));
        forEach((x, y, z) -> out.add(x, -y, z));
        return out;
    }

    public static VoxelSet ofBox(Box box) {
        VoxelSet set = new VoxelSet(box);
        set.bits.set(0, (int) box.volume());
        return set;
    }

    /** Cells whose 6-neighbourhood is not entirely inside the set. */
    public boolean isSurface(int x, int y, int z) {
        return contains(x, y, z) && (!contains(x + 1, y, z) || !contains(x - 1, y, z)
                || !contains(x, y + 1, z) || !contains(x, y - 1, z)
                || !contains(x, y, z + 1) || !contains(x, y, z - 1));
    }

    /** Keeps only a shell of the given thickness (in blocks); {@code thickness <= 0} returns this. */
    public VoxelSet shell(int thickness) {
        if (thickness <= 0) {
            return this;
        }
        VoxelSet core = this;
        for (int i = 0; i < thickness; i++) {
            VoxelSet eroded = new VoxelSet(bounds);
            VoxelSet src = core;
            src.forEach((x, y, z) -> {
                if (!src.isSurface(x, y, z)) {
                    eroded.add(x, y, z);
                }
            });
            core = eroded;
        }
        VoxelSet result = new VoxelSet(bounds);
        result.bits.or(bits);
        result.bits.andNot(core.bits);
        return result;
    }

    /** Copies this set into a new set translated by the offset. */
    public VoxelSet translate(int dx, int dy, int dz) {
        VoxelSet out = new VoxelSet(bounds.offset(dx, dy, dz));
        out.bits.or(bits);
        return out;
    }

    public void addAll(VoxelSet other) {
        other.forEach(this::add);
    }

    public void removeAll(VoxelSet other) {
        other.forEach(this::remove);
    }

    public void retainAll(VoxelSet other) {
        forEach((x, y, z) -> {
            if (!other.contains(x, y, z)) {
                remove(x, y, z);
            }
        });
    }

    /** Bit-packed membership (y-z-x order over {@link #bounds()}). */
    public byte[] toBytes() {
        return bits.toByteArray();
    }

    public static VoxelSet fromBytes(Box bounds, byte[] data) {
        VoxelSet set = new VoxelSet(bounds);
        set.bits.or(BitSet.valueOf(data));
        return set;
    }

    public VoxelSet copy() {
        VoxelSet out = new VoxelSet(bounds);
        out.bits.or(bits);
        return out;
    }

    /** Same cells in a larger box (for growing operations). */
    public VoxelSet withBounds(Box newBounds) {
        VoxelSet out = new VoxelSet(newBounds);
        forEach(out::add);
        return out;
    }

    /** Smallest box containing every cell, or {@code null} when empty. */
    public Box tightBounds() {
        int[] mm = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE };
        forEach((x, y, z) -> {
            mm[0] = Math.min(mm[0], x);
            mm[1] = Math.min(mm[1], y);
            mm[2] = Math.min(mm[2], z);
            mm[3] = Math.max(mm[3], x);
            mm[4] = Math.max(mm[4], y);
            mm[5] = Math.max(mm[5], z);
        });
        if (mm[0] == Integer.MAX_VALUE) {
            return null;
        }
        return new Box(new BlockPos(mm[0], mm[1], mm[2]), new BlockPos(mm[3], mm[4], mm[5]));
    }

    /** Grows by {@code n} cells (6-neighbourhood per step) into a box enlarged to fit. */
    public VoxelSet dilate(int n) {
        VoxelSet cur = withBounds(bounds.expand(n, n, n));
        for (int i = 0; i < n; i++) {
            VoxelSet next = cur.copy();
            VoxelSet src = cur;
            src.forEach((x, y, z) -> {
                next.add(x + 1, y, z);
                next.add(x - 1, y, z);
                next.add(x, y + 1, z);
                next.add(x, y - 1, z);
                next.add(x, y, z + 1);
                next.add(x, y, z - 1);
            });
            cur = next;
        }
        return cur;
    }

    /** Shrinks by {@code n} cells. */
    public VoxelSet erode(int n) {
        VoxelSet cur = this;
        for (int i = 0; i < n; i++) {
            VoxelSet next = new VoxelSet(bounds);
            VoxelSet src = cur;
            src.forEach((x, y, z) -> {
                if (!src.isSurface(x, y, z)) {
                    next.add(x, y, z);
                }
            });
            cur = next;
        }
        return cur;
    }

    /** Morphological open then close: removes spikes and fills pits. */
    public VoxelSet smooth(int n) {
        return erode(n).dilate(n).dilate(n).erode(n).withBounds(bounds);
    }
}
