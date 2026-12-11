package dev.seraphicness.linkbuilder.common.shape;

/**
 * Parameters of one generated shape. Radii are half-extents in blocks; a radius of {@code 0}
 * on an axis means a single block thick.
 *
 * @param thickness shell thickness in blocks, {@code 0} = solid
 * @param yaw       rotation about Y in degrees
 * @param pitch     rotation about X in degrees
 * @param roll      rotation about Z in degrees
 */
public record ShapeSpec(ShapeType type, double rx, double ry, double rz, double param,
                        int thickness, double yaw, double pitch, double roll) {

    public ShapeSpec {
        rx = Math.max(0, rx);
        ry = Math.max(0, ry);
        rz = Math.max(0, rz);
        thickness = Math.max(0, thickness);
        if (type == ShapeType.CUBE) {
            double r = Math.max(rx, Math.max(ry, rz));
            rx = ry = rz = r;
        }
    }

    public static ShapeSpec of(ShapeType type, double r) {
        return new ShapeSpec(type, r, r, r, 0, 0, 0, 0, 0);
    }

    public boolean isRotated() {
        return yaw % 360 != 0 || pitch % 360 != 0 || roll % 360 != 0;
    }
}
