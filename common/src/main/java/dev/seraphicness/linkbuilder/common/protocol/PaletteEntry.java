package dev.seraphicness.linkbuilder.common.protocol;

import dev.seraphicness.linkbuilder.common.codec.ByteReader;
import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.codec.CodecException;

import java.util.List;
import java.util.Map;

/**
 * A server-only placeable the client cannot discover on its own: a CraftEngine block or a
 * CraftEngine furniture.
 *
 * @param kind         {@link #BLOCK} or {@link #FURNITURE}
 * @param id           CraftEngine id, e.g. {@code default:palm_log}
 * @param displayName  human-readable name (already translated/plain)
 * @param iconModel    item model id to draw the icon with (resource-pack model), nullable
 * @param iconBase     vanilla item id the icon stack is built on, nullable
 * @param iconData     custom model data number of the icon stack, 0 = none
 * @param defaultState full default state text for blocks; default variant for furniture
 * @param visualState  the vanilla block state the client actually sees for the default
 *                     state (blocks only), used for client-side previews; nullable
 * @param properties   block: property name → allowed values; furniture: {@code variant} → names
 * @param visualStates block only: every state text → the vanilla state the client renders
 */
public record PaletteEntry(int kind, String id, String displayName, String iconModel, String iconBase, float iconData,
                           String defaultState, String visualState, Map<String, List<String>> properties,
                           Map<String, String> visualStates) {

    public static final int BLOCK = 0;
    public static final int FURNITURE = 1;

    public boolean isBlock() {
        return kind == BLOCK;
    }

    public boolean isFurniture() {
        return kind == FURNITURE;
    }

    public void write(ByteWriter w) {
        w.writeByte(kind).writeString(id).writeString(displayName)
                .writeNullableString(iconModel).writeNullableString(iconBase).writeFloat(iconData)
                .writeString(defaultState).writeNullableString(visualState);
        w.writeVarInt(properties.size());
        properties.forEach((k, v) -> {
            w.writeString(k);
            w.writeStringList(v);
        });
        w.writeStringMap(visualStates);
    }

    public static PaletteEntry read(ByteReader r) throws CodecException {
        int kind = r.readByte();
        String id = r.readString();
        String name = r.readString();
        String model = r.readNullableString();
        String base = r.readNullableString();
        float data = r.readFloat();
        String def = r.readString();
        String visual = r.readNullableString();
        int n = r.readLength(256);
        Map<String, List<String>> props = new java.util.LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            props.put(r.readString(), r.readStringList());
        }
        Map<String, String> visuals = r.readStringMap();
        return new PaletteEntry(kind, id, name, model, base, data, def, visual, props, visuals);
    }
}
