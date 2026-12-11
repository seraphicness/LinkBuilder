package dev.seraphicness.linkbuilder.common.shape;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import java.util.Locale;

/**
 * Every primitive the shape tool can generate.
 *
 * <p>{@code param} meaning depends on the type and is documented per constant; {@code 0}
 * always selects a sensible default.
 */
public enum ShapeType {
    SPHERE(Tr.t("shape.sphere")),
    /** param: exponent (default 2.5; 2 = sphere, larger = boxier, below 1 = star-like). */
    SUPERSPHERE(Tr.t("shape.supersphere")),
    CUBE(Tr.t("shape.cube")),
    CUBOID(Tr.t("shape.cuboid")),
    CYLINDER(Tr.t("shape.cylinder")),
    /** param: exponent (default 2.5). */
    SUPERCYLINDER(Tr.t("shape.supercylinder")),
    CONE(Tr.t("shape.cone")),
    PYRAMID(Tr.t("shape.pyramid")),
    /** Outer radius rx/rz, tube radius ry. */
    TORUS(Tr.t("shape.torus")),
    CAPSULE(Tr.t("shape.capsule")),
    /** param: inner radius ratio 0..1 (default 0.6). */
    TUBE(Tr.t("shape.tube")),
    OCTAHEDRON(Tr.t("shape.octahedron")),
    DODECAHEDRON(Tr.t("shape.dodecahedron")),
    ICOSAHEDRON(Tr.t("shape.icosahedron")),
    DISK(Tr.t("shape.disc")),
    PLANE(Tr.t("shape.plane")),
    /** Flat; param: exponent (default 2.5). */
    SUPERELLIPSE(Tr.t("shape.superellipse")),
    /** param: side count (default 6). */
    REGULAR_POLYGON(Tr.t("shape.regular_prism")),
    /** param: turns (default 3); ry is height, rx/rz outer radius. */
    ARCHIMEDEAN_SPIRAL(Tr.t("shape.helix"));

    private final String label;

    ShapeType(String label) {
        this.label = label;
    }

    /** One block high. */
    public boolean flat() {
        return this == DISK || this == PLANE || this == SUPERELLIPSE;
    }

    /** Packed text, see {@link Tr}. */
    public String label() {
        return label;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static ShapeType byId(String id) {
        return valueOf(id.trim().toUpperCase(Locale.ROOT));
    }
}
