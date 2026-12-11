package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Cuts along a plane: the front (where the normal points) or the back goes, or the front moves {@code gap} blocks away. */
public final class Bisect {

    /** {@code cut}: packed cells of the result that lie on a cut face. */
    public record Result(VoxelGrid grid, Set<Long> cut) {
    }

    private Bisect() {
    }

    public static Result apply(VoxelGrid g, double[] p, double[] n, String mode, double gap) {
        double len = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
        if (len < 1e-9) {
            throw new IllegalArgumentException(Tr.t("model.bisect_no_normal"));
        }
        double nx = n[0] / len, ny = n[1] / len, nz = n[2] / len;
        String m = mode.toLowerCase(Locale.ROOT);
        if (!m.equals("remove_front") && !m.equals("remove_back") && !m.equals("split")) {
            throw new IllegalArgumentException(Tr.t("model.bad_choice", "mode", mode, "remove_front, remove_back, split"));
        }
        int ox = (int) Math.round(nx * gap), oy = (int) Math.round(ny * gap), oz = (int) Math.round(nz * gap);
        VoxelGrid out = new VoxelGrid(g.size());
        Set<Long> cut = new HashSet<>();
        int[][] n6 = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
        g.forEach((x, y, z, s) -> {
            boolean front = front(x, y, z, p, nx, ny, nz);
            if (front && m.equals("remove_front") || !front && m.equals("remove_back")) {
                return;
            }
            boolean onCut = false;
            for (int[] d : n6) {
                if (front(x + d[0], y + d[1], z + d[2], p, nx, ny, nz) != front && g.has(x + d[0], y + d[1], z + d[2])) {
                    onCut = true;
                    break;
                }
            }
            int tx = x, ty = y, tz = z;
            if (front && m.equals("split")) {
                tx += ox;
                ty += oy;
                tz += oz;
            }
            out.set(tx, ty, tz, s);
            if (onCut) {
                cut.add(VoxelGrid.pack(tx, ty, tz));
            }
        });
        return new Result(out, cut);
    }

    static boolean front(int x, int y, int z, double[] p, double nx, double ny, double nz) {
        return (x + 0.5 - p[0]) * nx + (y + 0.5 - p[1]) * ny + (z + 0.5 - p[2]) * nz > 1e-9;
    }
}
