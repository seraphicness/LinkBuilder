package dev.seraphicness.linkbuilder.common.noise;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;

/**
 * Everything the noise tools can set.
 *
 * @param volume     false: the pattern depends on x and z only
 * @param lacunarity how much finer each further octave is
 * @param gain       how much weaker each further octave is
 * @param jitter     how far the points of cellular noise leave their grid, 0 to 1
 * @param w1         weight of the distance to the nearest point (Worley); {@code w2}, {@code w3}: the next ones
 * @param range      size of the balls of metaball noise
 */
public record NoiseOptions(double scaleX, double scaleY, double scaleZ, boolean volume, int octaves, double lacunarity, double gain, double jitter,
                           double w1, double w2, double w3, double range) {

    public static NoiseOptions of(double scale) {
        return new NoiseOptions(scale, scale, scale, true, 1, 2, 0.5, 1, 1, 0, 0, 1);
    }

    public static NoiseOptions read(ActionArgs a, double defaultScale) {
        double s = a.decimal("scale", defaultScale);
        boolean each = a.bool("anisotropic", false);
        return new NoiseOptions(each ? a.decimal("scale_x", s) : s, each ? a.decimal("scale_y", s) : s, each ? a.decimal("scale_z", s) : s,
                a.bool("volume", true), Math.clamp(a.integer("octaves", 1), 1, 8), Math.clamp(a.decimal("lacunarity", 2), 0.1, 8),
                Math.clamp(a.decimal("gain", 0.5), 0, 2), Math.clamp(a.decimal("jitter", 1), 0, 1), a.decimal("w1", 1), a.decimal("w2", 0), a.decimal("w3", 0),
                Math.clamp(a.decimal("range", 1), 0.1, 4));
    }
}
