package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Check;
import dev.seraphicness.linkbuilder.mod.render.Icons;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Creating and editing display entities and markers. The same in the editor and in the game. */
public final class EntityPanels {

    /** Properties of the next display; only those that were changed are sent. */
    private static final Map<String, String> DRAFT = new LinkedHashMap<>();
    /** Changes of the chosen entity that wait until the mouse is let go: one drag is one step of the history. */
    private static final Map<String, String> WAITING = new LinkedHashMap<>();
    private static String waitingFor = "", waitingAction = "";
    private static String search = "", filtered;
    private static List<String> found = List.of();
    private static final Map<String, ItemStack> ITEMS = new LinkedHashMap<>();
    private static Object itemsFor;

    private EntityPanels() {
    }

    static Map<String, String> chosen(ClientState s) {
        return s.listing("displays").stream().filter(r -> r.get("uuid").equals(s.selectedDisplay)).findFirst().orElse(null);
    }

    /** Sends what has been changed once the mouse and the keyboard are done with it. */
    static void flush(Ui ui, boolean now) {
        if (!WAITING.isEmpty() && (now || !ui.busy())) {
            ActionArgs a = ActionArgs.create().put("uuid", waitingFor);
            WAITING.forEach(a::put);
            WAITING.clear();
            ClientState.get().action(waitingAction, a);
        }
    }

    private static void change(Ui ui, String action, Map<String, String> row, String key, String value) {
        if (!waitingFor.equals(row.get("uuid")) || !waitingAction.equals(action)) {
            flush(ui, true);
            waitingFor = row.get("uuid");
            waitingAction = action;
        }
        row.put(key, value);
        if (key.equals("pos")) {
            String[] p = value.split(",");
            WAITING.put("x", p[0]);
            WAITING.put("y", p[1]);
            WAITING.put("z", p[2]);
        } else {
            WAITING.put(key, value);
        }
    }

    // -------------------------------------------------------------------- contents

    private static void items() {
        Object now = List.of(ClientState.get().palette.size(), BuiltInRegistries.ITEM.size());
        if (!now.equals(itemsFor)) {
            itemsFor = now;
            ITEMS.clear();
            ClientState.get().palette.forEach(e -> {
                ItemStack i = Icons.of(e);
                if (i != null) {
                    ITEMS.put(e.id(), i);
                }
            });
            BuiltInRegistries.ITEM.forEach(i -> ITEMS.put(BuiltInRegistries.ITEM.getKey(i).toString(), new ItemStack(i)));
            ITEMS.remove("minecraft:air");
        }
    }

    /** What the display shows. */
    private static void content(Ui ui, String type, String value, int height, Consumer<String> set) {
        if (type.equals("text")) {
            ui.area("e_text", value, Lang.t("entity.text_hint"), 90, set);
            return;
        }
        boolean block = type.equals("block");
        ui.text("e_content", Lang.t("ui.content"), value, "", set);
        if (block) {
            BlockList.slots(ui, "e_slot", value, v -> {
                List<Pattern.Entry> l = BlockList.entries(v);
                if (!l.isEmpty()) {
                    set.accept(l.getLast().state());
                }
            });
        }
        ui.buttons(Button.of(Lang.t("entity.from_hand"), () -> {
            String held = BlockList.placedBy(Minecraft.getInstance().player.getMainHandItem());
            if (!block) {
                set.accept("hand");
            } else if (held != null) {
                set.accept(held);
            }
        }));
        items();
        ui.text("e_search", "", search, Lang.t("editor.search_id_or_name"), v -> search = v);
        String key = type + search + ITEMS.size();
        if (!key.equals(filtered)) {
            filtered = key;
            String q = search.toLowerCase(Locale.ROOT).trim();
            found = block ? BlockList.all().stream().filter(c -> c.kind() != BlockList.Cell.FURNITURE && c.search().contains(q)).map(BlockList.Cell::value).toList()
                    : ITEMS.entrySet().stream().filter(e -> e.getKey().contains(q) || e.getValue().getHoverName().getString().toLowerCase(Locale.ROOT).contains(q))
                            .map(Map.Entry::getKey).toList();
        }
        int hit = ui.grid("e_grid", found.size(), 38, height, (i, cx, cy, size, hot) -> {
            String v = found.get(i);
            if (hot || v.equals(value)) {
                ui.rect(cx, cy, size, size, v.equals(value) ? ui.accent() : Ui.HOVER);
            }
            if (ui.visible(cx, cy, size, size)) {
                if (block) {
                    BlockList.draw(ui, v, cx + size / 2, cy + size / 2, 32);
                } else {
                    Icons.draw(ui.graphics(), ITEMS.get(v), cx + size / 2f, cy + size / 2f, 32);
                }
            }
            if (hot) {
                ui.tip((block ? BlockList.name(v) : ITEMS.get(v).getHoverName().getString()) + "\n" + v);
            }
        });
        if (hit >= 0) {
            set.accept(found.get(hit));
        }
    }

