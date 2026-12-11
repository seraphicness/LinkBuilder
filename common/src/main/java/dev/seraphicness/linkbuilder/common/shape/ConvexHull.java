package dev.seraphicness.linkbuilder.common.shape;

import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * The convex hull of any number of cells, worked out with whole numbers. It is the hull of the cells' corners, so a
 * flat or thin set of cells has one too.
 */
public final class ConvexHull {

    /** Corners a, b, c, counter-clockwise from outside; n·p &lt;= d inside. */
    private record Face(int a, int b, int c, long nx, long ny, long nz, long d) {
        long above(long[] p) {
            return nx * p[0] + ny * p[1] + nz * p[2] - d;
        }
    }

    private ConvexHull() {
    }

    public static VoxelSet of(VoxelSet cells) {
        Box b = cells.tightBounds();
        if (b == null) {
            return cells;
        }
        List<Face> faces = faces(corners(cells, b));
        VoxelSet out = new VoxelSet(b);
        int sx = b.sizeX(), sz = b.sizeZ();
        IntStream.range(0, b.sizeY()).parallel().forEach(y -> {
            int[] from = new int[sz], to = new int[sz];
            for (int z = 0; z < sz; z++) {
                // The row's centres, doubled: x = 2i + 1. Every face cuts something off.
                double lo = 0, hi = sx - 1;
                for (Face f : faces) {
                    double rest = 2 * f.d - f.nx - f.ny * (2L * y + 1) - f.nz * (2L * z + 1), slope = 2 * f.nx;
                    if (slope > 0) {
                        hi = Math.min(hi, Math.floor(rest / slope + 1e-9));
                    } else if (slope < 0) {
                        lo = Math.max(lo, Math.ceil(rest / slope - 1e-9));
                    } else if (rest < 0) {
                        hi = -1;
                    }
                }
                from[z] = (int) lo;
                to[z] = (int) hi;
            }
            synchronized (out) {
                for (int z = 0; z < sz; z++) {
                    for (int x = from[z]; x <= to[z]; x++) {
                        out.add(b.min().x() + x, b.min().y() + y, b.min().z() + z);
                    }
                }
            }
        });
        return out;
    }

    /** Corners that can be corners of the hull: those of the flat hull of their layer, relative to the box. */
    private static List<long[]> corners(VoxelSet cells, Box b) {
        int sy = b.sizeY(), sz = b.sizeZ();
        int[][] lo = new int[sy + 1][sz + 1], hi = new int[sy + 1][sz + 1];
        for (int[] row : lo) {
            java.util.Arrays.fill(row, Integer.MAX_VALUE);
        }
        for (int[] row : hi) {
            java.util.Arrays.fill(row, Integer.MIN_VALUE);
        }
        cells.forEach((x, y, z) -> {
            int i = x - b.min().x(), j = y - b.min().y(), k = z - b.min().z();
            for (int n = 0; n < 4; n++) {
                int u = j + (n & 1), v = k + (n >> 1);
                lo[u][v] = Math.min(lo[u][v], i);
                hi[u][v] = Math.max(hi[u][v], i + 1);
            }
        });
        List<long[]> out = new ArrayList<>();
        for (int y = 0; y <= sy; y++) {
            // Along z the smallest x must bend one way and the largest the other.
            for (int side = 0; side < 2; side++) {
                List<long[]> chain = new ArrayList<>();
                for (int z = 0; z <= sz; z++) {
                    if (hi[y][z] < lo[y][z]) {
                        continue;
                    }
                    long[] p = { side == 0 ? lo[y][z] : hi[y][z], y, z };
                    while (chain.size() > 1) {
                        long[] q = chain.getLast(), r = chain.get(chain.size() - 2);
                        long turn = (q[2] - r[2]) * (p[0] - r[0]) - (q[0] - r[0]) * (p[2] - r[2]);
                        if (side == 0 ? turn > 0 : turn < 0) {
                            break;
                        }
                        chain.removeLast();
                    }
                    chain.add(p);
                }
                out.addAll(chain);
            }
        }
        return out;
    }

    private static Face face(List<long[]> p, int a, int b, int c) {
        long[] u = p.get(a), v = p.get(b), w = p.get(c);
        long ux = v[0] - u[0], uy = v[1] - u[1], uz = v[2] - u[2], vx = w[0] - u[0], vy = w[1] - u[1], vz = w[2] - u[2];
        long nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        return new Face(a, b, c, nx, ny, nz, nx * u[0] + ny * u[1] + nz * u[2]);
    }

    private static List<Face> faces(List<long[]> p) {
        // Four corners that span a body: cells always have them.
        int a = 0, b = -1, c = -1, d = -1;
        for (int i = 1; i < p.size() && b < 0; i++) {
            b = java.util.Arrays.equals(p.get(i), p.get(a)) ? -1 : i;
        }
        for (int i = 1; i < p.size() && c < 0; i++) {
            Face f = face(p, a, b, i);
            c = f.nx == 0 && f.ny == 0 && f.nz == 0 ? -1 : i;
        }
        Face first = face(p, a, b, c);
        for (int i = 1; i < p.size() && d < 0; i++) {
            d = first.above(p.get(i)) == 0 ? -1 : i;
        }
        if (first.above(p.get(d)) > 0) {
            int t = b;
            b = c;
            c = t;
        }
        List<Face> faces = new ArrayList<>(List.of(face(p, a, b, c), face(p, a, d, b), face(p, b, d, c), face(p, c, d, a)));
        for (int i = 0; i < p.size(); i++) {
            long[] q = p.get(i);
            List<Face> seen = new ArrayList<>(), rest = new ArrayList<>(faces.size());
            for (Face f : faces) {
                (f.above(q) > 0 ? seen : rest).add(f);
            }
            if (seen.isEmpty()) {
                continue;
            }
            Set<Long> edges = new HashSet<>();
            for (Face f : seen) {
                edges.add(edge(f.a, f.b));
                edges.add(edge(f.b, f.c));
                edges.add(edge(f.c, f.a));
            }
            for (Face f : seen) {
                for (int[] e : new int[][] { { f.a, f.b }, { f.b, f.c }, { f.c, f.a } }) {
                    if (!edges.contains(edge(e[1], e[0]))) {
                        rest.add(face(p, e[0], e[1], i));
                    }
                }
            }
            faces = rest;
        }
        return faces;
    }

    private static long edge(int a, int b) {
        return (long) a << 32 | b;
    }
}
