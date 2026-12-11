package dev.seraphicness.linkbuilder.common.shape;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.Field;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;

/**
 * Rasterises a {@link ShapeSpec} into blocks around the origin.
 *
 * <p>Every shape is an inside-test sampled at block centres, after undoing the shape's
 * rotation. That one approach gives rotation, per-axis scale and hollowing to every shape
 * for free, and makes previews (client) and placement (server) agree exactly because both
 * run this same code.
 */
public final class ShapeGenerator {

    private static final double PHI = (1 + Math.sqrt(5)) / 2;
    /** In-radius / circum-radius of both the dodecahedron and icosahedron. */
    private static final double PLATONIC_INRADIUS = 0.7946544722917661;
    private static final double[][] DODECA_NORMALS = normalise(new double[][] {
            { 0, 1, PHI }, { 0, 1, -PHI }, { 1, PHI, 0 }, { 1, -PHI, 0 }, { PHI, 0, 1 }, { PHI, 0, -1 } });
    private static final double[][] ICOSA_NORMALS = normalise(new double[][] {
            { 1, 1, 1 }, { 1, 1, -1 }, { 1, -1, 1 }, { 1, -1, -1 },
            { 0, 1 / PHI, PHI }, { 0, 1 / PHI, -PHI }, { 1 / PHI, PHI, 0 }, { 1 / PHI, -PHI, 0 },
            { PHI, 0, 1 / PHI }, { PHI, 0, -1 / PHI } });

    private ShapeGenerator() {
    }

    /** Positions relative to the shape centre (the centre block is {@code 0,0,0}). */
    public static VoxelSet generate(ShapeSpec spec) {
        double ex = spec.rx() + 0.5, ey = spec.ry() + 0.5, ez = spec.rz() + 0.5;
        int bx, by, bz;
        if (spec.isRotated()) {
            int b = (int) Math.ceil(Math.sqrt(ex * ex + ey * ey + ez * ez));
            bx = by = bz = b;
        } else {
            bx = (int) Math.ceil(ex);
            by = (int) Math.ceil(ey);
            bz = (int) Math.ceil(ez);
        }
        Box bounds = new Box(new BlockPos(-bx, -by, -bz), new BlockPos(bx, by, bz));
        VoxelSet set = new VoxelSet(bounds);

        double[][] inv = inverseRotation(spec.yaw(), spec.pitch(), spec.roll());
        for (int y = -by; y <= by; y++) {
            for (int z = -bz; z <= bz; z++) {
                for (int x = -bx; x <= bx; x++) {
                    double px = inv[0][0] * x + inv[0][1] * y + inv[0][2] * z;
                    double py = inv[1][0] * x + inv[1][1] * y + inv[1][2] * z;
                    double pz = inv[2][0] * x + inv[2][1] * y + inv[2][2] * z;
                    if (inside(spec, px, py, pz, ex, ey, ez)) {
                        set.add(x, y, z);
                    }
                }
            }
        }
        return spec.thickness() > 0 ? set.shell(spec.thickness()) : set;
    }

    /** @param melt how far corners and edges melt together, in blocks; 0 = not at all */
    public static VoxelSet generate(ShapeSpec s, double melt) {
        if (melt <= 0) {
            return generate(s);
        }
        VoxelSet full = generate(new ShapeSpec(s.type(), s.rx(), s.ry(), s.rz(), s.param(), 0, s.yaw(), s.pitch(), s.roll()));
        int out = Field.reach(melt);
        Box b = full.bounds().expand(1, 1, 1), wide = b.expand(out, out, out);
        Field f = new Field(wide, (x, y, z) -> full.contains(x, y, z) ? 1 : 0).blur(melt);
        double[] most = { 0 };
        full.forEach((x, y, z) -> most[0] = Math.max(most[0], f.at(x, y, z)));
        // Thin shapes never become as full as thick ones; they must not vanish.
        double limit = Math.min(0.5, most[0] / 2);
        VoxelSet set = new VoxelSet(b);
        for (BlockPos p : b) {
            if (f.at(p.x(), p.y(), p.z()) >= limit) {
                set.add(p.x(), p.y(), p.z());
            }
        }
        return s.thickness() > 0 ? set.shell(s.thickness()) : set;
    }

