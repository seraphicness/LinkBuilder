package dev.seraphicness.linkbuilder.common.protocol;

import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;

import java.util.List;

/** Clientbound packets. */
public sealed interface S2C extends Packet {

    /**
     * Reply to {@link C2S.Hello}.
     *
     * @param allowedActions action names this player may run (permission-filtered)
     * @param maxVolume      largest number of blocks one operation may touch
     * @param craftEngine    whether CraftEngine is present on the server
     */
    record Welcome(boolean accepted, int protocolVersion, String reason, List<String> allowedActions,
                   long maxVolume, boolean craftEngine) implements S2C {
        public int id() {
            return 64;
        }

        public void write(ByteWriter w) {
            w.writeBoolean(accepted).writeVarInt(protocolVersion).writeString(reason)
                    .writeStringList(allowedActions).writeLong(maxVolume).writeBoolean(craftEngine);
        }
    }

    /** One slice of the CraftEngine palette; {@code index == 0} means start over. */
    record RegistryChunk(int index, int total, List<PaletteEntry> entries) implements S2C {
        public int id() {
            return 65;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(index).writeVarInt(total).writeList(entries, (ww, e) -> e.write(ww));
        }
    }

    record ActionResult(int requestId, boolean success, String message, long affected) implements S2C {
        public int id() {
            return 66;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(requestId).writeBoolean(success).writeString(message).writeLong(affected);
        }
    }

    /** Undo/redo depth plus the labels of the most recent entries (newest first). */
    record HistoryState(int undoCount, int redoCount, List<String> undoLabels) implements S2C {
        public int id() {
            return 67;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(undoCount).writeVarInt(redoCount).writeStringList(undoLabels);
        }
    }

    /** Clipboard summary; {@code size} is the transformed size, {@code origin} offset of min corner from the copy anchor. */
    record ClipboardState(boolean present, BlockPos size, BlockPos minOffset, int blockCount, int furnitureCount,
                          Transform transform) implements S2C {
        public int id() {
            return 68;
        }

        public void write(ByteWriter w) {
            w.writeBoolean(present);
            size.write(w);
            minOffset.write(w);
            w.writeVarInt(blockCount).writeVarInt(furnitureCount);
            transform.write(w);
        }
    }

    record PickResult(BlockPos pos, String state, String displayName, boolean custom) implements S2C {
        public int id() {
            return 69;
        }

        public void write(ByteWriter w) {
            pos.write(w);
            w.writeString(state).writeString(displayName).writeBoolean(custom);
        }
    }

    /**
     * The server-side selection changed. {@code box == null} clears it. {@code cells} is the
     * bit-packed membership of a non-box selection (y-z-x order over {@code box}), empty when
     * the selection is the whole box or too large to send.
     */
    record SelectionSync(Box box, byte[] cells) implements S2C {
        public SelectionSync(Box box) {
            this(box, new byte[0]);
        }

        public int id() {
            return 70;
        }

        public void write(ByteWriter w) {
            w.writeBoolean(box != null);
            if (box != null) {
                box.write(w);
            }
            w.writeBytes(cells);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof SelectionSync s && java.util.Objects.equals(box, s.box) && java.util.Arrays.equals(cells, s.cells);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(box) * 31 + java.util.Arrays.hashCode(cells);
        }
    }

    /**
     * A named table pushed to the client: blueprints, annotations, display entities, scripts,
     * world properties… Each row is a small string map; the {@code kind} says how to read it.
     */
    record Listing(String kind, List<java.util.Map<String, String>> rows) implements S2C {
        public int id() {
            return 72;
        }

        public void write(ByteWriter w) {
            w.writeString(kind).writeList(rows, ByteWriter::writeStringMap);
        }
    }

    /** Long-running operation progress. */
    record Progress(int requestId, long done, long total) implements S2C {
        public int id() {
            return 71;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(requestId).writeLong(done).writeLong(total);
        }
    }

    /**
     * Sent after {@link C2S.Hello} and after every change.
     *
     * @param chunks the distance in effect; 0 = the server's own
     * @param max    the highest distance this player may ask for; 0 = none
     */
    record ViewDistance(int chunks, int max) implements S2C {
        public int id() {
            return 73;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(chunks).writeVarInt(max);
        }
    }

    /**
     * Blocks only this player sees, as {@link dev.seraphicness.linkbuilder.common.voxel.GhostBlocks} bytes in parts.
     *
     * @param key   what they answer: the {@code ghost} argument of an action, or {@code clipboard}
     * @param parts 0 = there is nothing to show (too many blocks, or the action failed)
     */
    record Ghost(String key, int part, int parts, byte[] data) implements S2C {
        public int id() {
            return 74;
        }

        public void write(ByteWriter w) {
            w.writeString(key).writeVarInt(part).writeVarInt(parts).writeBytes(data);
        }
    }
}
