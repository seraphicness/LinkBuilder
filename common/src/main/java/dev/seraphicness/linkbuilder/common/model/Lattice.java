package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.Box;

/**
 * Free-form deformation: a box with {@code res} (2 or 3) control points per axis, the corner ones on the box's outer faces, each moved by an
 * offset. Trilinear for 2, triquadratic (Bernstein) for 3. Every cell is mapped forward in several samples so stretched parts keep no holes.
 */
public final class Lattice {

    private Lattice() {
    }

    /** {@code dx,dy,dz;dx,dy,dz;…}, {@code res³} of them, index {@code i + res*(j + res*k)}. */
    public static double[][] parse(String text, int res) {
        int n = res * res * res;
        double[][] out = new double[n][3];
        if (text == null || text.isBlank()) {
            return out;
        }
        String[] parts = text.split(";");
        if (parts.length != n) {
            throw new IllegalArgumentException(Tr.t("model.lattice_points", n, parts.length));
        }
        for (int i = 0; i < n; i++) {
            String[] c = parts[i].trim().split(",");
            try {
                if (c.length != 3) {
                    throw new NumberFormatException();
                }
                for (int a = 0; a < 3; a++) {
                    out[i][a] = Double.parseDouble(c[a].trim());
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(Tr.t("model.bad_point", "lattice", parts[i].trim()));
            }
        }
        return out;
    }

    private static void basis(int res, double u, double[] out) {
        if (res == 2) {
            out[0] = 1 - u;
            out[1] = u;
        } else {
            out[0] = (1 - u) * (1 - u);
            out[1] = 2 * u * (1 - u);
            out[2] = u * u;
        }
    }

    /** Where a point of the box goes. */
    public static double[] map(Box box, int res, double[][] off, double x, double y, double z) {
        double u = (x - box.min().x()) / box.sizeX(), v = (y - box.min().y()) / box.sizeY(), w = (z - box.min().z()) / box.sizeZ();
        double[] bu = new double[3], bv = new double[3], bw = new double[3];
        basis(res, u, bu);
        basis(res, v, bv);
        basis(res, w, bw);
        double[] o = { x, y, z };
        for (int k = 0; k < res; k++) {
            for (int j = 0; j < res; j++) {
                for (int i = 0; i < res; i++) {
                    double f = bu[i] * bv[j] * bw[k];
                    double[] d = off[i + res * (j + res * k)];
                    o[0] += f * d[0];
                    o[1] += f * d[1];
                    o[2] += f * d[2];
                }
            }
        }
        return o;
    }

    public static VoxelGrid apply(VoxelGrid g, Box box, int res, double[][] off) {
        if (res != 2 && res != 3) {
            throw new IllegalArgumentException(Tr.t("model.lattice_res"));
        }
        // How far neighbouring control points pull apart, in cells: that many samples per cell and axis close the gaps.
        double stretch = 1;
        int[] size = { box.sizeX(), box.sizeY(), box.sizeZ() };
        for (int k = 0; k < res; k++) {
            for (int j = 0; j < res; j++) {
                for (int i = 0; i < res; i++) {
                    int[] idx = { i, j, k };
                    for (int a = 0; a < 3; a++) {
                        if (idx[a] + 1 >= res) {
                            continue;
                        }
                        int[] nb = idx.clone();
                        nb[a]++;
                        double[] p = off[i + res * (j + res * k)], q = off[nb[0] + res * (nb[1] + res * nb[2])];
                        double spacing = (double) size[a] / (res - 1);
                        double d = Math.sqrt(sq(q[0] - p[0]) + sq(q[1] - p[1]) + sq(q[2] - p[2]));
                        stretch = Math.max(stretch, 1 + d / spacing * (res - 1));
                    }
                }
            }
        }
        int s = (int) Math.clamp(Math.ceil(stretch * 1.5), 2, 10);
        VoxelGrid out = new VoxelGrid(g.size());
        g.forEach((x, y, z, st) -> {
            for (int a = 0; a < s; a++) {
                for (int b = 0; b < s; b++) {
                    for (int c = 0; c < s; c++) {
                        double[] q = map(box, res, off, x + (a + 0.5) / s, y + (b + 0.5) / s, z + (c + 0.5) / s);
                        out.set(Geo.fl(q[0]), Geo.fl(q[1]), Geo.fl(q[2]), st);
                    }
                }
            }
        });
        return out;
    }

    private static double sq(double v) {
        return v * v;
    }
}
