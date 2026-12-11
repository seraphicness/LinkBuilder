package dev.seraphicness.linkbuilder.common.protocol;

import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;

import java.util.Map;

/** Serverbound packets. */
public sealed interface C2S extends Packet {

    /** First packet after joining: who we are and which protocol we speak. */
    record Hello(int protocolVersion, String modVersion) implements C2S {
        public int id() {
            return 0;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(protocolVersion).writeString(modVersion);
        }
    }

    /** Ask for the CraftEngine block/furniture palette (sent again after {@code /ce reload}). */
    record RequestRegistry() implements C2S {
        public int id() {
            return 1;
        }

        public void write(ByteWriter w) {
        }
    }

    /**
     * A box from the client's selection tool combined into the server-side selection.
     * {@code box == null} clears it.
     *
     * @param mode one of {@link #REPLACE}, {@link #ADD}, {@link #SUBTRACT}, {@link #INTERSECT}
     */
    record SetSelection(Box box, int mode) implements C2S {
        public static final int REPLACE = 0, ADD = 1, SUBTRACT = 2, INTERSECT = 3;

        public SetSelection(Box box) {
            this(box, REPLACE);
        }

        public int id() {
            return 2;
        }

        public void write(ByteWriter w) {
            w.writeBoolean(box != null);
            if (box != null) {
                box.write(w);
            }
            w.writeByte(mode);
        }
    }

    /**
     * Run a named editing action. Argument keys and action names live in
     * {@code action.Actions}; the server validates everything and answers with
     * {@link S2C.ActionResult} carrying the same {@code requestId}.
     */
    record Action(int requestId, String action, Map<String, String> args) implements C2S {
        public int id() {
            return 3;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(requestId).writeString(action).writeStringMap(args);
        }
    }

    /**
     * Ask what is really at a position. The client only sees the vanilla look of a
     * CraftEngine block, so picking must be answered by the server.
     */
    record PickBlock(BlockPos pos) implements C2S {
        public int id() {
            return 4;
        }

        public void write(ByteWriter w) {
            pos.write(w);
        }
    }

    /** The render distance this player wants, in chunks; 0 = the server's own. Answered with {@link S2C.ViewDistance}. */
    record ViewDistance(int chunks) implements C2S {
        public int id() {
            return 5;
        }

        public void write(ByteWriter w) {
            w.writeVarInt(chunks);
        }
    }
}
