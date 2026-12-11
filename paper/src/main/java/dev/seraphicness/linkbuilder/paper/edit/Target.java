package dev.seraphicness.linkbuilder.paper.edit;

import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;

/** What a position should become: a state plus, optionally, its block-entity contents. */
public record Target(BlockData data, BlockState tile) {

    public static Target of(BlockData data) {
        return new Target(data, null);
    }
}
