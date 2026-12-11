package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Every property of one block as its own row: a list of its values, and for a pattern also "as placed" (the property
 * left out, so the block's default or the placing decides).
 */
final class PropertyEditor {

    /** The value meaning "not written". */
    static final String UNSET = "";

    private PropertyEditor() {
    }

    /**
     * @param state   the block state text
     * @param optional whether properties can be left out (a pattern) or always have a value (a block in the world)
     * @param set     gets the changed state
     */
    static void draw(Ui ui, String id, String state, boolean optional, Consumer<String> set) {
        if (state == null || state.isBlank()) {
            ui.note(Lang.t("props.none_chosen"));
            return;
        }
        BlockStateString now = BlockStateString.parse(state);
        int size = 30, x = ui.cursorX(), top = ui.reserve(size);
        BlockList.draw(ui, state, x + size / 2, top + size / 2, size - 4);
        ui.text(ui.fit(BlockList.name(state), ui.columnWidth() - size - 8), x + size + 6, top - 4, 20, Ui.LIGHT);
        ui.text(ui.fit(now.id(), ui.columnWidth() - size - 8), x + size + 6, top + 12, 18, Ui.MUTED);
        Map<String, List<String>> all = BlockList.properties(state);
        if (all.isEmpty()) {
            ui.note(Lang.t("props.no_properties"));
            return;
        }
        Map<String, String> defaults = BlockList.defaults(state);
        for (Map.Entry<String, List<String>> p : all.entrySet()) {
            String name = p.getKey(), written = now.properties().get(name), def = defaults.getOrDefault(name, p.getValue().getFirst());
            List<String> values = new ArrayList<>();
            if (optional) {
                values.add(UNSET);
            }
            values.addAll(p.getValue());
            String shown = written != null ? written : optional ? UNSET : def;
            ui.select(id + ":" + name, label(name), shown, values, v -> v.isEmpty() ? Lang.t("props.as_placed", def) : value(name, v), v -> {
                Map<String, String> props = new TreeMap<>(now.properties());
                if (v.isEmpty()) {
                    props.remove(name);
                } else {
                    props.put(name, v);
                }
                set.accept(new BlockStateString(now.id(), props).toString());
            });
        }
        List<Button> more = new ArrayList<>();
        if (optional && !now.properties().isEmpty()) {
            more.add(Button.of(Lang.t("props.clear"), () -> set.accept(now.id())));
        }
        more.add(Button.of(Lang.t("slot.copy"), () -> net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(state)));
        ui.buttons(more.toArray(Button[]::new));
    }

    /** The property's name in the player's language where one is known. */
    static String label(String name) {
        String key = "props.name_" + name;
        String t = Lang.t(key);
        return t.equals(key) || t.endsWith(key) ? name : t + " (" + name + ")";
    }

    private static String value(String name, String v) {
        String key = "props.value_" + v;
        String t = Lang.t(key);
        return t.equals(key) || t.endsWith(key) ? v : t + " (" + v + ")";
    }
}
