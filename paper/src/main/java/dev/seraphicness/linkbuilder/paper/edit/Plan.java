package dev.seraphicness.linkbuilder.paper.edit;

import org.bukkit.block.data.BlockData;

/**
 * An indexed list of block edits. Worker threads evaluate it in slices against the world as it
 * was before the edit, so the result never depends on the order blocks are written in.
 */
public interface Plan {

    /** Number of positions, for the volume limit and progress. */
    long size();

    /** Position {@code i}, packed with {@code BlockPos.pack}; each position occurs once. */
    long pos(long i);

    /**
     * Target for position {@code i}, or {@code null} to keep it.
     *
     * @param current shared instance, clone before changing
     */
    Target target(long i, int x, int y, int z, BlockData current);

    /** {@code false} when positions must be evaluated one after another (stateful scripts). */
    default boolean parallel() {
        return true;
    }
}
