package dev.seraphicness.linkbuilder.paper.session;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;

import java.util.ArrayList;
import java.util.List;

/**
 * A selection: a box, optionally narrowed to an arbitrary set of cells (magic select, lasso,
 * brush selection, boolean combinations…). {@code cells == null} means the whole box.
 */
public final class Region {

    private final Box bounds;
    private final VoxelSet cells;

    private Region(Box bounds, VoxelSet cells) {
        this.bounds = bounds;
        this.cells = cells;
    }

    public static Region box(Box box) {
        return new Region(box, null);
    }

    /** Wraps a voxel set; returns {@code null} when it is empty. */
    public static Region of(VoxelSet set) {
        Box tight = set.tightBounds();
        if (tight == null) {
            return null;
        }
        VoxelSet trimmed = set.bounds().equals(tight) ? set : set.withBounds(tight);
        if (trimmed.size() == tight.volume()) {
            return new Region(tight, null);
        }
        return new Region(tight, trimmed);
    }

    public Box bounds() {
        return bounds;
    }

    public boolean isBox() {
        return cells == null;
    }

    public VoxelSet cells() {
        return cells;
    }

    /** Cells as a voxel set (materialised for boxes). */
    public VoxelSet asVoxels() {
        return cells != null ? cells : VoxelSet.ofBox(bounds);
    }

    public boolean contains(int x, int y, int z) {
        return bounds.contains(x, y, z) && (cells == null || cells.contains(x, y, z));
    }

    public long volume() {
        return cells == null ? bounds.volume() : cells.size();
    }

    public long[] packedPositions() {
        List<Long> out = new ArrayList<>();
        if (cells == null) {
            long[] arr = new long[(int) bounds.volume()];
            int i = 0;
            for (BlockPos p : bounds) {
                arr[i++] = p.pack();
            }
            return arr;
        }
        long[] arr = new long[cells.size()];
        int[] i = { 0 };
        cells.forEach((x, y, z) -> arr[i[0]++] = new BlockPos(x, y, z).pack());
        return arr;
    }

    public Region offset(int dx, int dy, int dz) {
        return new Region(bounds.offset(dx, dy, dz), cells == null ? null : cells.translate(dx, dy, dz));
    }

    // ---- boolean combination ----

    public static Region union(Region a, Region b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        VoxelSet out = a.asVoxels().withBounds(a.bounds.union(b.bounds));
        out.addAll(b.asVoxels());
        return of(out);
    }

    public static Region subtract(Region a, Region b) {
        if (a == null || b == null) {
            return a;
        }
        VoxelSet out = a.asVoxels().copy();
        out.removeAll(b.asVoxels());
        return of(out);
    }

    public static Region intersect(Region a, Region b) {
        if (a == null || b == null) {
            return null;
        }
        VoxelSet out = a.asVoxels().copy();
        out.retainAll(b.asVoxels());
        return of(out);
    }

    @Override
    public String toString() {
        return bounds + (cells == null ? "" : " (" + cells.size() + " cells)");
    }
}
