package dev.seraphicness.linkbuilder.common.codec;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounds-checked reader. Every length read from the wire is validated before allocation, so a
 * hostile client cannot make the server allocate gigabytes with a forged prefix.
 */
public final class ByteReader {

    /** Upper bound on any collection read from the wire. */
    public static final int MAX_COLLECTION = 1 << 20;

    @FunctionalInterface
    public interface Element<T> {
        T read(ByteReader reader) throws CodecException;
    }

    private final byte[] buf;
    private int pos;

    public ByteReader(byte[] buf) {
        this.buf = buf;
    }

    private void need(int n) throws CodecException {
        if (n < 0 || pos + n > buf.length) {
            throw new CodecException("Unexpected end of data (need " + n + " at " + pos + "/" + buf.length + ")");
        }
    }

    public int remaining() {
        return buf.length - pos;
    }

    public int readByte() throws CodecException {
        need(1);
        return buf[pos++];
    }

    public int readUnsignedByte() throws CodecException {
        return readByte() & 0xFF;
    }

    public boolean readBoolean() throws CodecException {
        return readByte() != 0;
    }

    public int readInt() throws CodecException {
        need(4);
        int v = ((buf[pos] & 0xFF) << 24) | ((buf[pos + 1] & 0xFF) << 16) | ((buf[pos + 2] & 0xFF) << 8) | (buf[pos + 3] & 0xFF);
        pos += 4;
        return v;
    }

    public long readLong() throws CodecException {
        return ((long) readInt() << 32) | (readInt() & 0xFFFFFFFFL);
    }

    public float readFloat() throws CodecException {
        return Float.intBitsToFloat(readInt());
    }

    public double readDouble() throws CodecException {
        return Double.longBitsToDouble(readLong());
    }

    public int readVarInt() throws CodecException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = readByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
        }
        throw new CodecException("VarInt too long");
    }

    public int readLength(int max) throws CodecException {
        int n = readVarInt();
        if (n < 0 || n > max) {
            throw new CodecException("Length " + n + " out of range (max " + max + ")");
        }
        return n;
    }

    public byte[] readBytes(int max) throws CodecException {
        int n = readLength(max);
        need(n);
        byte[] out = new byte[n];
        System.arraycopy(buf, pos, out, 0, n);
        pos += n;
        return out;
    }

    public String readString() throws CodecException {
        return new String(readBytes(1 << 16), StandardCharsets.UTF_8);
    }

    public String readNullableString() throws CodecException {
        return readBoolean() ? readString() : null;
    }

    public List<String> readStringList() throws CodecException {
        return readList(ByteReader::readString);
    }

    public Map<String, String> readStringMap() throws CodecException {
        int n = readLength(MAX_COLLECTION);
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            map.put(readString(), readString());
        }
        return map;
    }

    public <T> List<T> readList(Element<T> element) throws CodecException {
        int n = readLength(MAX_COLLECTION);
        List<T> list = new ArrayList<>(Math.min(n, 1024));
        for (int i = 0; i < n; i++) {
            list.add(element.read(this));
        }
        return list;
    }
}
