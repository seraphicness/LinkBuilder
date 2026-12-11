package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.input.BuilderTools;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * The tenth hotbar slot and its status line, pressed keys, and dockable HUD panels shown while a builder tool is held: info, history, palette, camera and the
 * secondary viewport. Positions/visibility live in {@code dock.json} and are arranged in
 * {@link dev.seraphicness.linkbuilder.mod.gui.DockScreen}.
 */
public final class BuilderHud {

    public static final String[] PANELS = { "info", "history", "viewport", "palette", "camera" };
    private static final java.util.Deque<String> RECENT = new java.util.ArrayDeque<>();
    private static String lastPattern = "";

    public void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(LinkBuilderClient.MOD_ID, "hud"),
                (g, delta) -> draw(g));
    }

    public static String title(String id) {
        return switch (id) {
            case "info" -> Lang.t("hud.info");
            case "history" -> Lang.t("editor.history");
            case "viewport" -> Lang.t("hud.viewport");
            case "palette" -> Lang.t("hud.recent_patterns");
            default -> Lang.t("hud.camera_symmetry");
        };
    }

    private void draw(GuiGraphicsExtractor g) {
        ClientState s = ClientState.get();
        Minecraft mc = Minecraft.getInstance();
        if (!s.pattern.equals(lastPattern)) {
            lastPattern = s.pattern;
            RECENT.remove(s.pattern);
            RECENT.addFirst(s.pattern);
            while (RECENT.size() > 8) {
                RECENT.removeLast();
            }
        }
        if (mc.player == null || dev.seraphicness.linkbuilder.mod.input.Pointer.inEditor()) {
            return;
        }
        if (BuilderTools.available()) {
            slot(g, s, mc);
        }
        if (dev.seraphicness.linkbuilder.mod.state.Prefs.get().theme.keyHints) {
            keys(g, mc);
        }
        if (!BuilderTools.active() || mc.gui.screen() instanceof dev.seraphicness.linkbuilder.mod.gui.DockScreen) {
            return;
        }
        var dock = dev.seraphicness.linkbuilder.mod.state.Prefs.get().dock;
        List<int[]> taken = new ArrayList<>();
        for (String id : PANELS) {
            var p = dock.get(id);
            if (p != null && p.visible) {
                int[] pos = position(id, g.guiWidth(), g.guiHeight()), size = size(id);
                int y = pos[1];
                for (int[] t : taken) { // sorted from top to bottom
                    if (pos[0] < t[2] && t[0] < pos[0] + size[0] && y < t[3] && t[1] < y + size[1]) {
                        y = t[3] + 2;
                    }
                }
                if (y + size[1] > g.guiHeight() && y != pos[1]) {
                    continue; // no room left in a small window
                }
                taken.add(new int[] { pos[0], y, pos[0] + size[0], y + size[1] });
                taken.sort(java.util.Comparator.comparingInt(t -> t[1]));
                drawPanel(g, id, pos[0], y);
            }
        }
    }

    private static void slot(GuiGraphicsExtractor g, ClientState s, Minecraft mc) {
        int x = g.guiWidth() / 2 + 91 + 6, y = g.guiHeight() - 22;
        boolean on = BuilderTools.active();
        g.fill(x, y, x + 22, y + 22, 0x90000000);
        int edge = on ? 0xFFFFFFFF : 0xFF707070;
        g.outline(x, y, 22, 22, edge);
        icon(g, mc, BuilderTools.kind().icon, x + 11, y + 11);
        if (on) {
            String status = BuilderTools.status(s);
            String line = BuilderTools.kind().label() + (status.isEmpty() ? "" : "   " + status);
            g.text(mc.font, line, (g.guiWidth() - mc.font.width(line)) / 2, g.guiHeight() - 72, 0xFFFFFFFF, true);
        }
    }

    /**
     * An icon with its middle exactly at (cx, cy), as large as an item. Each interface scale has its own font, so that
     * every pixel of the icon is one of the screen and the size is even like the slot's.
     * The icons fill a square that stands on the baseline, which is 7 pixels below where the game starts a text.
     */
    private static void icon(GuiGraphicsExtractor g, Minecraft mc, String glyph, int cx, int cy) {
        int gui = Math.max(1, mc.getWindow().getGuiScale()), font = Math.min(gui, 8), size = 16 * font;
        Component icon = Component.literal(glyph).withStyle(st -> st.withFont(
                new net.minecraft.network.chat.FontDescription.Resource(Identifier.fromNamespaceAndPath(LinkBuilderClient.MOD_ID, "hud_" + font))));
        g.pose().pushMatrix();
        g.pose().scale(1f / gui, 1f / gui);
        g.pose().translate(cx * gui - size / 2, cy * gui + size / 2 - 7);
        g.text(mc.font, icon, 0, 0, 0xFFFFFFFF, false);
        g.pose().popMatrix();
    }

    /** The keys held now, for recordings. */
    private static void keys(GuiGraphicsExtractor g, Minecraft mc) {
        List<String> down = new ArrayList<>();
        var o = mc.options;
        for (var k : new net.minecraft.client.KeyMapping[] { o.keyUp, o.keyLeft, o.keyDown, o.keyRight, o.keyJump, o.keyShift, o.keySprint, o.keyAttack, o.keyUse, o.keyPickItem }) {
            if (k.isDown()) {
                down.add(k.getTranslatedKeyMessage().getString());
            }
        }
        if (mc.hasControlDown() && !down.contains("Ctrl")) {
            down.add("Ctrl");
        }
        if (mc.hasAltDown()) {
            down.add("Alt");
        }
        String line = String.join(" + ", down);
        g.text(mc.font, line, g.guiWidth() - mc.font.width(line) - 6, g.guiHeight() - 14, 0xFFFFFFFF, true);
    }

    /** Top-left pixel of a panel, kept on screen. */
    public static int[] position(String id, int sw, int sh) {
        var p = dev.seraphicness.linkbuilder.mod.state.Prefs.get().dock.get(id);
        int[] size = size(id);
        int x = Math.clamp(Math.round(p.x * sw), 0, Math.max(0, sw - size[0]));
        int y = Math.clamp(Math.round(p.y * sh), 0, Math.max(0, sh - size[1]));
        return new int[] { x, y };
    }

    public static int[] size(String id) {
        Font font = Minecraft.getInstance().font;
        if (id.equals("viewport")) {
            int s = Viewport.sizePx();
            return new int[] { s + 4, s + 14 };
        }
        List<FormattedCharSequence> lines = wrapped(id);
        int w = 0;
        for (FormattedCharSequence l : lines) {
            w = Math.max(w, font.width(l));
        }
        return new int[] { w + 6, lines.size() * (font.lineHeight + 1) + 4 };
    }

    public static void drawPanel(GuiGraphicsExtractor g, String id, int x, int y) {
        if (id.equals("viewport")) {
            Viewport.draw(g, x + 2, y + 12);
            return;
        }
        var theme = dev.seraphicness.linkbuilder.mod.state.Prefs.get().theme;
        Font font = Minecraft.getInstance().font;
        List<FormattedCharSequence> lines = wrapped(id);
        int[] sz = size(id);
        g.fill(x, y, x + sz[0], y + sz[1], theme.panel);
        g.fill(x, y, x + sz[0], y + 1, theme.accent);
        int ly = y + 3;
        for (FormattedCharSequence l : lines) {
            g.text(font, l, x + 3, ly, theme.text, false);
            ly += font.lineHeight + 1;
        }
    }

    /** No panel takes more than three eighths of the window's width. */
    private static List<FormattedCharSequence> wrapped(String id) {
        Minecraft mc = Minecraft.getInstance();
        int max = Math.max(90, mc.getWindow().getGuiScaledWidth() * 3 / 8);
        List<FormattedCharSequence> out = new ArrayList<>();
        for (String l : lines(id)) {
            out.addAll(mc.font.split(Component.literal(l), max));
        }
        return out;
    }

    private static List<String> lines(String id) {
        ClientState s = ClientState.get();
        List<String> out = new ArrayList<>();
        switch (id) {
            case "history" -> {
                out.add(Lang.t("hud.history_undo_redo", s.undoCount, s.redoCount));
                int i = 1;
                for (String l : s.undoLabels) {
                    if (i > 8) {
                        break;
                    }
                    out.add("§f" + i++ + ". " + trim(l, 32));
                }
                if (s.undoLabels.isEmpty()) {
                    out.add(Lang.t("hud.none"));
                }
            }
            case "palette" -> {
                out.add(Lang.t("hud.recent_patterns_2"));
                int i = 1;
                for (String p : RECENT) {
                    out.add((p.equals(s.pattern) ? "§e▶ " : "§f") + i++ + ". " + trim(p, 36));
                }
            }
            case "camera" -> {
                var cam = dev.seraphicness.linkbuilder.mod.input.CameraControl.mode();
                out.add(Lang.t("hud.camera_o", cam.label(), (cam == dev.seraphicness.linkbuilder.mod.input.CameraControl.Mode.ORBIT
                        ? Lang.t("hud.distance", dev.seraphicness.linkbuilder.mod.input.CameraControl.distance()) : "")));
                out.add(Lang.t("hud.symmetry_m", dev.seraphicness.linkbuilder.mod.state.Symmetry.label(s.symmetry), (s.symmetry.equals("none") ? "" : Lang.t("hud.center", s.symX, s.symZ))));
                List<String> caps = new ArrayList<>();
                if (s.fastPlace) {
                    caps.add(Lang.t("editor.fast_place"));
                }
                if (s.replaceMode) {
                    caps.add(Lang.t("editor.replace_mode"));
                }
                if (s.bulldozer) {
                    caps.add(Lang.t("hud.bulldozer_r", s.bulldozerRadius));
                }
                out.add(Lang.t("hud.abilities", (caps.isEmpty() ? Lang.t("hud.none_2") : String.join(", ", caps))));
            }
            default -> out.addAll(infoLines(s));
        }
        return out;
    }

    private static List<String> infoLines(ClientState s) {
        var theme = dev.seraphicness.linkbuilder.mod.state.Prefs.get().theme;
        List<String> lines = new ArrayList<>();
        lines.add(Lang.t("hud.linkbuilder_tool", BuilderTools.kind().label(), (s.accepted ? "" : Lang.t("hud.not_connected_to_server"))));
        lines.add("§7" + BuilderTools.kind().hint());
        lines.add(Lang.t("hud.pattern", trim(s.pattern, 40)));
        if (!s.mask.isEmpty()) {
            lines.add(Lang.t("hud.mask", trim(s.mask, 40)));
        }
        Box sel = s.selection();
        if (sel != null) {
            lines.add(Lang.t("hud.selection", sel.sizeX(), sel.sizeY(), sel.sizeZ(), sel.volume()));
        }
        lines.add(Lang.t("hud.undo_redo", s.undoCount, s.redoCount, (s.undoLabels.isEmpty() ? "" : Lang.t("hud.last", s.undoLabels.getFirst()))));
        if (System.currentTimeMillis() < s.progressUntil && s.progressTotal > 0) {
            lines.add(Lang.t("hud.progress", s.progressDone * 100 / s.progressTotal));
        }

        if (theme.compactHud) {
            return new ArrayList<>(lines.subList(0, Math.min(3, lines.size())));
        }
        return lines;
    }

    private static String trim(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
