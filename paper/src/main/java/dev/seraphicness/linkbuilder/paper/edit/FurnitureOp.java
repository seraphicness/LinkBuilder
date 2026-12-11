package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.paper.ce.CraftEngineBridge;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import org.bukkit.World;

import java.util.UUID;

/**
 * One furniture added or removed by an edit. The UUID is updated every time the furniture is
 * (re)created, so undo → redo → undo keeps pointing at the live entity.
 */
public final class FurnitureOp {

    public enum Kind { ADD, REMOVE }

    private final Kind kind;
    private final FurnitureSnapshot snapshot;
    private UUID uuid;

    public FurnitureOp(Kind kind, FurnitureSnapshot snapshot, UUID uuid) {
        this.kind = kind;
        this.snapshot = snapshot;
        this.uuid = uuid;
    }

    public Kind kind() {
        return kind;
    }

    public FurnitureSnapshot snapshot() {
        return snapshot;
    }

    /** The live entity; {@code null} before it is placed. */
    public UUID uuid() {
        return uuid;
    }

    /** Performs the op forwards (do/redo). */
    public void forward(CraftEngineBridge ce, World world) {
        if (kind == Kind.ADD) {
            uuid = ce.placeFurniture(world, snapshot);
        } else if (uuid != null) {
            ce.removeFurniture(uuid);
        }
    }

    /** Reverts the op (undo). */
    public void backward(CraftEngineBridge ce, World world) {
        if (kind == Kind.ADD) {
            if (uuid != null) {
                ce.removeFurniture(uuid);
            }
        } else {
            uuid = ce.placeFurniture(world, snapshot);
        }
    }
}
