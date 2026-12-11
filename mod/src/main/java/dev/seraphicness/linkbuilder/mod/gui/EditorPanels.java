package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.action.ScriptTemplate;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.path.PathType;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.shape.PointShapes;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.terrain.TerrainSpec;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Check;
import dev.seraphicness.linkbuilder.mod.input.Annotations;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.input.Stamps;
import dev.seraphicness.linkbuilder.mod.input.CameraControl;
import dev.seraphicness.linkbuilder.mod.input.Capabilities;
import dev.seraphicness.linkbuilder.mod.input.Keys;
import dev.seraphicness.linkbuilder.mod.input.Placement;
import dev.seraphicness.linkbuilder.mod.render.BlueprintThumb;
import dev.seraphicness.linkbuilder.mod.render.BuilderHud;
import dev.seraphicness.linkbuilder.mod.render.Icons;
import dev.seraphicness.linkbuilder.mod.render.TextureColors;
import dev.seraphicness.linkbuilder.mod.net.LocalFiles;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Options;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import dev.seraphicness.linkbuilder.mod.state.Symmetry;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import dev.seraphicness.linkbuilder.mod.state.Toolbox;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** What the editor's side panels contain. They only collect arguments and send actions; the server validates and applies them. */
final class EditorPanels {

    /** Right-hand panel sets, chosen at the top right. */
    enum Mode {
        EDIT(Icon.EDIT), BRUSH(Icon.BRUSH), TERRAIN(""), CREATE(Icon.SHAPE), MODEL(Icon.MODEL), LIBRARY(Icon.FOLDER), WORLD(Icon.WORLD), SETTINGS(Icon.SETTINGS);

        final String icon;

        Mode(String icon) {
            this.icon = icon;
        }

        String label() {
            return Lang.t("ui.mode_" + name().toLowerCase(Locale.ROOT));
        }
    }

    private static final List<String> BRUSH_ACTIONS = List.of("paint", "noise_paint", "gradient", "sculpt_add", "sculpt_remove", "smooth",
            "roughen", "melt", "grow", "weld", "distort", "displace", "shatter", "extrude", "blend", "smear", "height_raise", "height_lower",
            "height_flatten", "height_smooth", "height_cone", "terrain_generate", "terrain_erode", "terrain_terrace", "terrain_layers",
            "set", "replace", "convert", "set_biome", "script_run", "fluid_ball", "rock", "brush_select", "paste_tiled", "autoshade", "clear",
            "overlay", "naturalize", "deform", "generate", "forest", "flora", "snow", "thaw", "green", "snow_smooth", "morph", "generate_biome",
            "heightmap_image", "feature_place", "structure_place", "regen", "snapshot_restore", "butcher", "sculpt_field:grab", "sculpt_field:inflate",
            "sculpt_field:deflate", "sculpt_field:pinch", "sculpt_field:crease", "sculpt_field:blob");
    static final List<String> SELECTION_TYPES = List.of("cuboid", "extend", "sphere", "ellipsoid", "cyl", "poly", "convex");
    private static final List<String> QUICK = List.of("tree", "deltree", "repl", "floodfill", "cycler", "stacker", "pick", "build");
    private static final List<String> TREES = List.of("tree", "big_tree", "birch", "tall_birch", "redwood", "tall_redwood", "mega_redwood", "jungle",
            "small_jungle", "acacia", "dark_oak", "cherry", "mangrove", "azalea", "pale_oak", "swamp", "red_mushroom", "brown_mushroom", "crimson_fungus",
            "warped_fungus", "chorus_plant", "random");
    private static final List<String> TERRAIN_BRUSHES = List.of("height_raise", "height_lower", "height_smooth", "height_flatten", "roughen",
            "sculpt_add", "sculpt_remove", "terrain_erode", "terrain_terrace", "terrain_layers", "terrain_generate", "noise_paint");
    private static final List<String> BRUSH_SHAPES = List.of("sphere", "cube", "cylinder", "octahedron", "cone", "supersphere");
    private static final int ICON = 32;

    private final Ui ui;
    private final ClientState s = ClientState.get();
    private final Minecraft mc = Minecraft.getInstance();

    private Mode mode = Mode.EDIT;
    /** Free-form field values, kept while the game runs. */
    private final Map<String, String> fields = new HashMap<>();
    private String selectedRow = "";

    private String search = "", filtered;
    /** 0 all, 1 vanilla, 2 CraftEngine blocks, 3 furniture, or a group of the player's own. */
    private int paletteFilter;
    private String category = "";
    private List<BlockList.Cell> cells = List.of();
    private Object cellsFor;

    EditorPanels(Ui ui) {
        this.ui = ui;
    }

    // ------------------------------------------------------------ used by the menus

    Mode mode() {
        return mode;
    }

    void mode(Mode m) {
        mode = m;
        Prefs.get().theme.rightShown = true;
        s.terrainPreview = m == Mode.TERRAIN && flag("tg_preview", true);
        if (m == Mode.WORLD) {
            act("world_state", args());
        } else if (m == Mode.LIBRARY) {
            act("blueprint_list", args());
        }
    }

    static String icon(Tool t) {
        return Toolbox.ALL.stream().filter(e -> e.tool() == t).findFirst().map(Toolbox.Entry::icon).orElse(Icon.CLOSE);
    }

    /** Takes a tool of the tool bar and shows its options; the same one again puts it away. */
    void toggle(Toolbox.Entry e) {
        Toolbox.toggle(s, e);
        if (s.tool != Tool.NONE) {
            tool(s.tool);
        }
    }

    /** Takes a tool and shows the panels with its options. */
    void tool(Tool t) {
        if (s.tool != t) {
            s.node = -1;
            s.lineA = s.lineB = null;
        }
        s.tool = t;
        Mode home = switch (t) {
            case SELECT, MAGIC_SELECT, LASSO, GIZMO, PASTE, MODIFY, EXTRUDE -> Mode.EDIT;
            case BRUSH -> mode == Mode.TERRAIN ? Mode.TERRAIN : Mode.BRUSH;
            case PLACE, FLUID, GRADIENT -> Mode.BRUSH;
            case PATH -> mode == Mode.TERRAIN ? Mode.TERRAIN : Mode.CREATE;
            case SHAPE, POINTS, TEXT -> Mode.CREATE;
            case SLOPE -> Mode.TERRAIN;
            case QUICK -> s.quickKind.equals("feature") || s.quickKind.equals("structure") ? Mode.CREATE : Mode.BRUSH;
            case DISPLAY, MARKER -> Mode.LIBRARY;
            case ANNOTATE -> Mode.WORLD;
            case NONE, FURNITURE, RULER, INSPECT -> mode;
        };
        if (home != mode) {
            mode(home);
        }
    }

    void copy(String action) {
        act(action, takeArgs(args()).put("biomes", s.pasteBiomes));
    }

    /** Options of everything that picks blocks up: copy, cut, move and stack. */
    private ActionArgs takeArgs(ActionArgs a) {
        a.put("furniture", s.pasteFurniture).put("entities", s.pasteEntities);
        if (s.copyMasked) {
            a.put("mask", s.mask);
        }
        if (s.leavePattern) {
            a.put("leave", s.pattern);
        }
        return a;
    }

    void fill(String action) {
        act(action, args().put("pattern", s.pattern).put("mask", s.mask));
    }

    void replace() {
        if (s.mask.isBlank()) {
            s.notify(Lang.t("editor.enter_the_block_to_replace_in"));
        } else {
            act("replace", args().put("from", s.mask).put("to", s.pattern));
        }
    }

    private int propIndex;

