package dev.seraphicness.linkbuilder.common.math;

/**
 * A rotation about all three axes, in WorldEdit's {@code //rotate <y> [x] [z]} convention: positive
 * Y turns clockwise seen from above (east → south), positive X tips south up, positive Z tips up
 * towards east. A point is turned about Z first, then X, then Y.
 */
public final class Rotation3 {

    public static final Rotation3 IDENTITY = of(0, 0, 0);

    /** Row-major 3×3 matrix. */
    private final double[] m;

    private Rotation3(double[] m) {
        this.m = m;
    }

    /** Degrees about Y, X and Z. */
    public static Rotation3 of(double y, double x, double z) {
        double cy = cos(y), sy = sin(y), cx = cos(x), sx = sin(x), cz = cos(z), sz = sin(z);
        Rotation3 ry = new Rotation3(new double[] { cy, 0, -sy, 0, 1, 0, sy, 0, cy });
        Rotation3 rx = new Rotation3(new double[] { 1, 0, 0, 0, cx, sx, 0, -sx, cx });
        Rotation3 rz = new Rotation3(new double[] { cz, sz, 0, -sz, cz, 0, 0, 0, 1 });
        return ry.after(rx).after(rz);
    }

    /** Quarter turns are exact integers. */
    private static double cos(double deg) {
        double q = deg / 90;
        return q == Math.rint(q) ? new double[] { 1, 0, -1, 0 }[Math.floorMod((long) q, 4)] : Math.cos(Math.toRadians(deg));
    }

    private static double sin(double deg) {
        return cos(deg - 90);
    }

    /** This rotation applied to the result of {@code first}. */
    public Rotation3 after(Rotation3 first) {
        double[] r = new double[9];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                for (int k = 0; k < 3; k++) {
                    r[i * 3 + j] += m[i * 3 + k] * first.m[k * 3 + j];
                }
            }
        }
        return new Rotation3(r);
    }

    public double[] apply(double x, double y, double z) {
        return new double[] { m[0] * x + m[1] * y + m[2] * z, m[3] * x + m[4] * y + m[5] * z, m[6] * x + m[7] * y + m[8] * z };
    }

    /** The opposite rotation (the transpose). */
    public double[] applyInverse(double x, double y, double z) {
        return new double[] { m[0] * x + m[3] * y + m[6] * z, m[1] * x + m[4] * y + m[7] * z, m[2] * x + m[5] * y + m[8] * z };
    }

    /** The rotation {@code s} for which turning by {@code s} and then applying {@code t} equals {@code t} and then this. */
    public Rotation3 within(Transform t) {
        BlockPos[] col = { t.apply(new BlockPos(1, 0, 0)), t.apply(new BlockPos(0, 1, 0)), t.apply(new BlockPos(0, 0, 1)) };
        double[] r = new double[9];
        for (int j = 0; j < 3; j++) {
            double[] v = apply(col[j].x(), col[j].y(), col[j].z());
            for (int i = 0; i < 3; i++) {
                // The inverse of t is its transpose.
                r[i * 3 + j] = col[i].x() * v[0] + col[i].y() * v[1] + col[i].z() * v[2];
            }
        }
        return new Rotation3(r);
    }

    /** Whether blocks map exactly onto blocks (quarter turns only). */
    public boolean isExact() {
        for (double v : m) {
            if (Math.abs(v - Math.rint(v)) > 1e-9) {
                return false;
            }
        }
        return true;
    }

    /** Exact rotations only. */
    public BlockPos apply(BlockPos p) {
        double[] r = apply(p.x(), p.y(), p.z());
        return new BlockPos((int) Math.rint(r[0]), (int) Math.rint(r[1]), (int) Math.rint(r[2]));
    }

    /** The axis direction closest to where a direction ends up. */
    public Direction apply(Direction d) {
        double[] v = apply(d.dx, d.dy, d.dz);
        Direction best = d;
        double bestDot = -2;
        for (Direction c : Direction.values()) {
            double dot = v[0] * c.dx + v[1] * c.dy + v[2] * c.dz;
            if (dot > bestDot + 1e-9) {
                best = c;
                bestDot = dot;
            }
        }
        return best;
    }

    /** Row-major copy. */
    public double[] matrix() {
        return m.clone();
    }

    /** Quarter turns {y, x, z} closest to this rotation, tipping over as little as possible. */
    public int[] quarters() {
        int[] best = { 0, 0, 0 };
        double bestTrace = -4;
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                for (int y = 0; y < 4; y++) {
                    Rotation3 r = of(y * 90, x * 90, z * 90);
                    double trace = 0;
                    for (int i = 0; i < 9; i++) {
                        trace += r.m[i] * m[i];
                    }
                    if (trace > bestTrace + 1e-9) {
                        bestTrace = trace;
                        best = new int[] { y, x, z };
                    }
                }
            }
        }
        return best;
    }
}
