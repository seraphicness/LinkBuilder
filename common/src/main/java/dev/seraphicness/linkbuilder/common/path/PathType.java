package dev.seraphicness.linkbuilder.common.path;

import java.util.Locale;

public enum PathType {
    /** Straight segments between control points (3D Bresenham). */
    LINE,
    /** Straight segments by DDA (floating-point stepping; smoother diagonals). */
    DDA,
    /** One Bézier curve using every point as a control point. */
    BEZIER,
    /** Smooth curve passing through every point. */
    CATMULL_ROM,
    /** Hanging-chain curve between consecutive points; {@code sag} sets the droop. */
    CATENARY;

    public static PathType byId(String id) {
        return valueOf(id.trim().toUpperCase(Locale.ROOT));
    }
}
