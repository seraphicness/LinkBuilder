package dev.seraphicness.linkbuilder.common.voxel;

import dev.seraphicness.linkbuilder.common.codec.ByteReader;
import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.codec.CodecException;
import dev.seraphicness.linkbuilder.common.math.BlockPos;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Blocks shown to one player without being in the world: the result of an edit that has not been
 * made, or a clipboard. Cells lie in a box at {@code origin}; runs of equal neighbours are stored
 * once, so a filled box costs a few bytes whatever its size.
 *
 * @param count     number of cells
 * @param palette   state texts the runs refer to
 * @param runs      {@code start, length, palette index} per run; starts count cells in y-z-x order
 * @param furniture what appears or disappears with the blocks
 */
public record GhostBlocks(BlockPos origin, int sx, int sy, int sz, long count, List<String> palette, long[] runs,
                          List<Furniture> furniture) {

    /** @param add {@code false}: an existing furniture (found by its position) goes away */
    public record Furniture(String id, boolean add, double x, double y, double z, float yaw, String uuid) {
    }

    @FunctionalInterface
    public interface Cell {
        void at(int x, int y, int z, int palette);
    }

    private static final int ID_BITS = 20;
    private static final int MAX_BYTES = 1 << 28;

    /** One cell for {@link #of}: sortable by position. */
    public static long cell(int sx, int sz, int x, int y, int z, int id) {
        return (((long) y * sz + z) * sx + x) << ID_BITS | id;
    }

    /** @param cells from {@link #cell}, in any order, each position once; sorted in place */
    public static GhostBlocks of(BlockPos origin, int sx, int sy, int sz, long[] cells, List<String> palette, List<Furniture> furniture) {
        Arrays.parallelSort(cells);
        long[] runs = new long[48];
        int n = 0;
        for (int i = 0; i < cells.length; ) {
            long start = cells[i] >>> ID_BITS, id = cells[i] & ((1 << ID_BITS) - 1);
            int j = i + 1;
            while (j < cells.length && cells[j] == ((start + j - i) << ID_BITS | id)) {
                j++;
            }
            if (n + 3 > runs.length) {
                runs = Arrays.copyOf(runs, runs.length * 2);
            }
            runs[n++] = start;
            runs[n++] = j - i;
            runs[n++] = id;
            i = j;
        }
        return new GhostBlocks(origin, sx, sy, sz, cells.length, List.copyOf(palette), Arrays.copyOf(runs, n), List.copyOf(furniture));
    }

    public void forEach(Cell c) {
        for (int i = 0; i < runs.length; i += 3) {
            for (long k = runs[i], end = k + runs[i + 1]; k < end; k++) {
                long row = k / sx;
                c.at((int) (k % sx), (int) (row / sz), (int) (row % sz), (int) runs[i + 2]);
            }
        }
    }

    private static void number(ByteWriter w, long v) {
        while ((v & ~0x7FL) != 0) {
            w.writeByte((int) (v & 0x7F | 0x80));
            v >>>= 7;
        }
        w.writeByte((int) v);
    }

    private static long number(ByteReader r) throws CodecException {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int b = r.readUnsignedByte();
            v |= (long) (b & 0x7F) << shift;
            if (b < 0x80) {
                return v;
            }
        }
        throw new CodecException("Number too long");
    }

    public byte[] toBytes() {
        ByteWriter w = new ByteWriter();
        origin.write(w);
        w.writeVarInt(sx).writeVarInt(sy).writeVarInt(sz);
        number(w, count);
        w.writeVarInt(palette.size());
        palette.forEach(w::writeString);
        w.writeVarInt(furniture.size());
        for (Furniture f : furniture) {
            w.writeString(f.id).writeBoolean(f.add).writeDouble(f.x).writeDouble(f.y).writeDouble(f.z).writeFloat(f.yaw).writeString(f.uuid);
        }
        w.writeVarInt(runs.length / 3);
        long at = 0;
        for (int i = 0; i < runs.length; i += 3) {
            number(w, runs[i] - at);
            number(w, runs[i + 1]);
            number(w, runs[i + 2]);
            at = runs[i] + runs[i + 1];
        }
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        try {
            d.setInput(w.toByteArray());
            d.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            while (!d.finished()) {
                out.write(buf, 0, d.deflate(buf));
            }
            return out.toByteArray();
        } finally {
            d.end();
        }
    }

    public static GhostBlocks fromBytes(byte[] packed) throws CodecException {
        ByteReader r = new ByteReader(inflate(packed));
        BlockPos origin = BlockPos.read(r);
        int sx = r.readVarInt(), sy = r.readVarInt(), sz = r.readVarInt();
        if (sx < 0 || sy < 0 || sz < 0) {
            throw new CodecException("Bad ghost size");
        }
        long count = number(r), volume = (long) sx * sy * sz;
        List<String> palette = new ArrayList<>();
        for (int i = r.readLength(1 << ID_BITS); i > 0; i--) {
            palette.add(r.readString());
        }
        List<Furniture> furniture = new ArrayList<>();
        for (int i = r.readLength(1 << 20); i > 0; i--) {
            furniture.add(new Furniture(r.readString(), r.readBoolean(), r.readDouble(), r.readDouble(), r.readDouble(), r.readFloat(), r.readString()));
        }
        long[] runs = new long[3 * r.readLength(r.remaining() / 3 + 1)];
        long at = 0, sum = 0;
        for (int i = 0; i < runs.length; i += 3) {
            runs[i] = at + number(r);
            runs[i + 1] = number(r);
            runs[i + 2] = number(r);
            at = runs[i] + runs[i + 1];
            sum += runs[i + 1];
            if (runs[i] < 0 || runs[i + 1] <= 0 || at > volume || runs[i + 2] >= palette.size()) {
                throw new CodecException("Bad ghost run");
            }
        }
        if (sum != count) {
            throw new CodecException("Bad ghost count");
        }
        return new GhostBlocks(origin, sx, sy, sz, count, palette, runs, furniture);
    }

    private static byte[] inflate(byte[] packed) throws CodecException {
        Inflater f = new Inflater();
        try {
            f.setInput(packed);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            while (!f.finished()) {
                int n = f.inflate(buf);
                if (n == 0 || out.size() > MAX_BYTES) {
                    throw new CodecException("Bad ghost data");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new CodecException("Bad ghost data");
        } finally {
            f.end();
        }
    }
}
