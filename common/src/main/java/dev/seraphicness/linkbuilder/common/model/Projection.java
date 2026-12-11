package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;

/**
 * An image thrown onto blocks like a slide projector: it covers the side of the box the projector faces, stretched to fit; seen from the
 * projector, its left edge is on the left and its top at the top (for {@code down}, north is at the top).
 */
public final class Projection {

    private Projection() {
    }

    /** Width and height of the image in cells for a box seen along {@code dir}. */
    public static int[] size(Box box, Direction dir) {
        return switch (dir) {
            case UP, DOWN -> new int[] { box.sizeX(), box.sizeZ() };
            case NORTH, SOUTH -> new int[] { box.sizeX(), box.sizeY() };
            default -> new int[] { box.sizeZ(), box.sizeY() };
        };
    }

    /** The cell of the box's first layer (nearest the projector) under image cell {@code u, v}. */
    static int[] start(Box b, Direction dir, int u, int v) {
        int x0 = b.min().x(), x1 = b.max().x(), y0 = b.min().y(), y1 = b.max().y(), z0 = b.min().z(), z1 = b.max().z();
        return switch (dir) {
            case DOWN -> new int[] { x0 + u, y1, z0 + v };
            case UP -> new int[] { x0 + u, y0, z1 - v };
            case NORTH -> new int[] { x0 + u, y1 - v, z1 };
            case SOUTH -> new int[] { x1 - u, y1 - v, z0 };
            case EAST -> new int[] { x0, y1 - v, z0 + u };
            case WEST -> new int[] { x1, y1 - v, z1 - u };
        };
    }

    /**
     * Cells to paint, with the image's value for each: in {@code surface} mode the first {@code depth} solid cells each line of sight meets
     * (from the first one hit, stopping at air), else every solid cell along it.
     *
     * @param image value per image cell, row by row, {@code -1} = leave alone
     */
    public static VoxelGrid paint(VoxelGrid solids, Box box, Direction dir, boolean fill, int depth, int[] image) {
        int[] wh = size(box, dir);
        int len = switch (dir) {
            case UP, DOWN -> box.sizeY();
            case NORTH, SOUTH -> box.sizeZ();
            default -> box.sizeX();
        };
        VoxelGrid out = new VoxelGrid();
        for (int v = 0; v < wh[1]; v++) {
            for (int u = 0; u < wh[0]; u++) {
                int value = image[v * wh[0] + u];
                if (value < 0) {
                    continue;
                }
                int[] p = start(box, dir, u, v);
                int painted = 0;
                boolean hit = false;
                for (int i = 0; i < len; i++) {
                    int x = p[0] + dir.dx * i, y = p[1] + dir.dy * i, z = p[2] + dir.dz * i;
                    boolean solid = solids.has(x, y, z);
                    if (fill) {
                        if (solid) {
                            out.set(x, y, z, value);
                        }
                        continue;
                    }
                    if (!solid) {
                        if (hit) {
                            break;
                        }
                        continue;
                    }
                    hit = true;
                    out.set(x, y, z, value);
                    if (++painted >= depth) {
                        break;
                    }
                }
            }
        }
        return out;
    }
}
