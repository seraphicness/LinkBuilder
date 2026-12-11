package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * How strongly a soft edit acts from its centre ({@code t = 0}) to its edge ({@code t = 1}): 2 to 9 weights in [0,1] at even steps
 * of {@code t}, joined by straight lines. Written as {@code falloff=1,0.8,0}; empty means smoothstep, as the terrain brushes do.
 */
public final class Falloff {

    public static final Falloff SMOOTH = new Falloff(null);

    private final double[] w;

    private Falloff(double[] w) {
        this.w = w;
    }

    public static Falloff of(double... weights) {
        if (weights.length < 2 || weights.length > 9) {
            throw new IllegalArgumentException(Tr.t("model.falloff_bad", Arrays.toString(weights)));
        }
        double[] c = new double[weights.length];
        for (int i = 0; i < c.length; i++) {
            if (!(weights[i] >= 0 && weights[i] <= 1)) {
                throw new IllegalArgumentException(Tr.t("model.falloff_bad", Arrays.toString(weights)));
            }
            c[i] = weights[i];
        }
        return new Falloff(c);
    }

    /** @param text comma list, or empty / {@code null} for the default */
    public static Falloff parse(String text) {
        if (text == null || text.isBlank() || text.trim().equalsIgnoreCase("smooth")) {
            return SMOOTH;
        }
        String[] p = text.split(",");
        double[] v = new double[p.length];
        try {
            for (int i = 0; i < p.length; i++) {
                v[i] = Double.parseDouble(p[i].trim());
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(Tr.t("model.falloff_bad", text));
        }
        if (v.length < 2 || v.length > 9) {
            throw new IllegalArgumentException(Tr.t("model.falloff_bad", text));
        }
        return of(v);
    }

    /** Weight at {@code t}; outside [0,1] the nearest end. */
    public double at(double t) {
        t = Math.clamp(t, 0, 1);
        if (w == null) {
            double s = 1 - t;
            return s * s * (3 - 2 * s);
        }
        double f = t * (w.length - 1);
        int i = Math.min(w.length - 2, (int) Math.floor(f));
        double u = f - i;
        return w[i] + (w[i + 1] - w[i]) * u;
    }

    public boolean isDefault() {
        return w == null;
    }

    /** Text {@link #parse} reads back; empty for the default. */
    public String text() {
        if (w == null) {
            return "";
        }
        return Arrays.stream(w).mapToObj(v -> v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%s", v)).collect(Collectors.joining(","));
    }

    @Override
    public String toString() {
        return text();
    }
}
