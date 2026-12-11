package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.Direction;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Chamfers the convex edges of solid cells: within {@code radius} of an edge (counted along both faces that meet there) cells go, at 45°.
 * {@code stairs} and {@code slabs} put a stair or a slab of the same material on the slope instead of leaving steps; where a material has
 * none, or on vertical edges which stairs cannot follow, it is cut.
 */
public final class Bevel {

    public enum Mode {
        CUT, STAIRS, SLABS
    }

    public enum Edges {
        ALL, VERTICAL, HORIZONTAL
    }

    private Bevel() {
    }

    public static Mode mode(String s) {
        try {
            return Mode.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(Tr.t("model.bad_choice", "mode", s, "cut, stairs, slabs"));
        }
    }

    public static Edges edges(String s) {
        try {
            return Edges.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(Tr.t("model.bad_choice", "edges", s, "all, vertical, horizontal"));
        }
    }

    /** The bevelled grid. */
    public static VoxelGrid apply(VoxelGrid g, int radius, Mode mode, Edges edges, StateOps ops) {
        int r = Math.clamp(radius, 1, 8);
        Direction[] all = Direction.values();
        // Per cell: -1 = cut, else the state on the slope (the first edge decides; a cut wins).
        Map<Long, Integer> decided = new HashMap<>();
        g.forEach((x, y, z, s) -> {
            for (int i = 0; i < all.length; i++) {
                for (int j = i + 1; j < all.length; j++) {
                    Direction d1 = all[i], d2 = all[j];
                    if (d1.dx * d2.dx + d1.dy * d2.dy + d1.dz * d2.dz != 0) {
                        continue;
                    }
                    boolean vertical = d1.dy == 0 && d2.dy == 0;
                    if (edges == Edges.VERTICAL && !vertical || edges == Edges.HORIZONTAL && vertical) {
                        continue;
                    }
                    int a = depth(g, x, y, z, d1, r), b = depth(g, x, y, z, d2, r);
                    if (a < 0 || b < 0 || a + b >= r) {
                        continue;
                    }
                    if (g.has(x + d1.dx * (a + 1) + d2.dx * (b + 1), y + d1.dy * (a + 1) + d2.dy * (b + 1), z + d1.dz * (a + 1) + d2.dz * (b + 1))) {
                        continue;
                    }
                    long k = VoxelGrid.pack(x, y, z);
                    int now = -1;
                    if (a + b == r - 1 && mode != Mode.CUT && !vertical) {
                        Direction v = d1.dy != 0 ? d1 : d2, h = d1.dy != 0 ? d2 : d1;
                        now = mode == Mode.STAIRS ? ops.stairs(s, h.opposite(), v == Direction.DOWN) : ops.slab(s, v == Direction.DOWN);
                    }
                    Integer old = decided.get(k);
                    if (old == null || now == -1) {
                        decided.put(k, now);
                    }
                }
            }
        });
        VoxelGrid out = g.copy();
        decided.forEach((k, s) -> {
            int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
            if (s == -1) {
                out.remove(x, y, z);
            } else {
                out.set(x, y, z, s);
            }
        });
        return out;
    }

    /** Solid cells between this one and the open side along {@code d}, or -1 when there are {@code r} or more. */
    private static int depth(VoxelGrid g, int x, int y, int z, Direction d, int r) {
        for (int k = 0; k < r; k++) {
            if (!g.has(x + d.dx * (k + 1), y + d.dy * (k + 1), z + d.dz * (k + 1))) {
                return k;
            }
        }
        return -1;
    }
}
