package dev.seraphicness.linkbuilder.mod.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Item;
import dev.seraphicness.linkbuilder.mod.input.Placement;
import dev.seraphicness.linkbuilder.mod.input.Modal;
import dev.seraphicness.linkbuilder.mod.input.Picker;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import dev.seraphicness.linkbuilder.mod.input.Keys;
import dev.seraphicness.linkbuilder.mod.input.Gizmo;
import dev.seraphicness.linkbuilder.mod.input.BuilderTools;
import dev.seraphicness.linkbuilder.mod.input.Annotations;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.input.CameraControl;
import dev.seraphicness.linkbuilder.mod.input.Pointer;
import dev.seraphicness.linkbuilder.mod.input.Targeting;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import dev.seraphicness.linkbuilder.mod.state.Symmetry;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import dev.seraphicness.linkbuilder.mod.state.Toolbox;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The editor (default key Right Shift), laid out like a modelling program: menus and modes at the top, a tool
 * bar, side panels, a status bar, and the world itself as the view in the middle, where the tools
 * work under the mouse cursor. The panels' contents are in {@link EditorPanels}.
 */
public final class EditorScreen extends Screen {

    private static final int MENU = 30, TOOL = 34, STATUS = 26, MIN_VIEW = 160;
    private static final long TOAST_MILLIS = 4000;

    /** Survives closing the editor: scroll positions and open sections stay as they were. */
    private static final Ui UI = new Ui();
    private static final EditorPanels PANELS = new EditorPanels(UI);

    private final ClientState s = ClientState.get();
    private boolean hidHud;

    // view navigation
    private enum Drag { NONE, HANDLE, LOOK, TOOL, ORBIT, PAN, PICK, RADIUS }

    private int dragButton;
    private Drag drag = Drag.NONE;
    /** Arcball: the point it turns around, and where that is as seen from the camera (right, up, forward). */
    private Vec3 pivot;
    private double[] pivotSeen;
    private double dragX, dragY, lastX, lastY;
    private boolean dragMoved;
    private boolean boxDrag;
    /** The block the middle button went down on. */
    private String grabbed;
    private double viewWheel;

    private String lastLog;
    private long lastLogAt;

    public EditorScreen() {
        this(null);
    }

