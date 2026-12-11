package dev.seraphicness.linkbuilder.mod.gui.ui;

import com.mojang.blaze3d.platform.cursor.CursorType;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;

/**
 * The editor's own user interface, independent of the game's widgets, font and GUI scale.
 *
 * <p>Immediate mode: every frame the caller describes the interface, and each call draws one control
 * and reports what the user did with it. Controls flow down a column and wrap to the space there is,
 * so a panel works with any width and any language. One unit is one pixel at 100 %.
 */
public final class Ui {

    public static final int ROW = 26, GAP = 4, PAD = 10;
    public static final int[] SCALES = { 50, 75, 100, 125, 150, 175, 200 };

    /** The base colours, dark or light; the accent comes from the theme. LIGHT is the strongest text. */
    public static int BACK, DARK, PANEL, HEADER, BUTTON, HOVER, BORDER, TEXT, LIGHT, MUTED, FAINT;

    static {
        base(false);
    }

    private static void base(boolean light) {
        int[] c = light
                ? new int[] { 0xFFDDE0E6, 0xFFFFFFFF, 0xFFEEF0F4, 0xFFE0E3EA, 0xFFCFD4DE, 0xFFBAC2D0, 0xFFB4BAC6, 0xFF2E333D, 0xFF0C0E12, 0xFF5C6474, 0xFF98A0B0 }
                : new int[] { 0xFF21252B, 0xFF17191D, 0xFF282C34, 0xFF2E333D, 0xFF3A3F4B, 0xFF4A5060, 0xFF181A1F, 0xFFCACAD4, 0xFFF4F3FF, 0xFF8A90A0, 0xFF5C6272 };
        BACK = c[0];
        DARK = c[1];
        PANEL = c[2];
        HEADER = c[3];
        BUTTON = c[4];
        HOVER = c[5];
        BORDER = c[6];
        TEXT = c[7];
        LIGHT = c[8];
        MUTED = c[9];
        FAINT = c[10];
    }

    private static final int[] AXIS = { 0xFFFD3043, 0xFF26EC45, 0xFF2D5EE8 };

    private record Mouse(int button, boolean down, double x, double y, boolean twice) {
    }

    private record Clip(int x0, int y0, int x1, int y1) {
        boolean empty() {
            return x1 <= x0 || y1 <= y0;
        }
    }

    /** @param preview the action only sends one edit, so its result can be shown while the mouse is on the button */
    public record Button(String icon, String label, Runnable action, boolean on, boolean preview) {
        public Button(String icon, String label, Runnable action, boolean on) {
            this(icon, label, action, on, false);
        }

        public static Button of(String label, Runnable action) {
            return new Button(null, label, action, false);
        }
    }

    public record Check(String label, boolean value, Consumer<Boolean> set) {
    }

    /** @param action {@code null} for a separator */
    public record Item(String label, String shortcut, boolean checked, Runnable action) {
        public static final Item LINE = new Item("", "", false, null);

        public static Item of(String label, Runnable action) {
            return new Item(label, "", false, action);
        }
    }

    private record Popup(String id, int x, int y, int minWidth, int avoidHeight, List<Item> items, boolean filter) {
    }

    /** One character; {@code zoom} enlarges the game's own bitmap font, used where the interface font has no glyph. */
    private record Glyph(FormattedCharSequence text, float advance, int zoom) {
    }

    /** Characters and where they start, in screen pixels; the width in units. */
    private record Laid(Glyph[] glyphs, int[] at, int width) {
    }

    private final Minecraft mc = Minecraft.getInstance();
    private GuiGraphicsExtractor g;
    private Font font;
    private int scale = 100, width, height;

    // ---- input ----
    private final Deque<Mouse> mouse = new ArrayDeque<>();
    private Mouse event;
    private double mx, my, wheel;
    private boolean leftDown;
    /** The control that owns the pressed mouse button. */
    private String active;
    private double activeX, activeValue;
    private boolean activeMoved;
    private boolean overUi;
    private final List<Runnable> later = new ArrayList<>();

    // ---- text ----
    private String focus;
    private TextEdit edit;
    private Consumer<String> editSet;
    private String preedit = "";
    private long caretSince;
    private final Map<String, Integer> textScroll = new HashMap<>();
    private final Map<String, Laid> laid = new HashMap<>();
    private final Map<Integer, Glyph> uiGlyphs = new HashMap<>(), iconGlyphs = new HashMap<>();
    private Object language;
    private Style uiStyle, iconStyle;

    // ---- layout ----
    private final Deque<Clip> clips = new ArrayDeque<>();
    private int x, y, w;
    private String scope = "";
    private final Map<String, Double> scrolls = new HashMap<>();
    private final Map<String, Integer> contents = new HashMap<>();
    private final Set<String> seen = new HashSet<>();

    private Popup popup;
    private boolean inPopup, popupFresh;
    private double popupScroll;
    private String tip, lastTip;
    private long tipSince;

    // ------------------------------------------------------------ input events

    /** Coordinates as the game's screens get them. */
    public void mouse(int button, boolean down, double gx, double gy, boolean twice) {
        mouse.add(new Mouse(button, down, toUnits(gx), toUnits(gy), twice));
        if (button == 1) {
            leftDown = down;
        }
    }

    public void wheel(double amount) {
        wheel += amount;
    }

    public boolean typing() {
        return focus != null || popup != null && popup.filter;
    }

    public boolean popupOpen() {
        return popup != null;
    }

    public void closePopup() {
        popup = null;
    }

    /** Keys while a text field is edited. */
    public void key(KeyEvent e) {
        if (popup != null && popup.filter) {
            if (!preedit.isEmpty()) {
                return;
            }
            List<Item> left = shownItems(popup);
            if (e.isEscape()) {
                popup = null;
            } else if (e.key() == com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE) {
                filter = filter.isEmpty() ? "" : filter.substring(0, filter.offsetByCodePoints(filter.length(), -1));
            } else if (e.isConfirmation() && !left.isEmpty()) {
                popup = null;
                later.add(left.getFirst().action);
            }
            return;
        }
        if (edit == null || !preedit.isEmpty()) {
            return;
        }
        String before = edit.text;
        caretSince = System.currentTimeMillis();
        boolean stay = edit.key(e);
        if (!before.equals(edit.text)) {
            editSet.accept(edit.text);
        }
        if (!stay) {
            blur();
        }
    }

    public void type(String s) {
        if (popup != null && popup.filter) {
            preedit = "";
            filter += s;
            popupScroll = 0;
            return;
        }
        if (edit != null) {
            preedit = "";
            caretSince = System.currentTimeMillis();
            edit.insert(s);
            editSet.accept(edit.text);
        }
    }

    /** Unfinished input-method text (a Korean syllable being composed). */
    public void preedit(String s) {
        preedit = edit == null && (popup == null || !popup.filter) ? "" : s;
    }

    private void focus(String id, TextEdit e, Consumer<String> set) {
        focus = id;
        edit = e;
        editSet = set;
        preedit = "";
        caretSince = System.currentTimeMillis();
        mc.textInputManager().startTextInput(this);
    }

    public void blur() {
        if (focus != null) {
            focus = null;
            edit = null;
            editSet = null;
            preedit = "";
            mc.textInputManager().stopTextInput(this);
        }
    }

    // ------------------------------------------------------------------- frame

    /** Interface scale in percent: the setting, or what suits the window. */
    public static int percent() {
        int want = Prefs.get().theme.uiPercent;
        if (want > 0) {
            return Arrays.stream(SCALES).filter(s -> s >= want).findFirst().orElse(200);
        }
        int h = Minecraft.getInstance().getWindow().getHeight();
        return h >= 2000 ? 200 : h >= 1700 ? 150 : h >= 1300 ? 125 : 100;
    }

