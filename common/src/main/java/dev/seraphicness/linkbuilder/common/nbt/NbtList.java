package dev.seraphicness.linkbuilder.common.nbt;

import java.util.ArrayList;
import java.util.List;

/** An NBT list; keeps its element type even when empty. */
public final class NbtList extends ArrayList<Object> {
    public int elementType;

    public NbtList(int elementType) {
        this.elementType = elementType;
    }

    public NbtList(int elementType, List<?> items) {
        super(items);
        this.elementType = elementType;
    }
}
