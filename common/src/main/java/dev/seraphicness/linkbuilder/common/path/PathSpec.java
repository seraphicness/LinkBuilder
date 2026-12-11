package dev.seraphicness.linkbuilder.common.path;

import java.util.List;
import java.util.Locale;

/**
 * @param points         control points in world coordinates (pass block centres, i.e. x+0.5)
 * @param radius         brush radius at the start; {@code 0} = one block wide
 * @param loop           close the path back to the first point
 * @param sag            catenary droop in blocks (only for {@link PathType#CATENARY})
 * @param extendToGround stretch each path column down until it hits ground (server side)
 * @param radiusEnd      brush radius at the end (taper); negative = same as {@code radius}
 * @param easing         how the radius moves from start to end
 * @param invert         walk the points in reverse order
 */
public record PathSpec(PathType type, List<double[]> points, double radius, boolean loop, double sag,
                       boolean extendToGround, double radiusEnd, Easing easing, boolean invert) {

    public enum Easing {
        LINEAR, EASE_IN, EASE_OUT, EASE_IN_OUT;

        public double apply(double t) {
            return switch (this) {
                case LINEAR -> t;
                case EASE_IN -> t * t;
                case EASE_OUT -> 1 - (1 - t) * (1 - t);
                case EASE_IN_OUT -> t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
            };
        }

        public static Easing byId(String id) {
            return valueOf(id.trim().toUpperCase(Locale.ROOT));
        }
    }

    public PathSpec(PathType type, List<double[]> points, double radius, boolean loop, double sag, boolean extendToGround) {
        this(type, points, radius, loop, sag, extendToGround, -1, Easing.LINEAR, false);
    }

    public double radiusAt(double t) {
        double end = radiusEnd < 0 ? radius : radiusEnd;
        return radius + (end - radius) * easing.apply(Math.clamp(t, 0, 1));
    }
}
