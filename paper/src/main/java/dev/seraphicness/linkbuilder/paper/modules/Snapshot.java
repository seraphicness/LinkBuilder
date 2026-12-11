package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.IntStream;

/** A box read into memory by the worker threads, for neighbourhood algorithms (smooth, erode…). */
final class Snapshot {

    final Box box;
    final BlockData[] data;
    private final int sx, sz;

    Snapshot(WorldView view, Box box) {
        this.box = box;
        this.sx = box.sizeX();
        this.sz = box.sizeZ();
        this.data = new BlockData[Math.toIntExact(box.volume())];
        view.preload(box);
        IntStream.rangeClosed(box.min().y(), box.max().y()).parallel().forEach(y -> {
            int i = index(box.min().x(), y, box.min().z());
            for (int z = box.min().z(); z <= box.max().z(); z++) {
                for (int x = box.min().x(); x <= box.max().x(); x++) {
                    data[i++] = view.data(x, y, z);
                }
            }
        });
    }

    int index(int x, int y, int z) {
        return ((y - box.min().y()) * sz + (z - box.min().z())) * sx + (x - box.min().x());
    }

    BlockData get(int x, int y, int z) {
        return box.contains(x, y, z) ? data[index(x, y, z)] : BlockCodec.AIR;
    }

    boolean solid(int x, int y, int z) {
        BlockData d = get(x, y, z);
        Material m = d.getMaterial();
        return !m.isAir() && m != Material.WATER && m != Material.LAVA;
    }

    static final int[][] FACES = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };

    int solidFaces(int x, int y, int z) {
        int n = 0;
        for (int[] f : FACES) {
            if (solid(x + f[0], y + f[1], z + f[2])) {
                n++;
            }
        }
        return n;
    }

    int solid26(int x, int y, int z) {
        int n = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx | dy | dz) != 0 && solid(x + dx, y + dy, z + dz)) {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    /** What a block that goes leaves behind: the water or lava beside or above it, else air. */
    BlockData emptyNeighbour(int x, int y, int z) {
        for (int[] f : FACES) {
            Material m = f[1] < 0 ? Material.AIR : get(x + f[0], y + f[1], z + f[2]).getMaterial();
            if (m == Material.WATER || m == Material.LAVA) {
                return m.createBlockData();
            }
        }
        return BlockCodec.AIR;
    }

    /** Most common solid block among the 26 neighbours (ties: first seen), or {@code null}. */
    BlockData commonNeighbour(int x, int y, int z) {
        Map<BlockData, Integer> votes = new HashMap<>();
        BlockData best = null;
        int bestN = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx | dy | dz) == 0 || !solid(x + dx, y + dy, z + dz)) {
                        continue;
                    }
                    BlockData d = get(x + dx, y + dy, z + dz);
                    // Prefer full blocks: stairs/slabs make poor filler.
                    int w = dy == 0 ? 2 : 1;
                    int v = votes.merge(d, w, Integer::sum);
                    if (v > bestN) {
                        best = d;
                        bestN = v;
                    }
                }
            }
        }
        return best;
    }
}
