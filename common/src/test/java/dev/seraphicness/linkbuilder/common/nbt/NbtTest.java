package dev.seraphicness.linkbuilder.common.nbt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NbtTest {

    /** A 791x256x762 map has 154M cells: its BlockData is one byte array past the old 64M cap. */
    @Test
    void readsArraysPastSixtyFourMillion() throws IOException {
        byte[] cells = new byte[70_000_000];
        cells[0] = 1;
        cells[cells.length - 1] = 7;
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("BlockData", cells);
        root.put("Ids", new int[] { 1, 2, 3 });
        Map<String, Object> back = Nbt.read(Nbt.writeGzip("", root));
        byte[] read = (byte[]) back.get("BlockData");
        assertEquals(cells.length, read.length);
        assertEquals(7, read[read.length - 1]);
        assertArrayEquals(new int[] { 1, 2, 3 }, (int[]) back.get("Ids"));
    }

    /** A length that lies runs out of input instead of reserving a gigabyte. */
    @Test
    void lyingLengthEndsTheInput() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeByte(Nbt.COMPOUND);
        out.writeUTF("");
        out.writeByte(Nbt.LONG_ARRAY);
        out.writeUTF("x");
        out.writeInt(1 << 30);
        out.writeLong(5);
        assertThrows(EOFException.class, () -> Nbt.read(bytes.toByteArray()));
    }
}
