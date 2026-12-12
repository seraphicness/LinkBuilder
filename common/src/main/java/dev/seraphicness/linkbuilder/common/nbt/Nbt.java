package dev.seraphicness.linkbuilder.common.nbt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Minimal NBT codec (binary and SNBT) over plain Java values:
 * Byte, Short, Integer, Long, Float, Double, String, byte[], int[], long[],
 * {@code Map<String,Object>} (compound) and {@link NbtList}.
 *
 * <p>Enough for Sponge schematics, vanilla structure files and block-entity data.
 */
public final class Nbt {

    public static final int END = 0, BYTE = 1, SHORT = 2, INT = 3, LONG = 4, FLOAT = 5, DOUBLE = 6, BYTE_ARRAY = 7,
            STRING = 8, LIST = 9, COMPOUND = 10, INT_ARRAY = 11, LONG_ARRAY = 12;

    private Nbt() {
    }

    public static int typeOf(Object v) {
        return switch (v) {
            case Byte b -> BYTE;
            case Short s -> SHORT;
            case Integer i -> INT;
            case Long l -> LONG;
            case Float f -> FLOAT;
            case Double d -> DOUBLE;
            case byte[] a -> BYTE_ARRAY;
            case String s -> STRING;
            case NbtList l -> LIST;
            case List<?> l -> LIST;
            case Map<?, ?> m -> COMPOUND;
            case int[] a -> INT_ARRAY;
            case long[] a -> LONG_ARRAY;
            case Boolean b -> BYTE;
            default -> throw new IllegalArgumentException("Not an NBT value: " + v.getClass());
        };
    }

    // ------------------------------------------------------------------ binary