    static boolean inside(ShapeSpec s, double px, double py, double pz, double ex, double ey, double ez) {
        double qx = px / ex, qy = py / ey, qz = pz / ez;
        double ax = Math.abs(qx), ay = Math.abs(qy), az = Math.abs(qz);
        double p = s.param();
        return switch (s.type()) {
            case SPHERE -> qx * qx + qy * qy + qz * qz <= 1;
            case SUPERSPHERE -> {
                double e = p > 0 ? p : 2.5;
                yield Math.pow(ax, e) + Math.pow(ay, e) + Math.pow(az, e) <= 1;
            }
            case CUBE, CUBOID -> ax <= 1 && ay <= 1 && az <= 1;
            case CYLINDER -> ay <= 1 && qx * qx + qz * qz <= 1;
            case SUPERCYLINDER -> {
                double e = p > 0 ? p : 2.5;
                yield ay <= 1 && Math.pow(ax, e) + Math.pow(az, e) <= 1;
            }
            case CONE -> {
                if (ay > 1) {
                    yield false;
                }
                double r = 1 - (qy + 1) / 2;
                yield qx * qx + qz * qz <= r * r;
            }
            case PYRAMID -> {
                if (ay > 1) {
                    yield false;
                }
                double r = 1 - (qy + 1) / 2;
                yield ax <= r && az <= r;
            }
            case TORUS -> {
                double tube = Math.max(0.5, ey);
                double major = Math.max(0, (ex + ez) / 2 - tube);
                double d = Math.sqrt(px * px + pz * pz) - major;
                yield d * d + py * py <= tube * tube;
            }
            case CAPSULE -> {
                double r = Math.min(ex, ez);
                double half = Math.max(0, ey - r);
                double cy = Math.clamp(py, -half, half);
                double dy = py - cy;
                yield px * px + dy * dy + pz * pz <= r * r;
            }
            case TUBE -> {
                double inner = p > 0 && p < 1 ? p : 0.6;
                double d = qx * qx + qz * qz;
                yield ay <= 1 && d <= 1 && d >= inner * inner;
            }
            case OCTAHEDRON -> ax + ay + az <= 1;
            case DODECAHEDRON -> platonic(DODECA_NORMALS, qx, qy, qz);
            case ICOSAHEDRON -> platonic(ICOSA_NORMALS, qx, qy, qz);
            case DISK -> Math.abs(py) < 0.5 && qx * qx + qz * qz <= 1;
            case SUPERELLIPSE -> {
                double e = p > 0 ? p : 2.5;
                yield Math.abs(py) < 0.5 && Math.pow(ax, e) + Math.pow(az, e) <= 1;
            }
            case PLANE -> Math.abs(py) < 0.5 && ax <= 1 && az <= 1;
            case REGULAR_POLYGON -> {
                int n = p >= 3 ? (int) p : 6;
                if (ay > 1) {
                    yield false;
                }
                double r = Math.sqrt(qx * qx + qz * qz);
                double sector = 2 * Math.PI / n;
                double a = Math.atan2(qz, qx);
                double local = a - sector * Math.floor(a / sector) - sector / 2;
                yield r * Math.cos(local) <= Math.cos(Math.PI / n);
            }
            case ARCHIMEDEAN_SPIRAL -> {
                double turns = p > 0 ? p : 3;
                if (ay > 1) {
                    yield false;
                }
                double r = Math.sqrt(qx * qx + qz * qz);
                if (r > 1) {
                    yield false;
                }
                // Distance from the spiral arm r = theta / (2π·turns), measured along the radius.
                double theta = Math.atan2(qz, qx);
                if (theta < 0) {
                    theta += 2 * Math.PI;
                }
                double armSpacing = 1.0 / turns;
                double armR = theta / (2 * Math.PI) * armSpacing;
                double k = Math.round((r - armR) / armSpacing);
                double nearest = armR + k * armSpacing;
                double width = Math.max(0.6 / Math.max(ex, ez), armSpacing * 0.18);
                yield Math.abs(r - nearest) <= width;
            }
        };
    }

    private static boolean platonic(double[][] normals, double x, double y, double z) {
        for (double[] n : normals) {
            if (Math.abs(n[0] * x + n[1] * y + n[2] * z) > PLATONIC_INRADIUS) {
                return false;
            }
        }
        return true;
    }

    private static double[][] normalise(double[][] in) {
        for (double[] v : in) {
            double l = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
            v[0] /= l;
            v[1] /= l;
            v[2] /= l;
        }
        return in;
    }

    /** Inverse (= transpose) of R = Ry(yaw)·Rx(pitch)·Rz(roll). */
    static double[][] inverseRotation(double yawDeg, double pitchDeg, double rollDeg) {
        double y = Math.toRadians(yawDeg), p = Math.toRadians(pitchDeg), r = Math.toRadians(rollDeg);
        double cy = Math.cos(y), sy = Math.sin(y), cp = Math.cos(p), sp = Math.sin(p), cr = Math.cos(r), sr = Math.sin(r);
        double[][] ry = { { cy, 0, sy }, { 0, 1, 0 }, { -sy, 0, cy } };
        double[][] rx = { { 1, 0, 0 }, { 0, cp, -sp }, { 0, sp, cp } };
        double[][] rz = { { cr, -sr, 0 }, { sr, cr, 0 }, { 0, 0, 1 } };
        double[][] m = mul(mul(ry, rx), rz);
        double[][] t = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                t[i][j] = m[j][i];
            }
        }
        return t;
    }

    private static double[][] mul(double[][] a, double[][] b) {
        double[][] c = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                c[i][j] = a[i][0] * b[0][j] + a[i][1] * b[1][j] + a[i][2] * b[2][j];
            }
        }
        return c;
    }
}