    /** Whether one of the editor's own screens is open: item images are then drawn at {@link #guiScale()}. */
    public static boolean sharpItems() {
        var screen = Minecraft.getInstance().gui.screen();
        return screen instanceof dev.seraphicness.linkbuilder.mod.gui.EditorScreen || screen instanceof dev.seraphicness.linkbuilder.mod.gui.ContextMenu
                || screen instanceof dev.seraphicness.linkbuilder.mod.gui.PanelScreen;
    }

    /** The resolution item images are drawn at while the editor is open: 32-unit images come out sharp. */
    public static int guiScale() {
        return Math.max(1, Math.round(percent() / 50f));
    }

    private double toUnits(double gui) {
        return gui * mc.getWindow().getGuiScale() * 100 / scale;
    }

    public double toGui(double units) {
        return units * scale / 100 / mc.getWindow().getGuiScale();
    }

    public void begin(GuiGraphicsExtractor graphics) {
        g = graphics;
        font = mc.font;
        base(Prefs.get().theme.lightBase);
        int now = percent();
        Object lang = net.minecraft.locale.Language.getInstance(); // a resource reload may change the fonts
        if (now != scale || uiStyle == null || lang != language) {
            language = lang;
            scale = now;
            laid.clear();
            uiGlyphs.clear();
            iconGlyphs.clear();
            uiStyle = style("ui_" + scale);
            iconStyle = style("icon_" + scale);
        }
        var window = mc.getWindow();
        width = window.getWidth() * 100 / scale;
        height = window.getHeight() * 100 / scale;
        mx = toUnits(mc.mouseHandler.getScaledXPos(window));
        my = toUnits(mc.mouseHandler.getScaledYPos(window));
        event = mouse.poll();
        double far = Math.hypot(mx - carryX, my - carryY);
        carrying |= carried != null && leftDown && far > 6;
        droppedOnWorld = null;
        overUi = false;
        List<int[]> done = lastCovers;
        lastCovers = covers;
        covers = done;
        covers.clear();
        tip = null;
        hovered = null;
        seen.clear();
        g.pose().pushMatrix();
        float s = scale / 100f / window.getGuiScale();
        g.pose().scale(s, s);
        clips.push(new Clip(0, 0, width, height));
        if (event != null && event.down && popup != null) {
            popupFresh = false;
        }
        // A press ends text editing unless the field under it takes it back.
        if (event != null && event.down && focus != null && popup == null) {
            pendingBlur = true;
        }
    }

    private boolean pendingBlur;
    private Runnable hovered;

    /** The edit whose button the mouse is on, or {@code null}. Valid after drawing. */
    public Runnable hovered() {
        return hovered;
    }

    public void end() {
        if (pendingBlur) {
            pendingBlur = false;
            blur();
        }
        if (focus != null && !seen.contains(focus)) {
            blur(); // the field is no longer on screen
        }
        if (popup != null) {
            drawPopup();
        }
        drawTip();
        if (carrying && carried != null) {
            if (event != null && !event.down && event.button == 1 && !overUi) {
                droppedOnWorld = carried;
            } else if (carriedPainter != null) {
                g.nextStratum();
                carriedPainter.paint(carried, (int) mx, (int) my);
            }
        }
        if (filtering != (popup != null && popup.filter)) {
            filtering = !filtering;
            if (filtering) {
                mc.textInputManager().startTextInput(this);
            } else if (focus == null) {
                mc.textInputManager().stopTextInput(this);
                preedit = "";
            }
        }
        clips.clear();
        g.pose().popMatrix();
        if (event != null && !event.down && event.button == 1 || event == null && !leftDown) {
            active = null;
            carried = null;
            carrying = false;
        }
        wheel = 0;
        List<Runnable> run = List.copyOf(later);
        later.clear();
        run.forEach(Runnable::run);
        if (laid.size() > 6000) {
            laid.clear();
        }
    }

