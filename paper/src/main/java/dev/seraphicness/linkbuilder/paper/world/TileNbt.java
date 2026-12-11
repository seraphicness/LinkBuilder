package dev.seraphicness.linkbuilder.paper.world;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import org.bukkit.block.BlockState;
import org.bukkit.craftbukkit.block.CraftBlockEntityState;

/**
 * Block-entity data as SNBT, for blueprints, schematics and transforms (chest contents, sign
 * text…).
 *
 * <p>The Bukkit API has no block-entity NBT access, so this calls CraftBukkit's
 * {@link CraftBlockEntityState#getSnapshotNBT()} / {@link CraftBlockEntityState#loadData} and
 * vanilla's {@link TagParser} directly. The paper module compiles against the Paper dev bundle
 * (paperweight-userdev), so a Paper update that changes these signatures fails the build instead
 * of silently dropping data at runtime.
 */
public final class TileNbt {

    private TileNbt() {
    }

    /** The block-entity tag of a snapshot, or {@code null} if the state has no block entity. */
    public static CompoundTag tag(BlockState state) {
        return state instanceof CraftBlockEntityState<?> tile ? tile.getSnapshotNBT() : null;
    }

    /** SNBT of a block-entity snapshot, or {@code null}. */
    public static String save(BlockState state) {
        CompoundTag tag = tag(state);
        return tag == null ? null : tag.toString();
    }

    /** Loads a tag into a block-entity state (call {@code update} afterwards). */
    public static boolean load(BlockState state, CompoundTag tag) {
        if (tag == null || !(state instanceof CraftBlockEntityState<?> tile)) {
            return false;
        }
        tile.loadData(tag.copy());
        return true;
    }

    /** Loads SNBT into a block-entity state (call {@code update} afterwards). */
    public static boolean load(BlockState state, String snbt) {
        if (snbt == null || !(state instanceof CraftBlockEntityState<?>)) {
            return false;
        }
        try {
            return load(state, TagParser.parseCompoundFully(snbt));
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            return false;
        }
    }
}
