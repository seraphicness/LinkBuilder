package dev.seraphicness.linkbuilder.common.voxel;

import dev.seraphicness.linkbuilder.common.i18n.Tr;

/** Dense 3D grid of palette indices ({@code 0} = air by convention), y-z-x order. */
public final class Grid {

    public final int sx, sy, sz;
    public final int[] data;

    public Grid(int sx, int sy, int sz) {
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        long v = (long) sx * sy * sz;
        if (v > 64L * 1024 * 1024) {
            throw new IllegalArgumentException(Tr.t("shape.the_result_is_too_large_xx", sx, sy, sz));
        }
        this.data = new int[(int) v];
    }

    public int index(int x, int y, int z) {
        return (y * sz + z) * sx + x;
    }

    public int get(int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) {
            return 0;
        }
        return data[index(x, y, z)];
    }

    public void set(int x, int y, int z, int v) {
        data[index(x, y, z)] = v;
    }
}
