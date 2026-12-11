package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.render.BuilderHud;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Arrange the panels of the in-game HUD: drag to move, checks to show or hide, saved on close. Runs at the game's own GUI scale, as the HUD does. */
public final class DockScreen extends Screen {

    private static final int BAR_WIDTH = 560, BAR_HEIGHT = 126;

    private final Screen parent;
    private final Ui ui = new Ui();
    private String dragging;
    private double grabX, grabY;

    public DockScreen(Screen parent) {
        super(Component.literal(Lang.t("hud.hud_panel_layout")));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // the world stays visible
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        for (String id : BuilderHud.PANELS) {
            int[] pos = BuilderHud.position(id, width, height);
            int[] size = BuilderHud.size(id);
            if (Prefs.get().dock.get(id).visible) {
                BuilderHud.drawPanel(g, id, pos[0], pos[1]);
                g.outline(pos[0], pos[1], size[0], size[1], id.equals(dragging) ? ui.accent() : 0x80FFFFFF);
            }
        }
        Prefs p = Prefs.get();
        ui.begin(g);
        int w = Math.min(BAR_WIDTH, ui.width()), h = Math.min(BAR_HEIGHT, ui.height());
        ui.beginPanel("dock", (ui.width() - w) / 2, ui.height() - h, w, h);
        ui.note(Lang.t("hud.drag_the_panels_to_move_them"));
        List<Ui.Check> checks = new ArrayList<>();
        for (String id : BuilderHud.PANELS) {
            checks.add(new Ui.Check(BuilderHud.title(id), p.dock.get(id).visible, v -> p.dock.get(id).visible = v));
        }
        ui.checks(checks.toArray(Ui.Check[]::new));
        ui.buttons(Ui.Button.of(Lang.t("hud.default_layout"), () -> p.dock = Prefs.defaultDock()),
                new Ui.Button(null, Lang.t("hud.done"), () -> minecraft.execute(this::onClose), true));
        ui.endPanel();
        ui.end();
        int[] e = ui.worldEvent();
        if (e != null && e[0] == 1 && e[1] == 1) {
            grab();
        }
    }

    private void grab() {
        double x = ui.toGui(ui.mouseX()), y = ui.toGui(ui.mouseY());
        for (int i = BuilderHud.PANELS.length - 1; i >= 0; i--) {
            String id = BuilderHud.PANELS[i];
            int[] pos = BuilderHud.position(id, width, height);
            int[] size = BuilderHud.size(id);
            if (Prefs.get().dock.get(id).visible && x >= pos[0] && x < pos[0] + size[0] && y >= pos[1] && y < pos[1] + size[1]) {
                dragging = id;
                grabX = x - pos[0];
                grabY = y - pos[1];
                return;
            }
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        ui.mouse(event.button(), true, event.x(), event.y(), doubleClick);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging != null) {
            Prefs.Panel panel = Prefs.get().dock.get(dragging);
            panel.x = (float) Math.clamp((event.x() - grabX) / width, 0, 1);
            panel.y = (float) Math.clamp((event.y() - grabY) / height, 0, 1);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        ui.mouse(event.button(), false, event.x(), event.y(), false);
        dragging = null;
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        ui.wheel(v);
        return true;
    }

    @Override
    public void onClose() {
        Prefs.get().save();
        minecraft.gui.setScreen(parent);
    }
}
