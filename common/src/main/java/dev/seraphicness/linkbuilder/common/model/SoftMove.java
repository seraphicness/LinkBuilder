package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;

/**
 * Proportional editing: the box moves by {@code d}, everything within {@code radius} of it by {@code d} times the falloff of its distance,
 * so the surroundings stretch. Each target cell looks up where it came from, so nothing tears open.
 */
public final class SoftMove {

    private SoftMove() {
    }

    /** The box everything that may change lies in. */
    public static Box area(Box sel, double radius, int dx, int dy, int dz) {
        int r = (int) Math.ceil(radius) + 1;
        Box a = sel.expand(r, r, r);
        return a.union(a.offset(dx, dy, dz));
    }

    static double weight(Box sel, double radius, Falloff f, double x, double y, double z) {
        double ex = Math.max(0, Math.max(sel.min().x() - x, x - (sel.max().x() + 1)));
        double ey = Math.max(0, Math.max(sel.min().y() - y, y - (sel.max().y() + 1)));
        double ez = Math.max(0, Math.max(sel.min().z() - z, z - (sel.max().z() + 1)));
        double d = Math.sqrt(ex * ex + ey * ey + ez * ez);
        if (d <= 0) {
            return 1;
        }
        return radius <= 0 || d >= radius ? 0 : f.at(d / radius);
    }

    /** @param g every solid cell of at least {@link #area}; returns the cells of that area afterwards */
    public static VoxelGrid apply(VoxelGrid g, Box sel, int dx, int dy, int dz, double radius, Falloff f) {
        Box area = area(sel, radius, dx, dy, dz);
        VoxelGrid out = new VoxelGrid(g.size());
        for (BlockPos q : area) {
            double qx = q.x() + 0.5, qy = q.y() + 0.5, qz = q.z() + 0.5;
            // The cell came from p = q - t·d with t = w(p): t = 1 for the moved box, 0 far away, else found by halving.
            double t;
            if (weight(sel, radius, f, qx - dx, qy - dy, qz - dz) >= 1) {
                t = 1;
            } else if (weight(sel, radius, f, qx, qy, qz) <= 0) {
                t = 0;
            } else {
                double lo = 0, hi = 1;
                for (int i = 0; i < 30; i++) {
                    double mid = (lo + hi) / 2;
                    if (weight(sel, radius, f, qx - mid * dx, qy - mid * dy, qz - mid * dz) - mid > 0) {
                        lo = mid;
                    } else {
                        hi = mid;
                    }
                }
                t = (lo + hi) / 2;
            }
            double px = qx - t * dx, py = qy - t * dy, pz = qz - t * dz;
            int s = g.get(Geo.fl(px), Geo.fl(py), Geo.fl(pz));
            if (s != -1) {
                out.set(q.x(), q.y(), q.z(), s);
            }
        }
        return out;
    }
}
