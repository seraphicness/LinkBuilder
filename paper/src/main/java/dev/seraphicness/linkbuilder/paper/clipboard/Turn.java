package dev.seraphicness.linkbuilder.paper.clipboard;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.nbt.Nbt;
import dev.seraphicness.linkbuilder.common.nbt.NbtList;
import dev.seraphicness.linkbuilder.common.voxel.Grid;
import dev.seraphicness.linkbuilder.common.voxel.Resample;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import net.minecraft.core.Direction;
import org.bukkit.block.Biome;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Turns a clipboard about any axis, around its anchor block.
 *
 * <p>Quarter turns move every block exactly; other angles resample. Furniture, armour stands and
 * mobs move along but stay upright (the game has no other way to show them); display entities tip
 * over with the blocks and item frames change the side they hang on.
 */
public final class Turn {

    private Turn() {
    }

    /** @param r rotation as seen after the clipboard's own transform, which is kept */
    public static Clipboard apply(Clipboard clip, Rotation3 r, double sx, double sy, double sz, Resample.Algorithm algo, BlockCodec codec) {
        Transform own = clip.transform();
        boolean swap = (own.quarterTurns() & 1) != 0;
        double kx = swap ? sz : sx, kz = swap ? sx : sz;
        Rotation3 turn = r.within(own);
        Clipboard out = turn.isExact() && sx == 1 && sy == 1 && sz == 1 ? exact(clip, turn, codec) : resampled(clip, turn, kx, sy, kz, algo, codec);
        out.setTransform(own);
        return out;
    }

    /** Block orientation: tipped over by property names, then turned by the server's own rules. */
    private static Function<BlockData, BlockData> blocks(Rotation3 r, BlockCodec codec) {
        int[] q = r.quarters();
        BlockCodec.TransformCache yaw = codec.new TransformCache(Transform.IDENTITY.rotate(q[0]));
        Rotation3 tip = Rotation3.of(0, q[1] * 90, q[2] * 90);
        Map<BlockData, BlockData> done = new HashMap<>();
        return d -> d == null ? null : done.computeIfAbsent(d, k -> k.getMaterial().isAir() ? k
                : yaw.apply(q[1] == 0 && q[2] == 0 ? k : codec.turn(k, tip)));
    }

    private static Clipboard exact(Clipboard clip, Rotation3 r, BlockCodec codec) {
        Function<BlockData, BlockData> state = blocks(r, codec);
        BlockPos a = clip.anchor();
        Box to = new Box(a.offset(r.apply(clip.sourceBox().min().subtract(a))), a.offset(r.apply(clip.sourceBox().max().subtract(a))));
        BlockData[] blocks = new BlockData[clip.volume()];
        Biome[] biomes = clip.biomes() == null ? null : new Biome[clip.volume()];
        Map<Integer, BlockState> tiles = new HashMap<>();
        for (int i = 0; i < clip.volume(); i++) {
            BlockPos p = r.apply(clip.relative(i)).offset(a).subtract(to.min());
            int k = (p.y() * to.sizeZ() + p.z()) * to.sizeX() + p.x();
            blocks[k] = state.apply(clip.block(i));
            if (clip.tile(i) != null) {
                tiles.put(k, clip.tile(i));
            }
            if (biomes != null) {
                biomes[k] = clip.biomes()[i];
            }
        }
        Clipboard out = new Clipboard(to, a, blocks, tiles, furniture(clip, r, 1, 1, 1, new double[3]), entities(clip, r, 1, 1, 1, new double[3]));
        out.setBiomes(biomes);
        return out;
    }