    private static Style style(String name) {
        return Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath(LinkBuilderClient.MOD_ID, name)));
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public double mouseX() {
        return mx;
    }

    public double mouseY() {
        return my;
    }

    public int accent() {
        return Prefs.get().theme.accent | 0xFF000000;
    }

    /** Whether the mouse is on the world rather than on the interface. Valid after drawing. */
    public boolean overWorld() {
        return !overUi && popup == null && active == null;
    }

    /** The mouse event nothing in the interface used: {@code [button, down ? 1 : 0]} or null. */
    public int[] worldEvent() {
        if (event == null || event.down && !overWorld()) {
            return null;
        }
        return new int[] { event.button, event.down ? 1 : 0 };
    }

    // --------------------------------------------------------------- primitives

    private boolean hidden(int x0, int y0, int x1, int y1) {
        Clip c = clips.peek();
        return x1 <= c.x0 || y1 <= c.y0 || x0 >= c.x1 || y0 >= c.y1;
    }

    public void rect(int x0, int y0, int rw, int rh, int color) {
        if (rw > 0 && rh > 0 && !hidden(x0, y0, x0 + rw, y0 + rh)) {
            g.fill(x0, y0, x0 + rw, y0 + rh, color);
        }
    }

    /** Filled box with its corner pixels left out, which reads as a small rounding. */
    private void box(int x0, int y0, int rw, int rh, int color) {
        rect(x0 + 1, y0, rw - 2, 1, color);
        rect(x0, y0 + 1, rw, rh - 2, color);
        rect(x0 + 1, y0 + rh - 1, rw - 2, 1, color);
    }

    private void frame(int x0, int y0, int rw, int rh, int color) {
        rect(x0, y0, rw, 1, color);
        rect(x0, y0 + rh - 1, rw, 1, color);
        rect(x0, y0 + 1, 1, rh - 2, color);
        rect(x0 + rw - 1, y0 + 1, 1, rh - 2, color);
    }

    private void pushClip(int x0, int y0, int rw, int rh) {
        Clip c = clips.peek();
        Clip n = new Clip(Math.max(c.x0, x0), Math.max(c.y0, y0), Math.min(c.x1, x0 + rw), Math.min(c.y1, y0 + rh));
        clips.push(n);
        if (!n.empty()) { // the game fails on empty scissors
            g.enableScissor(n.x0, n.y0, n.x1, n.y1);
        }
    }

    private void popClip() {
        if (!clips.pop().empty()) {
            g.disableScissor();
        }
    }

    private float advance(FormattedCharSequence c) {
        return font.getSplitter().stringWidth(c);
    }

    /** The game's box for unknown characters is equally wide at every size, a real character is not. */
    private boolean missing(int code, int size) {
        Style s = style("ui_" + size);
        return advance(FormattedCharSequence.codepoint(code, s)) == advance(FormattedCharSequence.codepoint(0xFFFF, s));
    }

    private Glyph glyph(int code, Style style) {
        return (style == iconStyle ? iconGlyphs : uiGlyphs).computeIfAbsent(code, c -> {
            FormattedCharSequence own = FormattedCharSequence.codepoint(c, style);
            float w = advance(own);
            if (style == uiStyle && missing(c, 100) && missing(c, 200)) {
                FormattedCharSequence game = FormattedCharSequence.codepoint(c, Style.EMPTY);
                int zoom = Math.max(1, Math.round(scale * 1.4f / 100));
                return new Glyph(game, advance(game) * zoom, zoom);
            }
            return new Glyph(own, w, 1);
        });
    }

    private Laid lay(String s, Style style) {
        return laid.computeIfAbsent(style == iconStyle ? "\0" + s : s, k -> {
            int[] codes = s.codePoints().toArray();
            Glyph[] glyphs = new Glyph[codes.length];
            int[] at = new int[codes.length];
            float px = 0;
            for (int i = 0; i < codes.length; i++) {
                glyphs[i] = glyph(codes[i], style);
                at[i] = Math.round(px);
                px += glyphs[i].advance;
            }
            return new Laid(glyphs, at, (int) Math.ceil(px * 100 / scale));
        });
    }

    /** Every character starts on a whole screen pixel: in between, the game's font drawing loses strokes. */
    private void draw(Laid l, int tx, int baseline, int color) {
        int px = Math.round(tx * scale / 100f), py = Math.round(baseline * scale / 100f);
        g.pose().pushMatrix();
        g.pose().scale(100f / scale, 100f / scale);
        for (int i = 0; i < l.glyphs.length; i++) {
            Glyph c = l.glyphs[i];
            if (c.zoom == 1) {
                g.text(font, c.text, px + l.at[i], py - 7, color, false);
            } else {
                g.pose().pushMatrix();
                g.pose().translate(px + l.at[i], py - 7 * c.zoom);
                g.pose().scale(c.zoom, c.zoom);
                g.text(font, c.text, 0, 0, color, false);
                g.pose().popMatrix();
            }
        }
        g.pose().popMatrix();
    }

    private static String clean(String s) {
        return s.indexOf('§') < 0 ? s : s.replaceAll("§.", "");
    }

    public int textWidth(String s) {
        return lay(clean(s), uiStyle).width;
    }

    /** One line of text, vertically centred on a row. */
    public void text(String s, int tx, int top, int rowHeight, int color) {
        raw(clean(s), tx, top, rowHeight, color);
    }

    public void icon(String glyph, int cx, int cy, int color) {
        Laid l = lay(glyph, iconStyle);
        if (!hidden(cx - 10, cy - 10, cx + 10, cy + 10)) {
            draw(l, cx - l.width / 2, cy + 9, color);
        }
    }

    /** Lines no wider than {@code max}, broken at spaces where possible. */
    private List<String> wrap(String text, int max) {
        List<String> out = new ArrayList<>();
        for (String rest : clean(text).split("\n")) {
            while (textWidth(rest) > max) {
                int n = Math.max(1, fitting(rest, max, "")), space = rest.lastIndexOf(' ', n);
                int cut = space > 0 ? space : n;
                out.add(rest.substring(0, cut));
                rest = rest.substring(cut).stripLeading();
            }
            out.add(rest);
        }
        return out;
    }

    /** How many characters fit, with {@code tail} after them. */
    private int fitting(String s, int max, String tail) {
        int[] codes = s.codePoints().toArray();
        float px = 0, room = max * scale / 100f - (tail.isEmpty() ? 0 : glyph(tail.codePointAt(0), uiStyle).advance);
        int chars = 0;
        for (int c : codes) {
            px += glyph(c, uiStyle).advance;
            if (px > room) {
                break;
            }
            chars += Character.charCount(c);
        }
        return chars;
    }

    /** Shortened with … to fit. */
    public String fit(String s, int max) {
        if (textWidth(s) <= max) {
            return s;
        }
        String c = clean(s);
        return c.substring(0, fitting(c, max, "…")) + "…";
    }

    private void fitText(String s, int tx, int top, int rowHeight, int max, int color) {
        String f = fit(s, max);
        text(f, tx, top, rowHeight, color);
        if (!f.equals(s) && hover(tx, top, max, rowHeight)) {
            tip = s;
        }
    }

    public GuiGraphicsExtractor graphics() {
        return g;
    }

    public boolean visible(int x0, int y0, int rw, int rh) {
        return !hidden(x0, y0, x0 + rw, y0 + rh);
    }

    private boolean inside(int x0, int y0, int rw, int rh) {
        Clip c = clips.peek();
        return mx >= Math.max(x0, c.x0) && my >= Math.max(y0, c.y0) && mx < Math.min(x0 + rw, c.x1) && my < Math.min(y0 + rh, c.y1);
    }

    public boolean hover(int x0, int y0, int rw, int rh) {
        return (popup == null || inPopup) && active == null && inside(x0, y0, rw, rh);
    }

    /** Left press inside the area; using it keeps it from everything drawn later. */
    public boolean click(int x0, int y0, int rw, int rh) {
        return press(x0, y0, rw, rh) > 0;
    }

    /** @return 0 none, 1 click, 2 double click */
    public int press(int x0, int y0, int rw, int rh) {
        if (event == null || !event.down || event.button != 1 || !hover(x0, y0, rw, rh)) {
            return 0;
        }
        int n = event.twice ? 2 : 1;
        event = null;
        return n;
    }

    /** Right press inside the area, for menus of things. */
    public boolean rightClick(int x0, int y0, int rw, int rh) {
        if (event == null || !event.down || event.button != 3 || !hover(x0, y0, rw, rh)) {
            return false;
        }
        event = null;
        return true;
    }

    // ------------------------------------------------------------ drag and drop

    @FunctionalInterface
    public interface CarryPainter {
        void paint(String value, int cx, int cy);
    }

    private String carried, carriedFrom, droppedOnWorld;
    private double carryX, carryY;
    private boolean carrying;
    private CarryPainter carriedPainter;

    /** Draws what is being dragged, at the mouse. */
    public void carryPainter(CarryPainter p) {
        carriedPainter = p;
    }

    /** Only kept while the game tests run. */
    private static final Map<String, double[]> SOURCES = System.getProperty("fabric.client.gametest") == null ? null : new HashMap<>();

    /** Middle of something that was drawn by {@link #source}, by its id or {@code =value}. */
    public double[] sourceAt(String id) {
        return SOURCES.get(id);
    }

    /** Something that can be clicked, or dragged onto a field or the world. @return clicks: 0 until the button is released without dragging */
    public int source(String id, String value, int x0, int y0, int rw, int rh) {
        if (SOURCES != null) {
            double[] at = { x0 + rw / 2.0, y0 + rh / 2.0 };
            SOURCES.put(id, at);
            SOURCES.put("=" + value, at);
        }
        boolean twice = event != null && event.twice;
        if (press(x0, y0, rw, rh) > 0) {
            carry(id, value);
            return twice ? 2 : 0;
        }
        if (id.equals(carriedFrom) && carried != null && !carrying && event != null && !event.down && event.button == 1) {
            carried = null;
            event = null;
            active = null;
            return 1;
        }
        return 0;
    }

    /** Starts dragging something, also from the world. */
    public void carry(String id, String value) {
        active = "carry";
        carried = value;
        carriedFrom = id;
        carryX = mx;
        carryY = my;
        carrying = false;
        leftDown = true;
    }

    public boolean carrying() {
        return carrying && carried != null;
    }

    /** What has just been dropped on the area, or {@code null}; marks the area while something is dragged over it. */
    public String dropped(int x0, int y0, int rw, int rh) {
        if (!carrying || carried == null || !inside(x0, y0, rw, rh)) {
            return null;
        }
        if (event != null && !event.down && event.button == 1) {
            String v = carried;
            carried = null;
            carrying = false;
            active = null;
            event = null;
            return v;
        }
        frame(x0, y0, rw, rh, accent());
        return null;
    }

    /** What has just been dropped on the world, or {@code null}. Valid after drawing. */
    public String droppedOnWorld() {
        return droppedOnWorld;
    }

    /** Marks an area as interface: the world does not see the mouse there. */
    public void cover(int x0, int y0, int rw, int rh) {
        overUi |= inside(x0, y0, rw, rh);
        covers.add(new int[] { x0, y0, rw, rh });
    }

    /** Areas marked as interface in this frame and in the last one finished. */
    private List<int[]> covers = new ArrayList<>(), lastCovers = new ArrayList<>();

    /**
     * Whether a point in screen coordinates (as mouse events give them) lay on the interface in the last frame.
     * Wheel turns arrive between frames, perhaps somewhere else than where the next frame finds the mouse.
     */
    public boolean coveredAt(double screenX, double screenY) {
        double x = toUnits(screenX), y = toUnits(screenY);
        for (int[] c : lastCovers) {
            if (x >= c[0] && y >= c[1] && x < c[0] + c[2] && y < c[1] + c[3]) {
                return true;
            }
        }
        return popup != null;
    }

    public void tip(String s) {
        tip = s;
    }

    private void cursor(CursorType type) {
        g.requestCursor(type);
    }

    // ------------------------------------------------------------------- panels

    /** Starts a scrolling column; everything until {@link #endPanel} goes into it. */
    public void beginPanel(String id, int px, int py, int pw, int ph) {
        cover(px, py, pw, ph);
        rect(px, py, pw, ph, PANEL);
        pushClip(px, py, pw, ph);
        scope = id;
        panelX = px;
        panelY = py;
        panelW = pw;
        panelH = ph;
        int max = Math.max(0, contents.getOrDefault(id, 0) - ph);
        double s = Math.clamp(scrolls.getOrDefault(id, 0.0), 0, max);
        scrolls.put(id, s);
        x = px + PAD;
        y = py - (int) s;
        w = pw - PAD * 2;
    }

    private int panelX, panelY, panelW, panelH;

    public void endPanel() {
        String id = scope;
        int content = y + (int) (double) scrolls.get(id) - panelY + PAD;
        contents.put(id, content);
        popClip();
        scrolls.put(id, scrollbar("bar:" + id, panelX, panelY, panelW, panelH, content, scrolls.get(id)));
        scope = "";
    }

    /** Draws a scroll bar at the right edge, handles wheel and dragging. @return the new offset */
    private double scrollbar(String id, int px, int py, int pw, int ph, int content, double offset) {
        int max = content - ph;
        if (max <= 0 || ph <= 0) {
            return 0;
        }
        if (wheel != 0 && hover(px, py, pw, ph)) {
            offset = Math.clamp(offset - wheel * 60, 0, max);
            wheel = 0;
        }
        int len = Math.max(24, (int) ((long) ph * ph / content)), bx = px + pw - 7;
        int by = py + (int) ((ph - len) * offset / max);
        if (click(bx - 2, py, 9, ph)) {
            active = id;
            activeX = my - by;
            if (my < by || my > by + len) {
                activeX = len / 2.0;
            }
        }
        if (id.equals(active)) {
            offset = Math.clamp((my - activeX - py) * max / Math.max(1, ph - len), 0, max);
            by = py + (int) ((ph - len) * offset / max);
        }
        box(bx, by + 1, 5, len - 2, id.equals(active) || hover(bx - 2, py, 9, ph) ? MUTED : HOVER);
        return offset;
    }

    /** A draggable vertical edge between panels. @return the new position */
    public int splitter(String id, int at, int py, int ph) {
        cover(at - 3, py, 6, ph);
        boolean hot = id.equals(active) || hover(at - 3, py, 6, ph);
        if (click(at - 3, py, 6, ph)) {
            active = id;
        }
        if (hot) {
            cursor(CursorTypes.RESIZE_EW);
            rect(at - 1, py, 2, ph, accent());
        }
        return id.equals(active) ? (int) mx : at;
    }

    public int columnWidth() {
        return w;
    }

    public int cursorX() {
        return x;
    }

    public int cursorY() {
        return y;
    }

    /** Space left to the bottom of the panel without scrolling. */
    public int heightLeft() {
        return panelY + panelH - y - PAD;
    }

    /** Reserves height for something the caller draws. @return its top */
    public int reserve(int h) {
        int top = y;
        y += h + GAP;
        return top;
    }

    /** Collapsible heading. @return whether its contents should be drawn */
    public boolean section(String key, String title) {
        y += y > panelY - scrolls.getOrDefault(scope, 0.0) + 1 ? 8 : 0;
        Set<String> closed = Prefs.get().closedSections;
        boolean open = !closed.contains(key);
        boolean hot = hover(panelX, y, panelW, ROW);
        rect(panelX, y, panelW, ROW, hot ? BUTTON : HEADER);
        rect(panelX, y, panelW, 1, BORDER);
        icon(open ? Icon.EXPANDED : Icon.COLLAPSED, panelX + 14, y + ROW / 2, MUTED);
        fitText(title, panelX + 28, y, ROW, panelW - 36, LIGHT);
        if (click(panelX, y, panelW, ROW)) {
            if (open) {
                closed.add(key);
            } else {
                closed.remove(key);
            }
        }
        y += ROW + (open ? 8 : 0);
        return open;
    }

    /** What follows is moved in by some units, or back with a negative number. */
    public void indent(int by) {
        x += by;
        w -= by;
    }

    /** Whether the mouse holds a control or a field is being typed into: values are not final yet. */
    public boolean busy() {
        return active != null || focus != null;
    }

    /** Wrapped, quiet text. */
    public void note(String s) {
        for (String line : wrap(s, w)) {
            raw(line, x, y, 18, MUTED);
            y += 18;
        }
        y += GAP;
    }

    // ------------------------------------------------------------------ buttons

    private boolean button(String icon, String label, boolean on, int bx, int by, int bw, int bh) {
        boolean hot = hover(bx, by, bw, bh);
        box(bx, by, bw, bh, on ? accent() : hot ? HOVER : BUTTON);
        int color = on || hot ? LIGHT : TEXT;
        int iconW = icon == null ? 0 : 22, tw = Math.min(textWidth(label), bw - iconW - 8);
        int tx = bx + (bw - tw - iconW) / 2;
        if (icon != null) {
            icon(icon, label.isEmpty() ? bx + bw / 2 : tx + 8, by + bh / 2, color);
        }
        if (!label.isEmpty()) {
            fitText(label, tx + iconW, by, bh, bw - iconW - 8, color);
        }
        if (hot) {
            cursor(CursorTypes.POINTING_HAND);
        }
        return click(bx, by, bw, bh);
    }

    /** Buttons side by side, wrapping into as many rows as their texts need. */
    public void buttons(Button... all) {
        int i = 0;
        while (i < all.length) {
            int n = 0, used = 0;
            while (i + n < all.length) {
                int need = textWidth(all[i + n].label) + 20 + (all[i + n].icon == null ? 0 : 22) + (n > 0 ? GAP : 0);
                if (n > 0 && used + need > w) {
                    break;
                }
                used += need;
                n++;
            }
            int extra = Math.max(0, w - used), bx = x;
            for (int k = 0; k < n; k++) {
                Button b = all[i + k];
                int bw = textWidth(b.label) + 20 + (b.icon == null ? 0 : 22) + extra * (k + 1) / n - extra * k / n;
                bw = Math.min(bw, x + w - bx);
                if (b.preview && hover(bx, y, bw, ROW)) {
                    hovered = b.action;
                }
                if (button(b.icon, b.label, b.on, bx, y, bw, ROW)) {
                    later.add(b.action);
                }
                bx += bw + GAP;
            }
            y += ROW + GAP;
            i += n;
        }
    }

    /** Icon button for tool bars, at a fixed place. */
    public boolean tool(String glyph, String tooltip, boolean on, int bx, int by, int size) {
        boolean hot = hover(bx, by, size, size);
        if (on || hot) {
            box(bx, by, size, size, on ? BUTTON : HEADER);
        }
        if (on) {
            rect(bx + 2, by + size - 2, size - 4, 2, accent());
        }
        icon(glyph, bx + size / 2, by + size / 2, on ? accent() : hot ? LIGHT : TEXT);
        if (hot) {
            tip = tooltip;
            cursor(CursorTypes.POINTING_HAND);
        }
        return click(bx, by, size, size);
    }

    /** Flat text entry of a menu or tab bar. @return clicked */
    public boolean tab(String glyph, String label, boolean on, int bx, int by, int bw, int bh) {
        boolean hot = hover(bx, by, bw, bh);
        if (on || hot) {
            rect(bx, by, bw, bh, on ? PANEL : HEADER);
        }
        if (on) {
            rect(bx, by, bw, 2, accent());
        }
        int tx = bx + 10;
        if (glyph != null) {
            icon(glyph, label.isEmpty() ? bx + bw / 2 : bx + 18, by + bh / 2, on ? accent() : TEXT);
            tx = bx + 34;
        }
        text(label, tx, by, bh, on || hot ? LIGHT : TEXT);
        return click(bx, by, bw, bh);
    }

    public void checks(Check... all) {
        int widest = 0;
        for (Check c : all) {
            widest = Math.max(widest, textWidth(c.label) + 30);
        }
        int cols = Math.clamp(w / Math.max(1, widest), 1, 3), cw = w / cols;
        for (int i = 0; i < all.length; i++) {
            Check c = all[i];
            int cx = x + i % cols * cw;
            boolean hot = hover(cx, y, cw, ROW - 2);
            icon(c.value ? Icon.CHECKED : Icon.UNCHECKED, cx + 9, y + ROW / 2 - 1, c.value ? accent() : hot ? LIGHT : MUTED);
            fitText(c.label, cx + 24, y, ROW - 2, cw - 28, hot ? LIGHT : TEXT);
            if (click(cx, y, cw, ROW - 2)) {
                later.add(() -> c.set.accept(!c.value));
            }
            if (i % cols == cols - 1 || i == all.length - 1) {
                y += ROW;
            }
        }
        y += 2;
    }

    // ------------------------------------------------------------------- fields

    /** Draws a label and returns the x where its control starts; long labels get their own line. */
    private int label(String s) {
        if (s.isEmpty()) {
            return x;
        }
        int column = Math.min(120, w * 2 / 5);
        if (textWidth(s) <= column - 6) {
            text(s, x, y, ROW, TEXT);
            return x + column;
        }
        fitText(s, x, y, 20, w, TEXT);
        y += 20;
        return x;
    }

    public void text(String id, String label, String value, String hint, Consumer<String> set) {
        int fx = label(label);
        input(scope + "/" + id, value, hint, set, fx, y, x + w - fx, 8192, null);
        y += ROW + GAP;
    }

    /** Single-line text box anywhere. */
    public void input(String id, String value, String hint, Consumer<String> set, int fx, int fy, int fw, int limit, Runnable onStart) {
        boolean editing = id.equals(focus);
        boolean hot = hover(fx, fy, fw, ROW);
        box(fx, fy, fw, ROW, editing ? accent() : hot ? HOVER : BORDER);
        box(fx + 1, fy + 1, fw - 2, ROW - 2, DARK);
        if (hot) {
            cursor(CursorTypes.IBEAM);
        }
        int inner = fw - 14, tx = fx + 7;
        if (hot && !editing && !hint.isEmpty()) {
            tip = hint;
        }
        String drop = dropped(fx, fy, fw, ROW);
        if (drop != null) {
            blur();
            String next = mc.hasShiftDown() && !value.isBlank() ? value + "," + drop : drop;
            later.add(() -> set.accept(next));
            editing = false;
        }
        int press = press(fx, fy, fw, ROW);
        if (press > 0) {
            pendingBlur = false;
            if (!editing) {
                blur();
                focus(id, new TextEdit(value, false, limit), set);
                textScroll.put(id, 0);
                editing = true;
            } else if (press == 2) {
                edit.selectWord();
            } else {
                edit.move(indexAt(edit.text, mx - tx + textScroll.getOrDefault(id, 0)), false);
                active = id;
            }
        }
        if (!editing) {
            seen.add(id);
            if (value.isEmpty()) {
                text(fit(hint, inner), tx, fy, ROW, FAINT);
            } else {
                text(fit(value, inner), tx, fy, ROW, LIGHT);
            }
            return;
        }
        seen.add(id);
        editSet = set;
        if (id.equals(active)) {
            edit.move(indexAt(edit.text, mx - tx + textScroll.getOrDefault(id, 0)), true);
        }
        String before = edit.text.substring(0, edit.caret);
        int caretX = rawWidth(before + preedit);
        int off = textScroll.getOrDefault(id, 0);
        off = Math.max(0, Math.min(caretX, Math.max(off, caretX - inner + 2)));
        textScroll.put(id, off);
        pushClip(fx + 3, fy + 2, fw - 6, ROW - 4);
        editedLine(edit.text, 0, edit.text.length(), tx - off, fy, ROW);
        popClip();
        imeArea(tx - off + caretX, fy);
    }

    /** One line of the field being edited, with selection, caret and unfinished input. */
    private void editedLine(String all, int start, int end, int tx, int ty, int rowHeight) {
        String line = all.substring(start, end);
        boolean here = edit.caret >= start && edit.caret <= end;
        int from = Math.clamp(edit.from(), start, end) - start, to = Math.clamp(edit.to(), start, end) - start;
        if (from != to) {
            int a = rawWidth(line.substring(0, from));
            rect(tx + a, ty + 4, rawWidth(line.substring(0, to)) - a, rowHeight - 8, accent() & 0x00FFFFFF | 0x80000000);
        }
        if (here && !preedit.isEmpty()) {
            int c = edit.caret - start, a = rawWidth(line.substring(0, c)), b = rawWidth(line.substring(0, c) + preedit);
            line = line.substring(0, c) + preedit + line.substring(c);
            rect(tx + a, ty + rowHeight - 5, b - a, 1, accent());
        }
        words(line, tx, ty, rowHeight);
        if (here && (System.currentTimeMillis() - caretSince) % 1000 < 500) {
            rect(tx + rawWidth(line.substring(0, edit.caret - start + preedit.length())), ty + 4, 1, rowHeight - 8, LIGHT);
        }
    }

    private boolean highlight;
    private static final java.util.regex.Pattern WORDS = java.util.regex.Pattern.compile("(--.*)|(\"(?:[^\"\\\\]|\\\\.)*\"?|'(?:[^'\\\\]|\\\\.)*'?)|(\\$[^$]*\\$?)|"
            + "\\b(and|break|do|else|elseif|end|false|for|function|goto|if|in|local|nil|not|or|repeat|return|then|true|until|while)\\b|\\b(\\d[\\w.]*)|\\b(\\w+)(?=\\s*\\()");
    private static final int[] WORD_DARK = { 0xFF7F8898, 0xFF98C379, 0xFFE5C07B, 0xFFC678DD, 0xFFD19A66, 0xFF61AFEF },
            WORD_LIGHT = { 0xFF7A8292, 0xFF3F7F2F, 0xFF95690B, 0xFF9A2FB5, 0xFFB5560B, 0xFF1F66C0 };

    /** One line of text, in the colours of Lua inside a script. */
    private void words(String line, int tx, int ty, int rowHeight) {
        if (!highlight || line.isBlank()) {
            raw(line, tx, ty, rowHeight, LIGHT);
            return;
        }
        int[] colors = Prefs.get().theme.lightBase ? WORD_LIGHT : WORD_DARK;
        var m = WORDS.matcher(line);
        int at = 0;
        while (m.find()) {
            raw(line.substring(at, m.start()), tx + rawWidth(line.substring(0, at)), ty, rowHeight, LIGHT);
            int g = 1;
            while (m.group(g) == null) {
                g++;
            }
            raw(m.group(), tx + rawWidth(line.substring(0, m.start())), ty, rowHeight, colors[g - 1]);
            at = m.end();
        }
        raw(line.substring(at), tx + rawWidth(line.substring(0, at)), ty, rowHeight, LIGHT);
    }

    private int rawWidth(String s) {
        return lay(s, uiStyle).width;
    }

    /** Typed text: § is an ordinary character here. */
    private void raw(String s, int tx, int top, int rowHeight, int color) {
        Laid l = lay(s, uiStyle);
        if (!hidden(tx, top, tx + l.width, top + rowHeight)) {
            draw(l, tx, top + rowHeight / 2 + 5, color);
        }
    }

    private int indexAt(String s, double px) {
        int i = 0;
        while (i < s.length()) {
            int next = s.offsetByCodePoints(i, 1);
            if ((rawWidth(s.substring(0, i)) + rawWidth(s.substring(0, next))) / 2.0 > px) {
                break;
            }
            i = next;
        }
        return i;
    }

    private void imeArea(int cx, int cy) {
        mc.textInputManager().setTextInputArea((int) toGui(cx), (int) toGui(cy), (int) toGui(cx + 2), (int) toGui(cy + ROW));
    }

    /** Multi-line text box as wide as the column. */
    public void area(String id, String value, String hint, int h, Consumer<String> set) {
        area(id, value, hint, h, set, false, 0);
    }

    /** A script: line numbers, coloured words, and the line with the error. @param error from 1; 0 = none */
    public void code(String id, String value, String hint, int h, int error, Consumer<String> set) {
        area(id, value, hint, h, set, true, error);
    }

    private void area(String id, String value, String hint, int h, Consumer<String> set, boolean code, int error) {
        String key = scope + "/" + id;
        seen.add(key);
        boolean editing = key.equals(focus);
        int top = y, line = 18, tx = x + 7;
        box(x, top, w, h, editing ? accent() : BORDER);
        box(x + 1, top + 1, w - 2, h - 2, DARK);
        String all = editing ? edit.text : value;
        int lines = 1 + (int) all.chars().filter(c -> c == '\n').count();
        int numbers = code ? textWidth(Integer.toString(lines)) + 12 : 0;
        tx += numbers;
        if (code) {
            rect(x + 1, top + 1, numbers + 2, h - 2, BACK);
        }
        double off = scrollbar("bar:" + key, x, top + 2, w, h - 4, lines * line + 8, scrolls.getOrDefault(key, 0.0));
        int side = editing ? textScroll.getOrDefault(key, 0) : 0;
        if (hover(x, top, w, h)) {
            cursor(CursorTypes.IBEAM);
        }
        int press = press(x, top, w, h);
        if (press > 0) {
            pendingBlur = false;
            if (!editing) {
                blur();
                focus(key, new TextEdit(value, true, 24 * 1024), set);
                editing = true;
            }
            edit.move(areaIndex(all, (int) ((my - top - 4 + off) / line), mx - tx + side), false);
            if (press == 2) {
                edit.selectWord();
            } else {
                active = key;
            }
        }
        if (editing) {
            editSet = set;
            if (key.equals(active)) {
                edit.move(areaIndex(all, (int) ((my - top - 4 + off) / line), mx - tx + side), true);
            }
            // Keep the caret in view, but only after it moved: the wheel may look elsewhere.
            int row = (int) all.substring(0, edit.caret).chars().filter(c -> c == '\n').count();
            int cx = rawWidth(all.substring(edit.lineStart(edit.caret), edit.caret) + preedit);
            if (System.currentTimeMillis() - caretSince < 60) {
                off = Math.max(Math.min(off, row * line), row * line + line + 8 - (h - 4));
                off = Math.max(0, off);
            }
            side = Math.max(0, Math.min(cx, Math.max(side, cx - (w - 24 - numbers))));
            textScroll.put(key, side);
            imeArea(tx + cx - side, top + 4 + row * line - (int) off);
        }
        scrolls.put(key, off);
        if (code) {
            pushClip(x + 2, top + 2, numbers, h - 4);
            for (int i = (int) (off / line); i < lines && i * line - off < h; i++) {
                String n = Integer.toString(i + 1);
                raw(n, x + numbers - 4 - textWidth(n), top + 4 - (int) off + i * line, line, i + 1 == error ? 0xFFFF6B6B : FAINT);
            }
            popClip();
        }
        pushClip(x + 2 + numbers, top + 2, w - 10 - numbers, h - 4);
        if (error > 0) {
            rect(x + numbers, top + 4 - (int) off + (error - 1) * line, w, line, 0x50FF3030);
        }
        highlight = code;
        int start = 0, ty = top + 4 - (int) off;
        while (start <= all.length()) {
            int end = all.indexOf('\n', start);
            end = end < 0 ? all.length() : end;
            if (!hidden(x, ty, x + w, ty + line)) {
                if (editing) {
                    editedLine(all, start, end, tx - side, ty, line);
                } else {
                    words(all.substring(start, end), tx, ty, line);
                }
            }
            ty += line;
            start = end + 1;
        }
        highlight = false;
        if (all.isEmpty() && preedit.isEmpty()) {
            int hy = top + 4;
            for (String l : hint.split("\n")) {
                raw(l, tx, hy, line, FAINT);
                hy += line;
            }
        }
        popClip();
        y += h + GAP;
    }

    private int areaIndex(String all, int row, double px) {
        int start = 0;
        for (int i = 0; i < row; i++) {
            int next = all.indexOf('\n', start);
            if (next < 0) {
                break;
            }
            start = next + 1;
        }
        int end = all.indexOf('\n', start);
        return start + indexAt(all.substring(start, end < 0 ? all.length() : end), px);
    }

    public static String format(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) {
            return Long.toString((long) d);
        }
        String s = String.format(Locale.ROOT, "%.3f", d);
        return s.replaceAll("0+$", "");
    }

    public static double parse(String v, double def) {
        try {
            double d = Double.parseDouble(v.trim());
            return Double.isFinite(d) ? d : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** What is typed into a number box may be a sum such as {@code 16*3+1}. */
    private static double calculate(String v) {
        double d = parse(v, Double.NaN);
        if (Double.isNaN(d) && !v.isBlank()) {
            try {
                d = dev.seraphicness.linkbuilder.common.expr.Expression.parse(v).eval();
            } catch (RuntimeException unfinished) {
                return Double.NaN;
            }
        }
        return Double.isFinite(d) ? d : Double.NaN;
    }

    /** The number box clicked with Ctrl: what is typed there may go beyond the limits. */
    private String unlimited;

    /** Number box: drag sideways to change, click to type. */
    private void number(String id, double value, double step, double min, double max, int axis, DoubleConsumer set, int fx, int fw) {
        if (id.equals(focus)) {
            input(id, format(value), "", v -> {
                double d = calculate(v);
                if (!Double.isNaN(d)) {
                    set.accept(id.equals(unlimited) ? d : Math.clamp(d, min, max));
                }
            }, fx, y, fw, 32, null);
            return;
        }
        boolean hot = hover(fx, y, fw, ROW), mine = id.equals(active);
        box(fx, y, fw, ROW, mine ? accent() : hot ? HOVER : BORDER);
        box(fx + 1, y + 1, fw - 2, ROW - 2, DARK);
        if (axis >= 0) {
            rect(fx + 1, y + ROW - 3, fw - 2, 2, AXIS[axis]);
        } else if (max - min <= 1000 && max > min) {
            // Bounded numbers show how far along they are.
            rect(fx + 1, y + ROW - 3, (int) ((fw - 2) * (Math.clamp(value, min, max) - min) / (max - min)), 2, accent());
        }
        String s = fit(format(value), fw - 8);
        text(s, fx + (fw - textWidth(s)) / 2, y, ROW, LIGHT);
        if (hot || mine) {
            cursor(CursorTypes.RESIZE_EW);
        }
        if (click(fx, y, fw, ROW)) {
            active = id;
            activeX = mx;
            activeValue = value;
            activeMoved = false;
        }
        if (mine) {
            activeMoved |= Math.abs(mx - activeX) > 3;
            if (activeMoved) {
                double v = activeValue + Math.round((mx - activeX) / 5) * step;
                set.accept(Math.clamp(Math.round(v / step) * step, min, max));
            }
            if (event != null && !event.down && event.button == 1 && !activeMoved) {
                unlimited = mc.hasControlDown() ? id : null;
                focus(id, new TextEdit(format(value), false, 32), v -> {
                });
                textScroll.put(id, 0);
                seen.add(id);
            }
        }
    }

    public void number(String id, String label, double value, double step, double min, double max, DoubleConsumer set) {
        int fx = label(label);
        number(scope + "/" + id, value, step, min, max, -1, set, fx, x + w - fx);
        y += ROW + GAP;
    }

    @FunctionalInterface
    public interface VectorSet {
        void set(int axis, double value);
    }

    /** X, Y and Z side by side in their colours. */
    public void vector(String id, String label, double[] value, double step, double min, double max, VectorSet set) {
        int fx = label(label), total = x + w - fx, cw = (total - GAP * 2) / 3;
        for (int i = 0; i < 3; i++) {
            int axis = i;
            number(scope + "/" + id + i, value[i], step, min, max, i, v -> set.set(axis, v), fx + i * (cw + GAP), cw);
        }
        y += ROW + GAP;
    }

    public void select(String id, String label, String value, List<String> options, Function<String, String> name, Consumer<String> set) {
        int fx = label(label), fw = x + w - fx;
        String key = scope + "/" + id;
        boolean hot = hover(fx, y, fw, ROW), open = popup != null && popup.id.equals(key);
        box(fx, y, fw, ROW, hot || open ? HOVER : BUTTON);
        fitText(name.apply(value), fx + 10, y, ROW, fw - 32, LIGHT);
        icon(Icon.DROPDOWN, fx + fw - 13, y + ROW / 2, MUTED);
        if (hot) {
            cursor(CursorTypes.POINTING_HAND);
        }
        if (click(fx, y, fw, ROW)) {
            menu(key, fx, y + ROW, fw, ROW, options.stream()
                    .map(o -> new Item(name.apply(o), "", o.equals(value), () -> set.accept(o))).toList(), options.size() > 8);
        }
        y += ROW + GAP;
    }

    /** Colour as ARGB hex with a sample. */
    public void color(String id, String label, int argb, Consumer<Integer> set) {
        int fx = label(label);
        box(fx, y, ROW, ROW, BORDER);
        rect(fx + 2, y + 2, ROW - 4, ROW - 4, argb | 0xFF000000);
        input(scope + "/" + id, String.format("%08X", argb), "", v -> {
            try {
                set.accept((int) Long.parseLong(v.trim(), 16));
            } catch (NumberFormatException ignored) {
                // still typing
            }
        }, fx + ROW + GAP, y, x + w - fx - ROW - GAP, 8, null);
        y += ROW + GAP;
    }

    /** Hue, saturation and brightness as the picker left them: black and grey have none of their own. */
    private final Map<String, float[]> hues = new HashMap<>();

    /** A field of all shades and a strip of all hues, with the numbers below. */
    public void picker(String id, int rgb, Consumer<Integer> set) {
        String key = scope + "/" + id;
        float[] hsb = hues.computeIfAbsent(key, k -> new float[3]);
        if ((java.awt.Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xFFFFFF) != (rgb & 0xFFFFFF)) {
            java.awt.Color.RGBtoHSB(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, hsb);
        }
        int top = y, h = 130, sw = w - 28, n = Math.max(1, sw / 4);
        for (int i = 0; i < n; i++) {
            int x0 = x + i * sw / n, x1 = x + (i + 1) * sw / n;
            if (!hidden(x0, top, x1, top + h)) {
                g.fillGradient(x0, top, x1, top + h, java.awt.Color.HSBtoRGB(hsb[0], i / (float) (n - 1 < 1 ? 1 : n - 1), 1), 0xFF000000);
            }
        }
        for (int i = 0; i < 12; i++) {
            if (!hidden(x + sw + 8, top, x + w, top + h)) {
                g.fillGradient(x + sw + 8, top + i * h / 12, x + w, top + (i + 1) * h / 12, java.awt.Color.HSBtoRGB(i / 12f, 1, 1), java.awt.Color.HSBtoRGB((i + 1) / 12f, 1, 1));
            }
        }
        if (click(x, top, sw, h)) {
            active = key + ":shade";
        }
        if (click(x + sw + 8, top, 20, h)) {
            active = key + ":hue";
        }
        if ((key + ":shade").equals(active)) {
            hsb[1] = (float) Math.clamp((mx - x) / sw, 0, 1);
            hsb[2] = (float) Math.clamp(1 - (my - top) / h, 0, 1);
        }
        if ((key + ":hue").equals(active)) {
            hsb[0] = (float) Math.clamp((my - top) / h, 0, 0.999);
        }
        if (active != null && active.startsWith(key + ":")) {
            set.accept(java.awt.Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xFFFFFF);
        }
        int px = x + (int) (hsb[1] * sw), py = top + (int) ((1 - hsb[2]) * h);
        frame(px - 4, py - 4, 9, 9, 0xFF000000);
        frame(px - 3, py - 3, 7, 7, 0xFFFFFFFF);
        frame(x + sw + 7, top + (int) (hsb[0] * h) - 2, 22, 5, LIGHT);
        y += h + GAP + 2;
        input(key + ":hex", String.format("#%06X", rgb & 0xFFFFFF), "", v -> {
            String t = v.trim().replace("#", "");
            if (t.matches("[0-9a-fA-F]{6}")) {
                set.accept(Integer.parseInt(t, 16));
            }
        }, x + ROW + GAP, y, w - ROW - GAP, 7, null);
        rect(x, y, ROW, ROW, rgb | 0xFF000000);
        y += ROW + GAP;
        vector(id + ":rgb", "RGB", new double[] { rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255 }, 1, 0, 255, (axis, v) -> {
            int shift = 16 - axis * 8;
            set.accept(rgb & ~(255 << shift) & 0xFFFFFF | Math.clamp((int) v, 0, 255) << shift);
        });
        vector(id + ":hsb", "HSB", new double[] { Math.round(hsb[0] * 360), Math.round(hsb[1] * 100), Math.round(hsb[2] * 100) }, 1, 0, 360, (axis, v) -> {
            hsb[axis] = (float) Math.clamp(v / (axis == 0 ? 360 : 100), 0, axis == 0 ? 0.999 : 1);
            set.accept(java.awt.Color.HSBtoRGB(hsb[0], hsb[1], hsb[2]) & 0xFFFFFF);
        });
    }

    /** A row or more of square slots. {@code painter} draws slot i; @return the slot clicked, or -1 */
    public int slots(int count, int size, CellPainter painter) {
        int cols = Math.max(1, (w + 2) / (size + 2)), hit = -1;
        for (int i = 0; i < count; i++) {
            int cx = x + i % cols * (size + 2), cy = y + i / cols * (size + 2);
            boolean hot = hover(cx, cy, size, size);
            box(cx, cy, size, size, hot ? HOVER : DARK);
            painter.paint(i, cx, cy, size, hot);
            if (click(cx, cy, size, size)) {
                hit = i;
            }
        }
        y += (Math.max(1, count) + cols - 1) / cols * (size + 2) + GAP;
        return hit;
    }

    // -------------------------------------------------------------------- lists

    @FunctionalInterface
    public interface RowPainter<T> {
        /** @return width used at the left, the text follows */
        int paint(T row, int rx, int ry);
    }

    /** Scrolling list; only visible rows are drawn. */
    public <T> void list(String id, List<T> rows, int rowHeight, int maxHeight, String empty, Function<T, String> label,
                         Function<T, Boolean> selected, RowPainter<T> painter, java.util.function.BiConsumer<T, Integer> click) {
        list(id, rows, rowHeight, maxHeight, empty, label, selected, painter, click, null);
    }

    /** @param menu what a right click on a row opens; {@code null} = nothing */
    public <T> void list(String id, List<T> rows, int rowHeight, int maxHeight, String empty, Function<T, String> label,
                         Function<T, Boolean> selected, RowPainter<T> painter, java.util.function.BiConsumer<T, Integer> click, Function<T, List<Item>> menu) {
        String key = scope + "/" + id;
        int h = Math.clamp(rows.size() * rowHeight + 4, ROW + 4, Math.max(ROW + 4, maxHeight)), top = y;
        box(x, top, w, h, DARK);
        double off = scrollbar("bar:" + key, x, top + 2, w, h - 4, rows.size() * rowHeight, scrolls.getOrDefault(key, 0.0));
        scrolls.put(key, off);
        boolean bar = rows.size() * rowHeight > h - 4;
        int rw = w - 4 - (bar ? 8 : 0);
        pushClip(x + 2, top + 2, w - 4, h - 4);
        if (rows.isEmpty()) {
            fitText(empty, x + 8, top, h, w - 16, FAINT);
        }
        for (int i = (int) (off / rowHeight); i < rows.size(); i++) {
            int ry = top + 2 + i * rowHeight - (int) off;
            if (ry > top + h) {
                break;
            }
            T r = rows.get(i);
            boolean on = selected.apply(r);
            if (on || hover(x + 2, ry, rw, rowHeight)) {
                rect(x + 2, ry, rw, rowHeight, on ? BUTTON : HEADER);
            }
            if (on) {
                rect(x + 2, ry, 2, rowHeight, accent());
            }
            int used = painter == null ? 0 : painter.paint(r, x + 8, ry);
            fitText(label.apply(r), x + 8 + used, ry, rowHeight, rw - 14 - used, TEXT);
            if (menu != null && rightClick(x + 2, ry, rw, rowHeight)) {
                contextMenu("row:" + key, menu.apply(r));
            }
            int n = press(x + 2, ry, rw, rowHeight);
            if (n > 0) {
                later.add(() -> click.accept(r, n));
            }
        }
        popClip();
        y += h + GAP;
    }

    @FunctionalInterface
    public interface CellPainter {
        void paint(int index, int cx, int cy, int size, boolean hot);
    }

    /** Grid of square cells. @return clicked cell or -1 */
    public int grid(String id, int count, int cell, int h, CellPainter painter) {
        return grid(id, count, cell, h, painter, null, null);
    }

    /**
     * @param value what is dragged out of a cell; {@code null} (also from the function) = the cell is only clicked
     * @param menu  right click on a cell
     */
    public int grid(String id, int count, int cell, int h, CellPainter painter, java.util.function.IntFunction<String> value, java.util.function.IntConsumer menu) {
        String key = scope + "/" + id;
        int top = y, cols = Math.max(1, (w - 12) / cell), rows = (count + cols - 1) / cols, clicked = -1;
        box(x, top, w, h, DARK);
        double off = scrollbar("bar:" + key, x, top + 2, w, h - 4, rows * cell + 4, scrolls.getOrDefault(key, 0.0));
        scrolls.put(key, off);
        pushClip(x + 2, top + 2, w - 4, h - 4);
        int left = x + 2 + (w - 12 - cols * cell) / 2;
        for (int i = (int) (off / cell) * cols; i < count; i++) {
            int cx = left + i % cols * cell, cy = top + 4 + i / cols * cell - (int) off;
            if (cy > top + h) {
                break;
            }
            painter.paint(i, cx, cy, cell - 2, hover(cx, cy, cell - 2, cell - 2));
            if (menu != null && rightClick(cx, cy, cell - 2, cell - 2)) {
                menu.accept(i);
            }
            String v = value == null ? null : value.apply(i);
            if (v == null ? click(cx, cy, cell - 2, cell - 2) : source(key + i, v, cx, cy, cell - 2, cell - 2) > 0) {
                clicked = i;
            }
        }
        popClip();
        y += h + GAP;
        return clicked;
    }

    // ------------------------------------------------------------------- popups

    public void menu(String id, int px, int py, int minWidth, int avoidHeight, List<Item> items) {
        menu(id, px, py, minWidth, avoidHeight, items, false);
    }

    /** A menu that typing filters, as the command search. */
    public void searchMenu(String id, int px, int py, int minWidth, List<Item> items) {
        popup = null;
        menu(id, px, py, minWidth, 0, items, true);
    }

    /** A menu at the mouse. */
    public void contextMenu(String id, List<Item> items) {
        popup = null;
        menu(id, (int) mx, (int) my, 160, 0, items);
    }

    private String filter = "";
    private boolean filtering;

    private List<Item> shownItems(Popup p) {
        String q = filter.toLowerCase(Locale.ROOT).trim();
        return !p.filter || q.isEmpty() ? p.items : p.items.stream().filter(i -> i.action != null && i.label.toLowerCase(Locale.ROOT).contains(q)).toList();
    }

    /** @param search typing shortens the list */
    private void menu(String id, int px, int py, int minWidth, int avoidHeight, List<Item> items, boolean search) {
        if (popup != null && popup.id.equals(id)) {
            popup = null;
            return;
        }
        blur();
        pendingBlur = false;
        popup = new Popup(id, px, py, minWidth, avoidHeight, items, search);
        filter = "";
        popupFresh = true;
        popupScroll = 0;
    }

    public boolean menuOpen(String id) {
        return popup != null && popup.id.equals(id);
    }

    private void drawPopup() {
        Popup p = popup;
        g.nextStratum();
        inPopup = true;
        int pw = p.minWidth, content = 8, head = p.filter ? ROW : 0;
        List<Item> shown = shownItems(p);
        for (Item i : p.items) {
            pw = Math.max(pw, textWidth(i.label) + (i.shortcut.isEmpty() ? 0 : textWidth(i.shortcut) + 24) + 48);
        }
        for (Item i : shown) {
            content += i.action == null ? 9 : ROW;
        }
        content += head;
        pw = Math.min(pw, width - 8);
        int below = height - p.y - 4, above = p.y - p.avoidHeight - 4;
        boolean up = content > below && above > below;
        int ph = Math.min(content, up ? above : below);
        int px = Math.clamp(p.x, 0, Math.max(0, width - pw - 4)), py = up ? p.y - p.avoidHeight - ph : p.y;
        rect(px + 3, py + 4, pw, ph, 0x60000000);
        rect(px, py, pw, ph, BACK);
        frame(px, py, pw, ph, BUTTON);
        if (p.filter) {
            String typed = filter + preedit;
            icon(Icon.SEARCH, px + 16, py + ROW / 2, MUTED);
            raw(typed, px + 30, py, ROW, LIGHT);
            if (System.currentTimeMillis() % 1000 < 500) {
                rect(px + 31 + rawWidth(typed), py + 5, 1, ROW - 10, LIGHT);
            }
            rect(px + 1, py + ROW - 1, pw - 2, 1, BUTTON);
            imeArea(px + 30 + rawWidth(filter), py);
        }
        popupScroll = scrollbar("bar:popup", px, py + head, pw, ph - head, content - head, popupScroll);
        pushClip(px + 1, py + 1 + head, pw - 2, ph - 2 - head);
        int iy = py + 4 + head - (int) popupScroll;
        for (Item i : shown) {
            if (i.action == null) {
                rect(px + 8, iy + 4, pw - 16, 1, BUTTON);
                iy += 9;
                continue;
            }
            boolean hot = hover(px + 1, iy, pw - 2, ROW);
            if (hot) {
                rect(px + 1, iy, pw - 2, ROW, accent());
            }
            if (i.checked) {
                icon(Icon.CHECK, px + 16, iy + ROW / 2, hot ? LIGHT : accent());
            }
            text(i.label, px + 30, iy, ROW, hot || i.checked ? LIGHT : TEXT);
            if (!i.shortcut.isEmpty()) {
                text(i.shortcut, px + pw - 12 - textWidth(i.shortcut), iy, ROW, hot ? LIGHT : MUTED);
            }
            if (click(px + 1, iy, pw - 2, ROW)) {
                popup = null;
                later.add(i.action);
            }
            iy += ROW;
        }
        popClip();
        inPopup = false;
        if (event != null && event.down && !popupFresh && !inside(px, py, pw, ph)) {
            popup = null;
            event = null;
        }
        overUi = true;
    }

    private void drawTip() {
        if (tip == null || active != null) {
            lastTip = null;
            return;
        }
        if (!tip.equals(lastTip)) {
            lastTip = tip;
            tipSince = System.currentTimeMillis();
        }
        if (System.currentTimeMillis() - tipSince < 350) {
            return;
        }
        g.nextStratum();
        List<String> lines = wrap(tip, Math.min(420, width - 40));
        int tw = lines.stream().mapToInt(this::textWidth).max().orElse(0) + 16, th = lines.size() * 18 + 8;
        int tx = Math.clamp((int) mx + 12, 4, Math.max(4, width - tw - 4));
        int ty = (int) my + 20 + th > height ? Math.max(4, (int) my - th - 6) : (int) my + 20;
        rect(tx, ty, tw, th, DARK);
        frame(tx, ty, tw, th, BUTTON);
        for (String l : lines) {
            raw(l, tx + 8, ty + 4, 18, LIGHT);
            ty += 18;
        }
    }
}
