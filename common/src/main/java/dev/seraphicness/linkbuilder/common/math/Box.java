package dev.seraphicness.linkbuilder.common.math;

import dev.seraphicness.linkbuilder.common.codec.ByteReader;
import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.codec.CodecException;

import java.util.Iterator;
import java.util.NoSuchElementException;

/** Inclusive axis-aligned block box. {@code min <= max} on every axis. */
public record Box(BlockPos min, BlockPos max) implements Iterable<BlockPos> {

    public Box {
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            BlockPos a = min, b = max;
            min = new BlockPos(Math.min(a.x(), b.x()), Math.min(a.y(), b.y()), Math.min(a.z(), b.z()));
            max = new BlockPos(Math.max(a.x(), b.x()), Math.max(a.y(), b.y()), Math.max(a.z(), b.z()));
        }
    }

    public static Box of(BlockPos a, BlockPos b) {
        return new Box(a, b);
    }

    public int sizeX() {
        return max.x() - min.x() + 1;
    }

    public int sizeY() {
        return max.y() - min.y() + 1;
    }

    public int sizeZ() {
        return max.z() - min.z() + 1;
    }

    public long volume() {
        return (long) sizeX() * sizeY() * sizeZ();
    }

    public boolean contains(int x, int y, int z) {
        return x >= min.x() && x <= max.x() && y >= min.y() && y <= max.y() && z >= min.z() && z <= max.z();
    }

    public boolean contains(BlockPos p) {
        return contains(p.x(), p.y(), p.z());
    }

    public boolean containsPoint(double x, double y, double z) {
        return x >= min.x() && x < max.x() + 1 && y >= min.y() && y < max.y() + 1 && z >= min.z() && z < max.z() + 1;
    }

    public Box offset(int dx, int dy, int dz) {
        return new Box(min.offset(dx, dy, dz), max.offset(dx, dy, dz));
    }

    public Box expand(int dx, int dy, int dz) {
        return new Box(min.offset(-dx, -dy, -dz), max.offset(dx, dy, dz));
    }

    /** Grows (positive) or shrinks (negative) one face. {@code face}: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east. */
    public Box expandFace(int face, int amount) {
        BlockPos a = min, b = max;
        switch (face) {
            case 0 -> a = a.offset(0, -amount, 0);
            case 1 -> b = b.offset(0, amount, 0);
            case 2 -> a = a.offset(0, 0, -amount);
            case 3 -> b = b.offset(0, 0, amount);
            case 4 -> a = a.offset(-amount, 0, 0);
            case 5 -> b = b.offset(amount, 0, 0);
            default -> throw new IllegalArgumentException("face " + face);
        }
        return new Box(a, b);
    }

    public Box union(Box o) {
        return new Box(
                new BlockPos(Math.min(min.x(), o.min.x()), Math.min(min.y(), o.min.y()), Math.min(min.z(), o.min.z())),
                new BlockPos(Math.max(max.x(), o.max.x()), Math.max(max.y(), o.max.y()), Math.max(max.z(), o.max.z())));
    }

    /** True when the position lies on the box's surface (the outline shell). */
    public boolean isFace(int x, int y, int z) {
        return x == min.x() || x == max.x() || y == min.y() || y == max.y() || z == min.z() || z == max.z();
    }

    /** True when the position lies on a vertical side wall (not floor/ceiling only). */
    public boolean isWall(int x, int z) {
        return x == min.x() || x == max.x() || z == min.z() || z == max.z();
    }

    @Override
    public Iterator<BlockPos> iterator() {
        return new Iterator<>() {
            int x = min.x(), y = min.y(), z = min.z();
            boolean done;

            @Override
            public boolean hasNext() {
                return !done;
            }

            @Override
            public BlockPos next() {
                if (done) {
                    throw new NoSuchElementException();
                }
                BlockPos p = new BlockPos(x, y, z);
                if (++x > max.x()) {
                    x = min.x();
                    if (++z > max.z()) {
                        z = min.z();
                        if (++y > max.y()) {
                            done = true;
                        }
                    }
                }
                return p;
            }
        };
    }

    public void write(ByteWriter w) {
        min.write(w);
        max.write(w);
    }

    public static Box read(ByteReader r) throws CodecException {
        return new Box(BlockPos.read(r), BlockPos.read(r));
    }

    @Override
    public String toString() {
        return "[" + min + " -> " + max + "] " + sizeX() + "x" + sizeY() + "x" + sizeZ();
    }
}
