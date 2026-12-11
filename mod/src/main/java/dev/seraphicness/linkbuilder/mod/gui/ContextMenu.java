package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Check;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.input.BuilderTools;
import dev.seraphicness.linkbuilder.mod.input.Capabilities;
import dev.seraphicness.linkbuilder.mod.render.Icons;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Hotbars;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import java.util.Arrays;

/** Shown while its key (Left Alt) is held: saved hotbars, builder tools, capabilities, game mode, flight and the toolbox. */
public final class ContextMenu extends Screen {

    private static final Ui UI = new Ui();
    private static final int CELL = 38, SIDE = 280;

    private final ClientState s = ClientState.get();
    private int row;
    private double wheel, speed;
    private boolean pinned;
    private ItemStack carried = ItemStack.EMPTY;

    public ContextMenu() {
        super(Component.literal("LinkBuilder"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void added() {
        super.added();
        row = Hotbars.current();
        speed = minecraft.player.getAbilities().getFlyingSpeed() * 2000;
        if (Prefs.get().theme.autoCreative && !minecraft.player.isCreative() && s.can("gamemode")) {
            mode(GameType.CREATIVE);
        }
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
        Hotbars.use(row);
        Prefs.get().save();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // the world stays visible
    }

    private void mode(GameType t) {
        s.action("gamemode", ActionArgs.create().put("mode", t.getName()));
    }

    private void flySpeed(double percent) {
        speed = Math.clamp(percent, 10, 999);
        s.action("fly_speed", ActionArgs.create().put("speed", speed / 2000));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (minecraft.player == null) {
            return;
        }
        UI.begin(g);
        int w = UI.width(), h = UI.height(), side = Math.min(SIDE, (w - CELL * 9 - 60) / 2);
        if (side < 160) {
            side = Math.min(SIDE, w / 2 - 12);
        }
        int bars = Math.min(CELL * 9 + 16, w - 16), top = Math.max(8, h / 2 - 230), tall = Math.min(460, h - 16);
        boolean wide = w >= bars + side * 2 + 40;
        int left = wide ? (w - bars) / 2 - side - 10 : 8, right = wide ? (w + bars) / 2 + 10 : w - side - 8;
        if (wide) {
            hotbars((w - bars) / 2, top, bars, tall);
        } else {
            hotbars((w - bars) / 2, h - CELL * 3 - 24, bars, CELL * 3 + 16);
            tall = h - CELL * 3 - 40;
            top = 8;
        }
        left(left, top, side, tall);
        right(right, top, side, tall);
        if (!carried.isEmpty()) {
            Icons.draw(g, carried, (float) UI.mouseX(), (float) UI.mouseY(), 32);
        }
        UI.end();
        if (wheel != 0 && UI.overWorld()) {
            if (BuilderTools.active()) {
                BuilderTools.cycle(wheel > 0 ? -1 : 1);
            } else {
                row = Math.clamp(row - (int) Math.signum(wheel), 0, Hotbars.count() - 1);
            }
        }
        wheel = 0;
    }

    private void hotbars(int x, int y, int w, int h) {
        UI.rect(x, y, w, h, 0xE0282C34);
        int rows = Math.max(1, (h - 16) / (CELL + 4)), cell = Math.min(CELL, (w - 16) / 9), first = Math.clamp(row - rows / 2, 0, Math.max(0, Hotbars.count() - rows));
        for (int r = first; r < Math.min(Hotbars.count(), first + rows); r++) {
            ItemStack[] items = Hotbars.row(r);
            int ry = y + 8 + (r - first) * (CELL + 4);
            if (r == row) {
                UI.rect(x + 5, ry - 3, cell * 9 + 6, cell + 6, UI.accent());
            }
            for (int i = 0; i < 9; i++) {
                int cx = x + 8 + i * cell;
                boolean hot = UI.hover(cx, ry, cell, cell);
                UI.rect(cx + 1, ry + 1, cell - 2, cell - 2, hot ? Ui.HOVER : Ui.DARK);
                if (!items[i].isEmpty()) {
                    Icons.draw(UI.graphics(), items[i], cx + cell / 2f, ry + cell / 2f, cell - 6);
                    if (hot) {
                        UI.tip(items[i].getHoverName().getString());
                    }
                }
                if (UI.click(cx, ry, cell, cell) && minecraft.player.isCreative()) {
                    ItemStack before = items[i].copy();
                    Hotbars.set(r, i, carried);
                    carried = before;
                }
            }
        }
        if (UI.hover(x, y, w, h)) {
            if (wheel != 0) {
                row = Math.clamp(row - (int) Math.signum(wheel), 0, Hotbars.count() - 1);
                wheel = 0;
            }
        }
        UI.cover(x, y, w, h);
    }

    private void left(int x, int y, int w, int h) {
        Prefs.Theme t = Prefs.get().theme;
        UI.beginPanel("menu_left", x, y, w, h);
        if (UI.section("cm_tools", Lang.t("builder.tools"))) {
            UI.buttons(Arrays.stream(BuilderTools.Kind.values()).map(k -> new Button(k.icon, k.label(), () -> {
                BuilderTools.choose(k);
                BuilderTools.select(true);
            }, BuilderTools.active() && BuilderTools.kind() == k)).toArray(Button[]::new));
            UI.note(BuilderTools.kind().hint());
            UI.checks(new Check(Lang.t("place.keep"), t.builderKeep, v -> t.builderKeep = v),
                    new Check(Lang.t("builder.copy_entities"), t.builderEntities, v -> t.builderEntities = v),
                    new Check(Lang.t("builder.copy_air"), t.builderAir, v -> t.builderAir = v));
        }
        if (UI.section("cm_caps", Lang.t("cap.title"))) {
            UI.buttons(Arrays.stream(Capabilities.Cap.values()).map(c -> new Button(c.icon, c.label(), () -> {
                Capabilities.toggle(c);
                s.notify(c.hint());
            }, c.on())).toArray(Button[]::new));
        }
        if (UI.section("cm_blocks", Lang.t("menu.attributes"))) {
            UI.checks(new Check(Lang.t("editor.collision_boxes"), s.showCollision, v -> s.showCollision = v), new Check(Lang.t("editor.block_light"), s.showLight, v -> s.showLight = v),
                    new Check(Lang.t("editor.structure_voids_barriers"), s.showStructureVoid, v -> s.showStructureVoid = v),
                    new Check(Lang.t("editor.full_hitboxes"), s.fullCubeHitbox, v -> s.fullCubeHitbox = v),
                    new Check(Lang.t("editor.aim_at_fluids"), s.solidFluids, v -> s.solidFluids = v),
                    new Check(Lang.t("menu.no_interactions"), t.noInteractions, v -> t.noInteractions = v));
        }
        UI.endPanel();
    }

    private void open(PanelScreen.Kind k) {
        minecraft.gui.setScreen(new PanelScreen(k));
    }

    private void right(int x, int y, int w, int h) {
        Prefs.Theme t = Prefs.get().theme;
        UI.beginPanel("menu_right", x, y, w, h);
        if (UI.section("cm_mode", Lang.t("menu.game_mode"))) {
            GameType now = minecraft.gameMode.getPlayerMode();
            UI.buttons(Arrays.stream(new GameType[] { GameType.CREATIVE, GameType.SURVIVAL, GameType.ADVENTURE, GameType.SPECTATOR })
                    .map(m -> new Button(null, m.getShortDisplayName().getString(), () -> mode(m), now == m)).toArray(Button[]::new));
            UI.checks(new Check(Lang.t("menu.auto_creative"), t.autoCreative, v -> t.autoCreative = v));
        }
        if (UI.section("cm_fly", Lang.t("menu.flight"))) {
            UI.number("cm_speed", Lang.t("menu.flight_speed"), Math.round(speed), 10, 10, 999, this::flySpeed);
            UI.buttons(Button.of("100%", () -> flySpeed(100)), Button.of("200%", () -> flySpeed(200)), Button.of("500%", () -> flySpeed(500)),
                    Button.of("999%", () -> flySpeed(999)));
            UI.checks(new Check(Lang.t("menu.camera_flight"), t.cameraFlight, v -> t.cameraFlight = v));
            UI.number("cm_momentum", Lang.t("menu.momentum"), t.flightMomentum, 5, 0, 98, v -> t.flightMomentum = (int) v);
        }
        if (UI.section("cm_toolbox", Lang.t("menu.toolbox"))) {
            UI.checks(new Check(Lang.t("key.show_markers"), s.showMarkers, v -> s.showMarkers = v),
                    new Check(Lang.t("key.show_displays"), s.showDisplays, v -> s.showDisplays = v),
                    new Check(Lang.t("ui.entity_nodes"), t.entityNodes, v -> t.entityNodes = v), new Check(Lang.t("ui.pick_hotbar"), t.pickHotbar, v -> t.pickHotbar = v),
                    new Check(Lang.t("menu.key_hints"), t.keyHints, v -> t.keyHints = v),
                    new Check(Lang.t("menu.type_replace"), t.typeReplace, v -> t.typeReplace = v));
            UI.number("cm_reach", Lang.t("menu.reach_limit"), t.reachLimit, 5, 0, 512, v -> t.reachLimit = (int) v);
            UI.number("cm_liquid", Lang.t("menu.liquid_opacity"), t.liquidOpacity, 10, 0, 100, v -> {
                t.liquidOpacity = (int) v;
                minecraft.levelRenderer.invalidateCompiledGeometry(minecraft.level, minecraft.options, minecraft.gameRenderer.mainCamera(), minecraft.getBlockColors());
            });
            UI.number("cm_bright", Lang.t("menu.min_brightness"), t.minBrightness, 5, 0, 100, v -> t.minBrightness = (int) v);
        }
        UI.buttons(new Button(Icon.DISPLAY, Lang.t("menu.create_display"), () -> open(PanelScreen.Kind.CREATE), false),
                Button.of(Lang.t("panel.colors"), () -> open(PanelScreen.Kind.COLORS)), Button.of(Lang.t("panel.gradient"), () -> open(PanelScreen.Kind.GRADIENT)),
                new Button(Icon.DELETE, Lang.t("menu.clear_hotbars"), () -> {
            Hotbars.clear();
            row = 0;
        }, false));
        UI.endPanel();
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
        wheel += v;
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        UI.type(e.codepointAsString());
        return true;
    }

    @Override
    public boolean preeditUpdated(net.minecraft.client.input.PreeditEvent e) {
        UI.preedit(e == null ? "" : e.fullText());
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (UI.typing()) {
            pinned = true; // letting go of the key must not end typing
            UI.key(e);
        } else if (e.isEscape() || pinned && BuilderInput.isMenuKey(e)) {
            onClose();
        }
        return true;
    }

    @Override
    public boolean keyReleased(KeyEvent e) {
        if (BuilderInput.isMenuKey(e) && !UI.typing() && !pinned) {
            onClose();
        }
        return true;
    }
}
