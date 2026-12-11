package dev.seraphicness.linkbuilder.common.voxel;

/** How a sizeX × sizeZ footprint sits in a 16×16 thumbnail: centred, aspect kept. Shared by both sides. */
public final class ThumbLayout {

    private ThumbLayout() {
    }

    /** Blocks per texel. */
    public static double step(int sizeX, int sizeZ) {
        return Math.max(sizeX, sizeZ) / 16.0;
    }

    /** Block coordinate (continuous, may be outside) of a texel edge along an axis of length {@code size}. */
    public static double block(int size, double step, double texel) {
        return (texel - 8) * step + size / 2.0;
    }

    /** Texel coordinate of a block coordinate. */
    public static double texel(int size, double step, double block) {
        return (block - size / 2.0) / step + 8;
    }

    /** {x, z} of the block under a texel's centre, or {@code null} outside the footprint. */
    public static int[] cell(int sizeX, int sizeZ, int tx, int tz) {
        double step = step(sizeX, sizeZ);
        int x = (int) Math.floor(block(sizeX, step, tx + 0.5)), z = (int) Math.floor(block(sizeZ, step, tz + 0.5));
        return x < 0 || z < 0 || x >= sizeX || z >= sizeZ ? null : new int[] { x, z };
    }
}