    // -------------------------------------------------------------------- creating

    /** @param at where the display appears; {@code null} = the tool puts it down */
    static void create(Ui ui, ClientState s, BlockPos at, Runnable done) {
        ui.buttons(Arrays.stream(new String[] { "item", "block", "text" }).map(t -> new Button(null, Lang.option(t), () -> {
            if (!s.displayType.equals(t)) {
                s.displayType = t;
                s.displayContent = t.equals("item") ? "minecraft:diamond" : t.equals("block") ? "minecraft:stone" : "LinkBuilder";
                DRAFT.clear();
            }
        }, s.displayType.equals(t))).toArray(Button[]::new));
        content(ui, s.displayType, s.displayContent, 160, v -> s.displayContent = v);
        properties(ui, s.displayType, DRAFT, DRAFT::put);
        Button reset = Button.of(Lang.t("entity.reset_all"), DRAFT::clear);
        if (at == null) {
            ui.buttons(reset);
        } else {
            ui.buttons(new Button(Icon.CHECK, Lang.t("entity.create"), () -> {
                spawn(s, at);
                done.run();
            }, true), reset);
        }
    }

    /** Puts a display with the chosen contents and properties into a cell. */
    public static void spawn(ClientState s, BlockPos at) {
        ActionArgs a = ActionArgs.create().put("type", s.displayType).put("x", at.x() + 0.5).put("y", at.y() + (s.displayType.equals("block") ? 0 : 0.5)).put("z", at.z() + 0.5)
                .put(s.displayType, s.displayContent);
        if (s.displayType.equals("text")) {
            a.put("billboard", "center");
        } else if (s.displayType.equals("block")) {
            a.put("translation", "-0.5,0,-0.5"); // a block display starts at its corner
        }
        DRAFT.forEach(a::put);
        s.action("display_spawn", ClientState.parseExtra(a, s.displayExtra));
    }

    // ------------------------------------------------------------------ properties

    private interface Put {
        void put(String key, String value);
    }

    private static double[] vec(Map<String, String> r, String key, double def) {
        String[] p = r.getOrDefault(key, "").split(",");
        return p.length < 3 ? new double[] { def, def, def } : new double[] { Ui.parse(p[0], def), Ui.parse(p[1], def), Ui.parse(p[2], def) };
    }

    private static void vector(Ui ui, Map<String, String> r, String key, double def, double step, double min, double max, Put put) {
        double[] v = vec(r, key, def);
        ui.vector("e_" + key, Lang.t("entity." + key), v, step, min, max, (axis, x) -> {
            if (key.equals("scale") && Minecraft.getInstance().hasShiftDown()) {
                Arrays.fill(v, x);
            }
            v[axis] = x;
            put.put(key, v[0] + "," + v[1] + "," + v[2]);
        });
    }

    private static void number(Ui ui, Map<String, String> r, String key, double def, double step, double min, double max, Put put) {
        ui.number("e_" + key, Lang.t("entity." + key), Ui.parse(r.getOrDefault(key, ""), def), step, min, max,
                v -> put.put(key, step == 1 ? Long.toString(Math.round(v)) : Double.toString(v)));
    }

    private static void choice(Ui ui, Map<String, String> r, String key, List<String> all, Put put) {
        ui.select("e_" + key, Lang.t("entity." + key), r.getOrDefault(key, all.getFirst()), all, v -> Lang.t("entity.v_" + v), v -> put.put(key, v));
    }

