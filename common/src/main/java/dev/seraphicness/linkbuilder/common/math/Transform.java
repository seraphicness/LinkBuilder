package dev.seraphicness.linkbuilder.common.math;

import dev.seraphicness.linkbuilder.common.codec.ByteReader;
import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.codec.CodecException;

/**
 * Block-grid transform for clipboards: mirror first, then clockwise quarter turns about +Y
 * (viewed from above, like vanilla's {@code Rotation.CLOCKWISE_90}).
 *
 * <p>Applied to positions relative to the clipboard origin, so the origin stays fixed.
 */
public record Transform(int quarterTurns, boolean mirrorX, boolean mirrorZ) {

    public static final Transform IDENTITY = new Transform(0, false, false);

    public Transform {
        quarterTurns = Math.floorMod(quarterTurns, 4);
    }

    public boolean isIdentity() {
        return quarterTurns == 0 && !mirrorX && !mirrorZ;
    }

    public Transform rotate(int turns) {
        return new Transform(quarterTurns + turns, mirrorX, mirrorZ);
    }

    /**
     * Mirroring after an odd rotation swaps which world axis is flipped; folding it into the
     * mirror-first representation keeps composition exact.
     */
    public Transform flipX() {
        return (quarterTurns & 1) == 0 ? new Transform(quarterTurns, !mirrorX, mirrorZ) : new Transform(quarterTurns, mirrorX, !mirrorZ);
    }

    public Transform flipZ() {
        return (quarterTurns & 1) == 0 ? new Transform(quarterTurns, mirrorX, !mirrorZ) : new Transform(quarterTurns, !mirrorX, mirrorZ);
    }

    public int[] apply(int x, int z) {
        if (mirrorX) {
            x = -x;
        }
        if (mirrorZ) {
            z = -z;
        }
        for (int i = 0; i < quarterTurns; i++) {
            int t = x;
            x = -z;
            z = t;
        }
        return new int[] { x, z };
    }

    public BlockPos apply(BlockPos p) {
        int[] xz = apply(p.x(), p.z());
        return new BlockPos(xz[0], p.y(), xz[1]);
    }

    /** Same mapping for continuous coordinates (furniture positions). */
    public double[] apply(double x, double z) {
        if (mirrorX) {
            x = -x;
        }
        if (mirrorZ) {
            z = -z;
        }
        for (int i = 0; i < quarterTurns; i++) {
            double t = x;
            x = -z;
            z = t;
        }
        return new double[] { x, z };
    }

    /** Maps a Minecraft yaw (degrees, 0 = south, +90 = west) through the transform. */
    public float applyYaw(float yaw) {
        // Facing vector for yaw: (-sin, cos).
        double rad = Math.toRadians(yaw);
        double[] v = apply(-Math.sin(rad), Math.cos(rad));
        return (float) Math.toDegrees(Math.atan2(-v[0], v[1]));
    }

    public void write(ByteWriter w) {
        w.writeByte(quarterTurns).writeBoolean(mirrorX).writeBoolean(mirrorZ);
    }

    public static Transform read(ByteReader r) throws CodecException {
        return new Transform(r.readByte(), r.readBoolean(), r.readBoolean());
    }
}