    EditorScreen(EditorPanels.Mode mode) {
        super(Component.literal("LinkBuilder"));
        if (mode != null) {
            PANELS.mode(mode);
        }
        lastLog = s.log.peekFirst();
        UI.carryPainter((v, cx, cy) -> {
            if (v.startsWith("asset:")) {
                AssetPanel.carried(UI, v, cx, cy);
            } else {
                BlockList.draw(UI, v, cx, cy, 32);
            }
        });
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void added() {
        super.added();
        s.builderMode = true;
        BuilderTools.select(false);
        Pointer.openEditor();
        var abilities = minecraft.player.getAbilities();
        if (abilities.mayfly && !abilities.flying) {
            abilities.flying = true;
            minecraft.player.onUpdateAbilities();
        }
        if (!minecraft.gui.hud.isHidden()) {
            minecraft.gui.hud.toggle();
            hidHud = true;
        }
    }

    @Override
    protected void init() {
        // The game's GUI scale stays as it is: the editor scales its own drawing (see Ui#begin).
    }

    @Override
    public void removed() {
        super.removed();
        UI.blur();
        UI.closePopup();
        EntityPanels.flush(UI, true);
        Pointer.closeEditor();
        s.builderMode = false;
        if (Placement.get() != null) {
            Placement.get().cancel(s);
        }
        KeyMapping.releaseAll();
        if (hidHud && minecraft.gui.hud.isHidden()) {
            minecraft.gui.hud.toggle();
        }
        hidHud = false;
        Prefs.get().save();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // The world is the background: no blur, no darkening.
    }

    // ------------------------------------------------------------------- drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (minecraft.player == null) {
            return;
        }
        Ui ui = UI;
        Prefs.Theme t = Prefs.get().theme;
        ui.begin(g);
        int w = ui.width(), h = ui.height();
        int top = MENU + toolbar(w);
        menuBar(w);
        int bottom = h - STATUS, ph = bottom - top;
        int most = Math.max(120, (w - MIN_VIEW) / ((t.leftShown ? 1 : 0) + (t.rightShown ? 1 : 0) + (t.leftShown || t.rightShown ? 0 : 1)));
        int left = t.leftShown ? Math.clamp(t.leftWidth, Math.min(200, most), Math.min(600, most)) : 0;
        int right = t.rightShown ? Math.clamp(t.rightWidth, Math.min(220, most), Math.min(700, most)) : 0;
        if (left > 0) {
            PANELS.left(0, top, left - 1, ph);
            ui.rect(left - 1, top, 1, ph, Ui.BORDER);
            int at = ui.splitter("split:left", left, top, ph);
            if (at != left) {
                t.leftWidth = Math.clamp(at, 200, 600);
            }
        }
        if (right > 0) {
            PANELS.right(w - right + 1, top, right - 1, ph);
            ui.rect(w - right, top, 1, ph, Ui.BORDER);
            int at = ui.splitter("split:right", w - right, top, ph);
            if (at != w - right) {
                t.rightWidth = Math.clamp(w - at, 220, 700);
            }
        }
        statusBar(w, bottom);
        toast(left, w - right, bottom);
        views(left, w - right, top);
        presses(left, bottom);
        double[] r = Annotations.rectangle();
        if (r != null) {
            int x0 = (int) ((r[0] + 1) / 2 * w), y0 = (int) ((1 - r[3]) / 2 * h), x1 = (int) ((r[2] + 1) / 2 * w), y1 = (int) ((1 - r[1]) / 2 * h);
            ui.rect(x0, y0, x1 - x0, y1 - y0, 0x50FF3030);
        }
        for (int i = 1; i < s.screenLoop.size(); i++) {
            double[] a = s.screenLoop.get(i - 1), b = s.screenLoop.get(i);
            for (int k = 0; k < 8; k++) {
                double x = a[0] + (b[0] - a[0]) * k / 8, y = a[1] + (b[1] - a[1]) * k / 8;
                ui.rect((int) ((x + 1) / 2 * w) - 1, (int) ((1 - y) / 2 * h) - 1, 3, 3, 0xFFFF80AB);
            }
        }
        studioOverlay(ui, left, w - right, top);
        singleplayerCard(ui, left, w - right, top);
        ui.end();
        pieClick = pieRight = false;
        EntityPanels.flush(ui, false);
        view(ui);
        if (ui.droppedOnWorld() != null) {
            PANELS.drop(ui.droppedOnWorld(), Targeting.current(1f));
        }
        if (ui.hovered() != null && Placement.get() == null) {
            s.preview(ui.hovered());
        }
    }

    private final StudioCommands studio = new StudioCommands(this, PANELS);
    private boolean reopen;

    @Override
    public void tick() {
        super.tick();
        if (reopen) {
            reopen = false;
            dev.seraphicness.linkbuilder.mod.local.LocalWorlds.reopenCurrent();
        }
    }

    /** Singleplayer has no LinkBuilder server: offer to reopen the world through a local one. */
    private void singleplayerCard(Ui ui, int x0, int x1, int top) {
        if (s.accepted || !minecraft.hasSingleplayerServer()) {
            return;
        }
        String a = Lang.t("local.card_title"), b = Lang.t("local.card_body"), btn = Lang.t("local.card_button");
        int cw = Math.min(x1 - x0 - 20, Math.max(ui.textWidth(b), ui.textWidth(a)) + 40);
        int cx = (x0 + x1 - cw) / 2, cy = top + 30;
        ui.rect(cx, cy, cw, 90, 0xF0202024);
        ui.rect(cx, cy, cw, 2, 0xFF4C9AFF);
        ui.text(a, cx + 14, cy + 8, 20, 0xFFFFFFFF);
        ui.text(ui.fit(b, cw - 28), cx + 14, cy + 30, 20, Ui.MUTED);
        if (ui.tab(null, btn, false, cx + 14, cy + 58, ui.textWidth(btn) + 30, 24)) {
            reopen = true;
        }
    }
    private boolean pieClick, pieRight;

    /** What G/R/S is doing, the waiting picker, the view's state, and an open pie. */
    private void studioOverlay(Ui ui, int x0, int x1, int top) {
        String line = Modal.active() ? Modal.status() : Picker.active() ? Lang.t("model.click_face") + "   ·   Esc" : "";
        List<String> flags = new java.util.ArrayList<>();
        if (Studio.ortho) {
            flags.add(Lang.t("key.ortho"));
        }
        if (Studio.xray) {
            flags.add(Lang.t("key.xray"));
        }
        if (Studio.wireframe) {
            flags.add(Lang.t("key.wireframe"));
        }
        if (dev.seraphicness.linkbuilder.mod.render.Visibility.clip() != null) {
            flags.add(Lang.t("key.clip_region"));
        }
        if (dev.seraphicness.linkbuilder.mod.render.Visibility.isolated() != null) {
            flags.add(Lang.t("key.local_view"));
        }
        if (Studio.snap) {
            flags.add(Lang.t("modal.snap") + " " + Lang.option(Studio.snapTo));
        }
        if (Studio.proportional) {
            flags.add(Lang.t("modal.proportional"));
        }
        if (!Studio.pivot.equals("bounds")) {
            flags.add(Lang.t("pivot." + Studio.pivot));
        }
        if (!flags.isEmpty()) {
            String f = String.join("  ·  ", flags);
            int fw = ui.textWidth(f) + 20;
            ui.rect(x0 + 8, top + 8, fw, 24, 0xB0101418);
            ui.text(f, x0 + 18, top + 8, 24, Ui.MUTED);
        }
        if (!line.isEmpty()) {
            String fit = ui.fit(line, x1 - x0 - 40);
            int lw = ui.textWidth(fit) + 24, lx = (x0 + x1 - lw) / 2;
            ui.rect(lx, top + 40, lw, 28, 0xD0101418);
            ui.rect(lx, top + 40, 3, 28, ui.accent());
            ui.text(fit, lx + 14, top + 40, 28, Ui.TEXT);
        }
        Pie.draw(ui, pieClick, pieRight);
    }

    /** Whether a menu (such as the command search) is open. */
    public static boolean menuOpen() {
        return UI.popupOpen();
    }

    boolean runCommand(String id) {
        return command(id);
    }

    void menuAtMouse(String id, List<Ui.Item> items) {
        UI.contextMenu(id, items);
    }

    void searchMenu(List<Ui.Item> items) {
        UI.searchMenu("search", UI.width() / 2 - 260, 90, 520, items);
    }

    private static int menuWidth(String label) {
        return UI.textWidth(label) + 20;
    }

    private void menuBar(int w) {
        UI.cover(0, 0, w, MENU);
        UI.rect(0, 0, w, MENU, Ui.BACK);
        int x = 0;
        EditorPanels.Mode[] modes = EditorPanels.Mode.values();
        int modesWide = Arrays.stream(modes).mapToInt(m -> UI.textWidth(m.label()) + 46).sum();
        String[] menus = { "file", "edit", "select", "view", "world" };
        int menusWide = Arrays.stream(menus).mapToInt(m -> menuWidth(Lang.t("ui.menu_" + m))).sum();
        for (String m : menus) {
            String label = Lang.t("ui.menu_" + m), id = "menu:" + m;
            int mw = menuWidth(label);
            if (UI.tab(null, label, UI.menuOpen(id), x, 0, mw, MENU)) {
                UI.menu(id, x, MENU, 180, MENU, items(m));
            }
            x += mw;
        }
        boolean names = menusWide + modesWide + 40 <= w;
        int mx = w - (names ? modesWide : modes.length * 38) - 34;
        for (EditorPanels.Mode m : modes) {
            int mw = names ? UI.textWidth(m.label()) + 46 : 38;
            if (!names && UI.hover(mx, 0, mw, MENU)) {
                UI.tip(m.label());
            }
            if (UI.tab(m.icon, names ? m.label() : "", PANELS.mode() == m, mx, 0, mw, MENU)) {
                PANELS.mode(m);
            }
            mx += mw;
        }
        if (UI.tab(Icon.CLOSE, "", false, w - 34, 0, 34, MENU)) {
            minecraft.execute(this::onClose);
        }
    }

    /** @return its height: one row, or more in a narrow window */
    private int toolbar(int w) {
        record Entry(String icon, String tip, boolean on, Runnable action) {
        }
        List<Entry> all = new ArrayList<>();
        all.add(new Entry(Icon.UNDO, Lang.t("history.undo") + "  " + Keys.show("undo"), false, () -> act("undo")));
        all.add(new Entry(Icon.REDO, Lang.t("history.redo") + "  " + Keys.show("redo"), false, () -> act("redo")));
        String group = "";
        for (Toolbox.Entry t : Toolbox.ALL) {
            if (!t.group().equals(group)) {
                group = t.group();
                all.add(null);
            }
            all.add(new Entry(t.icon(), t.label() + "  " + Keys.show("tool_" + t.id()) + "\n" + t.hint(), t.active(s), () -> PANELS.toggle(t)));
        }
        all.add(null);
        all.add(new Entry(Icon.SYMMETRY, Lang.t("editor.symmetry") + ": " + Symmetry.label(s.symmetry), !s.symmetry.equals("none"), () -> { }));
        all.add(new Entry(Icon.CAMERA, Lang.t("editor.camera") + ": " + CameraControl.mode().label(), CameraControl.active(),
                () -> BuilderInput.cycleCamera(s, minecraft)));
        int rows = 1, x = 4;
        for (Entry e : all) {
            int ew = e == null ? 9 : TOOL;
            if (x + ew > w - 4) {
                rows++;
                x = 4;
            }
            x += ew;
        }
        int h = rows * TOOL + 2;
        UI.cover(0, MENU, w, h);
        UI.rect(0, MENU, w, h, Ui.PANEL);
        UI.rect(0, MENU + h - 1, w, 1, Ui.BORDER);
        x = 4;
        int y = MENU;
        for (Entry e : all) {
            int ew = e == null ? 9 : TOOL;
            if (x + ew > w - 4) {
                y += TOOL;
                x = 4;
            }
            if (e == null) {
                UI.rect(x + 4, y + 8, 1, TOOL - 16, Ui.HOVER);
            } else if (UI.tool(e.icon, e.tip, e.on, x + 1, y + 1, TOOL - 2)) {
                if (e.icon.equals(Icon.SYMMETRY)) {
                    UI.menu("menu:symmetry", x, y + TOOL, 160, TOOL, Arrays.stream(Symmetry.MODES)
                            .map(m -> new Item(Symmetry.label(m), "", m.equals(s.symmetry), () -> PANELS.symmetry(m))).toList());
                } else {
                    e.action.run();
                }
            }
            x += ew;
        }
        return h;
    }

    private void statusBar(int w, int y) {
        UI.cover(0, y, w, STATUS);
        UI.rect(0, y, w, STATUS, Ui.BACK);
        UI.rect(0, y, w, 1, Ui.BORDER);
        StringBuilder sb = new StringBuilder();
        if (Pointer.ready()) {
            Targeting.Target t = Targeting.current(1f);
            if (t != null && !t.angel()) {
                sb.append(t.hit().x()).append(' ').append(t.hit().y()).append(' ').append(t.hit().z()).append("   ");
            }
        }
        var sel = s.selection();
        if (sel != null) {
            long n = s.selectionCells == null ? sel.volume() : s.selectionCells.size();
            sb.append(Lang.t("editor.selection_blocks", sel.sizeX(), sel.sizeY(), sel.sizeZ(), n,
                    s.selectionCells == null ? "" : Lang.t("editor.free_form"))).append("   ");
        }
        long speed = Math.round(minecraft.player.getAbilities().getFlyingSpeed() * 2000);
        sb.append(s.accepted ? Lang.t("ui.connected") : Lang.t("ui.not_connected"));
        String info = UI.fit(sb.toString(), w * 3 / 5);
        String fly = Lang.t("menu.flight_speed").replace("%", "").trim() + " " + speed + "%";
        int fw = UI.textWidth(fly) + 20, iw = UI.textWidth(info) + fw;
        UI.text(info, w - iw - 10, y, STATUS, s.accepted ? Ui.MUTED : 0xFFFF6B6B);
        if (UI.tab(null, fly, UI.menuOpen("menu:fly"), w - fw, y, fw, STATUS)) {
            UI.menu("menu:fly", w - fw, y, fw, STATUS, Arrays.stream(new int[] { 25, 50, 100, 200, 300, 500, 999 }).mapToObj(p -> check(p + "%", speed == p,
                    () -> s.action("fly_speed", ActionArgs.create().put("speed", p / 2000.0)))).toList());
        }
        int x = 10;
        if (s.progressTotal > 0 && System.currentTimeMillis() < s.progressUntil) {
            UI.rect(x, y + STATUS / 2 - 3, 120, 6, Ui.DARK);
            UI.rect(x, y + STATUS / 2 - 3, (int) (120 * Math.clamp(s.progressDone / (double) s.progressTotal, 0, 1)), 6, UI.accent());
            x += 130;
        }
        Toolbox.Entry tool = Toolbox.active(s);
        String hint = Placement.get() != null ? Lang.t("place.hint", Keys.show("confirm"), Keys.show("delete"), Keys.show("rotate_placement"), Keys.show("flip_placement"))
                : (tool == null ? s.tool.label() : tool.label()) + " — " + Lang.t("ui.hint_" + s.tool.name().toLowerCase());
        int room = w - iw - 30 - x;
        if (room > 60) {
            UI.text(UI.fit(hint, room), x, y, STATUS, Ui.TEXT);
            if (UI.hover(x, y, room, STATUS)) {
                UI.tip(hint + "\n" + Lang.t("ui.navigation"));
            }
        }
    }

    /** Pinned views as tabs over the world. */
    private void views(int left, int right, int top) {
        int x = left + 4;
        for (Prefs.View v : List.copyOf(Prefs.get().views.values())) {
            int tw = UI.textWidth(v.name()) + 24;
            if (!v.pinned() || x + tw > right) {
                continue;
            }
            UI.rect(x, top, tw, 26, Ui.PANEL);
            UI.cover(x, top, tw, 26);
            if (UI.tab(null, v.name(), false, x, top, tw, 26)) {
                PANELS.go(v);
            }
            x += tw + 2;
        }
    }

    private String pressed = "";
    private long pressedAt;

    private void presses(int left, int bottom) {
        if (Prefs.get().theme.keyPresses && System.currentTimeMillis() - pressedAt < 1500) {
            int tw = UI.textWidth(pressed) + 24;
            UI.rect(left + 12, bottom - 46, tw, 30, Ui.PANEL);
            UI.text(pressed, left + 24, bottom - 46, 30, Ui.LIGHT);
        }
    }

    /** The latest answer, shown over the view for a moment. */
    private void toast(int left, int right, int bottom) {
        String now = s.log.peekFirst();
        if (now != lastLog) { // identity: the same text twice is two messages
            lastLog = now;
            lastLogAt = System.currentTimeMillis();
        }
        if (now == null || System.currentTimeMillis() - lastLogAt > TOAST_MILLIS || right - left < 80) {
            return;
        }
        String t = UI.fit(now.replaceAll("§.", ""), right - left - 48);
        int tw = UI.textWidth(t) + 28, x = (left + right - tw) / 2, y = bottom - 46;
        UI.rect(x, y, tw, 30, Ui.PANEL);
        UI.rect(x, y, 3, 30, UI.accent());
        UI.text(t, x + 14, y, 30, Ui.LIGHT);
    }

    // --------------------------------------------------------------------- menus

    private void act(String action) {
        s.action(action, ActionArgs.create());
    }

    private static Item item(String label, String shortcut, Runnable action) {
        return new Item(label, shortcut, false, action);
    }

    private static Item check(String label, boolean on, Runnable action) {
        return new Item(label, "", on, action);
    }

    private List<Item> items(String menu) {
        Prefs.Theme t = Prefs.get().theme;
        List<Item> out = new ArrayList<>();
        switch (menu) {
            case "file" -> {
                out.add(item(Lang.t("ui.open_library"), Keys.show("library"), this::library));
                out.add(item(Lang.t("ui.save_to_library"), Keys.show("save_blueprint"), this::library));
                out.add(Item.LINE);
                out.add(Item.of(Lang.t("editor.presets_theme"), () -> PANELS.mode(EditorPanels.Mode.SETTINGS)));
                out.add(Item.of(Lang.t("hud.hud_panel_layout"), () -> minecraft.gui.setScreen(new DockScreen(new EditorScreen()))));
                out.add(Item.LINE);
                out.add(item(Lang.t("ui.close"), "Esc", this::onClose));
            }
            case "edit" -> {
                for (String id : new String[] { "undo", "redo", "", "cut", "copy", "copy_air", "paste", "duplicate", "delete", "", "quick_fill", "quick_replace" }) {
                    out.add(id.isEmpty() ? Item.LINE : command(Lang.t("key." + id), id));
                }
            }
            case "select" -> {
                out.add(item(Lang.t("command.selection_cleared"), Keys.show("select_none"), s::clearSelection));
                out.add(item(Lang.t("editor.invert"), Keys.show("select_invert"), () -> act("select_invert")));
                out.add(Item.of(Lang.t("editor.to_bounding_box"), () -> act("select_bounding_box")));
                out.add(Item.LINE);
                out.add(Item.of(Lang.t("ui.trim"), () -> s.action("select_trim", ActionArgs.create().put("mask", s.mask))));
                out.add(Item.of(Lang.t("ui.whole_height"), () -> act("select_vertical")));
                out.add(Item.of(Lang.t("ui.whole_chunks"), () -> s.action("select_chunk", ActionArgs.create().put("selection", s.selection() != null))));
                out.add(Item.LINE);
                for (String type : EditorPanels.SELECTION_TYPES) {
                    out.add(check(Lang.option(type), s.tool == Tool.SELECT && s.selType.equals(type), () -> {
                        s.selectionType(type);
                        PANELS.tool(Tool.SELECT);
                    }));
                }
                out.add(Item.LINE);
                for (Toolbox.Entry e : Toolbox.ALL) {
                    if (e.group().equals("select")) {
                        out.add(new Item(e.label(), Keys.show("tool_" + e.id()), e.active(s), () -> PANELS.toggle(e)));
                    }
                }
            }
            case "view" -> {
                for (int p : new int[] { 0, 50, 75, 100, 125, 150, 175, 200 }) {
                    out.add(check(Lang.t("editor.ui_scale", p == 0 ? Lang.t("ui.auto") : p + "%"), t.uiPercent == p, () -> t.uiPercent = p));
                }
                out.add(Item.LINE);
                out.add(new Item(Lang.t("ui.left_panel"), Keys.show("panels"), t.leftShown, () -> t.leftShown = !t.leftShown));
                out.add(new Item(Lang.t("ui.right_panel"), Keys.show("panels"), t.rightShown, () -> t.rightShown = !t.rightShown));
                out.add(Item.LINE);
                out.add(check(Lang.t("editor.normal_camera"), CameraControl.mode() == CameraControl.Mode.NORMAL, CameraControl::reset));
                out.add(check(Lang.t("editor.orbit_camera"), CameraControl.mode() == CameraControl.Mode.ORBIT, PANELS::orbit));
                out.add(check(Lang.t("editor.pin_here"), CameraControl.mode() == CameraControl.Mode.PINNED,
                        () -> CameraControl.pin(Targeting.eye(1f))));
                out.add(Item.LINE);
                out.add(item(Lang.t("ui.view_focus"), Keys.show("focus"), PANELS::orbit));
                out.add(item(Lang.t("ui.view_front"), "Num 1", () -> look(180, 0)));
                out.add(item(Lang.t("ui.view_side"), "Num 3", () -> look(90, 0)));
                out.add(item(Lang.t("ui.view_top"), "Num 7", () -> look(180, 90)));
                out.add(Item.LINE);
                for (String id : new String[] { "show_selection", "show_biomes", "show_annotations", "show_displays", "show_markers", "show_collision", "show_light",
                        "show_structure_void", "show_ruler" }) {
                    out.add(new Item(Lang.t("key." + id), Keys.show(id), shown(id), () -> command(id)));
                }
            }
            default -> {
                for (String time : new String[] { "sunrise", "day", "noon", "sunset", "night", "midnight" }) {
                    out.add(Item.of(Lang.t("editor." + time), () -> s.action("world_time", ActionArgs.create().put("time", time))));
                }
                out.add(Item.LINE);
                for (String weather : new String[] { "clear", "rain", "thunder" }) {
                    out.add(Item.of(Lang.t("world." + weather), () -> s.action("world_weather", ActionArgs.create().put("weather", weather))));
                }
                out.add(Item.LINE);
                out.add(Item.of(Lang.t("editor.toggle_no_clip"), () -> act("noclip")));
            }
        }
        return out;
    }

    private Item command(String label, String id) {
        return item(label, Keys.show(id), () -> command(id));
    }

    private boolean shown(String id) {
        return switch (id) {
            case "show_selection" -> s.showSelection;
            case "show_biomes" -> s.showBiomes;
            case "show_annotations" -> s.showAnnotations;
            case "show_displays" -> s.showDisplays;
            case "show_markers" -> s.showMarkers;
            case "show_collision" -> s.showCollision;
            case "show_light" -> s.showLight;
            case "show_ruler" -> s.showRuler;
            default -> s.showStructureVoid;
        };
    }

    /** Looks at the selection from a fixed side, as the number pad does in modelling programs. */
    void look(float yaw, float pitch) {
        if (CameraControl.mode() != CameraControl.Mode.ORBIT) {
            PANELS.orbit();
        }
        minecraft.player.setYRot(yaw);
        minecraft.player.setXRot(pitch);
    }

    private void library() {
        PANELS.mode(EditorPanels.Mode.LIBRARY);
        Prefs.get().theme.rightShown = true;
        act("blueprint_list");
    }

    // ------------------------------------------------------------------ the view

    /**
     * Mouse on the world, as in Axiom: left takes handles and points or turns the camera, right uses the tool,
     * middle picks the block; with Ctrl they turn around a point, move the camera and change the tool's radius.
     */
    private void view(Ui ui) {
        double mx = ui.mouseX(), my = ui.mouseY();
        boolean over = ui.overWorld() && mx >= 0 && my >= 0 && mx < ui.width() && my < ui.height();
        Pointer.cursor(mx / ui.width() * 2 - 1, 1 - my / ui.height() * 2, over && (drag == Drag.NONE || drag == Drag.TOOL || drag == Drag.HANDLE));
        int[] e = ui.worldEvent();
        // While G/R/S runs, or a tool waits for a block, a click belongs to them.
        if (e != null && e[1] == 1 && dragButton == 0 && (Modal.active() || Picker.active()) && e[0] != 2) {
            if (Modal.active()) {
                Modal.click(s, e[0]);
            } else {
                Picker.click();
            }
            e = null;
        }
        if (e != null && e[1] == 1 && dragButton == 0) {
            dragButton = e[0];
            dragX = lastX = mx;
            dragY = lastY = my;
            dragMoved = false;
            press(Prefs.get().theme.swapMouse && dragButton != 2 ? 4 - dragButton : dragButton);
        }
        if (dragButton != 0) {
            dragMoved |= Math.abs(mx - dragX) + Math.abs(my - dragY) > 4;
            if (dragMoved) {
                drag(mx - lastX, my - lastY);
            }
            lastX = mx;
            lastY = my;
        }
        if (e != null && e[1] == 0 && e[0] == dragButton) {
            release();
            dragButton = 0;
            drag = Drag.NONE;
        }
        // A flick of the wheel pushes; it must never throw the player out of the world.
        double wheel = over ? Math.clamp(viewWheel, -4, 4) : 0;
        viewWheel = 0;
        if (wheel != 0) {
            if (BuilderInput.onEditorScroll(wheel)) {
                // the tool used it
            } else if (dev.seraphicness.linkbuilder.mod.render.Ortho.on()) {
                dev.seraphicness.linkbuilder.mod.render.Ortho.zoom(wheel);
            } else if (minecraft.player.getAbilities().flying) {
                minecraft.player.addDeltaMovement(Targeting.dir(1f).scale(wheel * 0.5));
            }
        }
    }

    private void press(int button) {
        boolean ctrl = minecraft.hasControlDown();
        if (button == 1) {
            if (Gizmo.begin(s) || !ctrl && Gizmo.pickNode(s) && Gizmo.begin(s)) {
                Pointer.grab(true);
                drag = Drag.HANDLE;
            } else if (ctrl) {
                drag = Drag.ORBIT;
                startOrbit();
            } else {
                drag = Drag.LOOK;
            }
        } else if (button == 2) {
            drag = ctrl ? Drag.RADIUS : Drag.PICK;
            Targeting.Target t = ctrl ? null : Targeting.current(1f);
            grabbed = t == null || t.angel() ? null : BlockList.shown(minecraft.level.getBlockState(new net.minecraft.core.BlockPos(t.hit().x(), t.hit().y(), t.hit().z())));
        } else if (ctrl) {
            drag = Drag.PAN;
            startOrbit();
        } else if (s.tool == Tool.NONE && Placement.get() == null) {
            drag = Drag.LOOK;
        } else {
            drag = Drag.TOOL;
            // While the mouse shapes the terrain preview, the selection tool must not take the drag.
            boxDrag = Placement.get() == null && s.tool == Tool.SELECT && s.plainBox() && !dev.seraphicness.linkbuilder.mod.input.TerrainSculpt.active(s);
            Pointer.press(minecraft.hasShiftDown());
        }
    }

    private void release() {
        switch (drag) {
            case HANDLE -> Pointer.grab(false);
            case TOOL -> {
                Pointer.release();
                if (boxDrag && dragMoved && s.pos2 != null) {
                    s.setPos(2, s.pos2);
                } else if (dragMoved && s.tool == Tool.SELECT && Placement.get() == null && !dev.seraphicness.linkbuilder.mod.input.TerrainSculpt.active(s)
                        && List.of("sphere", "ellipsoid", "cyl", "extend").contains(s.selType)) {
                    Pointer.click(false); // the shape's second point
                }
                boxDrag = false;
            }
            case LOOK -> {
                if (!dragMoved && s.tool == Tool.DISPLAY) {
                    BuilderInput.selectDisplay(s);
                } else if (!dragMoved && s.tool == Tool.MARKER) {
                    BuilderInput.selectMarker(s);
                } else if (!dragMoved) {
                    s.node = -1;
                }
            }
            case ORBIT -> {
                if (minecraft.hasShiftDown() && !CameraControl.active()) {
                    // To the nearest straight view, around the same point.
                    minecraft.player.setYRot(Math.round(minecraft.player.getYRot() / 45) * 45f);
                    minecraft.player.setXRot(Math.round(minecraft.player.getXRot() / 45) * 45f);
                    turnAround();
                }
            }
            case PICK -> {
                if (!dragMoved) {
                    Pointer.pick();
                }
            }
            default -> {
            }
        }
    }

    private void drag(double dx, double dy) {
        int sign = Prefs.get().theme.invertCamera ? -1 : 1;
        switch (drag) {
            case LOOK -> minecraft.player.turn(dx * 1.6 * sign, dy * 1.6 * sign);
            case ORBIT -> {
                minecraft.player.turn(dx * 1.6 * sign, dy * 1.6 * sign);
                if (!CameraControl.active()) {
                    turnAround();
                }
            }
            case PAN -> {
                double far = CameraControl.active() ? CameraControl.distance() : pivotSeen[2];
                double k = 2 * Math.tan(Math.toRadians(minecraft.gameRenderer.mainCamera().getFov()) / 2) / UI.height() * Math.max(2, far);
                Vec3[] v = axes();
                Vec3 by = v[0].scale(-dx * k).add(v[1].scale(dy * k));
                if (CameraControl.active()) {
                    CameraControl.pan(by.x, by.y, by.z);
                } else {
                    moveEye(minecraft.player.getEyePosition().add(by));
                }
            }
            case PICK -> {
                if (grabbed != null) { // the block goes along with the mouse
                    UI.carry("world", grabbed);
                    grabbed = null;
                    dragButton = 0;
                    drag = Drag.NONE;
                }
            }
            case RADIUS -> BuilderInput.radius(s, dx / 12);
            case TOOL -> {
                Targeting.Target t = boxDrag ? Targeting.current(1f) : null;
                if (t != null && !t.angel()) {
                    s.selectionCells = null;
                    s.pos2 = t.hit();
                }
            }
            default -> {
            }
        }
    }

    private void turnAround() {
        Vec3[] v = axes();
        moveEye(pivot.subtract(v[0].scale(pivotSeen[0])).subtract(v[1].scale(pivotSeen[1])).subtract(v[2].scale(pivotSeen[2])));
    }

    /** Right, up and forward of the view. */
    private Vec3[] axes() {
        float yaw = minecraft.player.getYRot(), pitch = minecraft.player.getXRot();
        Vec3 f = Vec3.directionFromRotation(pitch, yaw), up = Vec3.directionFromRotation(pitch - 90, yaw);
        return new Vec3[] { f.cross(up), up, f };
    }

    private void startOrbit() {
        Vec3 eye = minecraft.player.getEyePosition();
        Targeting.Target t = Prefs.get().theme.arcballCentre && drag == Drag.ORBIT ? null : Targeting.current(1f);
        pivot = t == null || t.angel() ? PANELS.lookedAt() : t.hitVec();
        Vec3[] v = axes();
        Vec3 d = pivot.subtract(eye);
        pivotSeen = new double[] { d.dot(v[0]), d.dot(v[1]), d.dot(v[2]) };
    }

    private void moveEye(Vec3 eye) {
        var p = minecraft.player;
        p.setPos(eye.x, eye.y - p.getEyeHeight(), eye.z);
        p.setOldPosAndRot();
        p.setDeltaMovement(Vec3.ZERO);
    }

    // --------------------------------------------------------------------- input

    /**
     * Files dragged in from the system: a schematic floats where the mouse points, ready to be placed; a folder joins the
     * asset library.
     */
    @Override
    public void onFilesDrop(List<java.nio.file.Path> paths) {
        boolean placed = false;
        for (java.nio.file.Path p : paths) {
            if (java.nio.file.Files.isDirectory(p)) {
                dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.addFolder(p);
                ClientState.get().notify(Lang.t("asset.folder_added", p.getFileName()));
            } else if (dev.seraphicness.linkbuilder.mod.net.LocalFiles.isSchematic(p)) {
                // Only the first floats; the others go into the library to be picked later.
                if (!placed) {
                    placed = true;
                    dev.seraphicness.linkbuilder.mod.net.LocalFiles.upload(p, true, PANELS.aim());
                } else {
                    dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.copyIn(p, "");
                }
            } else {
                ClientState.get().notify(Lang.t("files.not_schematic", p.getFileName()));
            }
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        if (Pie.active()) {
            pieClick |= e.button() == 0;
            pieRight |= e.button() == 1;
            return true;
        }
        UI.mouse(e.button(), true, e.x(), e.y(), twice);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        UI.mouse(e.button() == 2 && UI.carrying() ? 1 : e.button(), false, e.x(), e.y(), false);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        UI.wheel(v);
        // Only turns made over the world move the camera, however far the mouse is when the next frame comes.
        if (!UI.coveredAt(mx, my)) {
            viewWheel += v;
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        UI.type(e.codepointAsString());
        return true;
    }

    @Override
    public boolean preeditUpdated(PreeditEvent e) {
        UI.preedit(e == null ? "" : e.fullText());
        return true;
    }

    private KeyMapping[] movement() {
        var o = minecraft.options;
        return new KeyMapping[] { o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump, o.keyShift, o.keySprint };
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (PANELS.capture(e)) {
            return true;
        }
        if (UI.typing()) {
            for (KeyMapping k : movement()) {
                k.setDown(false);
            }
            UI.key(e);
            return true;
        }
        if (!Keys.modifier(e)) {
            pressed = Keys.text(Keys.of(e));
            pressedAt = System.currentTimeMillis();
        }
        if (Pie.active() && e.isEscape()) {
            Pie.close();
            return true;
        }
        if (Modal.key(s, e)) {
            return true;
        }
        if (e.isEscape() && Picker.active()) {
            Picker.cancel();
            return true;
        }
        if (e.isEscape()) {
            if (UI.popupOpen()) {
                UI.closePopup();
            } else {
                onClose();
            }
            return true;
        }
        if (BuilderInput.isEditorKey(e)) {
            onClose();
            return true;
        }
        for (String id : Keys.pressed(e)) {
            if (command(id)) {
                return true;
            }
        }
        for (KeyMapping k : movement()) {
            // Ctrl with a letter is a combination, not a step.
            if (k.matches(e) && (!e.hasControlDownWithQuirk() || Keys.modifier(e))) {
                k.setDown(true);
            }
        }
        return true;
    }

    /** Runs what a key stands for. @return false if it has no meaning right now */
    private boolean command(String id) {
        Prefs.Theme t = Prefs.get().theme;
        Placement p = Placement.get();
        if (id.startsWith("tool_")) {
            PANELS.toggle(Toolbox.byId(id.substring(5)));
            return true;
        }
        switch (id) {
            case "undo", "redo" -> act(id);
            case "confirm" -> {
                if (p != null) {
                    p.confirm(s, false, false);
                } else if (!BuilderInput.confirm(s)) {
                    s.clearSelection();
                }
            }
            case "paste" -> {
                if (p != null) {
                    p.confirm(s, false, false);
                } else {
                    paste();
                }
            }
            case "paste_select", "paste_copy" -> {
                if (p == null) {
                    return false;
                }
                p.confirm(s, id.equals("paste_copy"), id.equals("paste_select"));
            }
            case "copy", "copy_air" -> {
                if (s.selection() == null) {
                    s.notify(Lang.t("editor.there_is_no_selection"));
                } else {
                    if (id.equals("copy_air")) {
                        s.pasteAir = true;
                    }
                    PANELS.copy("copy");
                }
            }
            case "cut", "duplicate" -> {
                if (p != null || s.selection() == null) {
                    return false;
                }
                if (id.equals("cut") && s.cutCopies) {
                    PANELS.copy("copy");
                }
                Placement.begin(s, id, null);
            }
            case "delete", "delete_2" -> {
                if (p != null) {
                    p.cancel(s);
                } else if (!BuilderInput.delete(s) && s.selection() != null) {
                    act("clear");
                }
            }
            case "rotate_placement" -> {
                if (p == null) {
                    return false;
                }
                p.rotate(s, 1, 90);
            }
            case "flip_placement" -> {
                if (p == null) {
                    return false;
                }
                p.flip(s, Direction.fromLook(minecraft.player.getYRot(), minecraft.player.getXRot()));
            }
            case "snap_ground" -> {
                if (p == null) {
                    return false;
                }
                p.snapToGround();
            }
            case "quick_fill", "quick_replace" -> {
                if (p != null) {
                    return false; // the same keys turn and flip what floats
                }
                if (id.equals("quick_fill")) {
                    PANELS.fill("set");
                } else {
                    PANELS.replace();
                }
            }
            case "extrude_point" -> {
                return BuilderInput.extrudePoint(s);
            }
            case "library", "save_blueprint" -> library();
            case "select_none" -> s.clearSelection();
            case "select_invert" -> act("select_invert");
            case "nudge_forward" -> BuilderInput.nudge(s, minecraft, 0, 0, 1);
            case "nudge_back" -> BuilderInput.nudge(s, minecraft, 0, 0, -1);
            case "nudge_left" -> BuilderInput.nudge(s, minecraft, -1, 0, 0);
            case "nudge_right" -> BuilderInput.nudge(s, minecraft, 1, 0, 0);
            case "nudge_up" -> BuilderInput.nudge(s, minecraft, 0, 1, 0);
            case "nudge_down" -> BuilderInput.nudge(s, minecraft, 0, -1, 0);
            case "show_selection" -> s.showSelection = !s.showSelection;
            case "show_biomes" -> s.showBiomes = !s.showBiomes;
            case "show_annotations" -> s.showAnnotations = !s.showAnnotations;
            case "show_displays" -> s.showDisplays = !s.showDisplays;
            case "show_markers" -> s.showMarkers = !s.showMarkers;
            case "show_collision" -> s.showCollision = !s.showCollision;
            case "show_light" -> s.showLight = !s.showLight;
            case "show_ruler" -> s.showRuler = !s.showRuler;
            case "show_structure_void" -> s.showStructureVoid = !s.showStructureVoid;
            case "panels" -> t.leftShown = t.rightShown = !(t.leftShown || t.rightShown);
            case "focus" -> PANELS.orbit();
            case "radius_up" -> BuilderInput.radius(s, 1);
            case "radius_down" -> BuilderInput.radius(s, -1);
            case "jump" -> PANELS.jump();
            case "camera" -> BuilderInput.cycleCamera(s, minecraft);
            case "last_tool" -> {
                if (Toolbox.last() != null) {
                    PANELS.toggle(Toolbox.last());
                }
            }
            default -> {
                return studio.run(id);
            }
        }
        return true;
    }

    private void paste() {
        if (s.clipboard == null) {
            s.notify(Lang.t("command.the_clipboard_is_empty"));
            return;
        }
        Targeting.Target t = Pointer.ready() ? Targeting.current(1f) : null;
        Placement.begin(s, "clipboard", t == null || t.angel() ? PANELS.aim() : t.placeAt());
    }

    @Override
    public boolean keyReleased(KeyEvent e) {
        if (Pie.active() && !Keys.modifier(e)) {
            Pie.released(UI);
        }
        for (KeyMapping k : movement()) {
            if (k.matches(e)) {
                k.setDown(false);
            }
        }
        return true;
    }
}
