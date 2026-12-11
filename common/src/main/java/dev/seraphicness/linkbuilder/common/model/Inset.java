package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.Direction;

import java.util.HashSet;
import java.util.Set;

/**
 * A flat face split into a frame {@code margin} cells wide and the inner part, which is pushed in ({@code depth > 0}) or pulled out.
 */
public final class Inset {

    /** Packed positions ({@link VoxelGrid#pack}). */
    public record Split(Set<Long> inner, Set<Long> frame) {
    }

    private Inset() {
    }

    /** Cells of {@code area} (one layer, perpendicular to {@code face}) whose square of {@code margin} cells around lies inside it. */
    public static Split split(Set<Long> area, Direction face, int margin) {
        Set<Long> inner = new HashSet<>(), frame = new HashSet<>();
        int m = Math.max(0, margin);
        for (long k : area) {
            int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
            boolean in = true;
            for (int a = -m; a <= m && in; a++) {
                for (int b = -m; b <= m && in; b++) {
                    int dx = face.dx != 0 ? 0 : a, dy = face.dy != 0 ? 0 : face.dx != 0 ? a : b, dz = face.dz != 0 ? 0 : b;
                    if (!area.contains(VoxelGrid.pack(x + dx, y + dy, z + dz))) {
                        in = false;
                    }
                }
            }
            (in ? inner : frame).add(k);
        }
        return new Split(inner, frame);
    }

    /**
     * The new grid: inner cells and {@code depth - 1} behind them removed, with {@code wall} (if given) behind the hole; pushed out, the inner
     * cells repeated {@code -depth} times outwards. Frame cells become {@code frame} when given.
     */
    public static VoxelGrid apply(VoxelGrid g, Split s, Direction face, int depth, StateOps.Filler wall, StateOps.Filler frame) {
        VoxelGrid out = g.copy();
        for (long k : s.inner()) {
            int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
            int state = g.get(x, y, z);
            if (depth > 0) {
                for (int i = 0; i < depth; i++) {
                    out.remove(x - face.dx * i, y - face.dy * i, z - face.dz * i);
                }
                if (wall != null) {
                    int wx = x - face.dx * depth, wy = y - face.dy * depth, wz = z - face.dz * depth;
                    out.set(wx, wy, wz, wall.at(wx, wy, wz));
                }
            } else if (depth < 0 && state != -1) {
                for (int i = 1; i <= -depth; i++) {
                    out.set(x + face.dx * i, y + face.dy * i, z + face.dz * i, state);
                }
            }
        }
        if (frame != null) {
            for (long k : s.frame()) {
                int x = VoxelGrid.unpackX(k), y = VoxelGrid.unpackY(k), z = VoxelGrid.unpackZ(k);
                out.set(x, y, z, frame.at(x, y, z));
            }
        }
        return out;
    }
}
