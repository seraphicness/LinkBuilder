package dev.seraphicness.linkbuilder.common.codec;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;

/** Growable big-endian writer with Minecraft-style VarInts. */
public final class ByteWriter {

    private byte[] buf = new byte[256];
    private int pos;
    private final UnaryOperator<String> text;

    public ByteWriter() {
        this(UnaryOperator.identity());
    }

    /** @param text applied to every string before it is written (translation) */
    public ByteWriter(UnaryOperator<String> text) {
        this.text = text;
    }

    private void ensure(int extra) {
        if (pos + extra > buf.length) {
            buf = Arrays.copyOf(buf, Math.max(buf.length * 2, pos + extra));
        }
    }

    public ByteWriter writeByte(int v) {
        ensure(1);
        buf[pos++] = (byte) v;
        return this;
    }

    public ByteWriter writeBoolean(boolean v) {
        return writeByte(v ? 1 : 0);
    }

    public ByteWriter writeInt(int v) {
        ensure(4);
        buf[pos++] = (byte) (v >>> 24);
        buf[pos++] = (byte) (v >>> 16);
        buf[pos++] = (byte) (v >>> 8);
        buf[pos++] = (byte) v;
        return this;
    }

    public ByteWriter writeLong(long v) {
        writeInt((int) (v >>> 32));
        return writeInt((int) v);
    }

    public ByteWriter writeFloat(float v) {
        return writeInt(Float.floatToIntBits(v));
    }

    public ByteWriter writeDouble(double v) {
        return writeLong(Double.doubleToLongBits(v));
    }

    public ByteWriter writeVarInt(int v) {
        while ((v & ~0x7F) != 0) {
            writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        return writeByte(v);
    }

    public ByteWriter writeBytes(byte[] bytes) {
        writeVarInt(bytes.length);
        ensure(bytes.length);
        System.arraycopy(bytes, 0, buf, pos, bytes.length);
        pos += bytes.length;
        return this;
    }

    public ByteWriter writeString(String s) {
        return writeBytes(text.apply(s).getBytes(StandardCharsets.UTF_8));
    }

    public ByteWriter writeNullableString(String s) {
        writeBoolean(s != null);
        if (s != null) {
            writeString(s);
        }
        return this;
    }

    public ByteWriter writeStringList(List<String> list) {
        writeVarInt(list.size());
        for (String s : list) {
            writeString(s);
        }
        return this;
    }

    public ByteWriter writeStringMap(Map<String, String> map) {
        writeVarInt(map.size());
        for (Map.Entry<String, String> e : map.entrySet()) {
            writeString(e.getKey());
            writeString(e.getValue());
        }
        return this;
    }

    public <T> ByteWriter writeList(List<T> list, BiConsumer<ByteWriter, T> element) {
        writeVarInt(list.size());
        for (T t : list) {
            element.accept(this, t);
        }
        return this;
    }

    public int size() {
        return pos;
    }

    public byte[] toByteArray() {
        return Arrays.copyOf(buf, pos);
    }
}
