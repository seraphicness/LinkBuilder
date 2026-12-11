package dev.seraphicness.linkbuilder.common.math;

import dev.seraphicness.linkbuilder.common.codec.ByteReader;
import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.codec.CodecException;

/** Immutable integer block position. */
public record BlockPos(int x, int y, int z) {

    public static final BlockPos ZERO = new BlockPos(0, 0, 0);

    public BlockPos offset(int dx, int dy, int dz) {
        return new BlockPos(x + dx, y + dy, z + dz);
    }

    public BlockPos offset(BlockPos d) {
        return offset(d.x, d.y, d.z);
    }

    public BlockPos subtract(BlockPos o) {
        return new BlockPos(x - o.x, y - o.y, z - o.z);
    }

    public BlockPos multiply(int f) {
        return new BlockPos(x * f, y * f, z * f);
    }

    public double distanceSq(BlockPos o) {
        double dx = x - o.x, dy = y - o.y, dz = z - o.z;
        return dx * dx + dy * dy + dz * dz;
    }

    public int manhattan(BlockPos o) {
        return Math.abs(x - o.x) + Math.abs(y - o.y) + Math.abs(z - o.z);
    }

    /** 26/26/12-bit packing, same layout as vanilla's {@code BlockPos.asLong}. */
    public long pack() {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL);
    }

    public static BlockPos unpack(long v) {
        int x = (int) (v >> 38);
        int y = (int) (v << 52 >> 52);
        int z = (int) (v << 26 >> 38);
        return new BlockPos(x, y, z);
    }

    public void write(ByteWriter w) {
        w.writeInt(x).writeInt(y).writeInt(z);
    }

    public static BlockPos read(ByteReader r) throws CodecException {
        return new BlockPos(r.readInt(), r.readInt(), r.readInt());
    }

    @Override
    public String toString() {
        return x + "," + y + "," + z;
    }
}
