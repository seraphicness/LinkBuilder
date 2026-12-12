package dev.seraphicness.linkbuilder.mod.local;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelSummary;

import java.util.List;

/** "Open with LinkBuilder" on the world list, and reopening the singleplayer world one is in. */
public final class LocalWorlds {

    private LocalWorlds() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof SelectWorldScreen) {
                LocalServer.repairAll();
                addButton(screen);
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> LocalServer.shutdown());
    }

    private static void addButton(Screen screen) {
        WorldSelectionList list = null;
        for (var child : screen.children()) {
            if (child instanceof WorldSelectionList l) {
                list = l;
            }
        }
        if (list == null) {
            return;
        }
        WorldSelectionList worlds = list;
        Button open = Button.builder(Component.literal(Lang.t("local.open_button")), b -> worlds.getSelectedOpt()
                        .ifPresent(e -> open(screen, e.getLevelSummary())))
                .bounds(screen.width - 156, 6, 150, 20)
                .tooltip(Tooltip.create(Component.literal(Lang.t("local.open_tooltip")))).build();
        open.active = false;
        Screens.getWidgets(screen).add(open);
        ScreenEvents.afterTick(screen).register(s -> open.active = worlds.getSelectedOpt()
                .map(e -> usable(e.getLevelSummary())).orElse(false));
    }

    private static boolean usable(LevelSummary s) {
        return !s.isLocked() && !s.isDowngrade() && !s.requiresManualConversion() && !s.isDisabled();
    }

    /** From the world list. */
    public static void open(Screen parent, LevelSummary s) {
        if (!usable(s)) {
            return;
        }
        open(parent, s.getLevelId(), s.getLevelName(), s.getGameMode().getName(), s.isHardcore());
    }

    /** Asks once (EULA, how it works) and every time other mods add blocks the server would not know. */
    public static void open(Screen parent, String id, String name, String gameMode, boolean hardcore) {
        Minecraft mc = Minecraft.getInstance();
        List<String> mods = LocalServer.modContent();
        Runnable go = () -> mc.gui.setScreen(new LocalServerScreen(parent, LocalServer.start(id, name, gameMode, hardcore)));
        if (Prefs.get().localServerAccepted && mods.isEmpty()) {
            go.run();
            return;
        }
        String body = Lang.t("local.confirm_body") + (mods.isEmpty() ? ""
                : "\n\n" + Lang.t("local.confirm_mods", String.join(", ", mods.subList(0, Math.min(6, mods.size()))) + (mods.size() > 6 ? " …" : "")));
        mc.gui.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                Prefs.get().localServerAccepted = true;
                Prefs.get().save();
                go.run();
            } else {
                mc.gui.setScreen(parent);
            }
        }, Component.literal(Lang.t("local.confirm_title", name)), Component.literal(body),
                Component.literal(Lang.t("local.confirm_yes")), Component.literal(Lang.t("local.confirm_no"))));
    }

    /** In a singleplayer world without LinkBuilder: save, leave and come back through a local server. */
    public static void reopenCurrent() {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        if (server == null) {
            return;
        }
        String id = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName().toString();
        String name = server.getWorldData().getLevelName();
        String mode = server.getWorldData().getGameType().getName();
        boolean hardcore = server.isHardcore();
        mc.disconnectFromWorld(Component.translatable("menu.savingLevel"));
        open(new TitleScreen(), id, name, mode, hardcore);
    }
}