    public static byte[] writeGzip(String rootName, Map<String, Object> root) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            write(gz, rootName, root);
        }
        return bytes.toByteArray();
    }

    public static void write(OutputStream os, String rootName, Map<String, Object> root) throws IOException {
        DataOutputStream out = new DataOutputStream(os);
        out.writeByte(COMPOUND);
        out.writeUTF(rootName);
        writePayload(out, root);
        out.flush();
    }

    @SuppressWarnings("unchecked")
    private static void writePayload(DataOutputStream out, Object v) throws IOException {
        switch (v) {
            case Byte b -> out.writeByte(b);
            case Boolean b -> out.writeByte(b ? 1 : 0);
            case Short s -> out.writeShort(s);
            case Integer i -> out.writeInt(i);
            case Long l -> out.writeLong(l);
            case Float f -> out.writeFloat(f);
            case Double d -> out.writeDouble(d);
            case byte[] a -> {
                out.writeInt(a.length);
                out.write(a);
            }
            case String s -> out.writeUTF(s);
            case List<?> l -> {
                int type = l instanceof NbtList nl ? (l.isEmpty() ? nl.elementType : typeOf(l.getFirst()))
                        : (l.isEmpty() ? END : typeOf(l.getFirst()));
                out.writeByte(type);
                out.writeInt(l.size());
                for (Object o : l) {
                    writePayload(out, o);
                }
            }
            case Map<?, ?> m -> {
                for (Map.Entry<String, Object> e : ((Map<String, Object>) m).entrySet()) {
                    out.writeByte(typeOf(e.getValue()));
                    out.writeUTF(e.getKey());
                    writePayload(out, e.getValue());
                }
                out.writeByte(END);
            }
            case int[] a -> {
                out.writeInt(a.length);
                for (int i : a) {
                    out.writeInt(i);
                }
            }
            case long[] a -> {
                out.writeInt(a.length);
                for (long i : a) {
                    out.writeLong(i);
                }
            }
            default -> throw new IOException("Not an NBT value: " + v.getClass());
        }
    }

    /** Reads a (possibly gzipped) NBT file; returns the root compound. */
    public static Map<String, Object> read(byte[] data) throws IOException {
        InputStream in = new ByteArrayInputStream(data);
        if (data.length > 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B) {
            in = new GZIPInputStream(in);
        }
        DataInputStream din = new DataInputStream(in);
        int type = din.readByte();
        if (type != COMPOUND) {
            throw new IOException("Root is not a compound");
        }
        din.readUTF();
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) readPayload(din, COMPOUND, 0);
        return root;
    }

    private static Object readPayload(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 512) {
            throw new IOException("NBT too deep");
        }
        return switch (type) {
            case BYTE -> in.readByte();
            case SHORT -> in.readShort();
            case INT -> in.readInt();
            case LONG -> in.readLong();
            case FLOAT -> in.readFloat();
            case DOUBLE -> in.readDouble();
            case BYTE_ARRAY -> {
                int n = checked(in.readInt());
                byte[] a = new byte[Math.min(n, STEP)];
                for (int done = 0; done < n; ) {
                    if (done == a.length) {
                        a = java.util.Arrays.copyOf(a, (int) Math.min(n, (long) a.length * 2));
                    }
                    int len = a.length - done;
                    in.readFully(a, done, len);
                    done += len;
                }
                yield a;
            }
            case STRING -> in.readUTF();
            case LIST -> {
                int et = in.readByte();
                int n = checked(in.readInt());
                NbtList l = new NbtList(et);
                for (int i = 0; i < n; i++) {
                    l.add(readPayload(in, et, depth + 1));
                }
                yield l;
            }
            case COMPOUND -> {
                Map<String, Object> m = new LinkedHashMap<>();
                while (true) {
                    int t = in.readByte();
                    if (t == END) {
                        break;
                    }
                    String name = in.readUTF();
                    m.put(name, readPayload(in, t, depth + 1));
                }
                yield m;
            }
            case INT_ARRAY -> {
                int n = checked(in.readInt());
                int[] a = new int[Math.min(n, STEP)];
                for (int i = 0; i < n; i++) {
                    if (i == a.length) {
                        a = java.util.Arrays.copyOf(a, (int) Math.min(n, (long) a.length * 2));
                    }
                    a[i] = in.readInt();
                }
                yield a;
            }
            case LONG_ARRAY -> {
                int n = checked(in.readInt());
                long[] a = new long[Math.min(n, STEP)];
                for (int i = 0; i < n; i++) {
                    if (i == a.length) {
                        a = java.util.Arrays.copyOf(a, (int) Math.min(n, (long) a.length * 2));
                    }
                    a[i] = in.readLong();
                }
                yield a;
            }
            default -> throw new IOException("Bad NBT tag " + type);
        };
    }

    /**
     * Arrays grow as their data arrives, so a length that lies about the file runs out of input instead of
     * reserving memory up front. Large builds (a 791x256x762 map is 154M cells) still read.
     */
    private static final int STEP = 1 << 20;

    private static int checked(int n) throws IOException {
        if (n < 0 || n > 1 << 30) {
            throw new IOException("Bad NBT length " + n);
        }
        return n;
    }

    // ------------------------------------------------------------------ SNBT

    public static String toSnbt(Object v) {
        StringBuilder sb = new StringBuilder();
        snbt(sb, v);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void snbt(StringBuilder sb, Object v) {
        switch (v) {
            case Byte b -> sb.append(b).append('b');
            case Boolean b -> sb.append(b ? "1b" : "0b");
            case Short s -> sb.append(s).append('s');
            case Integer i -> sb.append(i);
            case Long l -> sb.append(l).append('L');
            case Float f -> sb.append(f).append('f');
            case Double d -> sb.append(d).append('d');
            case String s -> quote(sb, s);
            case byte[] a -> {
                sb.append("[B;");
                for (int i = 0; i < a.length; i++) {
                    sb.append(i == 0 ? "" : ",").append(a[i]).append('b');
                }
                sb.append(']');
            }
            case int[] a -> {
                sb.append("[I;");
                for (int i = 0; i < a.length; i++) {
                    sb.append(i == 0 ? "" : ",").append(a[i]);
                }
                sb.append(']');
            }
            case long[] a -> {
                sb.append("[L;");
                for (int i = 0; i < a.length; i++) {
                    sb.append(i == 0 ? "" : ",").append(a[i]).append('L');
                }
                sb.append(']');
            }
            case List<?> l -> {
                sb.append('[');
                for (int i = 0; i < l.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    snbt(sb, l.get(i));
                }
                sb.append(']');
            }
            case Map<?, ?> m -> {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<String, Object> e : ((Map<String, Object>) m).entrySet()) {
                    if (!first) {
                        sb.append(',');
                    }
                    first = false;
                    String k = e.getKey();
                    if (k.matches("[A-Za-z0-9_.+-]+")) {
                        sb.append(k);
                    } else {
                        quote(sb, k);
                    }
                    sb.append(':');
                    snbt(sb, e.getValue());
                }
                sb.append('}');
            }
            default -> throw new IllegalArgumentException("Not an NBT value: " + v.getClass());
        }
    }

    private static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') {
                sb.append('\\');
            }
            sb.append(c);
        }
        sb.append('"');
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseCompound(String snbt) {
        Object v = new SnbtParser(snbt).value();
        if (!(v instanceof Map)) {
            throw new IllegalArgumentException("SNBT is not a compound");
        }
        return (Map<String, Object>) v;
    }

    private static final class SnbtParser {
        private final String s;
        private int pos;

        SnbtParser(String s) {
            this.s = s;
        }

        private void ws() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        private char peek() {
            ws();
            if (pos >= s.length()) {
                throw new IllegalArgumentException("Unexpected end of SNBT");
            }
            return s.charAt(pos);
        }

        private void expect(char c) {
            if (peek() != c) {
                throw new IllegalArgumentException("Expected '" + c + "' at " + pos);
            }
            pos++;
        }

        Object value() {
            char c = peek();
            if (c == '{') {
                pos++;
                Map<String, Object> m = new LinkedHashMap<>();
                if (peek() == '}') {
                    pos++;
                    return m;
                }
                while (true) {
                    String key = peek() == '"' || peek() == '\'' ? quoted() : bareKey();
                    expect(':');
                    m.put(key, value());
                    if (peek() == ',') {
                        pos++;
                        continue;
                    }
                    expect('}');
                    return m;
                }
            }
            if (c == '[') {
                pos++;
                ws();
                if (pos + 1 < s.length() && s.charAt(pos + 1) == ';' && "BIL".indexOf(s.charAt(pos)) >= 0) {
                    char kind = s.charAt(pos);
                    pos += 2;
                    List<Object> items = new java.util.ArrayList<>();
                    if (peek() != ']') {
                        do {
                            items.add(scalar(bare()));
                        } while (peek() == ',' && pos++ >= 0);
                    }
                    expect(']');
                    return switch (kind) {
                        case 'B' -> {
                            byte[] a = new byte[items.size()];
                            for (int i = 0; i < a.length; i++) {
                                a[i] = ((Number) items.get(i)).byteValue();
                            }
                            yield a;
                        }
                        case 'I' -> items.stream().mapToInt(o -> ((Number) o).intValue()).toArray();
                        default -> items.stream().mapToLong(o -> ((Number) o).longValue()).toArray();
                    };
                }
                NbtList l = new NbtList(END);
                if (peek() == ']') {
                    pos++;
                    return l;
                }
                while (true) {
                    l.add(value());
                    if (peek() == ',') {
                        pos++;
                        continue;
                    }
                    expect(']');
                    if (!l.isEmpty()) {
                        l.elementType = typeOf(l.getFirst());
                    }
                    return l;
                }
            }
            if (c == '"' || c == '\'') {
                return quoted();
            }
            return scalar(bare());
        }

        private String quoted() {
            char q = s.charAt(pos++);
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char ch = s.charAt(pos++);
                if (ch == '\\' && pos < s.length()) {
                    sb.append(s.charAt(pos++));
                } else if (ch == q) {
                    return sb.toString();
                } else {
                    sb.append(ch);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }

        /** Unquoted compound key: like {@link #bare()} but stops at ':'. */
        private String bareKey() {
            ws();
            int start = pos;
            while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || "_-.+".indexOf(s.charAt(pos)) >= 0)) {
                pos++;
            }
            return s.substring(start, pos);
        }

        private String bare() {
            ws();
            int start = pos;
            while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || "_-.+:".indexOf(s.charAt(pos)) >= 0)) {
                pos++;
            }
            return s.substring(start, pos);
        }

        private static Object scalar(String t) {
            if (t.isEmpty()) {
                throw new IllegalArgumentException("Empty SNBT value");
            }
            char last = Character.toLowerCase(t.charAt(t.length() - 1));
            String body = t.substring(0, t.length() - 1);
            try {
                switch (last) {
                    case 'b':
                        if (t.equalsIgnoreCase("true")) {
                            return (byte) 1;
                        }
                        return Byte.parseByte(body);
                    case 's':
                        return Short.parseShort(body);
                    case 'l':
                        return Long.parseLong(body);
                    case 'f':
                        return Float.parseFloat(body);
                    case 'd':
                        return Double.parseDouble(body);
                    default:
                        break;
                }
                if (t.equals("true")) {
                    return (byte) 1;
                }
                if (t.equals("false")) {
                    return (byte) 0;
                }
                if (t.matches("-?\\d+")) {
                    return Integer.parseInt(t);
                }
                if (t.matches("-?\\d*\\.\\d+([eE]-?\\d+)?")) {
                    return Double.parseDouble(t);
                }
            } catch (NumberFormatException ignored) {
                // fall through to string
            }
            return t;
        }
    }
}