    private static int color(String hex) {
        try {
            return (int) Long.parseLong(hex.replace("#", ""), 16);
        } catch (NumberFormatException e) {
            return 0xFFFFFF;
        }
    }

    private static void properties(Ui ui, String type, Map<String, String> r, Put put) {
        if (ui.section("e_transform", Lang.t("entity.transformation"))) {
            vector(ui, r, "translation", 0, 1 / 16.0, -32, 32, put);
            vector(ui, r, "scale", 1, 1 / 16.0, -32, 32, put);
            vector(ui, r, "rotation", 0, 5, -360, 360, put);
            vector(ui, r, "right_rotation", 0, 5, -360, 360, put);
            ui.buttons(Button.of(Lang.t("entity.reset_translation"), () -> put.put("translation", "0,0,0")),
                    Button.of(Lang.t("entity.reset_scale"), () -> put.put("scale", "1,1,1")), Button.of(Lang.t("entity.reset_rotation"), () -> {
                        put.put("rotation", "0,0,0");
                        put.put("right_rotation", "0,0,0");
                    }));
        }
        if (!ui.section("e_props", Lang.t("entity.properties"))) {
            return;
        }
        choice(ui, r, "billboard", type.equals("text") ? List.of("center", "fixed", "vertical", "horizontal") : List.of("fixed", "center", "vertical", "horizontal"), put);
        if (type.equals("item")) {
            choice(ui, r, "item_transform", List.of("none", "fixed", "ground", "gui", "head", "firstperson_lefthand", "firstperson_righthand", "thirdperson_lefthand",
                    "thirdperson_righthand"), put);
        }
        if (type.equals("text")) {
            choice(ui, r, "alignment", List.of("center", "left", "right"), put);
            number(ui, r, "line_width", 200, 1, 1, 1000, put);
            number(ui, r, "opacity", 255, 1, 0, 255, put);
            String bg = r.getOrDefault("background", "default");
            ui.checks(new Check(Lang.t("entity.text_shadow"), Boolean.parseBoolean(r.get("text_shadow")), v -> put.put("text_shadow", v.toString())),
                    new Check(Lang.t("entity.see_through"), Boolean.parseBoolean(r.get("see_through")), v -> put.put("see_through", v.toString())),
                    new Check(Lang.t("entity.own_background"), !bg.equals("default"), v -> put.put("background", v ? "#80204060" : "default")));
            if (!bg.equals("default")) {
                ui.color("e_bg", Lang.t("entity.background"), color(bg), v -> put.put("background", String.format("#%08X", v)));
            }
        }
        String light = r.getOrDefault("brightness", "auto"), glow = r.getOrDefault("glow", "none");
        ui.checks(new Check(Lang.t("entity.own_light"), !light.equals("auto"), v -> put.put("brightness", v ? "15,15" : "auto")),
                new Check(Lang.t("entity.glow"), !glow.equals("none"), v -> put.put("glow", v ? "#FFFFFF" : "none")));
        if (!light.equals("auto")) {
            String[] l = light.split(",");
            double block = Ui.parse(l[0], 15), sky = l.length > 1 ? Ui.parse(l[1], 15) : block;
            ui.number("e_bl", Lang.t("entity.block_light"), block, 1, 0, 15, v -> put.put("brightness", (int) v + "," + (int) sky));
            ui.number("e_sl", Lang.t("entity.sky_light"), sky, 1, 0, 15, v -> put.put("brightness", (int) block + "," + (int) v));
        }
        if (!glow.equals("none")) {
            ui.color("e_glow", Lang.t("entity.glow_color"), color(glow), v -> put.put("glow", String.format("#%06X", v & 0xFFFFFF)));
        }
        number(ui, r, "view_range", 1, 0.1, 0, 16, put);
        number(ui, r, "shadow_radius", 0, 0.1, 0, 64, put);
        number(ui, r, "shadow_strength", 1, 0.1, 0, 16, put);
        number(ui, r, "width", 0, 0.25, 0, 64, put);
        number(ui, r, "height", 0, 0.25, 0, 64, put);
        number(ui, r, "interpolation", 0, 1, 0, 200, put);
        number(ui, r, "teleport_duration", 0, 1, 0, 59, put);
    }