    private static Clipboard resampled(Clipboard clip, Rotation3 r, double sx, double sy, double sz, Resample.Algorithm algo, BlockCodec codec) {
        Box src = clip.sourceBox();
        List<BlockData> palette = new ArrayList<>();
        palette.add(BlockCodec.AIR);
        Map<BlockData, Integer> ids = new HashMap<>();
        Grid g = new Grid(src.sizeX(), src.sizeY(), src.sizeZ());
        for (int i = 0; i < clip.volume(); i++) {
            BlockData d = clip.block(i);
            if (d != null && !d.getMaterial().isAir()) {
                g.data[i] = ids.computeIfAbsent(d, k -> {
                    palette.add(k);
                    return palette.size() - 1;
                });
            }
        }
        Grid out = Resample.rotate(g, r, sx, sy, sz, algo);
        List<BlockData> turned = palette.stream().map(blocks(r, codec)).toList();
        BlockData[] blocks = new BlockData[out.data.length];
        for (int k = 0; k < blocks.length; k++) {
            // Corners the turned box does not reach are left alone when pasting.
            blocks[k] = out.data[k] == 0 ? null : turned.get(out.data[k]);
        }
        BlockPos a = clip.anchor();
        // Where the middle of the box goes, seen from the middle of the anchor block.
        double[] c = r.apply((src.min().x() + src.sizeX() / 2.0 - a.x() - 0.5) * sx, (src.min().y() + src.sizeY() / 2.0 - a.y() - 0.5) * sy,
                (src.min().z() + src.sizeZ() / 2.0 - a.z() - 0.5) * sz);
        double[] corner = { c[0] + 0.5 - out.sx / 2.0, c[1] + 0.5 - out.sy / 2.0, c[2] + 0.5 - out.sz / 2.0 };
        BlockPos min = new BlockPos((int) Math.rint(corner[0]), (int) Math.rint(corner[1]), (int) Math.rint(corner[2]));
        double[] shift = { min.x() - corner[0], min.y() - corner[1], min.z() - corner[2] };
        Map<Integer, BlockState> tiles = new HashMap<>();
        clip.tiles().forEach((i, tile) -> {
            BlockPos p = clip.relative(i);
            double[] q = r.apply(p.x() * sx, p.y() * sy, p.z() * sz);
            int k = nearest(out, q[0] + 0.5 + shift[0] - min.x(), q[1] + 0.5 + shift[1] - min.y(), q[2] + 0.5 + shift[2] - min.z(),
                    ids.getOrDefault(clip.block(i), -1), tiles);
            if (k >= 0) {
                tiles.put(k, tile);
            }
        });
        Box to = new Box(a.offset(min), a.offset(min).offset(out.sx - 1, out.sy - 1, out.sz - 1));
        return new Clipboard(to, a, blocks, tiles, furniture(clip, r, sx, sy, sz, shift), entities(clip, r, sx, sy, sz, shift));
    }

    /** The closest cell holding the same block and no contents yet, or -1. */
    private static int nearest(Grid g, double x, double y, double z, int id, Map<Integer, BlockState> taken) {
        int best = -1;
        double bestD = 9;
        for (int ay = Math.max(0, (int) y - 2); ay <= Math.min(g.sy - 1, (int) y + 2); ay++) {
            for (int az = Math.max(0, (int) z - 2); az <= Math.min(g.sz - 1, (int) z + 2); az++) {
                for (int ax = Math.max(0, (int) x - 2); ax <= Math.min(g.sx - 1, (int) x + 2); ax++) {
                    double dx = ax + 0.5 - x, dy = ay + 0.5 - y, dz = az + 0.5 - z, d = dx * dx + dy * dy + dz * dz;
                    if (d < bestD && g.get(ax, ay, az) == id && !taken.containsKey(g.index(ax, ay, az))) {
                        best = g.index(ax, ay, az);
                        bestD = d;
                    }
                }
            }
        }
        return best;
    }

    // -------------------------------------------------------- things that stand

    /** Maps a point given from the anchor's corner. */
    private static double[] point(Rotation3 r, double x, double y, double z, double sx, double sy, double sz, double[] shift) {
        double[] p = r.apply((x - 0.5) * sx, (y - 0.5) * sy, (z - 0.5) * sz);
        return new double[] { p[0] + 0.5 + shift[0], p[1] + 0.5 + shift[1], p[2] + 0.5 + shift[2] };
    }

    /** The same for something that keeps standing on the floor of its cell. */
    private static double[] upright(Rotation3 r, double x, double y, double z, double sx, double sy, double sz, double[] shift) {
        double cell = Math.floor(y + 1e-6);
        double[] p = point(r, x, cell + 0.5, z, sx, sy, sz, shift);
        p[1] += y - cell - 0.5;
        return p;
    }

    /** A yaw after the rotation, unchanged if it would point up or down. */
    private static float yaw(Rotation3 r, float yaw) {
        double a = Math.toRadians(yaw);
        double[] v = r.apply(-Math.sin(a), 0, Math.cos(a));
        return Math.hypot(v[0], v[2]) < 0.5 ? yaw : (float) Math.toDegrees(Math.atan2(-v[0], v[2]));
    }

