package dev.seraphicness.linkbuilder.common.protocol;

import dev.seraphicness.linkbuilder.common.codec.ByteReader;
import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.codec.CodecException;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;

import java.util.function.UnaryOperator;

/** {@code [varint id][body]}. */
public final class PacketCodec {

    private PacketCodec() {
    }

    public static byte[] encode(Packet packet) {
        return encode(packet, UnaryOperator.identity());
    }

    /** @param text turns packed texts into the receiver's language */
    public static byte[] encode(Packet packet, UnaryOperator<String> text) {
        ByteWriter w = new ByteWriter(text);
        w.writeVarInt(packet.id());
        packet.write(w);
        return w.toByteArray();
    }

    /**
     * @param serverSide true when decoding on the server: only serverbound ids are accepted,
     *                   so a client cannot inject clientbound packets into the handler.
     */
    public static Packet decode(byte[] data, boolean serverSide) throws CodecException {
        ByteReader r = new ByteReader(data);
        int id = r.readVarInt();
        Packet p = serverSide ? decodeC2S(id, r) : decodeS2C(id, r);
        if (r.remaining() != 0) {
            throw new CodecException("Trailing " + r.remaining() + " bytes after packet " + id);
        }
        return p;
    }

    private static Packet decodeC2S(int id, ByteReader r) throws CodecException {
        return switch (id) {
            case 0 -> new C2S.Hello(r.readVarInt(), r.readString());
            case 1 -> new C2S.RequestRegistry();
            case 2 -> new C2S.SetSelection(r.readBoolean() ? Box.read(r) : null, r.readByte());
            case 3 -> new C2S.Action(r.readVarInt(), r.readString(), r.readStringMap());
            case 4 -> new C2S.PickBlock(BlockPos.read(r));
            case 5 -> new C2S.ViewDistance(r.readVarInt());
            default -> throw new CodecException("Unknown serverbound packet " + id);
        };
    }

    private static Packet decodeS2C(int id, ByteReader r) throws CodecException {
        return switch (id) {
            case 64 -> new S2C.Welcome(r.readBoolean(), r.readVarInt(), r.readString(), r.readStringList(),
                    r.readLong(), r.readBoolean());
            case 65 -> new S2C.RegistryChunk(r.readVarInt(), r.readVarInt(), r.readList(PaletteEntry::read));
            case 66 -> new S2C.ActionResult(r.readVarInt(), r.readBoolean(), r.readString(), r.readLong());
            case 67 -> new S2C.HistoryState(r.readVarInt(), r.readVarInt(), r.readStringList());
            case 68 -> new S2C.ClipboardState(r.readBoolean(), BlockPos.read(r), BlockPos.read(r), r.readVarInt(),
                    r.readVarInt(), Transform.read(r));
            case 69 -> new S2C.PickResult(BlockPos.read(r), r.readString(), r.readString(), r.readBoolean());
            case 70 -> new S2C.SelectionSync(r.readBoolean() ? Box.read(r) : null, r.readBytes(1 << 21));
            case 72 -> new S2C.Listing(r.readString(), r.readList(ByteReader::readStringMap));
            case 71 -> new S2C.Progress(r.readVarInt(), r.readLong(), r.readLong());
            case 73 -> new S2C.ViewDistance(r.readVarInt(), r.readVarInt());
            case 74 -> new S2C.Ghost(r.readString(), r.readVarInt(), r.readVarInt(), r.readBytes(1 << 20));
            default -> throw new CodecException("Unknown clientbound packet " + id);
        };
    }
}
