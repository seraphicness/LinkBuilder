package dev.seraphicness.linkbuilder.mod.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One panel beside the world, opened while playing: colours, gradients, display entities and markers. */
public final class PanelScreen extends Screen {

    public enum Kind { COLORS, GRADIENT, CREATE, DISPLAY, MARKER }

    private static final Ui UI = new Ui();
    private static final int WIDTH = 400, TITLE = 32;

    private final ClientState s = ClientState.get();
    private final BlockPos at;
    private Kind kind;

    public PanelScreen(Kind kind) {
        super(Component.literal("LinkBuilder"));
        this.kind = kind;
        at = BuilderInput.front();
        UI.carryPainter((v, cx, cy) -> {
            if (v.startsWith("asset:")) {
                AssetPanel.carried(UI, v, cx, cy);
            } else {
                BlockList.draw(UI, v, cx, cy, 32);
            }
        });
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        // The game's GUI scale stays as it is: the panel scales its own drawing.
    }

    @Override
    public void removed() {
        super.removed();
        UI.blur();
        UI.closePopup();
        EntityPanels.flush(UI, true);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // the world stays visible
    }

    private static String title(Kind k) {
        return Lang.t("panel." + k.name().toLowerCase(Locale.ROOT));
    }

    private void close() {
        minecraft.execute(this::onClose);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (minecraft.player == null) {
            return;
        }
        UI.begin(g);
        int w = Math.min(WIDTH, UI.width() - 16), h = Math.min(760, UI.height() - 16), x = UI.width() - w - 8, y = (UI.height() - h) / 2;
        UI.rect(x, y, w, TITLE, Ui.BACK);
        UI.cover(x, y, w, TITLE);
        boolean tabs = kind.ordinal() <= Kind.CREATE.ordinal();
        int tx = x;
        for (Kind k : tabs ? List.of(Kind.COLORS, Kind.GRADIENT, Kind.CREATE) : List.of(kind)) {
            int tw = UI.textWidth(title(k)) + 24;
            if (UI.tab(null, title(k), k == kind, tx, y, tw, TITLE)) {
                kind = k;
            }
            tx += tw;
        }
        if (UI.tab(Icon.CLOSE, "", false, x + w - 34, y, 34, TITLE)) {
            close();
        }
        UI.beginPanel("panel:" + kind, x, y + TITLE, w, h - TITLE);
        contents();
        UI.endPanel();
        UI.end();
        EntityPanels.flush(UI, false);
    }

    private void contents() {
        switch (kind) {
            case COLORS -> {
                UI.note(Lang.t("color.keys"));
                ColorPanel.colors(UI, Math.max(160, UI.heightLeft() - 420), v -> ColorPanel.give(List.of(v)));
            }
            case GRADIENT -> ColorPanel.gradient(UI, false);
            case CREATE -> EntityPanels.create(UI, s, at, this::close);
            case DISPLAY -> {
                Map<String, String> r = EntityPanels.chosen(s);
                if (r == null) {
                    close();
                } else {
                    EntityPanels.edit(UI, s, r, this::close);
                }
            }
            case MARKER -> s.listing("markers").stream().filter(r -> r.get("uuid").equals(s.selectedMarker)).findFirst()
                    .ifPresentOrElse(r -> EntityPanels.marker(UI, s, r, this::close), this::close);
        }
    }

    // --------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        UI.mouse(e.button(), true, e.x(), e.y(), twice);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        UI.mouse(e.button(), false, e.x(), e.y(), false);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        UI.wheel(v);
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

    @Override
    public boolean keyPressed(KeyEvent e) {
        String name = InputConstants.getKey(e).getName();
        if (UI.typing()) {
            UI.key(e);
        } else if (e.isEscape()) {
            if (UI.popupOpen()) {
                UI.closePopup();
            } else {
                onClose();
            }
        } else if ((kind == Kind.COLORS || kind == Kind.GRADIENT) && ColorPanel.key(Character.toUpperCase(name.charAt(name.length() - 1))) && name.matches(".*\\.\\w")) {
            return true;
        } else if (minecraft.options.keyInventory.matches(e)) {
            onClose();
        }
        return true;
    }
}
