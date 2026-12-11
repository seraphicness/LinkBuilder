package dev.seraphicness.linkbuilder.paper.clipboard;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Copied blocks and furniture, relative to an anchor.
 *
 * <p>The stored contents never change; rotation and mirroring only update {@link #transform}
 * and are applied at paste time, so turning a clipboard four times is lossless.
 */
public final class Clipboard {

    private final Box sourceBox;
    private final BlockPos anchor;
    private final BlockData[] blocks;
    private final Map<Integer, BlockState> tiles;
    private final List<FurnitureSnapshot> furniture;
    private final List<EntitySnapshot> entities;
    private volatile Transform transform = Transform.IDENTITY;
    private volatile int nonAir = -1;
    private volatile org.bukkit.block.Biome[] biomes;

    /**
     * A non-furniture entity (armour stand, item frame, display…) relative to the anchor.
     *
     * @param id    UUID of the original it was read from, {@code null} when loaded from a file
     * @param scale uniform size factor for display entities
     */
    public record EntitySnapshot(byte[] data, double x, double y, double z, float yaw, float pitch, java.util.UUID id, float scale) {
        public EntitySnapshot(byte[] data, double x, double y, double z, float yaw, float pitch) {
            this(data, x, y, z, yaw, pitch, null, 1);
        }
    }

    public Clipboard(Box sourceBox, BlockPos anchor, BlockData[] blocks, Map<Integer, BlockState> tiles,
                     List<FurnitureSnapshot> furniture) {
        this(sourceBox, anchor, blocks, tiles, furniture, List.of());
    }

    public Clipboard(Box sourceBox, BlockPos anchor, BlockData[] blocks, Map<Integer, BlockState> tiles,
                     List<FurnitureSnapshot> furniture, List<EntitySnapshot> entities) {
        this.sourceBox = sourceBox;
        this.anchor = anchor;
        this.blocks = blocks;
        this.tiles = new HashMap<>(tiles);
        this.furniture = List.copyOf(furniture);
        this.entities = List.copyOf(entities);
    }

    /** The same contents with a transform of its own. */
    public Clipboard copy() {
        Clipboard c = new Clipboard(sourceBox, anchor, blocks, tiles, furniture, entities);
        c.transform = transform;
        c.nonAir = nonAir;
        c.biomes = biomes;
        return c;
    }

    public List<EntitySnapshot> entities() {
        return entities;
    }

    /** Biome per block, or {@code null} if they were not copied. */
    public org.bukkit.block.Biome[] biomes() {
        return biomes;
    }

    public void setBiomes(org.bukkit.block.Biome[] biomes) {
        this.biomes = biomes;
    }

    public Map<Integer, BlockState> tiles() {
        return tiles;
    }

    /** Local index of a position inside {@link #sourceBox()} (x fastest, then z, then y). */
    public int index(int lx, int ly, int lz) {
        return (ly * sourceBox.sizeZ() + lz) * sourceBox.sizeX() + lx;
    }

    public Box sourceBox() {
        return sourceBox;
    }

    public BlockPos anchor() {
        return anchor;
    }

    public Transform transform() {
        return transform;
    }

    public void setTransform(Transform t) {
        this.transform = t;
    }

    public int volume() {
        return blocks.length;
    }

    public BlockData block(int index) {
        return blocks[index];
    }

    public BlockState tile(int index) {
        return tiles.get(index);
    }

    public List<FurnitureSnapshot> furniture() {
        return furniture;
    }

    public int nonAirCount() {
        int n = nonAir;
        if (n < 0) {
            nonAir = n = (int) java.util.Arrays.stream(blocks).parallel().filter(d -> d != null && !d.getMaterial().isAir()).count();
        }
        return n;
    }

    /** Offset from the anchor of the block at {@code index}, before the transform. */
    public BlockPos relative(int index) {
        int sx = sourceBox.sizeX(), sz = sourceBox.sizeZ();
        int x = index % sx;
        int rest = index / sx;
        int z = rest % sz;
        int y = rest / sz;
        return new BlockPos(sourceBox.min().x() + x - anchor.x(), sourceBox.min().y() + y - anchor.y(),
                sourceBox.min().z() + z - anchor.z());
    }

    /** Box the transformed contents occupy when the anchor is placed at {@code at}. */
    public Box placedBox(BlockPos at) {
        BlockPos a = transform.apply(sourceBox.min().subtract(anchor));
        BlockPos b = transform.apply(sourceBox.max().subtract(anchor));
        return new Box(at.offset(a), at.offset(b));
    }

    /** Transformed size (x/z swap on odd turns). */
    public BlockPos size() {
        Box b = placedBox(BlockPos.ZERO);
        return new BlockPos(b.sizeX(), b.sizeY(), b.sizeZ());
    }

    /** Offset of the transformed min corner from the anchor. */
    public BlockPos minOffset() {
        return placedBox(BlockPos.ZERO).min();
    }
}