    private static List<FurnitureSnapshot> furniture(Clipboard clip, Rotation3 r, double sx, double sy, double sz, double[] shift) {
        return clip.furniture().stream().map(f -> {
            double[] p = upright(r, f.x(), f.y(), f.z(), sx, sy, sz, shift);
            return f.at(p[0], p[1], p[2], yaw(r, f.yaw()));
        }).toList();
    }

    private static List<Clipboard.EntitySnapshot> entities(Clipboard clip, Rotation3 r, double sx, double sy, double sz, double[] shift) {
        List<Clipboard.EntitySnapshot> out = new ArrayList<>();
        for (Clipboard.EntitySnapshot e : clip.entities()) {
            try {
                Map<String, Object> nbt = new LinkedHashMap<>(Nbt.read(e.data()));
                if (nbt.get("transformation") instanceof Map<?, ?> tr) {
                    nbt.put("transformation", display(tr, r, e, sx == sy && sy == sz ? (float) sx : 1));
                    double[] p = point(r, e.x(), e.y(), e.z(), sx, sy, sz, shift);
                    out.add(new Clipboard.EntitySnapshot(Nbt.writeGzip("", nbt), p[0], p[1], p[2], e.yaw(), e.pitch(), e.id(), 1));
                    continue;
                }
                if (nbt.get("Facing") instanceof Number facing && nbt.containsKey("block_pos")) {
                    Direction d = Direction.from3DDataValue(facing.intValue());
                    double[] v = r.apply(d.getStepX(), d.getStepY(), d.getStepZ());
                    Direction to = Direction.getApproximateNearest(v[0], v[1], v[2]);
                    nbt.put("Facing", (byte) to.get3DDataValue());
                    double[] p = point(r, e.x(), e.y(), e.z(), sx, sy, sz, shift);
                    out.add(new Clipboard.EntitySnapshot(Nbt.writeGzip("", nbt), p[0], p[1], p[2], to.getAxis().isVertical() ? 0 : to.toYRot(),
                            0, e.id(), e.scale()));
                    continue;
                }
            } catch (IOException unreadable) {
                // Moved like any other entity.
            }
            double[] p = upright(r, e.x(), e.y(), e.z(), sx, sy, sz, shift);
            out.add(new Clipboard.EntitySnapshot(e.data(), p[0], p[1], p[2], yaw(r, e.yaw()), e.pitch(), e.id(), e.scale()));
        }
        return out;
    }

    private static float[] floats(Object o, float... def) {
        if (!(o instanceof List<?> l) || l.size() != def.length) {
            return def;
        }
        float[] f = new float[def.length];
        for (int i = 0; i < f.length; i++) {
            f[i] = ((Number) l.get(i)).floatValue();
        }
        return f;
    }

    private static NbtList list(float... f) {
        NbtList l = new NbtList(Nbt.FLOAT);
        for (float v : f) {
            l.add(v);
        }
        return l;
    }

    /** A display's own transformation sits inside its yaw and pitch: turn it there. */
    private static Map<String, Object> display(Map<?, ?> tr, Rotation3 r, Clipboard.EntitySnapshot e, float size) {
        double[] m = r.matrix();
        // JOML takes columns.
        Quaternionf turn = new Quaternionf().setFromNormalized(new Matrix3f((float) m[0], (float) m[3], (float) m[6],
                (float) m[1], (float) m[4], (float) m[7], (float) m[2], (float) m[5], (float) m[8]));
        Quaternionf look = new Quaternionf().rotationYXZ((float) Math.toRadians(-e.yaw()), (float) Math.toRadians(e.pitch()), 0);
        Quaternionf q = new Quaternionf(look).conjugate().mul(turn).mul(look);
        float[] t = floats(tr.get("translation"), 0, 0, 0), s = floats(tr.get("scale"), 1, 1, 1), l = floats(tr.get("left_rotation"), 0, 0, 0, 1);
        float k = size * e.scale();
        Vector3f move = q.transform(new Vector3f(t[0], t[1], t[2]).mul(k));
        Quaternionf left = new Quaternionf(q).mul(new Quaternionf(l[0], l[1], l[2], l[3]));
        Map<String, Object> out = new LinkedHashMap<>();
        tr.forEach((key, v) -> out.put(String.valueOf(key), v));
        out.put("translation", list(move.x, move.y, move.z));
        out.put("left_rotation", list(left.x, left.y, left.z, left.w));
        out.put("scale", list(s[0] * k, s[1] * k, s[2] * k));
        return out;
    }
}
