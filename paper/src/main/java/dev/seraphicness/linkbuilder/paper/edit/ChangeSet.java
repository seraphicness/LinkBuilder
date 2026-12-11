package dev.seraphicness.linkbuilder.paper.edit;

import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The exact before/after of one operation: what undo and redo replay. */
public final class ChangeSet {

    public record Change(long pos, BlockData before, BlockState beforeTile, BlockData after, BlockState afterTile) {
    }

    private final String label;
    private final UUID world;
    private final List<Change> changes = new ArrayList<>();
    private final List<FurnitureOp> furniture = new ArrayList<>();
    private final List<Extra> extras = new ArrayList<>();

    /**
     * A non-block change (biome, display entity, world rule…) that undo/redo replays after the
     * block changes. Undo runs extras newest-first.
     */
    public interface Extra {
        /** Runs before the block changes are replayed. */
        default void prepare(boolean undo) {
        }

        void undo();

        void redo();
    }

    public ChangeSet(String label, UUID world) {
        this.label = label;
        this.world = world;
    }

    private String stroke;

    /** Brush stroke id this entry belongs to (merging only joins the same stroke). */
    public String stroke() {
        return stroke;
    }

    public void setStroke(String stroke) {
        this.stroke = stroke;
    }

    public String label() {
        return label;
    }

    public UUID world() {
        return world;
    }

    public List<Change> changes() {
        return changes;
    }

    public List<FurnitureOp> furniture() {
        return furniture;
    }

    public List<Extra> extras() {
        return extras;
    }

    public boolean isEmpty() {
        return changes.isEmpty() && furniture.isEmpty() && extras.isEmpty();
    }

    public long affected() {
        return changes.size() + furniture.size() + extras.size();
    }

    /** Runs the extras for an undo (reverse order) or a redo. */
    public void replayExtras(boolean undo) {
        if (undo) {
            for (int i = extras.size() - 1; i >= 0; i--) {
                extras.get(i).undo();
            }
        } else {
            for (Extra e : extras) {
                e.redo();
            }
        }
    }
}
