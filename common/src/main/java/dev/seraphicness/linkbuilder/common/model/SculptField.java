package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;

import java.util.Locale;
import java.util.Map;

/**
 * Brush sculpting on a smooth field: the signed distance to the surface (positive inside), blurred once, is changed by the brush and cut
 * at zero again. Weight = {@code strength} × falloff of the distance from the centre over {@code radius}. Kinds: grab (drags by
 * {@code d}), inflate, deflate, pinch (pulls towards the centre), crease (pinch and a dent), blob (a round bump).
 */
public final class SculptField {

    public enum Kind {
        GRAB, INFLATE, DEFLATE, PINCH, CREASE, BLOB
    }

    /** Blocks the surface moves at strength 1 per stroke. */
    static final double STEP = 1.5;

    private SculptField() {
    }

    public static Kind kind(String s) {
        try {
            return Kind.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(Tr.t("model.bad_choice", "kind", s, "grab, inflate, deflate, pinch, crease, blob"));
        }
    }

    /** How far around the brush the world must be read. */
    public static Box area(double[] c, double radius, double strength, int dx, int dy, int dz) {
        int r = (int) Math.ceil(radius + Math.abs(dx) + Math.abs(dy) + Math.abs(dz) + STEP * Math.max(1, strength) + 4);
        BlockPos p = new BlockPos(Geo.fl(c[0]), Geo.fl(c[1]), Geo.fl(c[2]));
        return new Box(p, p).expand(r, r, r);
    }

    /** The solid cells within the radius afterwards; cells of the radius left out are air. */
    public static VoxelGrid apply(VoxelGrid g, double[] c, double radius, double strength, Falloff f, Kind kind, double[] d) {
        double s = Math.clamp(strength, 0, 4);
        int reach = (int) Math.ceil(STEP * Math.max(1, s) * 2 + Math.abs(d[0]) + Math.abs(d[1]) + Math.abs(d[2])) + 2;
        Map<Long, Double> dist = Geo.surfaceDistance(g, reach);
        Field field = new Field(g, dist, reach);
        int r = (int) Math.ceil(radius);
        int cx = Geo.fl(c[0]), cy = Geo.fl(c[1]), cz = Geo.fl(c[2]);
        VoxelGrid shape = new VoxelGrid();
        VoxelGrid kept = new VoxelGrid();
        for (int x = cx - r; x <= cx + r; x++) {
            for (int y = cy - r; y <= cy + r; y++) {
                for (int z = cz - r; z <= cz + r; z++) {
                    double px = x + 0.5 - c[0], py = y + 0.5 - c[1], pz = z + 0.5 - c[2];
                    double t = Math.sqrt(px * px + py * py + pz * pz) / Math.max(0.5, radius);
                    if (t > 1) {
                        continue;
                    }
                    double b = s * f.at(t);
                    if (b < 0.02) {
                        int st = g.get(x, y, z);
                        if (st != -1) {
                            kept.set(x, y, z, st);
                        }
                        shape.set(x, y, z, -2);
                        continue;
                    }
                    double v = switch (kind) {
                        case INFLATE -> field.smooth(Math.min(1, b), x, y, z) + b * STEP;
                        case DEFLATE -> field.smooth(Math.min(1, b), x, y, z) - b * STEP;
                        case BLOB -> field.smooth(Math.min(1, b), x, y, z) + b * STEP * 2 * Math.sqrt(1 - t);
                        case GRAB -> field.smooth(Math.min(1, b), x - Math.min(1, b) * d[0], y - Math.min(1, b) * d[1], z - Math.min(1, b) * d[2]);
                        case PINCH -> field.smooth(Math.min(1, b), x + px * b * 0.5, y + py * b * 0.5, z + pz * b * 0.5);
                        case CREASE -> field.smooth(Math.min(1, b), x + px * b * 0.3, y + py * b * 0.3, z + pz * b * 0.3) - b * STEP * (1 - t);
                    };
                    shape.set(x, y, z, v > 0 ? 0 : -2);
                }
            }
        }
        VoxelGrid solid = new VoxelGrid(shape.size());
        shape.forEach((x, y, z, v) -> {
            if (v == 0) {
                solid.set(x, y, z, 0);
            }
        });
        VoxelGrid out = Geo.colour(solid, g, reach + 2);
        kept.forEach(out::set);
        return out;
    }

    /** The cells {@link #apply} decides: inside the radius. */
    public static boolean inside(double[] c, double radius, int x, int y, int z) {
        double px = x + 0.5 - c[0], py = y + 0.5 - c[1], pz = z + 0.5 - c[2];
        return Math.sqrt(px * px + py * py + pz * pz) <= Math.max(0.5, radius);
    }

    private record Field(VoxelGrid g, Map<Long, Double> dist, int reach) {
        double at(int x, int y, int z) {
            boolean solid = g.has(x, y, z);
            Double d = dist.get(VoxelGrid.pack(x, y, z));
            double v = d == null ? reach + 1 : d;
            return solid ? v - 0.5 : -(v - 0.5);
        }

        /** Mean of the 27 cells around the one the point lies in. */
        double blurred(double x, double y, double z) {
            int bx = Geo.fl(x), by = Geo.fl(y), bz = Geo.fl(z);
            double sum = 0;
            for (int i = -1; i <= 1; i++) {
                for (int j = -1; j <= 1; j++) {
                    for (int k = -1; k <= 1; k++) {
                        sum += at(bx + i, by + j, bz + k);
                    }
                }
            }
            return sum / 27;
        }

        /** The field at the point, blurred by {@code k} (0 = as it is, 1 = fully), so a light touch keeps thin walls. */
        double smooth(double k, double x, double y, double z) {
            double sharp = at(Geo.fl(x), Geo.fl(y), Geo.fl(z));
            return sharp + k * (blurred(x, y, z) - sharp);
        }
    }
}
