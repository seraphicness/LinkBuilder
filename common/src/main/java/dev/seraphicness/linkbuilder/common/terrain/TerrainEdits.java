package dev.seraphicness.linkbuilder.common.terrain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Changes made with the mouse to a landscape before it is built: strokes that raise, lower, flatten or smooth parts of
 * {@link TerrainSpec#shape}. Positions are in blocks from the area's smallest corner, so the client's preview and the
 * server's build agree.
 */
public record TerrainEdits(List<Stroke> strokes) {

    public static final TerrainEdits NONE = new TerrainEdits(List.of());
    /** More strokes than this are not kept. */
    public static final int MAX = 4000;

    public enum Kind {
        RAISE('r'), LOWER('l'), FLATTEN('f'), SMOOTH('s');

        final char code;

        Kind(char code) {
            this.code = code;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Kind byId(String id) {
            return valueOf(id.trim().toUpperCase(Locale.ROOT));
        }

        static Kind byCode(char c) {
            for (Kind k : values()) {
                if (k.code == c) {
                    return k;
                }
            }
            throw new IllegalArgumentException("terrain edit: " + c);
        }
    }

    /** @param amount blocks raised or lowered per stroke, the height over the base to flatten to, or the share smoothed (0 to 1) */
    public record Stroke(Kind kind, double x, double z, double radius, double amount) {
        public Stroke {
            radius = Math.clamp(radius, 1, 256);
            amount = kind == Kind.FLATTEN ? Math.clamp(amount, -2048, 2048) : Math.clamp(amount, 0, kind == Kind.SMOOTH ? 1 : 64);
        }
    }

    public TerrainEdits {
        strokes = List.copyOf(strokes);
    }

    public boolean isEmpty() {
        return strokes.isEmpty();
    }

    public int size() {
        return strokes.size();
    }

    public TerrainEdits with(Stroke s) {
        if (strokes.size() >= MAX) {
            return this;
        }
        List<Stroke> l = new ArrayList<>(strokes);
        l.add(s);
        return new TerrainEdits(l);
    }

    /** The first {@code n} strokes. */
    public TerrainEdits first(int n) {
        return new TerrainEdits(strokes.subList(0, Math.clamp(n, 0, strokes.size())));
    }

    /** {@code r,x,z,radius,amount;...} */
    public String text() {
        StringBuilder sb = new StringBuilder();
        for (Stroke s : strokes) {
            sb.append(sb.isEmpty() ? "" : ";").append(s.kind.code).append(',').append(num(s.x)).append(',').append(num(s.z)).append(',')
                    .append(num(s.radius)).append(',').append(num(s.amount));
        }
        return sb.toString();
    }

    private static String num(double d) {
        double r = Math.rint(d * 100) / 100;
        return r == Math.rint(r) ? Long.toString((long) r) : Double.toString(r);
    }

    public static TerrainEdits parse(String text) {
        if (text == null || text.isBlank()) {
            return NONE;
        }
        List<Stroke> out = new ArrayList<>();
        for (String part : text.split(";")) {
            String[] f = part.trim().split(",");
            if (f.length != 5 || f[0].length() != 1) {
                throw new IllegalArgumentException("terrain edit: " + part);
            }
            out.add(new Stroke(Kind.byCode(f[0].charAt(0)), Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                    Double.parseDouble(f[4])));
            if (out.size() >= MAX) {
                break;
            }
        }
        return new TerrainEdits(out);
    }

    /** Changes heights over the base level, {@code [x + z * w]}, in place. */
    public void apply(double[] h, int w, int d) {
        for (Stroke s : strokes) {
            int x0 = Math.max(0, (int) Math.floor(s.x - s.radius)), x1 = Math.min(w - 1, (int) Math.ceil(s.x + s.radius));
            int z0 = Math.max(0, (int) Math.floor(s.z - s.radius)), z1 = Math.min(d - 1, (int) Math.ceil(s.z + s.radius));
            if (x0 > x1 || z0 > z1) {
                continue;
            }
            // Smoothing averages the heights as they were before this stroke: a copy of its window and two blocks around it.
            int bx0 = Math.max(0, x0 - 2), bz0 = Math.max(0, z0 - 2), bw = Math.min(w - 1, x1 + 2) - bx0 + 1, bd = Math.min(d - 1, z1 + 2) - bz0 + 1;
            double[] before = null;
            if (s.kind == Kind.SMOOTH) {
                before = new double[bw * bd];
                for (int z = 0; z < bd; z++) {
                    System.arraycopy(h, bx0 + (bz0 + z) * w, before, z * bw, bw);
                }
            }
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    double dist = Math.hypot(x + 0.5 - s.x, z + 0.5 - s.z);
                    if (dist >= s.radius) {
                        continue;
                    }
                    double f = TerrainSpec.smooth(1 - dist / s.radius);
                    int i = x + z * w;
                    h[i] = switch (s.kind) {
                        case RAISE -> h[i] + s.amount * f;
                        case LOWER -> h[i] - s.amount * f;
                        case FLATTEN -> h[i] + (s.amount - h[i]) * f;
                        case SMOOTH -> h[i] + (mean(before, bw, bd, x - bx0, z - bz0) - h[i]) * f * s.amount;
                    };
                }
            }
        }
    }

    private static double mean(double[] h, int w, int d, int x, int z) {
        double sum = 0;
        int n = 0;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                int xx = x + dx, zz = z + dz;
                if (xx >= 0 && zz >= 0 && xx < w && zz < d) {
                    sum += h[xx + zz * w];
                    n++;
                }
            }
        }
        return sum / n;
    }
}