    /** Each property of a block of the pattern; with several blocks, the one chosen above. */
    private void patternProperties() {
        List<dev.seraphicness.linkbuilder.common.pattern.Pattern.Entry> all;
        try {
            all = BlockList.entries(s.pattern);
        } catch (IllegalArgumentException e) {
            ui.note(Lang.t("input.pattern_error", e.getMessage()));
            return;
        }
        if (all.isEmpty()) {
            PropertyEditor.draw(ui, "pp", "", true, v -> { });
            return;
        }
        propIndex = Math.clamp(propIndex, 0, all.size() - 1);
        if (all.size() > 1) {
            List<Button> pick = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                int k = i;
                pick.add(new Button(null, BlockList.name(all.get(i).state()), () -> propIndex = k, k == propIndex, false));
            }
            ui.buttons(pick.toArray(Button[]::new));
        }
        var entry = all.get(propIndex);
        PropertyEditor.draw(ui, "pp" + propIndex, entry.state(), true, v -> {
            List<dev.seraphicness.linkbuilder.common.pattern.Pattern.Entry> l = new ArrayList<>(all);
            l.set(propIndex, new dev.seraphicness.linkbuilder.common.pattern.Pattern.Entry(v, entry.weight()));
            s.pattern = BlockList.join(l);
        });
    }

    /** The block the inspect tool clicked: what it is, and each of its properties to change in the world. */
    private void inspected() {
        if (s.inspectAt == null || s.listing("target_info").isEmpty()) {
            ui.note(Lang.t("props.inspect_hint"));
            return;
        }
        Map<String, String> row = s.listing("target_info").getFirst();
        String state = row.getOrDefault("state", "");
        BlockPos at = s.inspectAt;
        ui.note(Lang.t("props.at", at.x(), at.y(), at.z()));
        PropertyEditor.draw(ui, "insp", state, false, v -> {
            act("set_state", args().pos(at).put("block", v));
            act("target_info", args().pos(at));
        });
        ui.buttons(b(Lang.t("props.to_material"), () -> s.pattern = state), b(Lang.t("editor.refresh"), () -> act("target_info", args().pos(at))));
        ui.note(row.getOrDefault("info", ""));
    }

    void jump() {
        BlockPos p = aim();
        act("teleport", args().put("x", p.x() + 0.5).put("y", p.y()).put("z", p.z() + 0.5));
    }

    void symmetry(String m) {
        s.symmetry = m;
        if (!m.equals("none") && !s.symNode) {
            s.symX = mc.player.getBlockX() + 0.5;
            s.symY = mc.player.getBlockY();
            s.symZ = mc.player.getBlockZ() + 0.5;
            s.symNode = true;
        }
    }

    void orbit() {
        Vec3 eye = mc.player.getEyePosition(), pivot = centre();
        if (pivot == null) {
            BlockPos a = aim();
            pivot = new Vec3(a.x() + 0.5, a.y() + 0.5, a.z() + 0.5);
        }
        CameraControl.orbit(pivot, Math.max(8, pivot.distanceTo(eye)));
    }

    private Vec3 centre() {
        var b = s.selection();
        return b == null ? null : new Vec3((b.min().x() + b.max().x() + 1) / 2.0, (b.min().y() + b.max().y() + 1) / 2.0,
                (b.min().z() + b.max().z() + 1) / 2.0);
    }

    // --------------------------------------------------------------------- helpers

    private void act(String action, ActionArgs args) {
        s.action(action, args);
    }

    private static ActionArgs args() {
        return ActionArgs.create();
    }

    private String f(String key, String def) {
        return fields.getOrDefault(key, def);
    }

    private double n(String key, double def) {
        return Ui.parse(f(key, ""), def);
    }

    private int i(String key, int def) {
        return (int) Math.round(n(key, def));
    }

    private boolean flag(String key, boolean def) {
        return Boolean.parseBoolean(f(key, Boolean.toString(def)));
    }

    private void text(String key, String label, String def, String hint) {
        ui.text(key, label, f(key, def), hint, v -> fields.put(key, v));
    }

    private void num(String key, String label, double def, double step, double min, double max) {
        ui.number(key, label, n(key, def), step, min, max, v -> fields.put(key, Ui.format(v)));
    }

    private void pick(String key, String label, String def, String... options) {
        ui.select(key, label, f(key, def), List.of(options), EditorPanels::name, v -> fields.put(key, v));
    }

    private Check box(String key, String label, boolean def) {
        return new Check(label, flag(key, def), v -> fields.put(key, v.toString()));
    }

    /** Translated name of an option id, or the id itself. */
    private static String name(String id) {
        return Lang.option(id);
    }

    private static Button b(String label, Runnable r) {
        return Button.of(label, r);
    }

    /** A button whose edit is shown while the mouse is on it. */
    private static Button p(String label, Runnable r) {
        return new Button(null, label, r, false, true);
    }

    private Button toolButton(Tool t) {
        return new Button(icon(t), t.label(), () -> tool(t), s.tool == t);
    }

    /** Server listing with the usual look. */
    private void rows(String kind, int height, Function<Map<String, String>, String> label, String key, BiConsumer<Map<String, String>, Integer> click) {
        ui.list(kind, s.listing(kind), Ui.ROW, height, Lang.t("ui.empty"), label, r -> key != null && selectedRow.equals(r.get(key)), null, click);
    }

    private final Map<String, Long> asked = new HashMap<>();

    /** Gets a listing the first time a panel needs it. */
    private void need(String kind, String action) {
        long now = System.currentTimeMillis();
        if (!s.listings.containsKey(kind) && s.can(action) && now - asked.getOrDefault(kind, 0L) > 5000) {
            asked.put(kind, now);
            act(action, args().put("quiet", true));
        }
    }

    /** A searchable list of ids sent by the server. */
    private void ids(String kind, String filterKey, int height, java.util.function.Predicate<Map<String, String>> which, String chosen,
                     java.util.function.Consumer<String> choose) {
        text(filterKey, "", "", Lang.t("editor.search"));
        String q = f(filterKey, "").toLowerCase(Locale.ROOT).trim();
        ui.list(filterKey + "_rows", s.listing(kind).stream().filter(r -> which.test(r) && r.get("id").contains(q)).toList(), Ui.ROW, height, Lang.t("ui.empty"),
                r -> r.get("id").replace("minecraft:", ""), r -> r.get("id").equals(chosen), null, (r, n) -> choose.accept(r.get("id")));
    }

    /** The block where the player looks or stands, for buttons that need a position. */
    BlockPos aim() {
        // In the editor the cursor is on the button, so the middle of the view counts.
        Vec3 eye = mc.gameRenderer.mainCamera().position();
        var f = mc.gameRenderer.mainCamera().forwardVector();
        var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, eye.add(f.x() * 256.0, f.y() * 256.0, f.z() * 256.0),
                net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
        var p = hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK ? hit.getBlockPos().relative(hit.getDirection())
                : mc.player.blockPosition();
        return new BlockPos(p.getX(), p.getY(), p.getZ());
    }

    /** The point in the middle of the view. */
    Vec3 lookedAt() {
        Vec3 eye = mc.player.getEyePosition(), f = mc.player.getLookAngle();
        var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, eye.add(f.scale(256)), net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK ? hit.getLocation() : eye.add(f.scale(16));
    }

    private ActionArgs near() {
        var p = mc.player.blockPosition();
        return args().put("x", p.getX()).put("y", p.getY()).put("z", p.getZ()).put("radius", i("we_r", 10));
    }

    // ------------------------------------------------------------------ left: material

    void left(int x, int y, int w, int h) {
        ui.beginPanel("left", x, y, w, h);
        if (ui.section("material", Lang.t("ui.material"))) {
            ui.text("pattern", Lang.t("ui.pattern"), s.pattern, Lang.t("editor.pattern_e_g_70_stone_30"), v -> s.pattern = v);
            BlockList.slots(ui, "pattern_slots", s.pattern, v -> s.pattern = v);
            ui.text("mask", Lang.t("ui.mask"), s.mask, Lang.t("editor.mask_e_g_air_surface_stone"), v -> s.mask = v);
        }
        if (ui.section("block_props", Lang.t("props.title"))) {
            patternProperties();
        }
        if (ui.section("mask_rules", Lang.t("rule.title"))) {
            ui.buttons(java.util.stream.Stream.concat(Arrays.stream(MaskRules.PRESETS).map(p -> b(Lang.t("rule.preset_" + p[0]), () -> s.mask = p[1])),
                    java.util.stream.Stream.of(b(Lang.t("editor.clear"), () -> s.mask = ""))).toArray(Button[]::new));
            MaskRules.draw(ui, s.mask, v -> s.mask = v);
        }
        if (ui.section("palette", Lang.t("editor.palette"))) {
            palette();
        }
        if (ui.section("inventory", Lang.t("ui.inventory"))) {
            inventory();
        }
        if (ui.section("colors", Lang.t("panel.colors"))) {
            ColorPanel.colors(ui, 220, this::material);
        }
        if (ui.section("gradients", Lang.t("panel.gradient"))) {
            ColorPanel.gradient(ui, true);
        }
        if (ui.section("history", Lang.t("editor.history") + "  " + s.undoCount + " / " + s.redoCount)) {
            history();
        }
        if (ui.section("gmask", Lang.t("ui.global_mask"))) {
            ui.note(Lang.t("ui.pattern_help"));
            text("gmask", Lang.t("ui.global_mask"), "", Lang.t("ui.global_mask_hint"));
            ui.buttons(b(Lang.t("editor.apply"), () -> act("global_mask", args().put("mask", f("gmask", "")))), b(Lang.t("editor.clear"), () -> {
                fields.remove("gmask");
                act("global_mask", args());
            }));
        }
        ui.endPanel();
    }

    private void palette() {
        Prefs prefs = Prefs.get();
        Map<String, List<String>> own = prefs.blocks.categories;
        if (!own.containsKey(category)) {
            category = "";
        }
        if (!prefs.blocks.recent.isEmpty()) {
            blockRow("recent", prefs.blocks.recent);
        }
        ui.text("search", "", search, Lang.t("editor.search_id_or_name"), v -> search = v);
        String[] names = { Lang.t("editor.all"), Lang.t("editor.vanilla"), Lang.t("editor.ce_blocks"), Lang.t("editor.ce_furniture") };
        List<Button> filter = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            int kind = k;
            filter.add(new Button(null, names[k], () -> {
                paletteFilter = kind;
                category = "";
            }, category.isEmpty() && paletteFilter == k));
        }
        for (String c : own.keySet()) {
            filter.add(new Button(Icon.FOLDER, c, () -> category = c, category.equals(c)));
        }
        ui.buttons(filter.toArray(Button[]::new));
        if (s.craftEngine && s.palette.isEmpty()) {
            ui.buttons(new Button(Icon.REFRESH, Lang.t("editor.refresh"), LinkBuilderClient::refreshRegistry, false));
        }
        refreshCells();
        int top = ui.cursorY(), h = Math.max(180, ui.heightLeft() - 260);
        int clicked = ui.grid("cells", cells.size(), ICON + 6, h, (k, cx, cy, size, hot) -> {
            BlockList.Cell c = cells.get(k);
            boolean on = c.kind() == BlockList.Cell.FURNITURE ? c.value().equals(s.furnitureId) : c.value().equals(s.pattern);
            if (on || hot) {
                ui.rect(cx, cy, size, size, on ? ui.accent() : Ui.HOVER);
            } else if (c.kind() != BlockList.Cell.VANILLA) {
                ui.rect(cx, cy, size, size, prefs.theme.lightBase ? 0xFFCFE0EA : 0xFF23303A);
            }
            if (ui.visible(cx, cy, size, size)) {
                BlockList.draw(ui, c.value(), cx + size / 2, cy + size / 2, ICON);
            }
            if (hot) {
                ui.tip(c.name() + "\n" + c.value() + "\n" + Lang.t("ui.mix_hint") + "\n" + Lang.t("palette.hint"));
            }
        }, k -> cells.get(k).kind() == BlockList.Cell.FURNITURE ? null : cells.get(k).value(), k -> ui.contextMenu("cell", cellMenu(cells.get(k))));
        if (clicked >= 0) {
            choose(cells.get(clicked));
        }
        String drop = category.isEmpty() ? null : ui.dropped(ui.cursorX(), top, ui.columnWidth(), h);
        if (drop != null) {
            collect(category, drop);
        }
        text("cat_name", "", "", Lang.t("palette.name"));
        String name = f("cat_name", "").trim();
        List<Button> b = new ArrayList<>(List.of(b(Lang.t("palette.add"), () -> {
            if (!name.isEmpty() && own.putIfAbsent(name, new ArrayList<>()) == null) {
                fields.remove("cat_name");
                category = name;
                prefs.save();
            }
        })));
        if (!category.isEmpty()) {
            b.add(b(Lang.t("palette.rename"), () -> {
                if (!name.isEmpty() && !own.containsKey(name)) {
                    own.put(name, own.remove(category));
                    fields.remove("cat_name");
                    category = name;
                    prefs.save();
                }
            }));
            b.add(b(Lang.t("palette.to_pattern"), () -> s.pattern = String.join(",", own.get(category))));
            b.add(b(Lang.t("editor.share_via_clipboard"), () -> EntityPanels.clipboard(s, prefs.exportCategory(category))));
            b.add(new Button(Icon.DELETE, Lang.t("palette.delete"), () -> {
                own.remove(category);
                category = "";
                prefs.save();
            }, false));
        }
        b.add(importButton());
        ui.buttons(b.toArray(Button[]::new));
    }

    private Button importButton() {
        return b(Lang.t("editor.import_from_clipboard"), () -> s.notify(Prefs.get().importText(mc.keyboardHandler.getClipboard())
                ? Lang.t("editor.imported") : Lang.t("editor.this_content_cannot_be_imported")));
    }

    /** Blocks side by side: click to use, drag elsewhere. */
    private void blockRow(String id, List<String> states) {
        List<String> all = List.copyOf(states);
        ui.slots(all.size(), 30, (k, cx, cy, size, hot) -> {
            String v = all.get(k);
            if (v.isEmpty()) {
                return;
            }
            BlockList.draw(ui, v, cx + size / 2, cy + size / 2, 24);
            if (hot) {
                ui.tip(BlockList.name(v) + "\n" + v);
            }
            if (ui.source(id + k, v, cx, cy, size, size) > 0) {
                material(v);
            }
        });
    }

    /** What the player carries. */
    private void inventory() {
        var inv = mc.player.getInventory();
        List<String> all = new ArrayList<>();
        for (int k = 0; k < 36; k++) {
            String v = BlockList.placedBy(inv.getItem(k));
            all.add(v == null ? "" : v);
        }
        blockRow("inv", all);
        ui.note(Lang.t("ui.inventory_note"));
    }

    private void collect(String to, String state) {
        List<String> l = Prefs.get().blocks.categories.get(to);
        if (l != null && !l.contains(state)) {
            l.add(state);
            filtered = null;
            Prefs.get().save();
        }
    }

    private List<Ui.Item> cellMenu(BlockList.Cell c) {
        List<Ui.Item> out = new ArrayList<>();
        if (c.kind() == BlockList.Cell.FURNITURE) {
            out.add(Ui.Item.of(Lang.t("slot.copy"), () -> EntityPanels.clipboard(s, c.value())));
            return out;
        }
        for (String k : Prefs.get().blocks.categories.keySet()) {
            if (!k.equals(category)) {
                out.add(Ui.Item.of(Lang.t("palette.add_to", k), () -> collect(k, c.value())));
            }
        }
        if (mc.player.isCreative() && s.can("give_blocks")) {
            out.add(Ui.Item.of(Lang.t("palette.give"), () -> ColorPanel.give(List.of(c.value()))));
        }
        List<Ui.Item> more = BlockList.menu(c.value(), v -> {
            if (!v.isEmpty()) {
                material(v);
            } else {
                Prefs.get().blocks.categories.get(category).remove(c.value());
                filtered = null;
                Prefs.get().save();
            }
        }, null);
        out.addAll(category.isEmpty() ? more.subList(1, more.size()) : more);
        return out;
    }

    private void material(String state) {
        s.pattern = mc.hasShiftDown() && !s.pattern.isBlank() ? s.pattern + "," + state : state;
        Prefs.get().used(state);
    }

    private void choose(BlockList.Cell c) {
        if (c.kind() == BlockList.Cell.FURNITURE) {
            s.furnitureId = c.value();
            s.furnitureVariant = "";
            tool(Tool.FURNITURE);
            s.notify(Lang.t("editor.furniture_selected_furniture_tool", c.name()));
        } else {
            material(c.value());
        }
    }

    private void refreshCells() {
        List<BlockList.Cell> all = BlockList.all();
        String key = paletteFilter + "/" + category + "/" + search;
        if (all != cellsFor || !key.equals(filtered)) {
            cellsFor = all;
            filtered = key;
            String q = search.toLowerCase(Locale.ROOT).trim();
            if (category.isEmpty()) {
                cells = all.stream().filter(c -> (paletteFilter == 0 || c.kind() == paletteFilter) && c.search().contains(q)).toList();
            } else {
                cells = Prefs.get().blocks.categories.get(category).stream().map(v -> {
                    BlockList.Cell c = BlockList.of(v);
                    return new BlockList.Cell(c == null ? null : c.icon(), v, c == null ? v : c.name(), (v + " " + (c == null ? "" : c.search())).toLowerCase(Locale.ROOT),
                            c == null ? BlockList.Cell.VANILLA : c.kind());
                }).filter(c -> c.search().contains(q)).toList();
            }
        }
    }

    /** A block let go over the world: fills the selection it lands in, or replaces the blocks it lands on. */
    void drop(String state, dev.seraphicness.linkbuilder.mod.input.Targeting.Target t) {
        if (state.startsWith("asset:")) {
            var a = dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.find(state);
            if (a != null) {
                dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.paste(a, t == null ? null : t.placeAt());
            }
            return;
        }
        if (t == null || t.angel()) {
            return;
        }
        BlockPos p = t.hit();
        boolean in = s.selection() != null && (s.selectionCells == null ? s.selection().contains(p) : s.selectionCells.contains(p.x(), p.y(), p.z()));
        if (in) {
            act("set", args().put("pattern", state).put("mask", s.mask));
        } else {
            act("tool", args().pos(p).put("kind", "floodfill").put("pattern", state).put("range", s.quickRange));
        }
        Prefs.get().used(state);
    }

    private void history() {
        ui.buttons(new Button(Icon.REFRESH, Lang.t("editor.list"), () -> act("history_list", args()), false),
                b(Lang.t("editor.clear_undo_preview"), this::clearPreview), b(Lang.t("editor.clear_history"), () -> act("history_clear", args())));
        ui.note(Lang.t("ui.history_hint"));
        ui.list("history", s.listing("history"), Ui.ROW, 130, Lang.t("ui.empty"), r -> Lang.t("editor.click_preview_double_click_undo_to", r.get("index"), r.get("label")), r -> false, null, (r, n) -> {
            if (n == 2) {
                act("undo", args().put("count", r.get("index")));
                clearPreview();
            } else {
                act("history_preview", args().put("index", r.get("index")));
            }
        }, r -> List.of(Ui.Item.of(Lang.t("history.look"), () -> {
            s.lookAtPreview = true;
            act("history_preview", args().put("index", r.get("index")));
        }), Ui.Item.of(Lang.t("history.undo_to"), () -> {
            act("undo", args().put("count", r.get("index")));
            clearPreview();
        })));
        rebuild();
    }

    private void rebuild() {
        options("animated_rebuild");
        ui.buttons(b(Lang.t("editor.animated_rebuild"), () -> act("animated_rebuild", Options.add("animated_rebuild", args()))));
    }

    private void clearPreview() {
        s.historyPreview = null;
        s.historyPreviewBox = null;
    }

    // -------------------------------------------------------------------------- right

    void right(int x, int y, int w, int h) {
        ui.beginPanel("right:" + mode, x, y, w, h);
        Placement floating = Placement.get();
        if (floating != null) {
            if (ui.section("placement", Lang.t("place.title"))) {
                placement(floating);
            }
        } else if (hasOptions() && ui.section("tool_options", Toolbox.active(s) == null ? s.tool.label() : Toolbox.active(s).label())) {
            toolOptions();
        }
        if (adjustOpen && Studio.lastAction != null && ui.section("last_op", Lang.t("studio.last_op", Lang.option(Studio.lastAction)))) {
            adjust();
        }
        switch (mode) {
            case EDIT -> edit();
            case BRUSH -> brushMode();
            case TERRAIN -> terrain();
            case CREATE -> create();
            case MODEL -> model().draw();
            case LIBRARY -> library();
            case WORLD -> world();
            case SETTINGS -> settings();
        }
        ui.endPanel();
    }

    // ----------------------------------------------------------- placement, tool options

    private void placement(Placement p) {
        ui.checks(new Check(Lang.t("place.keep"), s.placeKeep, v -> s.placeKeep = v));
        if (p.held()) {
            ui.checks(new Check(Lang.t("place.merge"), s.placeMerge, v -> s.placeMerge = v),
                    new Check(Lang.t("editor.paste_air"), s.pasteAir, v -> s.pasteAir = v),
                    new Check(Lang.t("editor.include_furniture"), s.pasteFurniture, v -> s.pasteFurniture = v),
                    new Check(Lang.t("editor.include_entities"), s.pasteEntities, v -> s.pasteEntities = v),
                    new Check(Lang.t("ui.with_biomes"), s.pasteBiomes, v -> s.pasteBiomes = v),
                    new Check(Lang.t("place.free_rotation"), s.freeRotation, v -> s.freeRotation = v));
            ui.select("pl_algo", Lang.t("editor.algorithm"), s.rotateAlgorithm, List.of("nearest", "rotsprite", "scale2x", "scale3x"), EditorPanels::name, v -> s.rotateAlgorithm = v);
        }
        if (p.turns()) {
            ui.buttons(b("X ↻", () -> p.rotate(s, 0, 90)), b("Y ↻", () -> p.rotate(s, 1, 90)), b("Z ↻", () -> p.rotate(s, 2, 90)));
        }
        if (p.held()) {
            ui.buttons(b(Lang.t("editor.flip_x"), () -> p.flip(s, Direction.EAST)), b(Lang.t("editor.flip_y"), () -> p.flip(s, Direction.UP)),
                    b(Lang.t("editor.flip_z"), () -> p.flip(s, Direction.SOUTH)));
            ui.vector("cb_r", Lang.t("editor.angle"), new double[] { n("cb_rx", 0), n("cb_yaw", 45), n("cb_rz", 0) }, 1, -360, 360,
                    (axis, v) -> fields.put(new String[] { "cb_rx", "cb_yaw", "cb_rz" }[axis], Ui.format(v)));
            ui.vector("cb_s", Lang.t("editor.scale"), new double[] { n("cb_sx", 1), n("cb_sy", 1), n("cb_sz", 1) }, 0.05, 0.05, 8,
                    (axis, v) -> fields.put(new String[] { "cb_sx", "cb_sy", "cb_sz" }[axis], Ui.format(v)));
            ui.buttons(b(Lang.t("place.rotate_scale"), () -> p.transform(s, transformArgs())));
        }
        ui.buttons(b(Lang.t("key.snap_ground"), p::snapToGround));
        ui.buttons(new Button(Icon.CHECK, Lang.t("key.paste"), () -> p.confirm(s, false, false), true), b(Lang.t("key.paste_copy"), () -> p.confirm(s, true, false)),
                b(Lang.t("key.paste_select"), () -> p.confirm(s, false, true)), new Button(Icon.CLOSE, Lang.t("ui.cancel"), () -> p.cancel(s), false));
    }

    private boolean hasOptions() {
        return switch (s.tool) {
            case MAGIC_SELECT, LASSO, RULER, EXTRUDE, SLOPE, GRADIENT, MODIFY, TEXT, PASTE, FLUID, ANNOTATE, DISPLAY, PLACE, INSPECT -> true;
            case QUICK -> s.quickKind.equals("floodfill");
            default -> false;
        };
    }

    private void toolOptions() {
        switch (s.tool) {
            case MAGIC_SELECT -> {
                selMode();
                ui.select("match", Lang.t("editor.magic_match"), s.magicMatch, List.of("type", "same", "solid", "any", "mask"), v -> Lang.t("ui.match_" + v),
                        v -> s.magicMatch = v);
                ui.number("magic_limit", Lang.t("opts.limit"), s.magicLimit, 1000, 1, 10_000_000, v -> s.magicLimit = (int) v);
                ui.number("magic_range", Lang.t("opts.gap"), s.magicRange, 1, 1, 8, v -> s.magicRange = (int) v);
                ui.number("magic_r", Lang.t("editor.radius"), s.magicRadius, 1, 1, 256, v -> s.magicRadius = (int) v);
                ui.checks(new Check(Lang.t("editor.connect_diagonals"), s.magicDiagonal, v -> s.magicDiagonal = v),
                        new Check(Lang.t("opts.surface"), s.magicSurface, v -> s.magicSurface = v), new Check(Lang.t("opts.up"), s.magicUp, v -> s.magicUp = v),
                        new Check(Lang.t("opts.down"), s.magicDown, v -> s.magicDown = v), new Check(Lang.t("opts.level"), s.magicLevel, v -> s.magicLevel = v));
            }
            case LASSO -> {
                selMode();
                ui.number("lasso_d", Lang.t("editor.depth"), s.lassoDepth, 1, 1, 256, v -> s.lassoDepth = (int) v);
                ui.checks(new Check(Lang.t("opts.plants"), s.lassoPlants, v -> s.lassoPlants = v));
            }
            case RULER -> ruler();
            case INSPECT -> inspected();
            case PLACE -> {
                ui.checks(new Check(Lang.t("place.auto_orient"), BuilderInput.autoOrient(), v -> Options.set("place.auto_orient", v.toString())));
                ui.note(Lang.t("place.auto_orient_note"));
            }
            case ANNOTATE -> annotationTool();
            case DISPLAY -> EntityPanels.create(ui, s, null, () -> { });
            case FLUID -> options("fluid_fill");
            case EXTRUDE -> {
                ui.select("ex_cmp", Lang.t("editor.magic_match"), s.extrudeCompare, List.of("type", "same", "solid", "any"), v -> Lang.t("ui.match_" + v), v -> s.extrudeCompare = v);
                ui.number("ex_count", Lang.t("editor.count"), s.extrudeCount, 1, 1, 64, v -> s.extrudeCount = (int) v);
                ui.number("ex_limit", Lang.t("opts.limit"), s.extrudeLimit, 100, 1, 65536, v -> s.extrudeLimit = (int) v);
                ui.checks(new Check(Lang.t("opts.displace"), s.extrudeDisplace, v -> s.extrudeDisplace = v));
            }
            case SLOPE, GRADIENT -> {
                if (s.tool == Tool.GRADIENT) {
                    ui.select("gr_type", Lang.t("editor.kind"), s.gradientType, List.of("plane", "sphere"), v -> Lang.t("opts." + v), v -> s.gradientType = v);
                    ui.select("gr_curve", Lang.t("opts.interpolation"), s.gradientCurve, List.of("nearest", "linear", "bezier"), v -> Lang.t("opts." + v), v -> s.gradientCurve = v);
                    ui.select("gr_lock", Lang.t("opts.lock"), s.gradientLock, List.of("none", "first", "both"), v -> Lang.t("opts.lock_" + v), v -> s.gradientLock = v);
                    ui.checks(new Check(Lang.t("opts.clamp"), s.gradientClamp, v -> s.gradientClamp = v));
                }
                ui.select("shape", Lang.t("editor.shape_2"), s.brushShape, BRUSH_SHAPES, EditorPanels::name, v -> s.brushShape = v);
                ui.number("radius", Lang.t("editor.radius_2"), s.brushRadius, 1, 0, 32, v -> s.brushRadius = v);
                ui.number("falloff", Lang.t("ui.falloff"), s.brushFalloff, 0.05, 0, 1, v -> s.brushFalloff = v);
                ui.number("strength", Lang.t("editor.strength"), s.brushStrength, 0.05, 0, 1, v -> s.brushStrength = v);
                options(Options.current(s));
                ui.buttons(b(Lang.t("editor.clear_points"), () -> s.lineA = s.lineB = null));
            }
            case MODIFY -> modify();
            case TEXT -> {
                ui.text("tx", Lang.t("editor.text"), s.text, "", v -> s.text = v);
                String file = Options.raw("text.file", "");
                if (file.isEmpty()) {
                    ui.text("tx_font", Lang.t("editor.font"), s.textFont, "SansSerif", v -> s.textFont = v);
                } else {
                    ui.note(Lang.t("editor.font") + ": " + java.nio.file.Path.of(file).getFileName());
                }
                ui.buttons(b(Lang.t("files.font"), () -> LocalFiles.open(Lang.t("editor.font"), "ttf;otf", v -> Options.set("text.file", v.toString()))),
                        b(Lang.t("files.no_font"), () -> Options.set("text.file", "")));
                ui.number("tx_size", Lang.t("editor.size"), s.textSize, 1, 4, 128, v -> s.textSize = (int) v);
                ui.number("tx_depth", Lang.t("editor.depth"), s.textDepth, 1, 1, 32, v -> s.textDepth = (int) v);
                ui.select("tx_face", Lang.t("editor.direction"), s.textFacing, List.of("south", "west", "north", "east", "up", "down"), EditorPanels::name, v -> s.textFacing = v);
                ui.checks(new Check(Lang.t("editor.bold"), s.textBold, v -> s.textBold = v));
                options("text");
            }
            case PASTE -> stamps();
            default -> {
                ui.number("ff_limit", Lang.t("opts.limit"), s.floodLimit, 100, 1, 1_000_000, v -> s.floodLimit = (int) v);
                ui.checks(new Check(Lang.t("opts.up"), s.floodUp, v -> s.floodUp = v), new Check(Lang.t("opts.down"), s.floodDown, v -> s.floodDown = v),
                        new Check(Lang.t("opts.level"), s.floodLevel, v -> s.floodLevel = v),
                        new Check(Lang.t("editor.connect_diagonals"), s.floodCorners, v -> s.floodCorners = v));
            }
        }
    }

    /** Everything the table of a tool offers. */
    private void options(String table) {
        List<Check> checks = new ArrayList<>();
        for (Options.Option o : Options.of(table)) {
            if (!Options.shown(table, o)) {
                continue;
            }
            String key = table + "." + o.arg(), label = Lang.t("optn." + o.arg()), value = Options.get(table, o);
            switch (o.kind()) {
                case NUMBER, WHOLE -> ui.number("o_" + key, label, Ui.parse(value, o.min()), o.step(), o.min(), o.max(),
                        v -> Options.set(key, o.kind() == Options.Kind.WHOLE ? Long.toString(Math.round(v)) : Double.toString(v)));
                case CHOICE -> ui.select("o_" + key, label, value, o.choices(), EditorPanels::name, v -> Options.set(key, v));
                case TEXT -> ui.text("o_" + key, label, value, "", v -> Options.set(key, v));
                case FLAG -> checks.add(new Check(label, Boolean.parseBoolean(value), v -> Options.set(key, v.toString())));
            }
        }
        if (!checks.isEmpty()) {
            ui.checks(checks.toArray(Check[]::new));
        }
        if (List.of("noise_paint", "distort", "displace").contains(table)) {
            NoiseView.draw(ui, table, s.pattern);
            if (table.equals("noise_paint")) {
                NoiseView.blocks(ui, s);
            }
        }
    }

    /** The source of the script brush, with an input for each of its variables. */
    private void scriptBrush() {
        if (Options.script().contains("RGB")) {
            s.sendColors();
        }
        ui.text("bscript", Lang.t("editor.script_name"), s.brushScript, "", v -> s.brushScript = v);
        ui.code("bsource", Options.script(), "if getBlock(x, y, z) == blocks.stone then\n  return $blockState(Block,andesite)$\nend", 160, s.scriptError, v -> {
            s.scriptError = 0;
            Options.set("script.source", v);
        });
        for (ScriptTemplate.Variable v : Options.template().variables()) {
            String id = "sv_" + v.kind() + v.title(), value = Options.variable(v);
            switch (v.kind()) {
                case "boolean" -> ui.checks(new Check(v.title(), Boolean.parseBoolean(value), b -> Options.variable(v, b.toString())));
                case "blockState" -> ui.text(id, v.title(), value, v.value(), b -> Options.variable(v, b));
                default -> ui.number(id, v.title(), Ui.parse(value, v.min()), v.kind().equals("int") ? 1 : Math.max(0.01, (v.max() - v.min()) / 100), v.min(), Math.max(v.min(), v.max()),
                        n -> Options.variable(v, Double.toString(n)));
            }
        }
    }

    private void stamps() {
        if (Stamps.kinds().isEmpty()) {
            ui.number("st_gap", Lang.t("opts.spacing"), s.stampSpacing, 0.1, 0.1, 10, v -> s.stampSpacing = v);
            ui.checks(new Check(Lang.t("editor.random_stamp_rotation"), s.stampRandomRotation, v -> s.stampRandomRotation = v),
                    new Check(Lang.t("editor.paste_air"), s.pasteAir, v -> s.pasteAir = v));
        } else {
            ui.number("radius", Lang.t("editor.radius_2"), s.brushRadius, 1, 0, 32, v -> s.brushRadius = v);
            options("stamp");
            for (Stamps.Kind k : List.copyOf(Stamps.kinds())) {
                ui.note(k.name.startsWith("#") ? Lang.t("editor.clipboard") + " " + k.name : k.name);
                ui.number("sc_" + k.name, Lang.t("optn.chance"), k.chance, 0.05, 0, 1, v -> k.chance = v);
                ui.number("so_" + k.name, Lang.t("stamp.offset"), k.offset, 1, -64, 64, v -> k.offset = (int) v);
                ui.buttons(new Button(Icon.DELETE, Lang.t("editor.remove"), () -> Stamps.remove(k), false));
            }
            if (!Stamps.placed().isEmpty()) {
                ui.buttons(new Button(Icon.CHECK, Lang.t("editor.apply"), () -> Stamps.confirm(s), true), b(Lang.t("stamp.turn"), () -> Stamps.turn(s)),
                        b(Lang.t("stamp.drop"), Stamps::drop));
            }
        }
        need("blueprints", "blueprint_list");
        ui.buttons(b(Lang.t("stamp.add_clipboard"), () -> Stamps.add(s, "")));
        ui.list("stamp_files", s.listing("blueprints").stream().filter(r -> !isSchematic(r.get("name"))).toList(), Ui.ROW, 120, Lang.t("ui.empty"), r -> r.get("name"),
                r -> Stamps.kinds().stream().anyMatch(k -> k.name.equals(r.get("name"))), null, (r, n) -> Stamps.add(s, r.get("name")));
    }

    private void annotationTool() {
        ui.select("an_mode", Lang.t("editor.mode"), Annotations.mode(), Annotations.MODES, v -> Lang.t("annotation." + v), v -> {
            Annotations.drop();
            Options.set("annotation.mode", v);
        });
        switch (Annotations.mode()) {
            case "draw" -> ui.number("an_line", Lang.t("editor.width"), Ui.parse(Options.raw("annotation.line", "3"), 3), 0.5, 0.5, 16, v -> Options.set("annotation.line", Ui.format(v)));
            case "outline" -> {
                ui.select("an_out", Lang.t("editor.kind"), Annotations.outline(), List.of("freehand", "lines", "box"), v -> Lang.t("annotation." + v), v -> {
                    Annotations.drop();
                    Options.set("annotation.outline", v);
                });
                if (Annotations.outline().equals("lines")) {
                    ui.buttons(new Button(Icon.CHECK, Lang.t("annotation.finish"), () -> Annotations.finish(s), !Annotations.blocks().isEmpty()));
                }
            }
            case "text" -> {
                ui.text("atext", "", s.annotationText, Lang.t("editor.annotation_text"), v -> s.annotationText = v);
                ui.select("an_turn", Lang.t("entity.billboard"), Options.raw("annotation.billboard", "center"), List.of("center", "fixed", "vertical", "horizontal"),
                        v -> Lang.t("entity.v_" + v), v -> Options.set("annotation.billboard", v));
                ui.checks(new Check(Lang.t("entity.text_shadow"), Boolean.parseBoolean(Options.raw("annotation.shadow", "false")), v -> Options.set("annotation.shadow", v.toString())));
                ui.number("an_size", Lang.t("editor.size"), Ui.parse(Options.raw("annotation.size", "1"), 1), 0.25, 0.25, 32, v -> Options.set("annotation.size", Ui.format(v)));
            }
            case "image" -> {
                ui.text("an_url", Lang.t("annotation.url"), Options.raw("annotation.url", ""), "https://", v -> Options.set("annotation.url", v));
                ui.number("an_width", Lang.t("editor.width"), Ui.parse(Options.raw("annotation.width", "4"), 4), 0.5, 0.5, 64, v -> Options.set("annotation.width", Ui.format(v)));
            }
            default -> ui.note(Lang.t("annotation." + Annotations.mode() + "_note"));
        }
        if (!Annotations.mode().equals("move") && !Annotations.mode().equals("erase")) {
            ui.color("an_color", Lang.t("annotation.color"), Annotations.color(Map.of("color", Options.raw("annotation.color", "#FFFF55"))),
                    v -> Options.set("annotation.color", String.format(Locale.ROOT, "#%06X", v & 0xFFFFFF)));
        }
        Prefs.Theme th = Prefs.get().theme;
        ui.checks(new Check(Lang.t("annotation.fluids"), Boolean.parseBoolean(Options.raw("annotation.fluids", "false")), v -> Options.set("annotation.fluids", v.toString())), new Check(Lang.t("annotation.web_images"), th.webImages, v -> {
            th.webImages = v;
            Prefs.get().save();
        }));
    }

    private void selMode() {
        ui.select("selmode", Lang.t("editor.combine_mode"), s.selMode, List.of("replace", "add", "subtract", "intersect"),
                v -> Lang.t("ui.sel_" + v), v -> s.selMode = v);
    }

    private void ruler() {
        ui.checks(new Check(Lang.t("key.show_ruler"), s.showRuler, v -> s.showRuler = v), new Check(Lang.t("opts.circle"), s.rulerCircle, v -> s.rulerCircle = v));
        if (s.ruler.size() >= 2) {
            double[] a = s.ruler.get(s.ruler.size() - 2), b = s.ruler.getLast();
            double dx = b[0] - a[0], dy = b[1] - a[1], dz = b[2] - a[2], flat = Math.hypot(dx, dz), x = Math.abs(dx), y = Math.abs(dy), z = Math.abs(dz);
            ui.note(Lang.t("ruler.lengths", Ui.format(round(Math.hypot(flat, dy))), Ui.format(round(x + y + z)), Ui.format(round(Math.min(x, Math.min(y, z)))),
                    Ui.format(round(Math.max(x, Math.max(y, z))))));
            ui.note(Lang.t("ruler.box", Ui.format(round(x + 1)), Ui.format(round(y + 1)), Ui.format(round(z + 1))));
            ui.note(Lang.t("ruler.angles", Ui.format(round(Math.toDegrees(Math.atan2(-dx, dz)))), Ui.format(round(-Math.toDegrees(Math.atan2(dy, flat))))));
        }
        ui.buttons(b(Lang.t("opts.split"), () -> {
            for (int i = s.ruler.size() - 1; i > 0; i--) {
                double[] a = s.ruler.get(i - 1), b = s.ruler.get(i);
                s.ruler.add(i, new double[] { (a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2 });
            }
        }), b(Lang.t("opts.select_centre"), () -> {
            if (s.ruler.size() >= 2) {
                double[] a = s.ruler.get(s.ruler.size() - 2), b = s.ruler.getLast();
                // Between two blocks both are the centre.
                s.pos1 = new BlockPos((int) Math.floor((a[0] + b[0] - 1) / 2), (int) Math.floor((a[1] + b[1] - 1) / 2), (int) Math.floor((a[2] + b[2] - 1) / 2));
                s.setPos(2, new BlockPos((int) Math.ceil((a[0] + b[0] - 1) / 2), (int) Math.ceil((a[1] + b[1] - 1) / 2), (int) Math.ceil((a[2] + b[2] - 1) / 2)));
            }
        }), b(Lang.t("editor.clear_points"), s.ruler::clear));
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private void modify() {
        ui.select("mo_mode", Lang.t("editor.mode"), s.modifyMode, List.of("revolve", "rotate", "translate", "twist"), v -> Lang.t("opts.modify_" + v), v -> s.modifyMode = v);
        boolean around = s.modifyMode.equals("revolve") || s.modifyMode.equals("rotate");
        if (!s.modifyMode.equals("translate")) {
            ui.select("mo_axis", Lang.t("opts.axis"), s.modifyAxis, List.of("x", "y", "z"), v -> v.toUpperCase(Locale.ROOT), v -> s.modifyAxis = v);
            ui.number("mo_angle", Lang.t("editor.angle"), s.modifyAngle, 5, -3600, 3600, v -> s.modifyAngle = v);
        }
        if (s.modifyMode.equals("rotate")) {
            ui.select("mo_type", Lang.t("opts.spread"), s.modifyType, List.of("equidistant", "custom"), v -> Lang.t("opts." + v), v -> s.modifyType = v);
        }
        if (s.modifyMode.equals("rotate") || s.modifyMode.equals("translate")) {
            ui.number("mo_count", Lang.t("editor.count"), s.modifyCount, 1, 1, 256, v -> s.modifyCount = (int) v);
        }
        if (!s.modifyMode.equals("twist")) {
            ui.vector("mo_move", Lang.t("ui.distance"), new double[] { s.modifyX, s.modifyY, s.modifyZ }, 1, -1000, 1000, (axis, v) -> {
                s.modifyX = axis == 0 ? v : s.modifyX;
                s.modifyY = axis == 1 ? v : s.modifyY;
                s.modifyZ = axis == 2 ? v : s.modifyZ;
            });
            ui.checks(new Check(Lang.t("place.keep"), s.placeKeep, v -> s.placeKeep = v), new Check(Lang.t("editor.paste_air"), s.pasteAir, v -> s.pasteAir = v));
        }
        if (s.modifyMode.equals("translate")) {
            ui.checks(new Check(Lang.t("opts.relative"), s.modifyRelative, v -> s.modifyRelative = v));
        }
        ui.note(Lang.t(s.selection() == null ? "editor.there_is_no_selection" : around && s.lineA == null ? "opts.set_centre" : "opts.enter_applies"));
        ui.buttons(new Button(Icon.CHECK, Lang.t("editor.apply"), () -> BuilderInput.confirm(s), true));
    }

    // --------------------------------------------------------------------------- edit

    /** How strokes are laid and how strong a brush is from middle to edge. */
    private void brushFeel() {
        ui.select("stroke", Lang.t("studio.stroke"), Studio.stroke, Studio.STROKES, v -> Lang.t("studio.stroke_" + v), v -> Studio.stroke = v);
        if (!Studio.stroke.equals("dots")) {
            ui.number("stroke_sp", Lang.t("studio.spacing"), Studio.strokeSpacing, 0.05, 0.05, 4, v -> Studio.strokeSpacing = v);
        }
        ui.note(Lang.t("studio.falloff_note"));
        CurveEditor.draw(ui, "falloff", Studio.falloff, v -> Studio.falloff = v);
    }

    /** The 3D cursor, pivot, snapping, proportional editing and the view: shared by editing and modelling. */
    void studioSection() {
        ui.select("pivot", Lang.t("studio.pivot"), Studio.pivot, Studio.PIVOTS, v -> Lang.t("pivot." + v), v -> Studio.pivot = v);
        ui.checks(new Check(Lang.t("studio.snap"), Studio.snap, v -> Studio.snap = v), new Check(Lang.t("modal.proportional"), Studio.proportional, v -> Studio.proportional = v));
        if (Studio.snap) {
            ui.select("snap_to", Lang.t("studio.snap_to"), Studio.snapTo, Studio.SNAPS, Lang::option, v -> Studio.snapTo = v);
            if (Studio.snapTo.equals("increment")) {
                ui.number("snap_step", Lang.t("studio.snap_step"), Studio.snapStep, 1, 1, 64, v -> Studio.snapStep = v);
            }
        }
        if (Studio.proportional) {
            ui.number("prop_r", Lang.t("studio.prop_radius"), Studio.propRadius, 1, 1, 64, v -> Studio.propRadius = v);
            CurveEditor.draw(ui, "prop_falloff", Studio.falloff, v -> Studio.falloff = v);
        }
        if (Studio.cursor != null) {
            ui.vector("cursor", Lang.t("studio.cursor"), new double[] { Studio.cursor.x, Studio.cursor.y, Studio.cursor.z }, 1, -30_000_000, 30_000_000,
                    (i, v) -> Studio.cursor = new Vec3(i == 0 ? v : Studio.cursor.x, i == 1 ? v : Studio.cursor.y, i == 2 ? v : Studio.cursor.z));
        }
        ui.buttons(b(Lang.t("key.cursor_to_selection"), () -> {
            var sel = s.selection();
            if (sel != null) {
                Studio.cursor = new Vec3((sel.min().x() + sel.max().x() + 1) / 2.0, (sel.min().y() + sel.max().y() + 1) / 2.0, (sel.min().z() + sel.max().z() + 1) / 2.0);
            }
        }), b(Lang.t("pie.cursor_clear"), () -> Studio.cursor = null));
        ui.note(Lang.t("studio.cursor_note", Keys.show("cursor_place"), Keys.show("grab"), Keys.show("rotate"), Keys.show("scale")));
        ui.checks(new Check(Lang.t("key.ortho"), Studio.ortho, v -> Studio.ortho = v), new Check(Lang.t("key.xray"), Studio.xray, v -> Studio.xray = v),
                new Check(Lang.t("key.wireframe"), Studio.wireframe, v -> {
                    Studio.wireframe = v && s.selection() != null;
                    dev.seraphicness.linkbuilder.mod.render.Visibility.wire(Studio.wireframe ? s.selection() : null);
                }), new Check(Lang.t("key.clip_region"), dev.seraphicness.linkbuilder.mod.render.Visibility.clip() != null,
                        v -> dev.seraphicness.linkbuilder.mod.render.Visibility.clip(v ? s.selection() : null)),
                new Check(Lang.t("key.local_view"), dev.seraphicness.linkbuilder.mod.render.Visibility.isolated() != null,
                        v -> dev.seraphicness.linkbuilder.mod.render.Visibility.isolate(v ? s.selection() : null)));
    }

    private void edit() {
        if (ui.section("selection", Lang.t("editor.selection"))) {
            selection();
        }
        if (ui.section("operations", Lang.t("editor.operations"))) {
            operations();
        }
        if (ui.section("move", Lang.t("ui.move_stack"))) {
            move();
        }
        if (ui.section("clipboard", Lang.t("editor.clipboard"))) {
            clipboard();
        }
        if (ui.section("transform", Lang.t("editor.free_rotation_and_scaling"))) {
            transform();
        }
        if (ui.section("scatter", Lang.t("editor.scatter"))) {
            scatter();
        }
        if (ui.section("convert", Lang.t("ui.convert"))) {
            convert();
        }
        if (ui.section("properties", Lang.t("ui.blocks_and_biome"))) {
            properties();
        }
        if (ui.section("studio", Lang.t("studio.title"))) {
            studioSection();
        }
    }

    // ------------------------------------------------------------------- conversion

    private List<Map<String, String>> convertSeen;
    private boolean convertLoad;

    private List<String[]> convertPairs() {
        List<String[]> out = new ArrayList<>();
        for (String p : f("cv_pairs", ">").split(";", -1)) {
            int a = p.indexOf('>');
            out.add(a < 0 ? new String[] { p.trim(), "" } : new String[] { p.substring(0, a).trim(), p.substring(a + 1).trim() });
        }
        return out;
    }

    private void convertSave(List<String[]> pairs) {
        if (pairs.isEmpty()) {
            pairs.add(new String[] { "", "" });
        }
        fields.put("cv_pairs", String.join(";", pairs.stream().map(p -> p[0] + ">" + p[1]).toList()));
    }

    /** The finished pairs for the server, or {@code null} after saying what is missing. */
    private ActionArgs convertArgs() {
        String pairs = String.join(";", convertPairs().stream().filter(p -> !p[0].isBlank() && !p[1].isBlank()).map(p -> p[0] + ">" + p[1]).toList());
        if (pairs.isEmpty()) {
            s.notify(Lang.t("ui.convert_empty"));
            return null;
        }
        return args().put("pairs", pairs).put("shape", flag("cv_shape", true)).put("props", flag("cv_props", true)).put("mask", s.mask);
    }

    /** The panel of F9: the last operation's settings, to do it again differently. */
    boolean adjustOpen, adjustFresh;

    private void adjust() {
        String action = Studio.lastAction;
        ActionArgs a = Studio.lastArgs;
        var docs = ActionDocs.args(action);
        ui.note(adjustFresh ? Lang.t("studio.adjust_new") : Lang.t("studio.adjust_note"));
        for (var e : docs.entrySet()) {
            String arg = e.getKey();
            if (arg.equals("ghost") || arg.equals("area") || arg.startsWith("b") && arg.length() == 2 && "xyz".indexOf(arg.charAt(1)) >= 0) {
                continue;
            }
            String type = e.getValue()[0], def = e.getValue()[1], now = a.asMap().getOrDefault(arg, def == null ? "" : def);
            String label = Lang.option(arg);
            switch (type) {
                case "boolean" -> ui.checks(new Check(label, Boolean.parseBoolean(now), v -> a.put(arg, v)));
                case "integer", "number" -> ui.number("adj_" + arg, label, Ui.parse(now, 0), type.equals("integer") ? 1 : 0.5, -100000, 100000,
                        v -> a.put(arg, type.equals("integer") ? Long.toString(Math.round(v)) : Ui.format(v)));
                default -> ui.text("adj_" + arg, label, now, def == null ? "" : def, v -> a.put(arg, v));
            }
        }
        ui.buttons(new Button(Icon.CHECK, adjustFresh ? Lang.t("studio.run") : Lang.t("studio.redo"), () -> {
            if (!adjustFresh) {
                act("undo", args());
            }
            adjustFresh = false;
            ActionArgs copy = args();
            a.asMap().forEach(copy::put);
            act(action, copy);
        }, false), b(Lang.t("studio.repeat"), () -> {
            ActionArgs copy = args();
            a.asMap().forEach(copy::put);
            act(action, copy);
        }), b(Lang.t("editor.close"), () -> adjustOpen = false));
    }

    private ModelPanel model;

    ModelPanel model() {
        if (model == null) {
            model = new ModelPanel(ui, this);
        }
        return model;
    }

    void convertSection() {
        convert();
    }

    private void convert() {
        List<String[]> pairs = convertPairs();
        List<Map<String, String>> found = s.listing("analyze");
        if (convertLoad && found != convertSeen) {
            convertLoad = false;
            pairs.clear();
            found.stream().map(r -> r.get("id")).filter(id -> id != null && id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")).limit(40)
                    .forEach(id -> pairs.add(new String[] { id, "" }));
            convertSave(pairs);
        }
        ui.note(Lang.t("ui.convert_note"));
        Runnable[] later = { null };
        for (int i = 0; i < pairs.size(); i++) {
            String[] p = pairs.get(i);
            int k = i;
            BlockList.pair(ui, "cv" + i, p[0], p[1], s.pattern, v -> {
                p[0] = v;
                convertSave(pairs);
            }, v -> {
                p[1] = v;
                convertSave(pairs);
            }, () -> later[0] = () -> {
                pairs.remove(k);
                convertSave(pairs);
            });
        }
        if (later[0] != null) {
            later[0].run();
        }
        ui.buttons(b(Lang.t("ui.convert_add"), () -> {
            pairs.add(new String[] { "", "" });
            convertSave(pairs);
        }), b(Lang.t("ui.convert_load"), () -> {
            convertLoad = true;
            convertSeen = s.listing("analyze");
            act("analyze", args());
        }), b(Lang.t("ui.convert_swap"), () -> {
            pairs.forEach(p -> {
                String t = p[0];
                p[0] = p[1];
                p[1] = t;
            });
            convertSave(pairs);
        }), b(Lang.t("editor.clear"), () -> convertSave(new ArrayList<>())));
        ui.checks(box("cv_shape", Lang.t("ui.convert_shape"), true), box("cv_props", Lang.t("ui.convert_props"), true));
        ui.buttons(new Button(Icon.CHECK, Lang.t("ui.convert_run"), () -> {
            ActionArgs a = convertArgs();
            if (a != null) {
                act("convert", a);
            }
        }, false, true), new Button(Icon.BRUSH, Lang.t("editor.use_as_brush"), () -> {
            ActionArgs a = convertArgs();
            if (a != null) {
                brushWith("convert", a);
            }
        }, false));
        text("cv_pairs", Lang.t("ui.convert_text"), ">", Lang.t("ui.convert_text_hint"));
    }

    private void selection() {
        ui.buttons(toolButton(Tool.SELECT), toolButton(Tool.MAGIC_SELECT), toolButton(Tool.LASSO), toolButton(Tool.GIZMO),
                new Button(Icon.BRUSH, Lang.t("selection.brush_selection"), () -> {
                    s.brushAction = "brush_select";
                    s.tool = Tool.BRUSH;
                }, s.tool == Tool.BRUSH && s.brushAction.equals("brush_select")));
        ui.select("seltype", Lang.t("ui.selection_type"), s.selType, SELECTION_TYPES, EditorPanels::name, v -> {
            s.selectionType(v);
            s.tool = Tool.SELECT;
        });
        if (s.tool == Tool.SELECT && !s.plainBox()) {
            ui.note(Lang.t("ui.seltype_" + s.selType));
        }
        selMode();
        if (s.selection() != null && s.pos1 != null && s.pos2 != null) {
            for (int corner = 1; corner <= 2; corner++) {
                int c = corner;
                BlockPos p = corner == 1 ? s.pos1 : s.pos2;
                ui.vector("pos" + c, "pos" + c, new double[] { p.x(), p.y(), p.z() }, 1, -30_000_000, 30_000_000,
                        (axis, v) -> s.setPos(c, new BlockPos(axis == 0 ? (int) v : p.x(), axis == 1 ? (int) v : p.y(), axis == 2 ? (int) v : p.z())));
            }
            var box = s.selection();
            if (s.selectionCells == null) {
                ui.vector("sel_size", Lang.t("editor.size"), new double[] { box.sizeX(), box.sizeY(), box.sizeZ() }, 1, 1, 4096, (axis, v) -> {
                    s.pos1 = box.min();
                    s.setPos(2, box.min().offset((axis == 0 ? (int) v : box.sizeX()) - 1, (axis == 1 ? (int) v : box.sizeY()) - 1, (axis == 2 ? (int) v : box.sizeZ()) - 1));
                });
            }
        }
        BlockPos feet = new BlockPos(mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ());
        ui.buttons(b(Lang.t("selection.here", 1), () -> s.setPos(1, feet)), b(Lang.t("selection.here", 2), () -> s.setPos(2, feet)));
        ui.checks(new Check(Lang.t("selection.gizmo_blocks"), Boolean.parseBoolean(Options.raw("gizmo.blocks", "false")), v -> Options.set("gizmo.blocks", v.toString())));
        num("sel_dev", Lang.t("optn.deviation"), 2, 0.1, 0.3, 8);
        num("sel_thr", Lang.t("optn.threshold"), 0.5, 0.05, 0.01, 1);
        num("sel_amt", Lang.t("editor.amount"), 1, 1, 1, 64);
        pick("sel_face", Lang.t("editor.face"), "all", "all", "up", "down", "north", "south", "east", "west");
        ui.buttons(b(Lang.t("editor.grow"), () -> expand(1)), b(Lang.t("editor.shrink"), () -> expand(-1)),
                b(Lang.t("sculpt.smooth"), () -> act("select_smooth", args().put("deviation", n("sel_dev", 2)).put("threshold", n("sel_thr", 0.5)))),
                b(Lang.t("selection.convex_hull"), () -> act("select_hull", args())),
                b(Lang.t("sculpt.distort"), () -> act("select_distort", args().put("strength", i("sel_amt", 2)).put("scale", 8)
                        .put("seed", (int) (Math.random() * 100000)))),
                b(Lang.t("editor.filter_by_mask"), () -> act("select_filter", args().put("mask", s.mask.isBlank() ? "!air" : s.mask))),
                b(Lang.t("editor.to_bounding_box"), () -> act("select_bounding_box", args())),
                b(Lang.t("editor.invert"), () -> act("select_invert", args())),
                b(Lang.t("ui.trim"), () -> act("select_trim", args().put("mask", s.mask))),
                b(Lang.t("ui.whole_height"), () -> act("select_vertical", args())),
                b(Lang.t("ui.whole_chunks"), () -> act("select_chunk", args().put("selection", s.selection() != null))),
                b(Lang.t("editor.select_current_shape_at_aim"), () -> act("shape_select", args().pos(aim()).put("type", s.shapeType.id())
                        .put("rx", s.rx).put("ry", s.ry).put("rz", s.rz).put("param", s.param).put("yaw", s.yaw).put("pitch", s.pitch)
                        .put("roll", s.roll).put("selmode", s.selMode))),
                new Button(Icon.CLOSE, Lang.t("command.selection_cleared"), s::clearSelection, false));
    }

    private void expand(int sign) {
        ActionArgs a = args().put("amount", sign * i("sel_amt", 1));
        if (!f("sel_face", "all").equals("all")) {
            a.put("face", f("sel_face", "all"));
        }
        act("select_expand", a);
    }

    private void operations() {
        List<Button> all = new ArrayList<>();
        String[][] fills = { { "set", Lang.t("operations.fill") }, { "walls", Lang.t("editor.walls") }, { "outline", Lang.t("editor.outline") },
                { "fill_top", Lang.t("editor.top") }, { "fill_bottom", Lang.t("editor.bottom") }, { "fill_air", Lang.t("operations.fill_air") } };
        for (String[] fl : fills) {
            all.add(p(fl[1], () -> fill(fl[0])));
        }
        all.add(p(Lang.t("editor.replace_mask_pattern"), this::replace));
        all.add(new Button(Icon.DELETE, Lang.t("operations.clear"), () -> act("clear", args()), false, true));
        all.add(b(Lang.t("editor.remove_furniture_here"), () -> act("furniture_remove", args())));
        ui.buttons(all.toArray(Button[]::new));
        num("hollow_t", Lang.t("editor.thickness"), 1, 1, 1, 32);
        ui.buttons(p(Lang.t("operations.hollow"), () -> act("hollow", args().put("thickness", i("hollow_t", 1)))),
                p(Lang.t("editor.fill_nearest"), () -> act("fill_nearest", args().put("mask", s.mask))),
                p(Lang.t("operations.fill_gaps"), () -> act("fill_gaps", args().put("mask", s.mask))),
                p(Lang.t("editor.fill_enclosed"), () -> act("fill_unreachable", args().put("pattern", s.pattern))),
                p(Lang.t("operations.gravity"), () -> act("gravity", args())),
                p(Lang.t("worldedit.mark_center"), () -> act("center", args().put("pattern", s.pattern))),
                p(Lang.t("operations.remove_fluids"), () -> act("drain", args())),
                p(Lang.t("editor.waterlog_on"), () -> act("waterlog", args().put("value", true).put("mask", s.mask))),
                p(Lang.t("editor.waterlog_off"), () -> act("waterlog", args().put("value", false).put("mask", s.mask))),
                b(Lang.t("editor.block_update"), () -> act("trigger_updates", args())),
                b(Lang.t("editor.update_tick"), () -> act("trigger_updates_tick", args())));
        ui.buttons(b(Lang.t("editor.analyze"), () -> act("analyze", args())),
                b(Lang.t("editor.count_mask_matches"), () -> act("count", args().put("mask", s.mask.isBlank() ? "#existing" : s.mask))));
        if (!s.listing("analyze").isEmpty()) {
            rows("analyze", 160, r -> r.getOrDefault("count", "0") + " × " + r.get("id"), null, (r, n) -> s.pattern = r.get("id"));
        }
    }

    private void move() {
        ui.vector("mv", Lang.t("ui.distance"), new double[] { n("mx", 0), n("my", 0), n("mz", 0) }, 1, -10000, 10000,
                (axis, v) -> fields.put(new String[] { "mx", "my", "mz" }[axis], Ui.format(v)));
        ui.buttons(p(Lang.t("camera.move"), () -> act("move", moveArgs())), p(Lang.t("clipboard.move_copy"), () -> act("move", moveArgs().put("copy", true))));
        num("stack", Lang.t("editor.count"), 1, 1, 1, 100);
        num("stack_gap", Lang.t("editor.gap"), 0, 1, 0, 100);
        ui.buttons(p(Lang.t("editor.stack_look_direction"), () -> {
            Direction d = Direction.fromLook(mc.player.getYRot(), mc.player.getXRot());
            act("stack", args().put("count", i("stack", 1)).put("dir", d.id()).put("gap", i("stack_gap", 0)).put("air", s.pasteAir)
                    .put("furniture", s.pasteFurniture).put("entities", s.pasteEntities).put("mask", s.copyMasked ? s.mask : ""));
        }));
    }

    private ActionArgs moveArgs() {
        return takeArgs(args().put("dx", i("mx", 0)).put("dy", i("my", 0)).put("dz", i("mz", 0)));
    }

    private void clipboard() {
        var c = s.clipboard;
        ui.note(c == null ? Lang.t("command.the_clipboard_is_empty") : Lang.t("editor.clipboard_blocks_furniture_rotation", c.size().x(), c.size().y(),
                c.size().z(), c.blockCount(), c.furnitureCount(), c.transform().quarterTurns() * 90));
        ui.buttons(new Button(Icon.COPY, Lang.t("editor.copy"), () -> copy("copy"), false),
                new Button(Icon.CUT, Lang.t("clipboard.cut"), () -> Placement.begin(s, "cut", null), false),
                new Button(Icon.PASTE, Lang.t("key.paste"), () -> Placement.begin(s, "clipboard", aim()), false), b(Lang.t("key.duplicate"), () -> Placement.begin(s, "duplicate", null)),
                toolButton(Tool.PASTE),
                turn("X", "rx", 90), turn("Y", "yaw", 90), turn("Z", "rz", 90), turn("X", "rx", -90), turn("Y", "yaw", -90), turn("Z", "rz", -90),
                b(Lang.t("editor.flip_x"), () -> act("clipboard_flip", args().put("axis", "x"))),
                b(Lang.t("editor.flip_y"), () -> act("clipboard_flip", args().put("axis", "y"))),
                b(Lang.t("editor.flip_z"), () -> act("clipboard_flip", args().put("axis", "z"))),
                b(Lang.t("editor.use_as_tile_brush"), () -> {
                    s.brushAction = "paste_tiled";
                    tool(Tool.BRUSH);
                }), b(Lang.t("editor.clear"), () -> act("clipboard_clear", args())));
        ui.checks(new Check(Lang.t("editor.paste_air"), s.pasteAir, v -> s.pasteAir = v),
                new Check(Lang.t("editor.include_furniture"), s.pasteFurniture, v -> s.pasteFurniture = v),
                new Check(Lang.t("editor.include_entities"), s.pasteEntities, v -> s.pasteEntities = v),
                new Check(Lang.t("ui.with_biomes"), s.pasteBiomes, v -> s.pasteBiomes = v),
                new Check(Lang.t("ui.copy_masked"), s.copyMasked, v -> s.copyMasked = v),
                new Check(Lang.t("ui.leave_pattern"), s.leavePattern, v -> s.leavePattern = v),
                new Check(Lang.t("place.cut_copies"), s.cutCopies, v -> s.cutCopies = v),
                new Check(Lang.t("editor.random_stamp_rotation"), s.stampRandomRotation, v -> s.stampRandomRotation = v));
        ui.note(Lang.t("cliphist.title"));
        clipHistory();
    }

    private Button turn(String axis, String arg, int degrees) {
        return b(axis + (degrees > 0 ? " ↻ 90°" : " ↺ 90°"), () -> act("clipboard_transform", args().put(arg, degrees)));
    }

    private ActionArgs transformArgs() {
        return args().put("rx", n("cb_rx", 0)).put("yaw", n("cb_yaw", 45)).put("rz", n("cb_rz", 0)).put("scale", 1)
                .put("sx", n("cb_sx", 1)).put("sy", n("cb_sy", 1)).put("sz", n("cb_sz", 1)).put("algorithm", s.rotateAlgorithm);
    }

    private void transform() {
        ui.vector("cb_r", Lang.t("editor.angle"), new double[] { n("cb_rx", 0), n("cb_yaw", 45), n("cb_rz", 0) }, 1, -360, 360,
                (axis, v) -> fields.put(new String[] { "cb_rx", "cb_yaw", "cb_rz" }[axis], Ui.format(v)));
        ui.vector("cb_s", Lang.t("editor.scale"), new double[] { n("cb_sx", 1), n("cb_sy", 1), n("cb_sz", 1) }, 0.05, 0.05, 8,
                (axis, v) -> fields.put(new String[] { "cb_sx", "cb_sy", "cb_sz" }[axis], Ui.format(v)));
        ui.select("cb_algo", Lang.t("editor.algorithm"), s.rotateAlgorithm, List.of("nearest", "rotsprite", "scale2x", "scale3x"), EditorPanels::name, v -> s.rotateAlgorithm = v);
        ui.buttons(b(Lang.t("ui.transform_clipboard"), () -> act("clipboard_transform", transformArgs())),
                p(Lang.t("ui.transform_selection"), () -> act("selection_transform", transformArgs().put("furniture", s.pasteFurniture)
                        .put("entities", s.pasteEntities))));
    }

    private void scatter() {
        ui.note(Lang.t("editor.scatter_places_the_clipboard_on_the"));
        num("sc_count", Lang.t("editor.count_2"), 10, 1, 1, 1000);
        num("sc_spacing", Lang.t("editor.gap"), 4, 1, 0, 128);
        num("sc_chance", Lang.t("editor.chance"), 1, 0.05, 0, 1);
        ui.checks(box("sc_rot", Lang.t("editor.random_rotation"), true), box("sc_flip", Lang.t("editor.random_flip"), false),
                box("sc_found", Lang.t("editor.foundation"), false));
        ui.buttons(b(Lang.t("editor.scatter"), () -> act("scatter", args().put("count", i("sc_count", 10)).put("spacing", i("sc_spacing", 4))
                .put("chance", n("sc_chance", 1)).put("random_rotation", flag("sc_rot", true)).put("random_flip", flag("sc_flip", false))
                .put("foundation", flag("sc_found", false)).put("foundation_block", s.pattern).put("furniture", s.pasteFurniture)
                .put("entities", s.pasteEntities))));
    }

    private void properties() {
        text("tr_from", Lang.t("editor.material_old_word"), "oak", "");
        text("tr_to", Lang.t("editor.new_word"), "spruce", "");
        ui.buttons(p(Lang.t("operations.replace_material"), () -> act("type_replace", args().put("from", f("tr_from", "oak")).put("to", f("tr_to", "spruce"))
                .put("mask", s.mask))));
        text("modify", Lang.t("ui.properties"), "waterlogged=false", Lang.t("editor.edit_properties_k_v_k_v"));
        ui.buttons(p(Lang.t("editor.edit_properties"), () -> act("modify", args().put("props", f("modify", "waterlogged=false")).put("mask", s.mask))));
        text("biome", Lang.t("editor.biome"), "minecraft:plains", Lang.t("editor.biome_id"));
        need("biomes", "biome_list");
        ids("biomes", "biome_filter", 150, r -> true, f("biome", "minecraft:plains"), v -> {
            fields.put("biome", v);
            s.brushBiome = v;
        });
        ui.buttons(b(Lang.t("editor.set_biome"), () -> act("set_biome", args().put("biome", f("biome", "minecraft:plains")))),
                new Button(Icon.BRUSH, name("set_biome"), () -> {
                    s.brushBiome = f("biome", "minecraft:plains");
                    s.brushAction = "set_biome";
                    tool(Tool.BRUSH);
                }, false), b(Lang.t("ui.biome_here"), () -> act("biome_info", args().put("here", true))),
                b(Lang.t("ui.biomes_in_selection"), () -> act("biome_info", args())));
    }

    // -------------------------------------------------------------------------- brush

    private void brushMode() {
        if (ui.section("brush", Lang.t("tool.brush"))) {
            brush(BRUSH_ACTIONS);
        }
        if (ui.section("quick", Lang.t("tool.quick"))) {
            quick();
        }
        if (ui.section("abilities", Lang.t("editor.abilities_build_tool"))) {
            ui.buttons(toolButton(Tool.PLACE), toolButton(Tool.FURNITURE), toolButton(Tool.FLUID));
            ui.checks(Arrays.stream(Capabilities.Cap.values()).map(c -> new Check(c.label(), c.on(), v -> Capabilities.toggle(c))).toArray(Check[]::new));
            ui.number("bull", Lang.t("input.bulldozer_radius", "").trim(), s.bulldozerRadius, 1, 0, 16, v -> s.bulldozerRadius = (int) v);
        }
        if (ui.section("symmetry", Lang.t("editor.symmetry"))) {
            ui.select("sym", Lang.t("editor.kind"), s.symmetry, Arrays.asList(Symmetry.MODES).contains(s.symmetry) ? Arrays.asList(Symmetry.MODES) : java.util.stream.Stream.concat(
                    Arrays.stream(Symmetry.MODES), java.util.stream.Stream.of(s.symmetry)).toList(), Symmetry::label, this::symmetry);
            ui.checks(new Check("X", s.symmetry.contains("x"), v -> symmetry(Symmetry.flip(s.symmetry, 0))), new Check("Y", s.symmetry.contains("y"), v -> symmetry(Symmetry.flip(s.symmetry, 1))),
                    new Check("Z", s.symmetry.contains("z"), v -> symmetry(Symmetry.flip(s.symmetry, 2))));
            ui.buttons(b(Lang.t("ui.rotation"), () -> symmetry(Symmetry.rotate(s.symmetry))));
            ui.number("symx", Lang.t("editor.center_x"), s.symX, 0.5, -3e7, 3e7, v -> s.symX = v);
            ui.number("symy", Lang.t("editor.center_y"), s.symY, 0.5, -3e7, 3e7, v -> s.symY = v);
            ui.number("symz", Lang.t("editor.center_z"), s.symZ, 0.5, -3e7, 3e7, v -> s.symZ = v);
            ui.buttons(b(Lang.t("editor.center_on_me"), () -> {
                s.symX = mc.player.getBlockX() + 0.5;
                s.symY = mc.player.getBlockY();
                s.symZ = mc.player.getBlockZ() + 0.5;
                s.symNode = true;
            }), b(Lang.t("editor.center_on_selection"), () -> {
                Vec3 c = centre();
                if (c != null) {
                    s.symX = c.x;
                    s.symY = c.y;
                    s.symZ = c.z;
                    s.symNode = true;
                }
            }));
            ui.note(Lang.t("editor.a_center_ending_in_5_mirrors").replaceAll("§.", ""));
        }
        if (ui.section("shade", Lang.t("autoshade.autoshade"))) {
            autoshade();
        }
        if (ui.section("brush_feel", Lang.t("studio.brush_feel"))) {
            brushFeel();
        }
    }

    private void brush(List<String> actions) {
        ui.select("action", Lang.t("ui.action"), s.brushAction, actions.contains(s.brushAction) ? actions : BRUSH_ACTIONS, EditorPanels::name, v -> {
            s.brushAction = v;
            tool(Tool.BRUSH);
        });
        ui.select("shape", Lang.t("editor.shape_2"), s.brushShape, BRUSH_SHAPES, EditorPanels::name, v -> s.brushShape = v);
        ui.number("radius", Lang.t("editor.radius_2"), s.brushRadius, 1, 0, 32, v -> s.brushRadius = v);
        ui.number("falloff", Lang.t("ui.falloff"), s.brushFalloff, 0.05, 0, 1, v -> s.brushFalloff = v);
        ui.number("strength", Lang.t("editor.strength"), s.brushStrength, 0.05, 0, 1, v -> s.brushStrength = v);
        Prefs.Theme th = Prefs.get().theme;
        ui.checks(new Check(Lang.t("ui.brush_preview"), th.brushPreview, v -> th.brushPreview = v));
        switch (s.brushAction) {
            case "morph" -> {
                ui.number("m_e", Lang.t("ui.erode"), s.morphErode, 1, 0, 20, v -> s.morphErode = (int) v);
                ui.number("m_ef", Lang.t("ui.erode_faces"), s.morphErodeFaces, 1, 1, 6, v -> s.morphErodeFaces = (int) v);
                ui.number("m_d", Lang.t("ui.dilate"), s.morphDilate, 1, 0, 20, v -> s.morphDilate = (int) v);
                ui.number("m_df", Lang.t("ui.dilate_faces"), s.morphDilateFaces, 1, 1, 6, v -> s.morphDilateFaces = (int) v);
                ui.note(Lang.t("ui.morph_note"));
            }
            case "feature_place", "structure_place" -> {
                String id = s.brushAction.equals("feature_place") ? s.featureId : s.structureId;
                ui.note(id.isEmpty() ? Lang.t("ui.choose_feature") : id);
            }
            case "regen" -> regenOptions();
            case "snapshot_restore" -> snapshotOptions();
            case "set_biome", "generate_biome" -> ui.text("bbiome", Lang.t("editor.biome"), s.brushBiome, "minecraft:plains", v -> s.brushBiome = v);
            case "script_run" -> scriptBrush();
            default -> {
            }
        }
        options(s.brushAction);
        if (s.brushAction.startsWith("height_")) {
            ui.buttons(b(Lang.t("files.heights"), () -> LocalFiles.chooseHeights(v -> Options.set("height.picture", v))),
                    b(Lang.t("files.no_heights"), () -> Options.set("height.picture", "")));
        }
        ui.text("extra", Lang.t("ui.extra"), s.brushExtra, Lang.t("editor.extra_arguments_e_g_amount_2"), v -> s.brushExtra = v);
        ui.buttons(toolButton(Tool.BRUSH), b(Lang.t("editor.apply_to_selection"), () -> {
            // Same arguments without the brush centre → the server uses the selection.
            ActionArgs a = BuilderInput.brushArgs(s, aim());
            List.of("bx", "by", "bz", "stroke").forEach(a.asMap()::remove);
            act(s.brushAction, a);
        }));
    }

    // --------------------------------------------------------------------- quick tool

    private Button kind(String kind, String icon) {
        return new Button(icon, name(kind), () -> {
            s.quickKind = kind;
            tool(Tool.QUICK);
        }, s.tool == Tool.QUICK && s.quickKind.equals(kind));
    }

    private void quick() {
        ui.buttons(QUICK.stream().map(k -> kind(k, null)).toArray(Button[]::new));
        if (!QUICK.contains(s.quickKind)) {
            return;
        }
        ui.note(Lang.t("ui.quick_" + s.quickKind));
        switch (s.quickKind) {
            case "tree" -> ui.select("q_tree", Lang.t("editor.tree_type"), s.quickTree, TREES, v -> name("tree_" + v), v -> s.quickTree = v);
            case "deltree" -> ui.checks(new Check(Lang.t("ui.floating_only"), s.quickFloating, v -> s.quickFloating = v));
            case "floodfill", "stacker" -> quickRange();
            case "pick" -> {
                ui.select("q_pick", Lang.t("editor.mode"), s.quickPick, List.of("single", "area", "recursive"), EditorPanels::name, v -> s.quickPick = v);
                if (!s.quickPick.equals("single")) {
                    quickRange();
                }
            }
            case "build" -> ui.text("q_second", Lang.t("ui.second_pattern"), s.quickSecondary, "minecraft:air", v -> s.quickSecondary = v);
            default -> {
            }
        }
    }

    private void quickRange() {
        ui.number("q_range", Lang.t("ui.range"), s.quickRange, 1, 1, 128, v -> s.quickRange = (int) v);
    }

    /** The world's own features (trees, ores, flowers…) and structures (villages, temples…). */
    private void features() {
        need("features", "feature_list");
        boolean structure = s.quickKind.equals("structure");
        ui.buttons(kind("feature", Icon.PLACE), kind("structure", Icon.SHAPE));
        ids("features", "feature_filter", 200, r -> r.getOrDefault("kind", "").equals(structure ? "structure" : "feature"),
                structure ? s.structureId : s.featureId, v -> {
                    if (structure) {
                        s.structureId = v;
                    } else {
                        s.featureId = v;
                        s.quickKind = "feature";
                    }
                    s.tool = Tool.QUICK;
                });
        ui.note(Lang.t("ui.feature_note"));
        if (!structure) {
            ui.buttons(new Button(Icon.BRUSH, Lang.t("editor.use_as_brush"), () -> {
                s.brushAction = "feature_place";
                s.brushExtra = "";
                tool(Tool.BRUSH);
            }, false));
        }
    }

    // --------------------------------------------------------------- regeneration, snapshots

    private void regenOptions() {
        ui.text("rg_seed", Lang.t("ui.seed"), s.regenSeed, Lang.t("ui.world_seed"), v -> s.regenSeed = v);
        ui.checks(new Check(Lang.t("ui.with_biomes"), s.regenBiomes, v -> s.regenBiomes = v),
                new Check(Lang.t("ui.remove_furniture"), s.regenFurniture, v -> s.regenFurniture = v));
    }

    private void regen() {
        regenOptions();
        ui.checks(new Check(Lang.t("ui.whole_chunks"), s.regenChunks, v -> s.regenChunks = v));
        ui.buttons(new Button(Icon.REFRESH, Lang.t("ui.regen_selection"), () -> act("regen", BuilderInput.regenArgs(s, args()).put("mask", s.mask)
                .put("chunks", s.regenChunks)), false), brushButton("regen"));
        ui.note(Lang.t("ui.regen_note"));
    }

    private Button brushButton(String action) {
        return new Button(Icon.BRUSH, Lang.t("editor.use_as_brush"), () -> {
            s.brushAction = action;
            s.brushExtra = "";
            tool(Tool.BRUSH);
        }, s.tool == Tool.BRUSH && s.brushAction.equals(action));
    }

    private void snapshotOptions() {
        ui.note(s.snapshotName.isEmpty() ? Lang.t("ui.newest_snapshot") : s.snapshotName);
        ui.checks(new Check(Lang.t("ui.with_biomes"), s.snapshotBiomes, v -> s.snapshotBiomes = v),
                new Check(Lang.t("editor.include_furniture"), s.snapshotFurniture, v -> s.snapshotFurniture = v),
                new Check(Lang.t("editor.include_entities"), s.snapshotEntities, v -> s.snapshotEntities = v));
    }

    private String deleting = "";

    private void snapshots() {
        need("snapshots", "snapshot_list");
        ui.list("snapshots", s.listing("snapshots"), Ui.ROW, 150, Lang.t("ui.empty"), r -> r.get("id") + "   " + r.getOrDefault("time", ""),
                r -> r.get("id").equals(s.snapshotName), null, (r, n) -> {
                    s.snapshotName = r.get("id").equals(s.snapshotName) ? "" : r.get("id");
                    deleting = "";
                });
        snapshotOptions();
        ui.checks(new Check(Lang.t("ui.whole_chunks"), s.snapshotChunks, v -> s.snapshotChunks = v));
        ui.buttons(new Button(Icon.UNDO, Lang.t("ui.restore_selection"), () -> act("snapshot_restore", BuilderInput.snapshotArgs(s, args()).put("mask", s.mask)
                .put("chunks", s.snapshotChunks)), false), brushButton("snapshot_restore"));
        text("sn_name", Lang.t("editor.name"), "", Lang.t("ui.snapshot_name_hint"));
        ui.checks(box("sn_whole", Lang.t("ui.whole_world"), false));
        ui.buttons(b(Lang.t("ui.create_snapshot"), () -> {
            act("snapshot_create", args().put("name", f("sn_name", "")).put("whole", flag("sn_whole", false)));
            act("snapshot_list", args().put("quiet", true));
        }), new Button(Icon.REFRESH, Lang.t("editor.list"), () -> act("snapshot_list", args()), false),
                new Button(Icon.DELETE, Lang.t(!deleting.isEmpty() && deleting.equals(s.snapshotName) ? "ui.really_delete" : "editor.delete"), () -> {
                    if (s.snapshotName.isEmpty()) {
                        return;
                    }
                    if (!deleting.equals(s.snapshotName)) {
                        deleting = s.snapshotName; // there is no undo: ask once
                        return;
                    }
                    act("snapshot_delete", args().put("name", s.snapshotName));
                    act("snapshot_list", args().put("quiet", true));
                    s.snapshotName = deleting = "";
                }, false));
        ui.note(Lang.t("ui.snapshot_note"));
    }

    private void autoshade() {
        String def = "minecraft:black_concrete,minecraft:gray_concrete,minecraft:light_gray_concrete,minecraft:white_concrete";
        text("shade_palette", Lang.t("editor.palette"), def, Lang.t("editor.palette_dark_bright"));
        pick("shade_mode", Lang.t("editor.mode"), "combined", "combined", "ao", "sun", "gi");
        num("sun_yaw", Lang.t("editor.azimuth"), 135, 5, 0, 360);
        num("sun_pitch", Lang.t("editor.elevation"), 50, 5, 0, 90);
        options("autoshade");
        text("shade_lights", Lang.t("shade.lights"), "", "x,y,z,1;…");
        ui.buttons(b(Lang.t("shade.add_light"), () -> {
            BlockPos p = aim();
            fields.put("shade_lights", (f("shade_lights", "").isBlank() ? "" : f("shade_lights", "") + ";") + (p.x() + 0.5) + "," + (p.y() + 0.5) + "," + (p.z() + 0.5) + ",1");
        }), b(Lang.t("shade.color_field"), () -> {
            s.sendColors();
            act("color_field", args());
        }));
        ui.checks(box("shade_sort", Lang.t("editor.auto_sort"), false), box("shade_dither", Lang.t("editor.dither"), true),
                box("shade_filter", Lang.t("editor.palette_blocks_only"), false));
        ui.buttons(b(Lang.t("editor.run"), () -> {
            s.sendColors();
            act("autoshade", Options.add("autoshade", args()).put("lights", f("shade_lights", "")).put("palette", f("shade_palette", def)).put("mode", f("shade_mode", "combined"))
                .put("sun_yaw", n("sun_yaw", 135)).put("sun_pitch", n("sun_pitch", 50)).put("sort", flag("shade_sort", false))
                .put("dither", flag("shade_dither", true)).put("palette_filter", flag("shade_filter", false)).put("mask", s.mask)
                .put("colors", TextureColors.forPattern(f("shade_palette", def), s)));
        }), b(Lang.t("editor.sort_by_brightness"), () -> act("palette_sort", args().put("pattern", f("shade_palette", def))
                        .put("colors", TextureColors.forPattern(f("shade_palette", def), s)))));
    }

    // ------------------------------------------------------------------------ terrain

    private TerrainSpec spec() {
        return new TerrainSpec(TerrainSpec.Style.byId(f("tg_style", "mountains")), i("tg_seed", 1), n("tg_size", 64), n("tg_height", 40), i("tg_detail", 5),
                n("tg_warp", 0.3), n("tg_edge", 0.35), n("tg_sharp", 0.5), i("tg_erosion", 2));
    }

    private ActionArgs terrainArgs() {
        return spec().write(args()).put("mode", f("tg_mode", "blend")).put("water", flag("tg_water", false) ? i("tg_waterline", 6) : 0);
    }

    /** The strokes made on the preview go with the build. */
    private ActionArgs sculpted(ActionArgs a) {
        return s.terrainEdits.isEmpty() ? a : a.put("edits", s.terrainEdits.text());
    }

    private void terrainSculpt() {
        ui.note(Lang.t("ui.tsculpt_note"));
        ui.checks(new Check(Lang.t("ui.tsculpt_on"), s.terrainSculpt, v -> {
            s.terrainSculpt = v;
            if (v && !flag("tg_preview", true)) {
                fields.put("tg_preview", "true");
                s.terrainPreview = true;
            }
        }));
        ui.select("ts_kind", Lang.t("editor.kind"), s.terrainSculptKind, List.of("raise", "lower", "flatten", "smooth"), v -> Lang.t("ui.tsculpt_" + v),
                v -> s.terrainSculptKind = v);
        ui.number("ts_radius", Lang.t("editor.radius"), s.terrainSculptRadius, 1, 1, 128, v -> s.terrainSculptRadius = v);
        ui.number("ts_strength", Lang.t("editor.strength"), s.terrainSculptStrength, 0.25, 0.25, 16, v -> s.terrainSculptStrength = v);
        ui.note(Lang.t("ui.tsculpt_count", s.terrainEdits.size()));
        ui.buttons(new Button(Icon.UNDO, Lang.t("ui.tsculpt_undo"), () -> dev.seraphicness.linkbuilder.mod.input.TerrainSculpt.undo(s), false),
                new Button(Icon.DELETE, Lang.t("ui.tsculpt_clear"), () -> dev.seraphicness.linkbuilder.mod.input.TerrainSculpt.clear(s), false));
    }

    private ActionArgs layers(ActionArgs a) {
        return a.put("surface", f("ly_surface", "minecraft:grass_block")).put("under", f("ly_under", "minecraft:dirt"))
                .put("rock", f("ly_rock", "70%minecraft:stone,30%minecraft:andesite")).put("depth", i("ly_depth", 3)).put("slope", n("ly_slope", 50))
                .put("snow_from", flag("ly_snow", false) ? Integer.toString(i("ly_snow_y", 120)) : "")
                .put("beach_to", flag("ly_beach", false) ? Integer.toString(i("ly_beach_y", 64)) : "")
                .put("snow", f("ly_snow_b", "minecraft:snow_block")).put("beach", f("ly_beach_b", "minecraft:sand"));
    }

    /** A block field: typed, or blocks dragged in from the palette. */
    private void blocks(String key, String label, String def) {
        text(key, label, def, "");
        BlockList.slots(ui, key + "_slots", f(key, def), v -> fields.put(key, v.isBlank() ? def : v));
    }

    /** Surface, under and rock blocks of the terrain side by side, as squares. */
    private void layerCells() {
        String[][] all = { { "ly_surface", "minecraft:grass_block", "ui.layer_surface" }, { "ly_under", "minecraft:dirt", "ui.layer_under" },
                { "ly_rock", "70%minecraft:stone,30%minecraft:andesite", "ui.layer_rock" } };
        int size = 30, x = ui.cursorX(), each = ui.columnWidth() / all.length, top = ui.reserve(size);
        for (int k = 0; k < all.length; k++) {
            String key = all[k][0], def = all[k][1];
            int cx = x + k * each;
            BlockList.cell(ui, "tg_" + key, f(key, def), cx, top, size, s.pattern, v -> fields.put(key, v.isBlank() ? def : v));
            ui.text(ui.fit(Lang.t(all[k][2]), each - size - 8), cx + size + 4, top, size, Ui.MUTED);
        }
    }

    private void brushWith(String action, ActionArgs a) {
        StringBuilder sb = new StringBuilder();
        a.asMap().forEach((k, v) -> sb.append(sb.isEmpty() ? "" : " ").append(k).append('=').append(v));
        s.brushAction = action;
        s.brushExtra = sb.toString();
        s.brushRadius = Math.max(s.brushRadius, 12);
        tool(Tool.BRUSH);
    }

    private void terrain() {
        if (ui.section("t_gen", Lang.t("ui.terrain_generate"))) {
            ui.select("style", Lang.t("ui.terrain_style"), f("tg_style", "mountains"), TerrainSpec.Style.ids(), EditorPanels::name, v -> fields.put("tg_style", v));
            num("tg_size", Lang.t("ui.terrain_size"), 64, 2, 8, 512);
            num("tg_height", Lang.t("editor.height"), 40, 1, 1, 256);
            num("tg_detail", Lang.t("ui.terrain_detail"), 5, 1, 1, 8);
            num("tg_sharp", Lang.t("ui.terrain_sharp"), 0.5, 0.05, 0, 1);
            num("tg_warp", Lang.t("ui.terrain_warp"), 0.3, 0.05, 0, 1);
            num("tg_edge", Lang.t("ui.terrain_edge"), 0.35, 0.05, 0, 1);
            num("tg_erosion", Lang.t("ui.terrain_erosion"), 2, 1, 0, 10);
            num("tg_seed", Lang.t("ui.seed"), 1, 1, 0, 999999);
            ui.select("tg_mode", Lang.t("editor.mode"), f("tg_mode", "blend"), List.of("blend", "add", "max", "set"), v -> Lang.t("ui.tmode_" + v),
                    v -> fields.put("tg_mode", v));
            ui.checks(box("tg_water", Lang.t("ui.terrain_water"), false), new Check(Lang.t("ui.live_preview"), flag("tg_preview", true), v -> {
                fields.put("tg_preview", v.toString());
                s.terrainPreview = v;
            }));
            if (flag("tg_water", false)) {
                num("tg_waterline", Lang.t("ui.terrain_waterline"), 6, 1, 1, 200);
            }
            ui.note(Lang.t("ui.terrain_blocks"));
            layerCells();
            s.terrainSpec = spec();
            s.terrainMode = f("tg_mode", "blend");
            ui.buttons(new Button(Icon.REFRESH, Lang.t("ui.random_seed"), () -> fields.put("tg_seed", Integer.toString((int) (Math.random() * 999999))), false),
                    new Button(Icon.CHECK, Lang.t("ui.terrain_apply"), () -> act("terrain_generate", sculpted(layers(terrainArgs()))), true, true),
                    new Button(Icon.BRUSH, Lang.t("ui.terrain_stamp"), () -> brushWith("terrain_generate", terrainArgs()), false));
            ui.note(Lang.t("ui.terrain_note"));
        }
        if (ui.section("t_sculpt", Lang.t("ui.tsculpt"))) {
            terrainSculpt();
        }
        if (ui.section("t_brush", Lang.t("ui.terrain_brush"))) {
            Button[] quick = TERRAIN_BRUSHES.stream().map(a -> new Button(null, name(a), () -> {
                s.brushAction = a;
                s.brushExtra = "";
                tool(Tool.BRUSH);
            }, s.tool == Tool.BRUSH && s.brushAction.equals(a))).toArray(Button[]::new);
            ui.buttons(quick);
            brush(TERRAIN_BRUSHES);
        }
        if (ui.section("t_erode", Lang.t("ui.terrain_erosion"))) {
            pick("er_type", Lang.t("editor.kind"), "hydraulic", "hydraulic", "thermal", "both");
            num("er_passes", Lang.t("ui.passes"), 3, 1, 1, 20);
            num("er_strength", Lang.t("editor.strength"), 0.5, 0.05, 0.05, 1);
            ui.buttons(p(Lang.t("editor.apply"), () -> act("terrain_erode", erosion())),
                    new Button(Icon.BRUSH, Lang.t("editor.use_as_brush"), () -> brushWith("terrain_erode", erosion()), false));
            num("tr_step", Lang.t("ui.terrace_step"), 5, 1, 2, 64);
            num("tr_soft", Lang.t("ui.terrace_soft"), 0.3, 0.05, 0, 1);
            ui.buttons(b(name("terrain_terrace"), () -> act("terrain_terrace", args().put("step", i("tr_step", 5)).put("soft", n("tr_soft", 0.3)))));
        }
        if (ui.section("t_path", Lang.t("ui.river_road"))) {
            ui.note(Lang.t("ui.river_road_note", s.pathPoints.size()));
            num("rv_width", Lang.t("editor.width"), 6, 1, 1, 64);
            num("rv_depth", Lang.t("editor.depth"), 4, 1, 1, 48);
            num("rv_bank", Lang.t("ui.bank"), 8, 1, 0, 64);
            ui.checks(box("rv_water", Lang.t("ui.fill_water"), true));
            ui.buttons(toolButton(Tool.PATH),
                    new Button(Icon.FLUID, Lang.t("ui.make_river"), () -> alongPath("terrain_river", args().put("depth", i("rv_depth", 4))
                            .put("water", flag("rv_water", true))), false),
                    new Button(Icon.PATH, Lang.t("ui.make_road"), () -> alongPath("terrain_road", args().put("pattern", s.pattern)), false),
                    b(Lang.t("editor.clear_points"), s.pathPoints::clear));
        }
        if (ui.section("t_layers", Lang.t("ui.layers"))) {
            blocks("ly_surface", Lang.t("ui.layer_surface"), "minecraft:grass_block");
            blocks("ly_under", Lang.t("ui.layer_under"), "minecraft:dirt");
            num("ly_depth", Lang.t("ui.layer_depth"), 3, 1, 1, 32);
            blocks("ly_rock", Lang.t("ui.layer_rock"), "70%minecraft:stone,30%minecraft:andesite");
            num("ly_slope", Lang.t("ui.layer_slope"), 50, 1, 0, 90);
            ui.checks(box("ly_snow", Lang.t("ui.layer_snow"), false), box("ly_beach", Lang.t("ui.layer_beach"), false));
            if (flag("ly_snow", false)) {
                num("ly_snow_y", Lang.t("ui.layer_snow_y"), 120, 1, -64, 320);
                blocks("ly_snow_b", Lang.t("ui.layer_snow_block"), "minecraft:snow_block");
            }
            if (flag("ly_beach", false)) {
                num("ly_beach_y", Lang.t("ui.layer_beach_y"), 64, 1, -64, 320);
                blocks("ly_beach_b", Lang.t("ui.layer_beach_block"), "minecraft:sand");
            }
            ui.buttons(new Button(Icon.CHECK, Lang.t("ui.layers_apply"), () -> act("terrain_layers", layers(args())), false, true),
                    new Button(Icon.BRUSH, Lang.t("editor.use_as_brush"), () -> brushWith("terrain_layers", layers(args())), false),
                    p(Lang.t("worldedit.naturalize"), () -> act("naturalize", args().put("mask", s.mask))),
                    p(Lang.t("worldedit.overlay"), () -> act("overlay", args().put("pattern", s.pattern).put("mask", s.mask))));
        }
        if (ui.section("t_slope", Lang.t("ui.slope_flatten"))) {
            slopes();
        }
        if (ui.section("t_caves", Lang.t("ui.caves"))) {
            num("cv_size", Lang.t("editor.size"), 24, 1, 6, 128);
            num("cv_density", Lang.t("ui.density"), 0.4, 0.05, 0.05, 1);
            num("cv_cover", Lang.t("ui.cave_cover"), 6, 1, 0, 64);
            num("cv_seed", Lang.t("ui.seed"), 1, 1, 0, 999999);
            ui.buttons(p(Lang.t("ui.make_caves"), () -> act("terrain_caves", args().put("size", n("cv_size", 24)).put("density", n("cv_density", 0.4))
                    .put("cover", i("cv_cover", 6)).put("seed", i("cv_seed", 1)).put("mask", s.mask))));
        }
        if (ui.section("t_nature", Lang.t("ui.nature"))) {
            ui.select("we_tree", Lang.t("editor.tree_type"), f("we_tree", "tree"), TREES, v -> name("tree_" + v), v -> fields.put("we_tree", v));
            num("we_density", Lang.t("editor.density"), 5, 1, 1, 100);
            ui.buttons(p(Lang.t("worldedit.create_forest"), () -> act("forest", args().put("type", f("we_tree", "tree")).put("density", i("we_density", 5)))),
                    p(Lang.t("worldedit.create_flora"), () -> act("flora", args().put("density", i("we_density", 5)))),
                    p(Lang.t("worldedit.green"), () -> act("green", args().put("mask", s.mask))),
                    p(Lang.t("worldedit.snow"), () -> act("snow", args().put("mask", s.mask))),
                    p(Lang.t("worldedit.thaw"), () -> act("thaw", args().put("mask", s.mask))),
                    b(name("snow_smooth"), () -> act("snow_smooth", args())),
                    p(Lang.t("editor.create_rock_at_aim"), () -> act("rock", args().pos(aim()).put("radius", s.brushRadius).put("pattern", s.pattern))));
        }
        if (ui.section("t_regen", Lang.t("ui.regen"))) {
            regen();
        }
        if (ui.section("t_map", Lang.t("ui.heightmap"))) {
            text("hm_image", Lang.t("ui.image"), "", Lang.t("editor.heightmap_png_name"));
            text("hm_base", Lang.t("editor.base_y"), "", "");
            num("hm_scale", Lang.t("editor.height"), 32, 1, 1, 384);
            ui.select("hm_mode", Lang.t("editor.mode"), f("hm_mode", "set"), List.of("set", "add", "max"), v -> Lang.t("ui.tmode_" + v),
                    v -> fields.put("hm_mode", v));
            ui.buttons(p(Lang.t("terrain.apply_heightmap"), () -> {
                ActionArgs a = args().put("image", f("hm_image", "")).put("scale", n("hm_scale", 32)).put("mode", f("hm_mode", "set"));
                if (!f("hm_base", "").isBlank()) {
                    a.put("base", f("hm_base", ""));
                }
                act("heightmap_image", a);
            }), b(Lang.t("editor.list_heightmaps"), () -> act("heightmap_list", args())));
            rows("heightmaps", 120, r -> r.get("name"), null, (r, n) -> fields.put("hm_image", r.get("name")));
        }
    }

    private ActionArgs erosion() {
        return args().put("type", f("er_type", "hydraulic")).put("passes", i("er_passes", 3)).put("amount", n("er_strength", 0.5));
    }

    private void alongPath(String action, ActionArgs a) {
        if (s.pathPoints.size() < 2) {
            s.notify(Lang.t("ui.need_path"));
            return;
        }
        act(action, a.put("points", ActionArgs.formatPoints(s.pathPoints)).put("type", s.pathType.name().toLowerCase(Locale.ROOT))
                .put("width", i("rv_width", 6)).put("bank", i("rv_bank", 8)));
    }

    private void slopes() {
        ui.buttons(p(Lang.t("editor.slope_pos1_pos2"), () -> {
            if (s.pos1 == null || s.pos2 == null) {
                s.notify(Lang.t("editor.pos1_and_pos2_are_required"));
                return;
            }
            act("height_slope", args().put("x1", s.pos1.x()).put("y1", s.pos1.y()).put("z1", s.pos1.z())
                    .put("x2", s.pos2.x()).put("y2", s.pos2.y()).put("z2", s.pos2.z()));
        }), p(Lang.t("editor.plane_slope_3_points"), () -> {
            if (s.controlPoints.size() < 3) {
                s.notify(Lang.t("editor.place_3_points_with_the_control"));
                return;
            }
            act("height_plane", args().put("points", ActionArgs.formatPoints(s.controlPoints.subList(0, 3))));
        }));
        num("flat_h", Lang.t("editor.height"), mc.player.getBlockY(), 1, -64, 320);
        pick("flat_dir", Lang.t("editor.direction"), "both", "both", "up", "down");
        ui.buttons(p(Lang.t("terrain.flatten"), () -> act("height_flatten", args().put("height", i("flat_h", mc.player.getBlockY()))
                .put("direction", f("flat_dir", "both")))), p(Lang.t("terrain.smooth_terrain"), () -> act("height_smooth", args().put("kernel", 2).put("passes", 2))));
    }

    // ------------------------------------------------------------------------- create

    private void create() {
        if (ui.section("shape", Lang.t("editor.shape"))) {
            ui.select("type", Lang.t("editor.kind"), s.shapeType.name(), Arrays.stream(ShapeType.values()).map(Enum::name).toList(),
                    v -> Lang.render(ShapeType.valueOf(v).label()), v -> s.shapeType = ShapeType.valueOf(v));
            boolean across = Boolean.parseBoolean(Options.raw("shape.diameter", "false")), linked = Boolean.parseBoolean(Options.raw("shape.linked", "false"));
            ui.vector("r", Lang.t(across ? "shape.diameter" : "editor.radius_2"), across ? new double[] { s.rx * 2 + 1, s.ry * 2 + 1, s.rz * 2 + 1 } : new double[] { s.rx, s.ry, s.rz },
                    1, across ? 1 : 0, across ? 513 : 256, (axis, typed) -> {
                boolean all = linked || mc.hasShiftDown();
                double v = across ? (typed - 1) / 2 : typed;
                s.rx = axis == 0 || all ? v : s.rx;
                s.ry = axis == 1 || all ? v : s.ry;
                s.rz = axis == 2 || all ? v : s.rz;
            });
            ui.vector("rot", Lang.t("ui.rotation"), new double[] { s.pitch, s.yaw, s.roll }, 5, -360, 360, (axis, v) -> {
                s.pitch = axis == 0 ? v : s.pitch;
                s.yaw = axis == 1 ? v : s.yaw;
                s.roll = axis == 2 ? v : s.roll;
            });
            ui.number("param", Lang.t("editor.parameter"), s.param, 0.1, -100, 100, v -> s.param = v);
            ui.number("thick", Lang.t("editor.thickness_0_solid"), s.thickness, 1, 0, 64, v -> s.thickness = (int) v);
            ui.checks(new Check(Lang.t("shape.linked"), linked, v -> Options.set("shape.linked", v.toString())),
                    new Check(Lang.t("shape.diameter"), across, v -> Options.set("shape.diameter", v.toString())),
                    new Check(Lang.t("editor.hollow"), s.thickness > 0, v -> s.thickness = v ? 1 : 0));
            options("shape");
            ui.buttons(toolButton(Tool.SHAPE), p(Lang.t("editor.create_at_selection_center"), () -> {
                Vec3 c = centre();
                if (c == null) {
                    s.notify(Lang.t("editor.there_is_no_selection"));
                } else {
                    act("shape", BuilderInput.shapeArgs(s, new BlockPos((int) Math.floor(c.x - 0.25), (int) Math.floor(c.y - 0.25), (int) Math.floor(c.z - 0.25))));
                }
            }), p(Lang.t("editor.carve_shape"), () -> act("shape", BuilderInput.shapeArgs(s, aim()).put("mode", "remove"))));
            ui.note(Lang.t("editor.parameter_supersphere_supercylinder_exponent_tube_inner").replaceAll("§.", ""));
        }
        if (ui.section("features", Lang.t("ui.features"))) {
            features();
        }
        if (ui.section("path", Lang.t("editor.path"))) {
            ui.select("curve", Lang.t("ui.curve"), s.pathType.name(), Arrays.stream(PathType.values()).map(Enum::name).toList(),
                    v -> name(v.toLowerCase(Locale.ROOT)), v -> s.pathType = PathType.valueOf(v));
            ui.number("p_r", Lang.t("editor.start_width"), s.pathRadius, 0.5, 0, 64, v -> s.pathRadius = v);
            ui.number("p_re", Lang.t("editor.end_width_1_same"), s.pathRadiusEnd, 0.5, -1, 64, v -> s.pathRadiusEnd = v);
            ui.select("ease", Lang.t("editor.easing"), s.pathEasing, List.of("linear", "ease_in", "ease_out", "ease_in_out"), EditorPanels::name,
                    v -> s.pathEasing = v);
            ui.number("sag", Lang.t("editor.sag_catenary"), s.pathSag, 0.5, 0, 100, v -> s.pathSag = v);
            ui.checks(new Check(Lang.t("editor.closed_path"), s.pathLoop, v -> s.pathLoop = v),
                    new Check(Lang.t("editor.extend_to_ground"), s.pathGround, v -> s.pathGround = v),
                    new Check(Lang.t("editor.reverse"), s.pathInvert, v -> s.pathInvert = v));
            options("path");
            if (s.tool == Tool.PATH && s.node >= 0 && s.node < s.pathPoints.size()) {
                double[] node = s.pathPoints.get(s.node);
                node(node, s.pathPoints);
                ui.checks(new Check(Lang.t("optn.node_radius", s.node + 1), s.nodeRadius.containsKey(node), on -> {
                    if (on) {
                        s.nodeRadius.put(node, s.pathRadius);
                    } else {
                        s.nodeRadius.remove(node);
                    }
                }));
                if (s.nodeRadius.containsKey(node)) {
                    ui.number("node_r", Lang.t("editor.radius_2"), s.nodeRadius.get(node), 0.5, 0, 16, v -> s.nodeRadius.put(node, v));
                }
                ui.text("node_b", Lang.t("optn.node_blocks", s.node + 1), s.nodeBlocks.getOrDefault(node, ""), s.pattern, v -> s.nodeBlocks.put(node, v));
            }
            ui.text("stairs", Lang.t("ui.stairs"), s.pathStairs, Lang.t("editor.stair_block_e_g_stone_brick"), v -> s.pathStairs = v);
            ui.text("slab", Lang.t("ui.slab"), s.pathSlab, Lang.t("editor.slab_optional"), v -> s.pathSlab = v);
            ui.buttons(toolButton(Tool.PATH), b(Lang.t("editor.create"), () -> BuilderInput.submitPath(s)), b(Lang.t("key.paste_copy"), () -> BuilderInput.submitPath(s, true)), b(Lang.t("editor.clear_points"), s.pathPoints::clear));
        }
        if (ui.section("points", Lang.t("tool.control_point_shape"))) {
            ui.select("pkind", Lang.t("editor.kind"), s.pointKind.name(), Arrays.stream(PointShapes.Kind.values()).map(Enum::name).toList(),
                    v -> name(v.toLowerCase(Locale.ROOT)), v -> s.pointKind = PointShapes.Kind.valueOf(v));
            ui.number("pparam", Lang.t("editor.radius_thickness"), s.pointParam, 0.5, 0, 64, v -> s.pointParam = v);
            options("points");
            boolean chosen = s.tool == Tool.POINTS && s.node >= 0 && s.node < s.controlPoints.size();
            if (chosen) {
                node(s.controlPoints.get(s.node), s.controlPoints);
            }
            ui.number("prow", Lang.t(chosen ? "optn.point_row" : "optn.next_row"), chosen ? s.pointRows.getOrDefault(s.controlPoints.get(s.node), 0) : s.pointRow, 1, 0, 63, v -> {
                s.pointRow = (int) v;
                if (chosen) {
                    s.pointRows.put(s.controlPoints.get(s.node), (int) v);
                }
            });
            ui.buttons(toolButton(Tool.POINTS), b(Lang.t("editor.create"), () -> BuilderInput.submitPoints(s)), b(Lang.t("key.paste_copy"), () -> BuilderInput.submitPoints(s, true)),
                    b(Lang.t("editor.clear_points"), s.controlPoints::clear));
        }
        if (ui.section("text3d", Lang.t("editor.3d_text"))) {
            ui.buttons(toolButton(Tool.TEXT));
            ui.note(Lang.t("ui.hint_text"));
        }
        if (ui.section("expression", Lang.t("ui.expression"))) {
            String def = "(0.75-sqrt(x^2+y^2))^2+z^2 < 0.25^2";
            text("we_expr", "", def, Lang.t("editor.expression_x_y_z"));
            pick("we_space", Lang.t("editor.coordinates"), "unit", "unit", "center", "raw");
            ui.checks(box("we_hollow", Lang.t("editor.hollow"), false));
            ui.buttons(p(Lang.t("editor.generate_by_expression"), () -> act("generate", args().put("expression", f("we_expr", def))
                    .put("space", f("we_space", "unit")).put("hollow", flag("we_hollow", false)).put("pattern", s.pattern).put("mask", s.mask))),
                    p(Lang.t("editor.deform_by_expression"), () -> act("deform", args().put("expression", f("we_expr", def))
                            .put("space", f("we_space", "unit")).put("mask", s.mask))),
                    b(name("generate_biome"), () -> act("generate_biome", args().put("expression", f("we_expr", def))
                            .put("space", f("we_space", "unit")).put("biome", f("biome", "minecraft:plains")))),
                    b(Lang.t("ui.calculate"), () -> act("calculate", args().put("expression", f("we_expr", def)))));
        }
        if (ui.section("near_create", Lang.t("editor.around_me"))) {
            num("we_r", Lang.t("editor.radius"), 10, 1, 1, 128);
            num("we_h", Lang.t("editor.height_depth"), 5, 1, 1, 256);
            ui.buttons(p(Lang.t("shape.cylinder"), () -> act("cylinder", near().put("pattern", s.pattern).put("rx", i("we_r", 10)).put("height", i("we_h", 5))
                            .put("hollow", flag("we_hollow", false)).put("mask", s.mask))),
                    p(Lang.t("shape.pyramid"), () -> act("pyramid", near().put("pattern", s.pattern).put("size", i("we_r", 10))
                            .put("hollow", flag("we_hollow", false)).put("mask", s.mask))),
                    b(name("cone"), () -> act("cone", near().put("pattern", s.pattern).put("rx", i("we_r", 10)).put("rz", i("we_r", 10))
                            .put("height", i("we_h", 5)).put("hollow", flag("we_hollow", false)).put("mask", s.mask))),
                    p(Lang.t("worldedit.fill_hole"), () -> act("fill_hole", near().put("pattern", s.pattern).put("depth", i("we_h", 5)))),
                    p(Lang.t("editor.fill_all_the_way_down"), () -> act("fill_hole", near().put("pattern", s.pattern).put("recursive", true))),
                    p(Lang.t("editor.drain_water"), () -> act("drain_near", near())),
                    p(Lang.t("editor.level_water"), () -> act("fix_fluid", near().put("fluid", "water"))),
                    p(Lang.t("editor.level_lava"), () -> act("fix_fluid", near().put("fluid", "lava"))),
                    p(Lang.t("ui.remove_above"), () -> act("set", around(i("we_h", 5) - 1, 0).put("pattern", "minecraft:air"))),
                    p(Lang.t("ui.remove_below"), () -> act("set", around(0, i("we_h", 5) - 1).put("pattern", "minecraft:air"))),
                    p(Lang.t("ui.replace_near"), () -> act("replace", around(i("we_r", 10), i("we_r", 10)).put("from", s.mask.isBlank() ? "#existing" : s.mask)
                            .put("to", s.pattern))),
                    p(Lang.t("ui.remove_near"), () -> {
                        if (s.mask.isBlank()) {
                            s.notify(Lang.t("editor.enter_the_block_to_replace_in"));
                        } else {
                            act("replace", around(i("we_r", 10), i("we_r", 10)).put("from", s.mask).put("to", "minecraft:air"));
                        }
                    }),
                    p(Lang.t("ui.extinguish"), () -> act("replace", around(i("we_r", 10), i("we_r", 10)).put("from", "fire,soul_fire")
                            .put("to", "minecraft:air"))));
        }
    }

    /** Place of the chosen point. The array stays the same: its own radius and blocks hang on it. */
    private void node(double[] p, List<double[]> all) {
        ui.vector("node_at", Lang.t("ui.position"), p, 1, -3e7, 3e7, (axis, v) -> p[axis] = v);
        ui.buttons(new Button(Icon.DELETE, Lang.t("ui.remove_point", s.node + 1), () -> {
            all.remove(p);
            s.node = -1;
        }, false));
    }

    /** A box around the player. */
    private ActionArgs around(int up, int down) {
        var p = mc.player.blockPosition();
        int r = i("we_r", 10);
        return args().put("area", (p.getX() - r) + "," + (p.getY() - down) + "," + (p.getZ() - r) + "," + (p.getX() + r) + "," + (p.getY() + up) + ","
                + (p.getZ() + r));
    }

    // ------------------------------------------------------------------------ library

    private static boolean isSchematic(String name) {
        return name.endsWith(".schem") || name.endsWith(".nbt") || name.endsWith(".schematic");
    }

    /** Short coordinates of an entity. */
    private static String pos(Map<String, String> r) {
        return Arrays.stream(r.getOrDefault("pos", "").split(",")).map(v -> Ui.format(Math.round(Ui.parse(v, 0) * 100) / 100.0)).reduce((a, b) -> a + " " + b).orElse("");
    }

    private ActionArgs fileArgs(String format) {
        return args().put("name", f("bp_name", "").replaceFirst("\\.(schem|nbt|schematic)$", "")).put("format", format).put("overwrite", flag("bp_over", false));
    }

    private AssetPanel assets;

    private void library() {
        if (assets == null) {
            assets = new AssetPanel(ui);
        }
        if (ui.section("assets", Lang.t("asset.title"))) {
            assets.library();
        }
        if (ui.section("asset_chosen", Lang.t("asset.chosen"))) {
            assets.details();
        }
        if (ui.section("asset_make", Lang.t("asset.make"))) {
            assets.create();
        }
        if (ui.section("asset_cats", Lang.t("asset.categories"))) {
            assets.categories();
        }
        if (ui.section("asset_folders", Lang.t("asset.folders"))) {
            assets.folders();
        }
        if (ui.section("clip_history", Lang.t("cliphist.title"))) {
            clipHistory();
        }
        if (ui.section("files", Lang.t("files.server"))) {
            serverFiles();
        }
        if (ui.section("snapshots", Lang.t("ui.snapshots"))) {
            snapshots();
        }
        if (ui.section("displays", Lang.t("editor.display"))) {
            displays();
        }
        if (ui.section("markers", Lang.t("tool.marker"))) {
            ui.text("mname", Lang.t("editor.name"), s.markerName, "", v -> s.markerName = v);
            ui.text("mdata", Lang.t("ui.data"), s.markerData, Lang.t("editor.data_free_text_json"), v -> s.markerData = v);
            ui.buttons(toolButton(Tool.MARKER), b(Lang.t("editor.list"), () -> act("marker_list", args())), Button.of(Lang.t("editor.refresh"), () -> act("marker_list", args())));
            ui.list("markers", s.listing("markers"), Ui.ROW, 140, Lang.t("ui.empty"), r -> r.get("name") + "  " + pos(r), r -> r.get("uuid").equals(s.selectedMarker), null, (r, n) -> {
                s.selectedMarker = r.get("uuid");
                if (n == 2) {
                    String[] p = r.get("pos").split(",");
                    act("teleport", args().put("x", p[0]).put("y", p[1]).put("z", p[2]));
                }
            });
            s.listing("markers").stream().filter(r -> r.get("uuid").equals(s.selectedMarker)).findFirst().ifPresent(r -> EntityPanels.marker(ui, s, r, () -> s.selectedMarker = ""));
        }
        if (ui.section("scripts", Lang.t("editor.script"))) {
            scripts();
        }
    }

    private void load() {
        load(f("bp_name", ""), true);
    }

    /** Into the clipboard; with {@code place} the blocks then float where the mouse points. */
    private void load(String name, boolean place) {
        int id = s.action(isSchematic(name) ? "schematic_import" : "blueprint_load", args().put("name", name));
        if (place) {
            s.placeAfter = id;
            s.placeAt = aim();
        }
    }

    private void pick(Map<String, String> r) {
        fields.put("bp_name", r.get("name"));
        fields.put("bp_tags", r.getOrDefault("tags", ""));
        fields.put("bp_desc", r.getOrDefault("description", ""));
    }

    private boolean serverListed;

    /** Blueprints and schematics kept on the server: pick, paste, save, export. */
    private void serverFiles() {
        if (!serverListed) {
            serverListed = true;
            s.action("blueprint_list", args());
        }
        text("bp_filter", "", "", Lang.t("files.server_search"));
        String q = f("bp_filter", "").toLowerCase(Locale.ROOT).trim();
        List<Map<String, String>> rows = s.listing("blueprints").stream()
                .filter(r -> q.isEmpty() || (r.get("name") + " " + r.getOrDefault("tags", "") + " " + r.getOrDefault("description", "") + " "
                        + r.getOrDefault("format", "")).toLowerCase(Locale.ROOT).contains(q)).toList();
        ui.list("blueprints", rows, 44, Math.max(200, Math.min(420, ui.heightLeft() - 260)), Lang.t("files.server_empty"),
                r -> r.get("name") + "   " + r.getOrDefault("size", "") + "   " + r.getOrDefault("format", "") + (r.getOrDefault("author", "").isEmpty() ? "" : "   " + r.get("author")),
                r -> f("bp_name", "").equals(r.get("name")),
                (r, x, y) -> {
                    if (!BlueprintThumb.has(r)) {
                        return 0;
                    }
                    if (ui.visible(x, y, 40, 44)) {
                        var pose = ui.graphics().pose();
                        pose.pushMatrix();
                        pose.translate(x - 4, y + 2);
                        pose.scale(2.5f, 2.5f);
                        BlueprintThumb.draw(ui.graphics(), r, 0, 0);
                        pose.popMatrix();
                    }
                    return 44;
                }, (r, n) -> {
                    pick(r);
                    if (n == 2) {
                        load();
                    }
                }, r -> {
                    String name = r.get("name");
                    return List.of(Ui.Item.of(Lang.t("files.paste_here"), () -> {
                                pick(r);
                                load(name, true);
                            }), Ui.Item.of(Lang.t("files.to_clipboard"), () -> {
                                pick(r);
                                load(name, false);
                            }), Ui.Item.LINE,
                            Ui.Item.of(Lang.t("files.to_pc", "schem"), () -> {
                                load(name, false);
                                LocalFiles.save("schem", false);
                            }), Ui.Item.of(Lang.t("files.to_library"), () -> {
                                load(name, false);
                                saveToLibrary(name);
                            }), Ui.Item.LINE,
                            Ui.Item.of(Lang.t("editor.delete"), () -> act(isSchematic(name) ? "schematic_delete" : "blueprint_delete", args().put("name", name))));
                });
        ui.note(Lang.t("files.server_hint"));
        ui.buttons(new Button(Icon.PASTE, Lang.t("files.paste_here"), this::load, false, false),
                new Button(Icon.COPY, Lang.t("files.to_clipboard"), () -> load(f("bp_name", ""), false), false),
                new Button(Icon.REFRESH, Lang.t("editor.refresh"), () -> act("blueprint_list", args()), false),
                new Button(Icon.DELETE, Lang.t("editor.delete"), () -> act(isSchematic(f("bp_name", "")) ? "schematic_delete" : "blueprint_delete",
                        args().put("name", f("bp_name", ""))), false));
        ui.note(Lang.t("files.save_clipboard_as"));
        text("bp_name", Lang.t("editor.name"), "", "");
        text("bp_tags", Lang.t("ui.tags"), "", Lang.t("editor.tags_comma"));
        text("bp_desc", Lang.t("editor.description"), "", "");
        ui.checks(box("bp_over", Lang.t("editor.overwrite"), false));
        ui.buttons(new Button(Icon.UPLOAD, Lang.t("files.save_blueprint"), () -> act("blueprint_save", args().put("name", f("bp_name", "")).put("tags", f("bp_tags", ""))
                        .put("description", f("bp_desc", "")).put("overwrite", flag("bp_over", false))), false),
                b(Lang.t("editor.edit_tags"), () -> act("blueprint_tag", args().put("name", f("bp_name", "")).put("tags", f("bp_tags", "")).put("description", f("bp_desc", "")))),
                b(Lang.t("editor.export_schem"), () -> act("schematic_export", fileArgs("schem"))), b(Lang.t("editor.export_nbt"), () -> act("schematic_export", fileArgs("nbt"))));
        ui.note(Lang.t("files.clipboard_to_pc"));
        ui.buttons(b(Lang.t("files.save_as", "schem"), () -> LocalFiles.save("schem", false)), b(Lang.t("files.save_as", "nbt"), () -> LocalFiles.save("nbt", false)),
                b(Lang.t("files.save_as", "lbp"), () -> LocalFiles.save("lbp", false)), b(Lang.t("files.csv"), () -> LocalFiles.save("csv", true)),
                new Button(Icon.FOLDER, Lang.t("files.open"), LocalFiles::chooseSchematic, false));
    }

    /** The clipboard as a new asset of the library. */
    private void saveToLibrary(String name) {
        List<String> cats = dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.categories();
        String base = name.replaceFirst("\\.[A-Za-z]+$", "");
        dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.create(cats.isEmpty() ? "" : cats.getFirst(), base, false, p -> s.notify(Lang.t("asset.imported", p.getFileName())));
    }

    private Object historyFor;

    /** Earlier clipboards, kept by the server: paste one again. */
    private void clipHistory() {
        if (historyFor != s.clipboard) {
            historyFor = s.clipboard;
            s.action("clipboard_history", args());
        }
        List<Map<String, String>> rows = s.listing("clip_history");
        java.time.format.DateTimeFormatter hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm");
        ui.list("clip_history", rows, Ui.ROW, 220, Lang.t("cliphist.empty"), r -> {
            String what = Lang.t("cliphist.a_" + r.get("action"));
            if (what.startsWith("cliphist.")) {
                what = Lang.option(r.get("action"));
            }
            String when = hm.format(java.time.Instant.ofEpochMilli(Long.parseLong(r.getOrDefault("time", "0"))).atZone(java.time.ZoneId.systemDefault()));
            return (Boolean.parseBoolean(r.get("current")) ? "● " : "   ") + when + "  " + what + (r.get("name").isEmpty() ? "" : " " + r.get("name"))
                    + "   " + r.get("size") + "   " + Lang.t("cliphist.blocks", r.get("blocks"));
        }, r -> Boolean.parseBoolean(r.get("current")), null, (r, n) -> {
            if (n == 2) {
                restoreClip(r, true);
            }
        }, r -> List.of(Ui.Item.of(Lang.t("files.paste_here"), () -> restoreClip(r, true)), Ui.Item.of(Lang.t("cliphist.make_current"), () -> restoreClip(r, false)),
                Ui.Item.LINE, Ui.Item.of(Lang.t("files.to_pc", "schem"), () -> {
                    restoreClip(r, false);
                    LocalFiles.save("schem", false);
                }), Ui.Item.of(Lang.t("files.to_library"), () -> {
                    restoreClip(r, false);
                    saveToLibrary(r.get("name").isEmpty() ? Lang.t("cliphist.title") : r.get("name"));
                }), Ui.Item.LINE, Ui.Item.of(Lang.t("cliphist.forget"), () -> act("clipboard_forget", args().put("index", r.get("index"))))));
        ui.note(Lang.t("cliphist.note"));
    }

    private void restoreClip(Map<String, String> r, boolean place) {
        int id = s.action("clipboard_restore", args().put("index", r.get("index")));
        if (place) {
            s.placeAfter = id;
            s.placeAt = aim();
        }
    }

    private void displays() {
        ui.text("dextra", Lang.t("ui.properties"), s.displayExtra, Lang.t("editor.properties_scale_1_1_1_translation"), v -> s.displayExtra = v);
        ui.buttons(toolButton(Tool.DISPLAY), b(Lang.t("editor.refresh_list"), () -> act("display_list", args())));
        ui.list("displays", s.listing("displays"), Ui.ROW, 160, Lang.t("ui.empty"), r -> name(r.get("type")) + "  " + r.get("content") + "  " + pos(r),
                r -> r.get("uuid").equals(s.selectedDisplay), null, (r, n) -> {
                    s.selectedDisplay = r.get("uuid");
                    if (n == 2) {
                        String[] p = r.get("pos").split(",");
                        act("teleport", args().put("x", p[0]).put("y", p[1]).put("z", p[2]));
                    }
                });
        Map<String, String> r = EntityPanels.chosen(s);
        if (r != null) {
            EntityPanels.edit(ui, s, r, () -> { });
        }
    }

    private void scripts() {
        text("script_name", Lang.t("editor.name"), "", "");
        text("script_params", Lang.t("editor.parameter"), "", Lang.t("editor.parameters_p_name_value"));
        ui.code("script_src", f("script_src", ""), "params = { height = 5 }\nfunction block(x, y, z, current, p)\n  if y < p.height then\n"
                + "    return \"minecraft:stone\"\n  end\nend", 260, s.scriptError, v -> {
            s.scriptError = 0;
            fields.put("script_src", v);
        });
        ui.buttons(b(Lang.t("editor.upload"), () -> act("script_upload", args().put("name", f("script_name", "")).put("source", f("script_src", "")))),
                b(Lang.t("editor.run_on_selection"), () -> act("script_run", ClientState.parseExtra(args().put("script", f("script_name", "")).put("mask", s.mask),
                        f("script_params", "")))),
                b(Lang.t("editor.use_as_brush"), () -> {
                    s.brushAction = "script_run";
                    s.brushScript = f("script_name", "");
                    s.brushExtra = f("script_params", "");
                    tool(Tool.BRUSH);
                }), b(Lang.t("editor.list"), () -> act("script_list", args())),
                new Button(Icon.DELETE, Lang.t("editor.delete"), () -> act("script_delete", args().put("name", f("script_name", ""))), false));
        ui.list("scripts", s.listing("scripts"), Ui.ROW, 140, Lang.t("ui.empty"), r -> r.get("name") + "  " + r.getOrDefault("author", ""),
                r -> r.get("name").equals(f("script_name", "")), null, (r, n) -> {
                    fields.put("script_name", r.get("name"));
                    String src = r.getOrDefault("source", "");
                    fields.put("script_src", src.startsWith("-- author: ") ? src.substring(src.indexOf('\n') + 1) : src);
                });
    }

    // -------------------------------------------------------------------------- world

    private int time = -1;

    private void world() {
        Map<String, String> w = s.listing("world").isEmpty() ? Map.of() : s.listing("world").getFirst();
        if (ui.section("environment", Lang.t("ui.time_weather"))) {
            ui.buttons(Arrays.stream(new String[] { "sunrise", "day", "noon", "sunset", "night", "midnight" })
                    .map(t -> b(Lang.t("editor." + t), () -> act("world_time", args().put("time", t)))).toArray(Button[]::new));
            ui.number("time", Lang.t("ui.time"), time >= 0 ? time : mc.level.getOverworldClockTime() % 24000, 100, 0, 23999, v -> time = (int) v);
            if (time >= 0 && !ui.busy()) { // once it is let go
                act("world_time", args().put("time", time));
                time = -1;
            }
            ui.buttons(Arrays.stream(new String[] { "clear", "rain", "thunder" })
                    .map(t -> b(Lang.t("world." + t), () -> act("world_weather", args().put("weather", t)))).toArray(Button[]::new));
            ui.checks(rule(w, "time_frozen", Lang.t("ui.lock_time"), v -> act("world_time", args().put("freeze", v)), "false"),
                    rule(w, "weather_frozen", Lang.t("ui.lock_weather"), v -> act("world_weather", args().put("freeze", v)), "false"));
        }
        if (ui.section("rules", Lang.t("world.world_settings"))) {
            ui.checks(worldRule(w, "block_drops", Lang.t("editor.block_drops")), worldRule(w, "fire_tick", Lang.t("editor.fire_spread")),
                    worldRule(w, "mob_spawning", Lang.t("editor.mob_spawning")), worldRule(w, "block_gravity", Lang.t("editor.block_gravity")),
                    worldRule(w, "trample_farmland", Lang.t("editor.crop_trampling")),
                    rule(w, "invulnerable", Lang.t("ui.god_mode"), v -> act("invulnerable", args().put("value", v)), "false"));
            text("rts", Lang.t("editor.random_tick"), w.getOrDefault("random_tick_speed", "3"), "");
            ui.buttons(b(Lang.t("editor.set_random_tick_speed"), () -> act("world_rule", args().put("rule", "random_tick_speed")
                    .put("value", f("rts", w.getOrDefault("random_tick_speed", "3"))))), b(Lang.t("editor.refresh_status"), () -> act("world_state", args())));
        }
        if (ui.section("navigate", Lang.t("ui.go"))) {
            num("nav_n", Lang.t("ui.distance"), 5, 1, 1, 384);
            ui.buttons(go("up"), go("ascend"), go("descend"), go("ceil"), go("thru"), go("jumpto"), go("unstuck"));
        }
        if (ui.section("info", Lang.t("ui.info"))) {
            text("item_q", Lang.t("ui.find_item"), "", "");
            ui.buttons(new Button(Icon.SEARCH, Lang.t("editor.search"), () -> act("search_item", args().put("query", f("item_q", ""))), false),
                    b(Lang.t("ui.chunk_info"), () -> act("chunk_info", args())), b(Lang.t("ui.chunk_list"), () -> act("chunk_info", args().put("list", true))),
                    b(Lang.t("ui.biome_here"), () -> act("biome_info", args().put("here", true))));
            text("limit", Lang.t("ui.edit_limit"), "", Lang.t("ui.server_default"));
            ui.buttons(b(Lang.t("editor.apply"), () -> act("edit_limit", f("limit", "").isBlank() ? args() : args().put("max", f("limit", "")))));
        }
        if (ui.section("camera", Lang.t("editor.camera"))) {
            camera();
        }
        if (ui.section("annotations", Lang.t("tool.annotation"))) {
            ui.buttons(toolButton(Tool.ANNOTATE), b(Lang.t("editor.list_annotations"), () -> act("annotation_list", args())),
                    new Button(Icon.DELETE, Lang.t("editor.delete_this_worlds"), () -> act("annotation_clear", args()), false));
            s.listing("annotations").stream().filter(r -> selectedRow.equals(r.get("id"))).findFirst().ifPresent(r -> {
                if (r.getOrDefault("kind", "text").equals("text")) {
                    ui.text("an_edit", Lang.t("editor.text"), f("an_edit", r.get("text")), "", v -> fields.put("an_edit", v));
                }
                ui.buttons(b(Lang.t("editor.apply"), () -> act("annotation_edit", args().put("id", r.get("id")).put("text", f("an_edit", r.get("text"))))),
                        new Button(Icon.DELETE, Lang.t("editor.delete"), () -> act("annotation_remove", args().put("id", r.get("id"))), false));
            });
            rows("annotations", 130, r -> Lang.t("annotation.kind_" + r.getOrDefault("kind", "text")) + "  " + r.get("text") + "  (" + r.get("x") + " " + r.get("y") + " " + r.get("z") + ")  "
                    + r.get("author"), "id", (r, n) -> {
                selectedRow = r.get("id");
                fields.remove("an_edit");
                if (n == 2) {
                    act("teleport", args().put("x", Ui.parse(r.get("x"), 0) + 0.5).put("y", Ui.parse(r.get("y"), 0) + 1).put("z", Ui.parse(r.get("z"), 0) + 0.5));
                }
            });
        }
        if (ui.section("visual", Lang.t("editor.visualizers_and_aiming"))) {
            ui.checks(new Check(Lang.t("editor.block_light"), s.showLight, v -> s.showLight = v),
                    new Check(Lang.t("editor.collision_boxes"), s.showCollision, v -> s.showCollision = v),
                    new Check(Lang.t("editor.structure_voids_barriers"), s.showStructureVoid, v -> s.showStructureVoid = v),
                    new Check(Lang.t("editor.full_hitboxes"), s.fullCubeHitbox, v -> s.fullCubeHitbox = v),
                    new Check(Lang.t("editor.aim_at_fluids"), s.solidFluids, v -> s.solidFluids = v));
            ui.buttons(toolButton(Tool.RULER), toolButton(Tool.INSPECT), b(Lang.t("editor.diagnostics"), () -> act("diagnostics", args())));
        }
        if (ui.section("reference", Lang.t("ui.reference"))) {
            ui.text("rimg", Lang.t("ui.image"), s.refImage, Lang.t("editor.reference_image_config_linkbuilder_images"), v -> s.refImage = v);
            ui.number("rw", Lang.t("editor.width"), s.refWidth, 1, 1, 512, v -> s.refWidth = v);
            ui.number("ro", Lang.t("editor.opacity"), s.refOpacity, 0.05, 0.05, 1, v -> s.refOpacity = v);
            ui.vector("rp", Lang.t("ui.position"), new double[] { s.refX, s.refY, s.refZ }, 1, -3e7, 3e7, (axis, v) -> {
                s.refX = axis == 0 ? v : s.refX;
                s.refY = axis == 1 ? v : s.refY;
                s.refZ = axis == 2 ? v : s.refZ;
            });
            ui.checks(new Check(Lang.t("editor.show"), s.refVisible, v -> s.refVisible = v), new Check(Lang.t("editor.vertical"), s.refVertical, v -> s.refVertical = v),
                    new Check(Lang.t("reference.in_game"), s.refInGame, v -> s.refInGame = v), new Check(Lang.t("reference.smooth"), s.refSmooth, v -> s.refSmooth = v));
            picture();
            ui.buttons(b(Lang.t("files.choose"), () -> LocalFiles.choosePicture(v -> s.refImage = v)), b(Lang.t("editor.place_here"), () -> {
                var p = mc.player;
                s.refX = Math.floor(p.getX());
                s.refY = Math.floor(p.getY());
                s.refZ = Math.floor(p.getZ());
                s.refYaw = Math.round(p.getYRot() / 90f) * 90f;
                s.refVisible = true;
            }));
        }
        if (ui.section("entities", Lang.t("ui.entities"))) {
            num("we_r", Lang.t("editor.radius"), 10, 1, 1, 128);
            text("we_type", Lang.t("editor.entity_type"), "items", "items, arrows, boats, paintings, displays …");
            ui.checks(box("bu_animals", Lang.t("ui.animals"), false), box("bu_pets", Lang.t("ui.pets"), false), box("bu_npcs", Lang.t("ui.villagers"), false),
                    box("bu_golems", Lang.t("ui.golems"), false), box("bu_ambient", Lang.t("ui.ambient"), false), box("bu_named", Lang.t("ui.named"), false));
            ui.buttons(b(Lang.t("editor.remove_monsters"), () -> {
                ActionArgs a = near();
                for (String k : List.of("animals", "pets", "npcs", "golems", "ambient", "named")) {
                    a.put(k, flag("bu_" + k, false));
                }
                act("butcher", a);
            }),
                    b(Lang.t("worldedit.remove_entities"), () -> act("remove_entities", near().put("type", f("we_type", "items")))));
        }
    }

    /** The reference picture itself. */
    private void picture() {
        dev.seraphicness.linkbuilder.mod.render.ReferenceImage.prepare(s);
        int[][] px = dev.seraphicness.linkbuilder.mod.render.ReferenceImage.current();
        if (px == null || px.length == 0) {
            return;
        }
        int cell = Math.max(1, Math.min(ui.columnWidth() / px[0].length, 260 / px.length)), x = ui.cursorX(), y = ui.reserve(cell * px.length + 6);
        if (!ui.visible(x, y, cell * px[0].length, cell * px.length)) {
            return;
        }
        for (int row = 0; row < px.length; row++) {
            for (int c = 0; c < px[row].length; c++) {
                if (px[row][c] >>> 24 != 0) {
                    ui.rect(x + c * cell, y + row * cell, cell, cell, px[row][c]);
                }
            }
        }
    }

    private Button go(String to) {
        return b(Lang.t("ui.go_" + to), () -> act("navigate", args().put("to", to).put("distance", i("nav_n", 5))));
    }

    private Check rule(Map<String, String> w, String key, String label, java.util.function.Consumer<Boolean> set, String def) {
        return new Check(label, Boolean.parseBoolean(w.getOrDefault(key, def)), set);
    }

    private Check worldRule(Map<String, String> w, String rule, String label) {
        return rule(w, rule, label, v -> act("world_rule", args().put("rule", rule).put("value", v)), "true");
    }

    private void camera() {
        ui.buttons(new Button(null, Lang.t("editor.normal_camera"), CameraControl::reset, CameraControl.mode() == CameraControl.Mode.NORMAL),
                new Button(null, Lang.t("editor.orbit_camera"), this::orbit, CameraControl.mode() == CameraControl.Mode.ORBIT),
                new Button(null, Lang.t("editor.pin_here"), () -> CameraControl.pin(mc.player.getEyePosition()), CameraControl.mode() == CameraControl.Mode.PINNED));
        ui.buttons(b(Lang.t("editor.toggle_no_clip"), () -> act("noclip", args())),
                b(Lang.t("editor.go_to_aimed_block"), this::jump));
        Prefs prefs = Prefs.get();
        text("view_name", Lang.t("editor.view_name"), "", "");
        ui.buttons(b(Lang.t("editor.save_current_view"), () -> {
            var p = mc.player;
            String n = f("view_name", "").isBlank() ? "view" + (prefs.views.size() + 1) : f("view_name", "");
            prefs.views.put(n, new Prefs.View(n, p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), world(p.level()), false));
            prefs.save();
        }), new Button(Icon.DELETE, Lang.t("editor.delete_selected"), () -> {
            prefs.views.remove(selectedRow);
            prefs.save();
        }, false));
        ui.list("views", List.copyOf(prefs.views.values()), Ui.ROW, 130, Lang.t("ui.empty"),
                v -> (v.pinned() ? "● " : "") + v.name() + String.format("  %.1f %.1f %.1f  ", v.x(), v.y(), v.z()) + (v.world() == null ? "" : v.world().replace("minecraft:", "")),
                v -> v.name().equals(selectedRow), null, (v, n) -> {
                    selectedRow = v.name();
                    if (n == 2) {
                        go(v);
                    }
                }, v -> List.of(Ui.Item.of(Lang.t("view.go"), () -> go(v)), new Ui.Item(Lang.t("view.pin"), "", v.pinned(), () -> {
                    prefs.views.put(v.name(), new Prefs.View(v.name(), v.x(), v.y(), v.z(), v.yaw(), v.pitch(), v.world(), !v.pinned()));
                    prefs.save();
                }), Ui.Item.of(Lang.t("view.update"), () -> {
                    var p = mc.player;
                    prefs.views.put(v.name(), new Prefs.View(v.name(), p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), world(p.level()), v.pinned()));
                    prefs.save();
                }), Ui.Item.of(Lang.t("editor.delete"), () -> {
                    prefs.views.remove(v.name());
                    prefs.save();
                })));
        ui.note(Lang.t("view.note"));
    }

    private static String world(net.minecraft.world.level.Level l) {
        return l.dimension().identifier().toString();
    }

    void go(Prefs.View v) {
        ActionArgs a = args().put("x", v.x()).put("y", v.y()).put("z", v.z()).put("yaw", v.yaw()).put("pitch", v.pitch());
        act("teleport", v.world() == null ? a : a.put("world", v.world()));
    }

    // ----------------------------------------------------------------------- settings

    private String mcpError;

    private void mcp(Prefs.Theme t) {
        ui.checks(new Check(Lang.t("mcp.enable"), t.mcpEnabled, v -> {
            t.mcpEnabled = v;
            Prefs.get().save();
            mcpError = dev.seraphicness.linkbuilder.mod.mcp.McpServer.sync();
        }));
        ui.number("mcp_port", Lang.t("mcp.port"), t.mcpPort, 1, 1024, 65535, v -> {
            t.mcpPort = (int) v;
            Prefs.get().save();
            mcpError = dev.seraphicness.linkbuilder.mod.mcp.McpServer.sync();
        });
        boolean on = dev.seraphicness.linkbuilder.mod.mcp.McpServer.running();
        ui.note(mcpError != null ? Lang.t("mcp.error", mcpError) : on ? Lang.t("mcp.running", dev.seraphicness.linkbuilder.mod.mcp.McpServer.url()) : Lang.t("mcp.off"));
        if (t.mcpEnabled) {
            ui.buttons(b(Lang.t("mcp.copy_command"), () -> {
                mc.keyboardHandler.setClipboard(dev.seraphicness.linkbuilder.mod.mcp.McpServer.claudeCommand());
                s.notify(Lang.t("mcp.copied"));
            }), b(Lang.t("mcp.copy_json"), () -> {
                mc.keyboardHandler.setClipboard("{\"mcpServers\": {\"linkbuilder\": {\"type\": \"http\", \"url\": \"" + dev.seraphicness.linkbuilder.mod.mcp.McpServer.url()
                        + "\", \"headers\": {\"Authorization\": \"Bearer " + dev.seraphicness.linkbuilder.mod.mcp.McpServer.token() + "\"}}}}");
                s.notify(Lang.t("mcp.copied"));
            }));
            ui.buttons(b(Lang.t("mcp.new_token"), () -> {
                dev.seraphicness.linkbuilder.mod.mcp.McpServer.newToken();
                s.notify(Lang.t("mcp.token_changed"));
            }));
        }
        ui.note(Lang.t("mcp.note"));
    }

    private void settings() {
        Prefs p = Prefs.get();
        if (ui.section("distance", Lang.t("ui.view_distance"))) {
            if (s.viewMax > 0) {
                int now = p.theme.viewDistance;
                ui.checks(new Check(Lang.t("ui.view_own"), now > 0, v -> s.setViewDistance(v ? Math.clamp(mc.options.getEffectiveRenderDistance(), 2, s.viewMax) : 0)));
                if (now > 0) {
                    ui.number("vd", Lang.t("ui.chunks"), now, 1, 2, s.viewMax, v -> s.setViewDistance((int) v));
                    ui.buttons(java.util.stream.IntStream.of(16, 32, 48, 64, 96, 127).filter(d -> d <= s.viewMax)
                            .mapToObj(d -> new Button(null, Integer.toString(d), () -> s.setViewDistance(d), now == d)).toArray(Button[]::new));
                }
                ui.note(Lang.t("ui.view_note", mc.options.getEffectiveRenderDistance(), s.viewMax));
            } else {
                ui.note(Lang.t("ui.view_unavailable"));
            }
        }
        if (ui.section("mouse", Lang.t("ui.mouse"))) {
            Prefs.Theme t = p.theme;
            ui.checks(new Check(Lang.t("ui.swap_mouse"), t.swapMouse, v -> t.swapMouse = v), new Check(Lang.t("ui.invert_camera"), t.invertCamera, v -> t.invertCamera = v),
                    new Check(Lang.t("ui.arcball_centre"), t.arcballCentre, v -> t.arcballCentre = v), new Check(Lang.t("ui.key_presses"), t.keyPresses, v -> t.keyPresses = v),
                    new Check(Lang.t("ui.entity_nodes"), t.entityNodes, v -> t.entityNodes = v), new Check(Lang.t("ui.pick_hotbar"), t.pickHotbar, v -> t.pickHotbar = v),
                    new Check(Lang.t("ui.brush_preview"), t.brushPreview, v -> t.brushPreview = v));
            ui.note(Lang.t("ui.navigation"));
        }
        if (ui.section("mcp", Lang.t("mcp.title"))) {
            mcp(p.theme);
        }
        if (ui.section("keys", Lang.t("ui.keys"))) {
            keys(p);
        }
        if (ui.section("presets", Lang.t("ui.presets"))) {
            text("preset_name", Lang.t("editor.name"), "", "");
            ui.buttons(b(Lang.t("editor.save_current_settings"), () -> {
                String n = f("preset_name", "").isBlank() ? "preset" + (p.presets.size() + 1) : f("preset_name", "");
                p.presets.put(n, Prefs.capture(s));
                p.save();
            }), b(Lang.t("editor.share_via_clipboard"), () -> {
                Map<String, String> pr = p.presets.get(selectedRow);
                if (pr != null) {
                    mc.keyboardHandler.setClipboard(Prefs.export(selectedRow, pr));
                    s.notify(Lang.t("editor.preset_copied_to_the_clipboard"));
                }
            }), b(Lang.t("editor.import_from_clipboard"), () -> s.notify(p.importText(mc.keyboardHandler.getClipboard())
                    ? Lang.t("editor.imported") : Lang.t("editor.this_content_cannot_be_imported"))),
                    new Button(Icon.DELETE, Lang.t("editor.delete"), () -> {
                        p.presets.remove(selectedRow);
                        p.save();
                    }, false));
            ui.checks(box("preset_tool", Lang.t("ui.preset_tool"), false));
            ui.list("presets", p.presets.keySet().stream().filter(n -> !flag("preset_tool", false) || s.tool.name().equalsIgnoreCase(p.presets.get(n).get("tool"))).toList(), Ui.ROW, 180, Lang.t("ui.empty"),
                    n -> n + "  " + p.presets.get(n).getOrDefault("tool", "") + "  " + p.presets.get(n).getOrDefault("pattern", ""),
                    n -> n.equals(selectedRow), null, (name, n) -> {
                        selectedRow = name;
                        Prefs.apply(s, p.presets.get(name));
                        s.notify(Lang.t("editor.preset_applied", name));
                    });
        }
        if (ui.section("theme", Lang.t("ui.theme"))) {
            Prefs.Theme t = p.theme;
            ui.select("scale", Lang.t("ui.scale"), Integer.toString(t.uiPercent), List.of("0", "50", "75", "100", "125", "150", "175", "200"),
                    v -> v.equals("0") ? Lang.t("ui.auto") : v + "%", v -> t.uiPercent = Integer.parseInt(v));
            ui.checks(new Check(Lang.t("ui.light_style"), t.lightBase, v -> t.lightBase = v));
            ui.color("accent", Lang.t("editor.accent"), t.accent, v -> t.accent = v);
            ui.color("sel", Lang.t("editor.selection"), t.selection, v -> t.selection = v);
            ui.color("prev", Lang.t("editor.preview"), t.preview, v -> t.preview = v);
            ui.color("hud_panel", Lang.t("ui.hud_back"), t.panel, v -> t.panel = v);
            ui.color("hud_text", Lang.t("ui.hud_text"), t.text, v -> t.text = v);
            ui.buttons(b(Lang.t("editor.save_theme"), p::save), b(Lang.t("editor.export_theme"), () -> {
                mc.keyboardHandler.setClipboard(p.exportTheme());
                s.notify(Lang.t("editor.theme_copied_to_the_clipboard"));
            }), b(Lang.t("ui.share_layout"), () -> EntityPanels.clipboard(s, p.exportLayout())), importButton(), b(Lang.t("editor.default_theme"), () -> {
                p.theme = new Prefs.Theme();
                p.save();
            }));
        }
        if (ui.section("hud", Lang.t("ui.game_hud"))) {
            Prefs.Theme t = p.theme;
            List<Check> panels = new ArrayList<>();
            for (String id : BuilderHud.PANELS) {
                Prefs.Panel panel = p.dock.get(id);
                panels.add(new Check(BuilderHud.title(id), panel.visible, v -> panel.visible = v));
            }
            panels.add(new Check(Lang.t("editor.compact_hud"), t.compactHud, v -> t.compactHud = v));
            ui.checks(panels.toArray(Check[]::new));
            ui.select("vmode", Lang.t("hud.viewport"), t.viewportMode, List.of("top", "north", "south", "east", "west"), EditorPanels::name, v -> t.viewportMode = v);
            ui.number("vrange", Lang.t("ui.range"), t.viewportRange, 4, 8, 96, v -> t.viewportRange = (int) v);
            ui.number("vpx", Lang.t("ui.zoom"), t.viewportPixels, 1, 1, 4, v -> t.viewportPixels = (int) v);
            ui.buttons(b(Lang.t("hud.hud_panel_layout"), () -> mc.gui.setScreen(new DockScreen(new EditorScreen()))),
                    b(Lang.t("hud.default_layout"), () -> p.dock = Prefs.defaultDock()));
        }
    }

    // --------------------------------------------------------------------------- keys

    private Keys.Binding capturing;

    private void keys(Prefs p) {
        ui.note(Lang.t("ui.keys_note"));
        text("key_filter", "", "", Lang.t("editor.search"));
        String q = f("key_filter", "").toLowerCase(Locale.ROOT).trim();
        java.util.Set<String> clash = Keys.clashes();
        ui.list("keys", Keys.all().stream().filter(b -> b.label().toLowerCase(Locale.ROOT).contains(q) || Keys.text(Keys.combo(b)).toLowerCase(Locale.ROOT).contains(q)
                        || Lang.t("keygroup." + b.group()).toLowerCase(Locale.ROOT).contains(q)).toList(), Ui.ROW, 420, Lang.t("ui.empty"),
                b -> Lang.t("keygroup." + b.group()) + " · " + b.label() + "   " + (b == capturing ? "…" : "[" + Keys.text(Keys.combo(b)) + "]")
                        + (clash.contains(Keys.combo(b)) ? "  ⚠" : ""), b -> b == capturing, null, (b, n) -> capturing = b);
        ui.note(Lang.t("ui.keys_count", Keys.all().size(), Keys.all().stream().filter(b -> !Keys.combo(b).isEmpty()).count()));
        ui.buttons(b(Lang.t("ui.keys_axiom"), () -> Keys.preset("axiom")), b(Lang.t("ui.keys_blender"), () -> Keys.preset("blender")));
        if (!clash.isEmpty()) {
            ui.note(Lang.t("ui.keys_clash"));
        }
    }

    /** The next combination belongs to the binding chosen in the list. @return whether the key is used up */
    boolean capture(net.minecraft.client.input.KeyEvent e) {
        if (capturing == null) {
            return false;
        }
        if (Keys.modifier(e)) {
            return true;
        }
        // Escape leaves the binding without a key.
        Prefs.get().keys.put(capturing.id(), e.isEscape() ? "" : Keys.of(e));
        Prefs.get().save();
        capturing = null;
        return true;
    }
}