    // --------------------------------------------------------------------- editing

    private static Button act(ClientState s, String label, String action, ActionArgs a) {
        return Button.of(Lang.t(label), () -> s.action(action, a));
    }

    private static ActionArgs id(Map<String, String> r) {
        return ActionArgs.create().put("uuid", r.get("uuid"));
    }

    static void edit(Ui ui, ClientState s, Map<String, String> r, Runnable gone) {
        String type = r.get("type");
        Put put = (k, v) -> change(ui, "display_edit", r, k, v);
        vector(ui, r, "pos", 0, 1 / 16.0, -3e7, 3e7, put);
        number(ui, r, "yaw", 0, 5, -360, 360, put);
        number(ui, r, "pitch", 0, 5, -90, 90, put);
        ui.checks(new Check(Lang.t("entity.local_gizmo"), Boolean.parseBoolean(Options.raw("gizmo.local", "false")), v -> Options.set("gizmo.local", v.toString())));
        int range = (int) Ui.parse(Options.raw("display.range", "2"), 2);
        ui.number("e_range", Lang.t("entity.group_range"), range, 1, 1, 32, v -> Options.set("display.range", Integer.toString((int) v)));
        List<Button> b = new ArrayList<>();
        b.add(act(s, "entity.group", "display_group", id(r).put("range", range)));
        if (Ui.parse(r.getOrDefault("group", "0"), 0) > 0) {
            b.add(Button.of(Lang.t("entity.ungroup", r.get("group")), () -> s.action("display_ungroup", id(r))));
        }
        b.add(act(s, "editor.duplicate", "display_duplicate", id(r)));
        b.add(act(s, "editor.copy", "entity_copy", id(r)));
        b.add(act(s, "entity.item", "entity_item", id(r)));
        b.add(act(s, "entity.copy_summon", "display_command", id(r).put("kind", "summon")));
        b.add(act(s, "entity.copy_transform", "display_command", id(r).put("kind", "transform")));
        b.add(Button.of(Lang.t("entity.copy_pos"), () -> clipboard(s, r.get("pos").replace(",", " "))));
        b.add(new Button(Icon.DELETE, Lang.t("editor.remove"), () -> {
            s.action("display_remove", id(r));
            s.selectedDisplay = "";
            gone.run();
        }, false));
        ui.buttons(b.toArray(Button[]::new));
        if (ui.section("e_content", Lang.t("ui.content"))) {
            content(ui, type, r.get("content"), 120, v -> {
                r.put("content", v);
                put.put(type, v);
            });
        }
        properties(ui, type, r, put);
    }

    public static void clipboard(ClientState s, String text) {
        Minecraft.getInstance().keyboardHandler.setClipboard(text);
        s.notify(Lang.t("entity.copied"));
    }

    static void marker(Ui ui, ClientState s, Map<String, String> r, Runnable gone) {
        Put put = (k, v) -> change(ui, "marker_edit", r, k, v);
        ui.text("m_name", Lang.t("editor.name"), r.getOrDefault("name", ""), "", v -> put.put("name", v));
        ui.text("m_tags", Lang.t("ui.tags"), r.getOrDefault("tags", ""), Lang.t("editor.tags_comma"), v -> put.put("tags", v));
        ui.note(Lang.t("ui.data"));
        ui.area("m_data", r.getOrDefault("data", ""), Lang.t("editor.data_free_text_json"), 110, v -> put.put("data", v));
        vector(ui, r, "pos", 0, 1 / 16.0, -3e7, 3e7, put);
        ui.buttons(act(s, "editor.copy", "entity_copy", id(r)), act(s, "entity.item", "entity_item", id(r)),
                Button.of(Lang.t("entity.copy_pos"), () -> clipboard(s, r.get("pos").replace(",", " "))),
                new Button(Icon.DELETE, Lang.t("editor.remove"), () -> {
                    s.action("marker_remove", id(r));
                    gone.run();
                }, false));
    }
}
