package dev.seraphicness.linkbuilder.common.math;

/** Colours as {@code 0xRRGGBB} in the OKLab space, where distances match what the eye sees. */
public record Lab(double l, double a, double b) {

    public static Lab of(int rgb) {
        double r = linear(rgb >> 16 & 255), g = linear(rgb >> 8 & 255), b = linear(rgb & 255);
        double l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b), m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b),
                s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
        return new Lab(0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s);
    }

    public int rgb() {
        double x = Math.pow(l + 0.3963377774 * a + 0.2158037573 * b, 3), y = Math.pow(l - 0.1055613458 * a - 0.0638541728 * b, 3),
                z = Math.pow(l - 0.0894841775 * a - 1.2914855480 * b, 3);
        return channel(4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z) << 16 | channel(-1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z) << 8
                | channel(-0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z);
    }

    public double distanceSq(Lab o) {
        return (l - o.l) * (l - o.l) + (a - o.a) * (a - o.a) + (b - o.b) * (b - o.b);
    }

    public Lab mix(Lab o, double t) {
        return new Lab(l + (o.l - l) * t, a + (o.a - a) * t, b + (o.b - b) * t);
    }

    private static double linear(int v) {
        double c = v / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static int channel(double v) {
        double c = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return (int) Math.round(Math.clamp(c, 0, 1) * 255);
    }
}
