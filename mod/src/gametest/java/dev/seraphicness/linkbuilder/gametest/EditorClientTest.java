package dev.seraphicness.linkbuilder.gametest;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.mod.gui.DockScreen;
import dev.seraphicness.linkbuilder.mod.gui.EditorScreen;
import dev.seraphicness.linkbuilder.mod.input.BuilderTools;
import dev.seraphicness.linkbuilder.mod.input.Capabilities;
import dev.seraphicness.linkbuilder.mod.input.Placement;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Hotbars;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

/**
 * Uses the editor with mouse and keyboard in a real client: every mode in both languages and several window sizes.
 * With the environment variable {@code LB_SERVER=host:port} it joins that server, where the player must be an
 * operator in creative mode on flat ground, and edits for real.
 */
public final class EditorClientTest implements FabricClientGameTest {

    private static final int LEFT = 1, MIDDLE = 2, RIGHT = 3;

    private ClientGameTestContext context;
    private TestInput input;

    @Override
    public void runTest(ClientGameTestContext c) {
        context = c;
        input = c.getInput();
        if (System.getenv("LB_LOCAL") != null) {
            local();
            return;
        }
        String server = System.getenv("LB_SERVER");
        if (server == null) {
            try (TestSingleplayerContext world = context.worldBuilder().create()) {
                world.getConnection().waitForChunksRender();
                for (String lang : List.of("en_us", "ko_kr")) {
                    language(lang);
                    look(lang);
                    tools(lang);
                }
            }
            return;
        }
        if (System.getenv("LB_PACK") != null) {
            pack(System.getenv("LB_PACK"));
        }
        language("ko_kr");
        context.runOnClient(mc -> ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(server),
                new ServerData("test", server, ServerData.Type.OTHER), false, null));
        context.waitFor(mc -> mc.player != null && ClientState.get().accepted && mc.gui.screen() == null, 1200);
        context.waitTicks(40);
        onServer();
        context.runOnClient(mc -> mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("done")));
        context.waitFor(mc -> mc.level == null, 400);
        context.setScreen(TitleScreen::new);
    }

    // ------------------------------------------------------------------ singleplayer through a local Paper server

    /**
     * Singleplayer world → "reopen with LinkBuilder" → the mod's own Paper server: the same player (inventory), the
     * same blocks, LinkBuilder edits, the server stops when the player leaves, and singleplayer sees the edit.
     */
    private void local() {
        language("ko_kr");
        var world = context.worldBuilder().create();
        world.getConnection().waitForChunksRender();
        int[] at = context.computeOnClient(mc -> new int[] { mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ() });
        int x = at[0] + 3, y = at[1], z = at[2] + 3;
        world.getServer().runOnServer(s -> {
            s.overworld().setBlockAndUpdate(new net.minecraft.core.BlockPos(x, y, z), net.minecraft.world.level.block.Blocks.GOLD_BLOCK.defaultBlockState());
            var p = s.getPlayerList().getPlayers().getFirst();
            p.getInventory().setItem(8, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND, 7));
        });
        context.waitTicks(20);
        String id = context.computeOnClient(mc -> mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .toAbsolutePath().normalize().getFileName().toString());
        String[] info = context.computeOnClient(mc -> new String[] { mc.getSingleplayerServer().getWorldData().getLevelName(),
                mc.getSingleplayerServer().getWorldData().getGameType().getName() });
        // the framework closes its own world (what "reopen with LinkBuilder" does with Save and Quit)
        world.close();
        context.runOnClient(mc -> {
            dev.seraphicness.linkbuilder.mod.state.Prefs.get().localServerAccepted = true;
            dev.seraphicness.linkbuilder.mod.local.LocalWorlds.open(new TitleScreen(), id, info[0], info[1], false);
        });
        // downloads Paper the first time
        context.waitFor(mc -> {
            var s = dev.seraphicness.linkbuilder.mod.local.LocalServer.current();
            if (s != null && s.stage() == dev.seraphicness.linkbuilder.mod.local.LocalServer.Stage.FAILED) {
                throw new AssertionError("local server failed: " + s.error() + " / " + String.join(" | ", new java.util.ArrayList<>(s.log).subList(Math.max(0, s.log.size() - 15), s.log.size())));
            }
            return mc.player != null && ClientState.get().accepted && !mc.hasSingleplayerServer();
        }, 20 * 60 * 8);
        check("singleplayer world opened on the local server", context.computeOnClient(mc -> !mc.hasSingleplayerServer() && mc.getCurrentServer() != null));
        context.waitFor(mc -> mc.level.isLoaded(new net.minecraft.core.BlockPos(x, y, z)), 1200);
        context.waitTicks(40);
        check("same blocks: the gold block is there", block(x, y, z).contains("gold_block"));
        int diamonds = context.computeOnClient(mc -> mc.player.getInventory().getItem(8).is(net.minecraft.world.item.Items.DIAMOND) ? mc.player.getInventory().getItem(8).getCount() : 0);
        check("same player: 7 diamonds in the inventory (" + diamonds + ")", diamonds == 7);
        act("select_box", ActionArgs.create().put("x1", x).put("y1", y + 1).put("z1", z).put("x2", x).put("y2", y + 1).put("z2", z));
        act("set", ActionArgs.create().put("pattern", "minecraft:emerald_block"));
        context.waitFor(mc -> mc.level.getBlockState(new net.minecraft.core.BlockPos(x, y + 1, z)).is(net.minecraft.world.level.block.Blocks.EMERALD_BLOCK), 200);
        check("LinkBuilder edits in singleplayer", block(x, y + 1, z).contains("emerald_block"));
        context.runOnClient(mc -> mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("done")));
        context.waitFor(mc -> mc.level == null, 400);
        context.waitFor(mc -> !dev.seraphicness.linkbuilder.mod.local.LocalServer.running(), 20 * 90);
        check("the local server stopped when the player left", !dev.seraphicness.linkbuilder.mod.local.LocalServer.running());
        // back in plain singleplayer: Paper saved the edit, the world still opens
        context.runOnClient(mc -> mc.createWorldOpenFlows().openWorld(id, () -> { }));
        context.waitFor(mc -> mc.player != null && mc.hasSingleplayerServer() && mc.level.isLoaded(new net.minecraft.core.BlockPos(x, y, z)), 2400);
        context.waitTicks(40);
        check("singleplayer again: the edit was saved", block(x, y + 1, z).contains("emerald_block"));
        int again = context.computeOnClient(mc -> mc.player.getInventory().getItem(8).getCount());
        check("singleplayer again: the inventory is still there (" + again + ")", again == 7);
        context.runOnClient(mc -> mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("done")));
        context.waitFor(mc -> mc.level == null, 600);
        context.waitFor(mc -> !mc.hasSingleplayerServer() && !net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl.isServerRunning, 1200);
        context.setScreen(TitleScreen::new);
    }

    private int shots;

    /** What is really on the screen: the test framework's own screenshots leave out every line drawn in the world. */
    private void shot(String name) {
        context.waitTicks(2);
        String file = "%04d_%s.png".formatted(shots++, name);
        context.runOnClient(mc -> net.minecraft.client.Screenshot.grab(mc.gameDirectory, file, mc.gameRenderer.mainRenderTarget(), 1, m -> { }));
        context.waitTicks(2);
    }

    /** Uses a resource pack, such as the one CraftEngine generated, as if the server had sent it. */
    private void pack(String path) {
        context.runOnClient(mc -> {
            try {
                java.nio.file.Files.copy(java.nio.file.Path.of(path), mc.getResourcePackDirectory().resolve("server.zip"),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
            mc.getResourcePackRepository().reload();
            check("pack is usable", mc.getResourcePackRepository().addPack("file/server.zip"));
        });
    }

    private void language(String lang) {
        context.runOnClient(mc -> {
            mc.getLanguageManager().setSelected(lang);
            mc.options.languageCode = lang;
        });
        var reload = context.computeOnClient(mc -> mc.reloadResourcePacks());
        context.waitFor(mc -> reload.isDone() && mc.gui.overlay() == null, 2400);
    }

    // ------------------------------------------------------------------ look

    private static Object panels() {
        try {
            Field f = EditorScreen.class.getDeclaredField("PANELS");
            f.setAccessible(true);
            return f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> fields() {
        try {
            Field f = panels().getClass().getDeclaredField("fields");
            f.setAccessible(true);
            return (Map<String, String>) f.get(panels());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** Scrolls the right panel until a square is on screen. @return its middle in window pixels, or {@code null} */
    private double[] reach(String id) {
        input.setCursorPos(1450, 600);
        for (int i = 0; i < 40; i++) {
            double[] at = cell(id);
            if (at != null && at[1] > 80 && at[1] < 820) {
                return at;
            }
            input.scroll(at != null && at[1] <= 80 ? 4 : -4);
            context.waitTicks(2);
        }
        return null;
    }

    /** Window pixels per GUI unit of the editor. */
    private double unit() {
        return context.computeOnClient(mc -> {
            try {
                Field f = EditorScreen.class.getDeclaredField("UI");
                f.setAccessible(true);
                return mc.getWindow().getWidth() / (double) ((dev.seraphicness.linkbuilder.mod.gui.ui.Ui) f.get(null)).width();
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private void mode(String name) {
        try {
            context.runOnClient(mc -> {
            for (Method m : panels().getClass().getDeclaredMethods()) {
                if (m.getName().equals("mode") && m.getParameterCount() == 1) {
                    m.setAccessible(true);
                    for (Object o : m.getParameterTypes()[0].getEnumConstants()) {
                        if (o.toString().equals(name)) {
                            m.invoke(panels(), o);
                        }
                    }
                }
            }
            });
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        context.waitTicks(3);
    }

    private static final List<String> MODES = List.of("EDIT", "BRUSH", "TERRAIN", "CREATE", "MODEL", "LIBRARY", "WORLD", "SETTINGS");

    private void fps(String what) {
        context.runOnClient(mc -> {
            mc.options.framerateLimit().set(260);
            mc.options.enableVsync().set(false);
        });
        context.waitTicks(60);
        System.out.println("LBTEST fps " + what + " " + context.computeOnClient(mc -> mc.getFps()));
    }

    private void look(String lang) {
        fps("game");
        input.resizeWindow(1600, 900);
        context.waitTicks(3);
        context.setScreen(EditorScreen::new);
        context.waitTicks(10);
        fps("editor");
        for (String m : MODES) {
            mode(m);
            input.setCursorPos(800, 500);
            context.waitTicks(2);
            shot("lb_" + lang + "_" + m);
            input.setCursorPos(1450, 500);
            for (int page = 2; page <= 4; page++) {
                input.scroll(-12);
                context.waitTicks(2);
                if (lang.equals("ko_kr")) {
                    shot("lb_" + lang + "_" + m + "_" + page);
                }
            }
        }
        for (int[] size : new int[][] { { 854, 480 }, { 500, 320 }, { 2560, 1440 } }) {
            input.resizeWindow(size[0], size[1]);
            context.waitTicks(5);
            shot("lb_" + lang + "_" + size[0]);
        }
        input.resizeWindow(1600, 900);
        context.waitTicks(3);
        input.setCursorPos(20, 14);
        input.pressMouse(LEFT);
        context.waitTicks(3);
        shot("lb_" + lang + "_menu");
        input.pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(2);
        check("Esc closes the menu first", context.computeOnClient(mc -> mc.gui.screen() instanceof EditorScreen));
        input.pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(2);
        check("Esc closes the editor", context.computeOnClient(mc -> mc.gui.screen() == null && !mc.gui.hud.isHidden()));
        context.setScreen(() -> new DockScreen(null));
        context.waitTicks(3);
        shot("lb_" + lang + "_dock");
        context.setScreen(() -> null);
        input.resizeWindow(854, 480);
        context.waitTicks(3);
    }

    private void tools(String lang) {
        context.runOnClient(mc -> {
            ClientState s = ClientState.get();
            Prefs.get().dock.values().forEach(p -> p.visible = true);
            var p = mc.player.blockPosition();
            mc.player.setXRot(35);
            s.pos1 = new BlockPos(p.getX() - 3, p.getY(), p.getZ() + 4);
            s.pos2 = new BlockPos(p.getX() + 3, p.getY() + 3, p.getZ() + 8);
            for (int i = 0; i < 4; i++) {
                double[] at = { p.getX() + i * 2 + 0.5, p.getY() + 1.5 + i % 2 * 3, p.getZ() + 6.5 + i };
                s.pathPoints.add(at);
                s.controlPoints.add(at);
            }
        });
        input.resizeWindow(1600, 900);
        context.setScreen(EditorScreen::new);
        input.setCursorPos(800, 450);
        for (Tool t : Tool.values()) {
            context.runOnClient(mc -> ClientState.get().tool = t);
            context.waitTicks(10);
            shot("lb_" + lang + "_tool_" + t);
        }
        context.setScreen(dev.seraphicness.linkbuilder.mod.gui.ContextMenu::new);
        context.waitTicks(5);
        shot("lb_" + lang + "_context");
        input.resizeWindow(854, 480);
        context.waitTicks(5);
        shot("lb_" + lang + "_context_small");
        context.setScreen(() -> null);
        context.runOnClient(mc -> {
            ClientState s = ClientState.get();
            s.clearSelection();
            s.pathPoints.clear();
            s.controlPoints.clear();
        });
    }

    // ---------------------------------------------------------------- for real

    private void check(String what, boolean ok) {
        System.out.println("LBTEST " + (ok ? "pass " : "FAIL ") + what);
        if (!ok) {
            shot("fail_" + what.replaceAll("[^a-zA-Z0-9]", "_"));
            failed = true;
        }
    }

    private boolean failed;

    private void act(String action, ActionArgs a) {
        context.runOnClient(mc -> ClientState.get().action(action, a));
        context.waitTicks(30);
    }

    private String block(int x, int y, int z) {
        return context.computeOnClient(mc -> mc.level.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).getBlock().toString());
    }

    /** The test framework's key presses never say that Ctrl is down. */
    private void ctrl(int key, char c) {
        context.runOnClient(mc -> mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(key, c, 0x40)));
        context.waitTicks(2);
    }

    private void drag(int button, int x0, int y0, int x1, int y1) {
        input.setCursorPos(x0, y0);
        context.waitTicks(2);
        input.holdMouse(button);
        context.waitTicks(3);
        for (int i = 1; i <= 8; i++) {
            input.setCursorPos(x0 + (x1 - x0) * i / 8.0, y0 + (y1 - y0) * i / 8.0);
            context.waitTick();
        }
        context.waitTicks(2);
        input.releaseMouse(button);
        context.waitTicks(5);
    }

    private void click(int button, double x, double y) {
        input.setCursorPos(x, y);
        context.waitTicks(3);
        input.pressMouse(button);
        context.waitTicks(40);
    }

    /** A key as the editor gets it, with modifiers (0x1 shift, 0x40 ctrl, 0x100 alt). */
    private void key(int key, char c, int mods) {
        context.runOnClient(mc -> mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(key, c, mods)));
        context.waitTicks(3);
    }

    /** Blender-style work: objects, G with typed numbers, the search, pies, the 3D cursor, ortho and the modelling actions. */
    private void studio(ClientState s, int ground) {
        int y = ground + 30;
        act("teleport", ActionArgs.create().put("x", 400.5).put("y", y + 8).put("z", 392.5).put("yaw", 0).put("pitch", 40));
        act("select_box", ActionArgs.create().put("x1", 400).put("y1", y).put("z1", 400).put("x2", 402).put("y2", y + 2).put("z2", 402));
        act("set", ActionArgs.create().put("pattern", "minecraft:stone"));
        mode("MODEL");
        context.waitTicks(10);
        int objects = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Objects.all().size());
        key(InputConstants.KEY_G, 'g', 0x40);
        check("Ctrl+G makes an object of the selection", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Objects.all().size()) == objects + 1);
        shot("st_1_object");

        // G, X, 3, Enter: moved exactly three blocks along x
        key(InputConstants.KEY_G, 'g', 0x100);
        context.waitTicks(30);
        check("Alt+G starts moving", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.input.Modal.active()));
        key(InputConstants.KEY_X, 'x', 0);
        key(InputConstants.KEY_3, '3', 0);
        shot("st_2_grab");
        key(InputConstants.KEY_RETURN, '\r', 0);
        context.waitTicks(40);
        check("G X 3 moves the blocks three along x: " + block(400, y, 400) + " " + block(403, y, 400),
                block(400, y, 400).contains("air") && block(403, y, 400).contains("stone") && block(405, y + 2, 402).contains("stone"));
        check("the object went along", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Objects.all().stream()
                .anyMatch(o -> o.box().min().x() == 403 && o.box().min().z() == 400)));

        // F3 search
        key(InputConstants.KEY_F3, '\0', 0);
        check("F3 opens the command search", context.computeOnClient(mc -> EditorScreen.menuOpen()));
        shot("st_3_search");
        input.pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(3);

        // Q pie
        key(InputConstants.KEY_Q, 'q', 0);
        context.waitTicks(3);
        check("Q opens the tools pie", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.gui.Pie.active()));
        shot("st_4_pie");
        input.pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(3);
        check("Escape closes the pie", !context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.gui.Pie.active()));

        // the 3D cursor, then ortho
        input.setCursorPos(800, 500);
        context.waitTicks(5);
        key(InputConstants.KEY_C, 'c', 0);
        check("C places the 3D cursor", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Studio.cursor != null));
        key(InputConstants.KEY_NUMPAD5, '5', 0x40);
        context.waitTicks(10);
        check("Ctrl+numpad 5 turns on the orthographic view", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Studio.ortho));
        input.pressKey(InputConstants.KEY_NUMPAD7);
        context.waitTicks(10);
        shot("st_5_ortho_top");
        key(InputConstants.KEY_NUMPAD5, '5', 0x40);
        context.waitTicks(5);
        check("and off", !context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Studio.ortho));
        input.pressKey(InputConstants.KEY_NUMPAD5);
        context.waitTicks(5);

        // F9 after an operation
        act("select_box", ActionArgs.create().put("x1", 403).put("y1", y).put("z1", 400).put("x2", 405).put("y2", y + 2).put("z2", 402));
        act("replace", ActionArgs.create().put("from", "minecraft:stone").put("to", "minecraft:andesite"));
        key(InputConstants.KEY_F9, '\0', 0);
        context.waitTicks(5);
        shot("st_6_adjust_last");
        check("F9 knows the last operation: " + context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Studio.lastAction),
                "replace".equals(context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Studio.lastAction)));
        modelling(s, y);
        act("select_box", ActionArgs.create().put("x1", 396).put("y1", y - 2).put("z1", 396).put("x2", 412).put("y2", y + 12).put("z2", 412));
        act("set", ActionArgs.create().put("pattern", "minecraft:air"));
        context.runOnClient(mc -> {
            for (var o : List.copyOf(dev.seraphicness.linkbuilder.mod.state.Objects.all())) {
                dev.seraphicness.linkbuilder.mod.state.Objects.remove(o);
            }
            dev.seraphicness.linkbuilder.mod.state.Studio.cursor = null;
        });
    }

    /** Clipboard history, a folder of this computer in the library, and a file dropped on the window. */
    private void files(ClientState s, int ground) {
        int y = ground + 30;
        act("select_box", ActionArgs.create().put("x1", 420).put("y1", y).put("z1", 420).put("x2", 421).put("y2", y).put("z2", 420));
        act("set", ActionArgs.create().put("pattern", "minecraft:gold_block"));
        act("copy", ActionArgs.create());
        act("select_box", ActionArgs.create().put("x1", 420).put("y1", y).put("z1", 420).put("x2", 422).put("y2", y).put("z2", 420));
        act("copy", ActionArgs.create());
        act("clipboard_history", ActionArgs.create());
        check("the clipboard history keeps both copies: " + s.listing("clip_history").size(), s.listing("clip_history").size() >= 2);
        act("clipboard_restore", ActionArgs.create().put("index", 1));
        context.waitTicks(10);
        check("an earlier clipboard comes back: " + (s.clipboard == null ? "none" : s.clipboard.size()), s.clipboard != null && s.clipboard.size().x() == 2);
        mode("LIBRARY");
        context.waitTicks(10);
        shot("fi_1_library");

        // a folder of this computer with a schematic in it
        java.nio.file.Path dir = context.computeOnClient(mc -> mc.gameDirectory.toPath().resolve("lbtest_folder"));
        java.nio.file.Path file = dir.resolve("gold.schem");
        context.runOnClient(mc -> {
            try {
                java.nio.file.Files.createDirectories(dir);
                java.nio.file.Files.deleteIfExists(file);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            dev.seraphicness.linkbuilder.mod.net.LocalFiles.download(file, "schem", false, null);
        });
        context.waitTicks(40);
        check("the clipboard was saved to the folder", java.nio.file.Files.exists(file));
        context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.addFolder(dir));
        context.waitTicks(5);
        check("the added folder shows its file in the library", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.all().stream()
                .anyMatch(a -> a.external() && a.file().equals(file))));
        // a picture is drawn once something asks for it, as the grid does
        for (int i = 0; i < 20; i++) {
            context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.all().stream().filter(a -> a.file().equals(file)).findFirst()
                    .ifPresent(a -> dev.seraphicness.linkbuilder.mod.asset.AssetPreview.picture(a, 0)));
            context.waitTicks(5);
        }
        check("and draws its picture", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.all().stream()
                .filter(a -> a.file().equals(file)).findFirst().map(a -> dev.seraphicness.linkbuilder.mod.asset.AssetPreview.info(a) != null).orElse(false)));
        shot("fi_2_folder");

        // dropped on the window: it floats to be placed
        act("clipboard_clear", ActionArgs.create());
        input.setCursorPos(800, 450);
        context.waitTicks(3);
        context.runOnClient(mc -> mc.gui.screen().onFilesDrop(List.of(file)));
        context.waitTicks(40);
        check("a dropped schematic floats to be placed", context.computeOnClient(mc -> Placement.get() != null));
        shot("fi_3_dropped");
        context.runOnClient(mc -> {
            if (Placement.get() != null) {
                Placement.get().cancel(s);
            }
            dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.folders().stream().filter(f -> f.path().equals(dir)).findFirst()
                    .ifPresent(dev.seraphicness.linkbuilder.mod.asset.AssetLibrary::removeFolder);
        });
        act("select_box", ActionArgs.create().put("x1", 420).put("y1", y).put("z1", 420).put("x2", 422).put("y2", y).put("z2", 420));
        act("set", ActionArgs.create().put("pattern", "minecraft:air"));
    }

    /** The server's modelling actions on a small test piece. */
    private void modelling(ClientState s, int y) {
        // the andesite cube 403..405 is selected
        act("modifiers", ActionArgs.create().put("stack", "array:count=2,dx=4"));
        check("an array modifier adds a copy four along x: " + block(408, y + 1, 401), block(408, y + 1, 401).contains("andesite"));
        act("undo", ActionArgs.create());
        check("undone: " + block(408, y + 1, 401), block(408, y + 1, 401).contains("air"));
        act("bevel", ActionArgs.create().put("radius", 1).put("mode", "cut").put("edges", "all"));
        check("a bevel cuts the corner and keeps the middle: " + block(403, y, 400) + " " + block(404, y + 1, 401),
                block(403, y, 400).contains("air") && block(404, y + 1, 401).contains("andesite"));
        act("undo", ActionArgs.create());
        act("boolean", ActionArgs.create().put("with", "box").put("op", "difference").put("bx1", 405).put("by1", y).put("bz1", 400).put("bx2", 407)
                .put("by2", y + 2).put("bz2", 402).put("pattern", "minecraft:air"));
        check("a boolean difference takes away where the other box is: " + block(405, y, 400) + " " + block(403, y, 400),
                block(405, y, 400).contains("air") && block(403, y, 400).contains("andesite"));
        act("undo", ActionArgs.create());
        // a bigger piece to sculpt: 7x7x7
        act("select_box", ActionArgs.create().put("x1", 401).put("y1", y).put("z1", 398).put("x2", 407).put("y2", y + 6).put("z2", 404));
        act("set", ActionArgs.create().put("pattern", "minecraft:andesite"));
        int undo = s.undoCount;
        act("sculpt_field", ActionArgs.create().put("kind", "inflate").put("x", 404).put("y", y + 3).put("z", 401).put("radius", 6).put("strength", 2));
        check("an inflate stroke changes the piece: " + undo + " -> " + s.undoCount, s.undoCount == undo + 1);
        shot("st_7_inflate");
        undo = s.undoCount;
        act("bisect", ActionArgs.create().put("mode", "remove_front").put("nx", 1).put("ny", 0).put("nz", 0).put("px", 404.5).put("py", y + 3.5).put("pz", 401.5)
                .put("gap", 0));
        shot("st_8_bisect");
        check("bisect takes one half away: " + block(406, y + 3, 401) + " " + block(402, y + 3, 401),
                s.undoCount == undo + 1 && block(406, y + 3, 401).contains("air") != block(402, y + 3, 401).contains("air"));
    }

    /** Shapes, the paste preview, rings, quick tools, features, snapshots and regeneration with the mouse. */
    private void worldEdit(ClientState s, int ground) {
        input.pressKey(InputConstants.KEY_NUMPAD5);
        act("teleport", ActionArgs.create().put("x", 100.5).put("y", ground + 18).put("z", 80.5).put("yaw", 0).put("pitch", 40));
        context.runOnClient(mc -> {
            mc.options.fovEffectScale().set(0.0);
            s.clearSelection();
            s.selectionType("sphere");
            s.tool = Tool.SELECT;
        });
        mode("EDIT");
        context.waitTicks(60);
        drag(RIGHT, 800, 450, 900, 450);
        context.waitTicks(30);
        check("dragging a sphere " + s.selection(), s.selectionCells != null && s.selection().sizeX() == s.selection().sizeY());
        shot("we_1_sphere");
        context.runOnClient(mc -> s.selectionType("poly"));
        click(RIGHT, 700, 400);
        click(RIGHT, 900, 400);
        click(RIGHT, 950, 550);
        click(RIGHT, 650, 520);
        check("a polygon of 4 points " + s.selection(), s.selectionCells != null && s.listing("shape_points").size() == 4);
        shot("we_2_polygon");

        // a small house: three materials, nothing symmetric about it
        BlockPos o = new BlockPos(97, ground + 1, 92);
        context.runOnClient(mc -> {
            s.selectionType("cuboid");
            s.setPos(1, o);
            s.setPos(2, new BlockPos(o.x() + 6, o.y() + 2, o.z() + 2));
        });
        act("walls", ActionArgs.create().put("pattern", "oak_planks"));
        act("fill_top", ActionArgs.create().put("pattern", "bricks"));
        act("place_block", ActionArgs.create().pos(o).put("block", "gold_block"));
        ctrl(InputConstants.KEY_C, 'c');
        context.waitTicks(20);
        int undo = s.undoCount;
        input.setCursorPos(800, 620);
        context.waitTicks(5);
        ctrl(InputConstants.KEY_V, 'v');
        context.waitTicks(30);
        BlockPos[] at = { context.computeOnClient(mc -> Placement.get().box().min()) };
        check("a placement floats " + at[0] + " " + ghosts(), ghost(at[0]).contains("gold_block"));
        check("and nothing is in the world yet", block(at[0].x(), at[0].y(), at[0].z()).contains("air") && s.undoCount == undo);
        shot("we_3_placement");
        ctrl(InputConstants.KEY_R, 'r');
        context.waitTicks(30);
        check("Ctrl+R turns it " + context.computeOnClient(mc -> Placement.get().box()), context.computeOnClient(mc -> Placement.get().box().sizeZ()) == 7);
        shot("we_4_placement_turned");
        for (int i = 0; i < 4; i++) {
            input.pressKey(InputConstants.KEY_PAGEUP);
        }
        context.waitTicks(20);
        BlockPos up = context.computeOnClient(mc -> Placement.get().box().min());
        check("arrow keys move it " + up, up.y() == at[0].y() + 4 && ghosts() > 40);
        shot("we_4_placement_up");
        input.pressKey(InputConstants.KEY_RETURN);
        context.waitTicks(40);
        check("Enter places it", s.undoCount == undo + 1 && context.computeOnClient(mc -> Placement.get() == null) && ghosts() == 0);
        shot("we_5_placed");
        ctrl(InputConstants.KEY_Z, 'z');
        context.waitTicks(30);
        ctrl(InputConstants.KEY_X, 'x');
        context.waitTicks(30);
        check("a cut house is hidden where it was " + ghost(o), ghost(o).contains("gold_block"));
        input.pressKey(InputConstants.KEY_UP);
        context.waitTicks(20);
        check("and leaves a hole when moved " + ghost(o), ghost(o).contains("air") && block(o.x(), o.y(), o.z()).contains("gold_block"));
        shot("we_5_cut");
        input.pressKey(InputConstants.KEY_DELETE);
        context.waitTicks(20);
        check("Delete cancels it", context.computeOnClient(mc -> Placement.get() == null) && ghosts() == 0 && block(o.x(), o.y(), o.z()).contains("gold_block"));

        // a shape, as real blocks before it exists
        context.runOnClient(mc -> {
            s.tool = Tool.SHAPE;
            s.pattern = "minecraft:diamond_block";
        });
        input.setCursorPos(1000, 560);
        context.waitTicks(30);
        check("a shape is previewed with blocks " + ghosts(), ghosts() > 100);
        shot("we_5_shape");
        context.runOnClient(mc -> {
            s.tool = Tool.PATH;
            for (int i = 0; i < 4; i++) {
                s.pathPoints.add(new double[] { 90.5 + i * 6, ground + 2.5 + i % 2 * 4, 98.5 });
            }
            s.node = 1;
        });
        context.waitTicks(30);
        check("and a path " + ghosts(), ghosts() > 20);
        shot("we_5_path");
        context.runOnClient(mc -> s.pathPoints.clear());
        s.tool = Tool.NONE;

        // the blue ring, seen from the front
        context.runOnClient(mc -> s.tool = Tool.GIZMO);
        input.pressKey(InputConstants.KEY_HOME);
        context.waitTicks(5);
        input.pressKey(InputConstants.KEY_NUMPAD1);
        context.waitTicks(10);
        shot("we_6_rings");
        double r = context.computeOnClient(mc -> 4.5 / dev.seraphicness.linkbuilder.mod.input.CameraControl.distance() * 450
                / Math.tan(Math.toRadians(mc.options.fov().get() / 2.0))) * Math.sqrt(0.5);
        input.setCursorPos(800 + r, 450 - r);
        context.waitTicks(3);
        shot("we_6_ring_hover");
        input.holdMouse(LEFT);
        context.waitTicks(3);
        for (int k = 1; k <= 9; k++) {
            double a = Math.PI / 4 + k * Math.PI / 18;
            input.setCursorPos(800 + Math.cos(a) * r * Math.sqrt(2), 450 - Math.sin(a) * r * Math.sqrt(2));
            context.waitTicks(2);
        }
        shot("we_7_ring_drag");
        input.releaseMouse(LEFT);
        context.waitTicks(50);
        check("the ring turned the house on its side " + s.selection(), s.selection().sizeX() == 3 && s.selection().sizeY() == 7 && s.selection().sizeZ() == 3);
        shot("we_8_turned");
        ctrl(InputConstants.KEY_Z, 'z');
        context.waitTicks(30);
        check("undo brings the selection back too " + s.selection(), s.selection().sizeX() == 7);
        input.pressKey(InputConstants.KEY_NUMPAD5);
        context.runOnClient(mc -> {
            mc.player.setYRot(0);
            mc.player.setXRot(40);
        });

        // quick tools
        context.runOnClient(mc -> {
            s.tool = Tool.QUICK;
            s.quickKind = "stacker";
            s.quickRange = 4;
        });
        mode("BRUSH");
        input.setCursorPos(600, 560);
        context.waitTicks(10);
        shot("we_9_stacker");
        check("the stacker shows its blocks " + ghosts(), ghosts() > 0);
        undo = s.undoCount;
        click(RIGHT, 600, 560);
        check("stacker", s.undoCount == undo + 1);
        context.runOnClient(mc -> s.quickKind = "tree");
        click(RIGHT, 1000, 500);
        check("tree", s.undoCount == undo + 2);
        mode("CREATE");
        context.waitTicks(30);
        check("features are listed", s.listing("features").size() > 100);
        context.runOnClient(mc -> {
            s.quickKind = "feature";
            s.featureId = "minecraft:fancy_oak";
        });
        click(RIGHT, 1080, 380);
        check("feature", s.undoCount == undo + 3);
        shot("we_10_features");

        // snapshots
        mode("LIBRARY");
        act("snapshot_create", ActionArgs.create().put("name", "client test"));
        context.waitTicks(60);
        act("snapshot_list", ActionArgs.create().put("quiet", true));
        check("snapshot listed", s.listing("snapshots").stream().anyMatch(m -> m.get("id").equals("client test")));
        act("clear", ActionArgs.create());
        check("house gone", block(o.x(), o.y(), o.z()).contains("air"));
        context.runOnClient(mc -> {
            s.tool = Tool.BRUSH;
            s.brushAction = "snapshot_restore";
            s.snapshotName = "client test";
            s.brushExtra = "";
            s.brushRadius = 12;
            s.mask = "";
            mc.player.setXRot(50);
        });
        shot("we_11_snapshots");
        mode("BRUSH");
        click(RIGHT, 800, 450);
        context.waitTicks(120);
        check("the brush brings the house back " + block(o.x(), o.y(), o.z()), block(o.x(), o.y(), o.z()).contains("gold_block"));
        shot("we_12_restored");
        act("snapshot_delete", ActionArgs.create().put("name", "client test"));
        mode("TERRAIN");
        act("regen", ActionArgs.create());
        context.waitTicks(100);
        check("regeneration removes it " + block(o.x(), o.y(), o.z()), block(o.x(), o.y(), o.z()).contains("air"));
        shot("we_13_regen");
        context.runOnClient(mc -> {
            s.brushAction = "paint";
            s.snapshotName = "";
        });
    }

    private static int ghosts() {
        return (int) Ghosts.layer().count();
    }

    private String ghost(BlockPos p) {
        return context.computeOnClient(mc -> String.valueOf(Ghosts.at(p.x(), p.y(), p.z())));
    }

    private void aim(double x, double y, double z) {
        context.runOnClient(mc -> mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, new net.minecraft.world.phys.Vec3(x, y, z)));
        context.waitTicks(4);
    }

    private void gameCtrl(int key, char c) {
        context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.input.BuilderInput.gameKey(new net.minecraft.client.input.KeyEvent(key, c, 0x40)));
        context.waitTicks(20);
    }

    /** Builder tools of the tenth slot, capabilities and the context menu, without the editor. */
    private void playing(ClientState s, int ground) {
        input.pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(5);
        act("teleport", ActionArgs.create().put("x", 200.5).put("y", ground + 1).put("z", 200.5).put("yaw", 0).put("pitch", 20));
        context.waitTicks(40);
        act("place_block", ActionArgs.create().put("x", 200).put("y", ground + 1).put("z", 206).put("block", "gold_block"));
        act("place_block", ActionArgs.create().put("x", 201).put("y", ground + 1).put("z", 206).put("block", "oak_stairs[facing=east]"));
        context.runOnClient(mc -> s.clearSelection());
        input.pressKey(InputConstants.KEY_0);
        context.waitTicks(3);
        check("0 takes the tenth slot", context.computeOnClient(mc -> BuilderTools.active()));
        aim(200.5, ground + 1.5, 206);
        input.pressMouse(LEFT);
        aim(201.3, ground + 1.2, 206);
        input.pressMouse(RIGHT);
        context.waitTicks(5);
        check("corners " + s.selection(), s.selection() != null && s.selection().sizeX() == 2 && s.selection().volume() == 2);
        input.scroll(1);
        context.waitTicks(20);
        input.scroll(1);
        context.waitTicks(20);
        BlockPos to = new BlockPos(200, ground + 1, 208);
        check("the wheel moves the blocks away " + ghost(to), ghost(to).contains("gold_block"));
        shot("play_1_move");
        input.pressMouse(RIGHT);
        context.waitTicks(30);
        check("right click confirms " + block(200, ground + 1, 208), block(200, ground + 1, 208).contains("gold_block") && block(200, ground + 1, 206).contains("air"));
        gameCtrl(InputConstants.KEY_Z, 'z');
        check("Ctrl+Z in the game", block(200, ground + 1, 206).contains("gold_block"));
        context.runOnClient(mc -> BuilderTools.choose(BuilderTools.Kind.EXTRUDE));
        aim(200.5, ground + 1.5, 206);
        context.waitTicks(20);
        check("extrude preview " + ghosts(), ghosts() == 1);
        shot("play_2_extrude");
        input.pressMouse(RIGHT);
        context.waitTicks(20);
        check("extruded " + block(200, ground + 1, 205), block(200, ground + 1, 205).contains("gold_block"));
        gameCtrl(InputConstants.KEY_Z, 'z');

        // capabilities with the item in the hand
        input.pressKey(InputConstants.KEY_1);
        context.runOnClient(mc -> {
            Hotbars.give(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_BLOCK));
            for (Capabilities.Cap c : Capabilities.Cap.values()) {
                if (c.on()) {
                    Capabilities.toggle(c);
                }
            }
        });
        context.waitTicks(10);
        check("1 puts the builder tool away", !context.computeOnClient(mc -> BuilderTools.active()));
        aim(200.5, ground + 1.5, 206);
        input.pressKey(InputConstants.KEY_R);
        context.waitTicks(3);
        check("R is replace mode", Capabilities.Cap.REPLACE.on());
        // out of the game's own reach
        context.runOnClient(mc -> Capabilities.toggle(Capabilities.Cap.INFINITE_REACH));
        shot("play_3_reach");
        input.pressMouse(RIGHT);
        context.waitTicks(20);
        check("far replace " + block(200, ground + 1, 206), block(200, ground + 1, 206).contains("diamond_block"));
        input.pressMouse(LEFT);
        context.waitTicks(20);
        check("far break " + block(200, ground + 1, 206), block(200, ground + 1, 206).contains("air"));
        input.pressKey(InputConstants.KEY_R);
        context.runOnClient(mc -> Capabilities.toggle(Capabilities.Cap.INFINITE_REACH));
        context.runOnClient(mc -> Capabilities.toggle(Capabilities.Cap.ANGEL));
        context.runOnClient(mc -> mc.player.setXRot(-30));
        context.waitTicks(3);
        input.pressMouse(RIGHT);
        context.waitTicks(20);
        BlockPos air = context.computeOnClient(mc -> {
            var t = dev.seraphicness.linkbuilder.mod.input.Targeting.within(1f, mc.player.blockInteractionRange());
            return t.hit();
        });
        check("a block in mid-air " + block(air.x(), air.y(), air.z()), block(air.x(), air.y(), air.z()).contains("diamond_block"));
        context.runOnClient(mc -> Capabilities.toggle(Capabilities.Cap.ANGEL));

        // the menu of Left Alt
        input.holdKey(InputConstants.KEY_LALT);
        context.waitTicks(5);
        check("Left Alt opens the menu", context.computeOnClient(mc -> mc.gui.screen() instanceof dev.seraphicness.linkbuilder.mod.gui.ContextMenu));
        input.resizeWindow(1600, 900);
        input.setCursorPos(800, 450);
        context.waitTicks(5);
        input.scroll(-1);
        context.waitTicks(3);
        shot("play_4_menu");
        input.releaseKey(InputConstants.KEY_LALT);
        context.waitTicks(10);
        check("the second hotbar is empty", context.computeOnClient(mc -> mc.gui.screen() == null && mc.player.getInventory().getItem(0).isEmpty()));
        context.runOnClient(mc -> Hotbars.use(0));
        check("the first one comes back", context.computeOnClient(mc -> mc.player.getInventory().getItem(0).is(net.minecraft.world.item.Items.DIAMOND_BLOCK)));
        context.waitTicks(10);
        shot("play_5_hud");
    }

    private void panel(dev.seraphicness.linkbuilder.mod.gui.PanelScreen.Kind k) {
        context.setScreen(() -> new dev.seraphicness.linkbuilder.mod.gui.PanelScreen(k));
        input.setCursorPos(400, 300);
        context.waitTicks(10);
        shot("add_panel_" + k);
        context.setScreen(() -> null);
        context.waitTicks(3);
    }

    /** Displays and markers by their nodes, items of blocks, and the panels of the game. */
    private void entities(ClientState s, int ground) {
        act("teleport", ActionArgs.create().put("x", 240.5).put("y", ground + 1).put("z", 240.5).put("yaw", 0).put("pitch", 20));
        context.waitTicks(40);
        context.runOnClient(mc -> s.clearSelection());
        act("display_spawn", ActionArgs.create().put("type", "block").put("block", "minecraft:gold_block").put("x", 240.5).put("y", ground + 2).put("z", 244.5).put("translation", "-0.5,0,-0.5"));
        act("marker_add", ActionArgs.create().put("x", 243).put("y", ground + 2).put("z", 245).put("name", "spot"));
        context.waitTicks(130);
        check("nodes are known " + s.listing("displays").size() + " " + s.listing("markers").size(), s.listing("displays").size() == 1 && s.listing("markers").size() == 1);
        aim(240.5, ground + 2, 244.5);
        shot("add_1_nodes");
        input.pressMouse(LEFT);
        context.waitTicks(5);
        check("left click takes the display", !s.selectedDisplay.isEmpty());
        shot("add_2_handles");
        String was = s.listing("displays").getFirst().get("pos");
        input.scroll(1);
        context.waitTicks(30);
        check("the wheel nudges it " + was + " -> " + s.listing("displays").getFirst().get("pos"), !was.equals(s.listing("displays").getFirst().get("pos")));
        act("display_command", ActionArgs.create().put("uuid", s.selectedDisplay).put("kind", "summon"));
        String copied = context.computeOnClient(mc -> mc.keyboardHandler.getClipboard());
        check("a summon command is on the clipboard " + copied, copied.contains("summon") && copied.contains("block_display"));
        gameCtrl(InputConstants.KEY_C, 'c');
        aim(238.5, ground + 1, 244.5);
        gameCtrl(InputConstants.KEY_V, 'v');
        context.waitTicks(30);
        check("Ctrl+C and Ctrl+V copy it " + s.listing("displays").size(), s.listing("displays").size() == 2);
        double[] at = java.util.Arrays.stream(s.listing("displays").stream().filter(m -> m.get("uuid").equals(s.selectedDisplay)).findFirst().orElseThrow().get("pos").split(","))
                .mapToDouble(Double::parseDouble).toArray();
        aim(at[0], at[1], at[2]);
        input.pressKey(InputConstants.KEY_5);
        input.pressMouse(MIDDLE);
        context.waitTicks(20);
        check("middle click gives an item", context.computeOnClient(mc -> !mc.player.getMainHandItem().isEmpty()));
        input.pressMouse(RIGHT);
        context.waitTicks(10);
        check("right click opens its panel", context.computeOnClient(mc -> mc.gui.screen() instanceof dev.seraphicness.linkbuilder.mod.gui.PanelScreen));
        input.setCursorPos(400, 300);
        context.runOnClient(mc -> Prefs.get().closedSections.clear());
        shot("add_3_display_panel");
        input.setCursorPos(1400, 600);
        input.scroll(-14);
        shot("add_3_display_panel_2");
        input.pressKey(InputConstants.KEY_ESCAPE);
        context.waitTicks(5);
        context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.input.BuilderInput.gameKey(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_DELETE, 0, 0)));
        context.waitTicks(30);
        check("Delete removes it " + s.listing("displays").size(), s.listing("displays").size() == 1);
        aim(243.5, ground + 2.25, 245.5);
        input.pressMouse(LEFT);
        context.waitTicks(5);
        check("a marker is taken too", !s.selectedMarker.isEmpty());
        panel(dev.seraphicness.linkbuilder.mod.gui.PanelScreen.Kind.MARKER);
        context.runOnClient(mc -> s.selectedMarker = "");

        act("give_blocks", ActionArgs.create().put("blocks", "minecraft:stone|minecraft:dirt").put("slot", 0));
        check("blocks as items", context.computeOnClient(mc -> mc.player.getInventory().getItem(0).is(net.minecraft.world.item.Items.STONE)
                && mc.player.getInventory().getItem(1).is(net.minecraft.world.item.Items.DIRT)));
        String custom = s.palette.stream().filter(e -> e.isBlock()).findFirst().orElseThrow().defaultState();
        act("give_blocks", ActionArgs.create().put("blocks", custom).put("slot", 2));
        check("and CraftEngine's " + custom, context.computeOnClient(mc -> !mc.player.getInventory().getItem(2).isEmpty()));
        panel(dev.seraphicness.linkbuilder.mod.gui.PanelScreen.Kind.COLORS);
        panel(dev.seraphicness.linkbuilder.mod.gui.PanelScreen.Kind.GRADIENT);
        panel(dev.seraphicness.linkbuilder.mod.gui.PanelScreen.Kind.CREATE);

        act("place_block", ActionArgs.create().put("x", 240).put("y", ground + 1).put("z", 243).put("block", "emerald_block"));
        context.runOnClient(mc -> Hotbars.set(1, 3, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.EMERALD_BLOCK)));
        aim(240.5, ground + 1.5, 243);
        input.pressMouse(MIDDLE);
        context.waitTicks(10);
        int bar = context.computeOnClient(mc -> Hotbars.current());
        check("picking changes the hotbar " + bar, bar == 1 && context.computeOnClient(mc -> mc.player.getInventory().getSelectedSlot()) == 3);
        context.runOnClient(mc -> Hotbars.use(0));
    }

    /** What the editor has beyond the basics: previews of brushes, dragging blocks, fixed text, walls, own fonts, script errors. */
    /** One MCP request over real HTTP; the client keeps ticking while it waits. */
    private String[] mcpCall(String body, String token, String origin) {
        var b = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:46399/mcp"))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            b.header("Origin", origin);
        }
        var f = java.net.http.HttpClient.newHttpClient().sendAsync(b.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        for (int i = 0; i < 1200 && !f.isDone(); i++) {
            context.waitTick();
        }
        if (!f.isDone()) {
            return new String[] { "timeout", "" };
        }
        var r = f.join();
        return new String[] { Integer.toString(r.statusCode()), r.body() };
    }

    private String mcpTool(String token, String name, String args) {
        String[] r = mcpCall("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"" + name + "\",\"arguments\":" + args + "}}", token, null);
        System.out.println("LBMCP " + name + " " + r[0] + " " + (r[1].length() > 700 ? r[1].substring(0, 700) : r[1]));
        return r[1];
    }

    /** Assets: made from the selection as a schematic on this computer, drawn, pasted, sorted and thrown away. */
    private void assets(ClientState s, int ground) {
        int y = ground + 30;
        act("select_point", ActionArgs.create().put("type", "cuboid").put("first", true).put("x", 340).put("y", y).put("z", 400));
        act("select_point", ActionArgs.create().put("type", "cuboid").put("x", 343).put("y", y + 2).put("z", 402));
        act("set", ActionArgs.create().put("pattern", "minecraft:oak_planks"));
        act("place_block", ActionArgs.create().put("block", "minecraft:glass").put("x", 343).put("y", y + 2).put("z", 402));
        java.nio.file.Path[] made = { null };
        String cat = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.categories().getFirst());
        check("the library starts with categories: " + context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.categories()),
                context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.categories().size()) >= 4);
        context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.create(cat, "lbtest house", true, p -> made[0] = p));
        for (int i = 0; i < 300 && made[0] == null; i++) {
            context.waitTick();
        }
        boolean saved;
        try {
            saved = made[0] != null && made[0].toString().endsWith(".schem") && java.nio.file.Files.size(made[0]) > 50;
        } catch (java.io.IOException e) {
            saved = false;
        }
        check("an asset is saved from the selection as a schematic: " + made[0], saved);
        if (!saved) {
            return;
        }
        var a = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.all().stream().filter(x -> x.file().equals(made[0])).findFirst().orElse(null));
        check("it is listed in its category", a != null && a.category().equals(cat) && a.name().equals("lbtest house"));
        boolean drawn = false;
        for (int i = 0; i < 400 && !drawn; i++) {
            drawn = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetPreview.picture(a, 0) != null);
            context.waitTick();
        }
        var info = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetPreview.info(a));
        check("its picture is drawn on this computer", drawn);
        check("and it holds 4x3x3 blocks: " + (info == null ? null : info.w() + "x" + info.h() + "x" + info.l() + " " + info.solid()),
                info != null && info.w() == 4 && info.h() == 3 && info.l() == 3 && info.solid() == 36);
        int pixels = context.computeOnClient(mc -> {
            var tex = (net.minecraft.client.renderer.texture.DynamicTexture) mc.getTextureManager().getTexture(dev.seraphicness.linkbuilder.mod.asset.AssetPreview.picture(a, 0));
            int n = 0;
            for (int py = 0; py < 192; py += 2) {
                for (int px = 0; px < 192; px += 2) {
                    n += (tex.getPixels().getPixel(px, py) >>> 24) > 0 ? 1 : 0;
                }
            }
            return n;
        });
        check("the picture shows the blocks: " + pixels + " pixels", pixels > 1500);
        mode("LIBRARY");
        context.waitTicks(5);
        try {
            Field f = panels().getClass().getDeclaredField("assets");
            f.setAccessible(true);
            Object panel = f.get(panels());
            Field chosen = panel.getClass().getDeclaredField("chosen");
            chosen.setAccessible(true);
            context.runOnClient(mc -> {
                try {
                    chosen.set(panel, a.token());
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            });
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        input.setCursorPos(1450, 300);
        input.scroll(200);
        context.waitTicks(30);
        shot("srv_10_assets");
        input.scroll(-9);
        context.waitTicks(10);
        shot("srv_10_assets_chosen");
        // pasting: the blocks float where asked, Enter puts them down
        int undo = s.undoCount;
        context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.paste(a, new BlockPos(350, y, 400)));
        for (int i = 0; i < 200 && context.computeOnClient(mc -> Placement.get() == null || !Placement.get().ready()); i++) {
            context.waitTick();
        }
        var box = context.computeOnClient(mc -> Placement.get() == null ? null : Placement.get().box());
        check("pasting an asset floats its blocks: " + box, box != null && box.sizeX() == 4 && box.sizeY() == 3 && box.sizeZ() == 3);
        if (box != null) {
            input.setCursorPos(700, 500);
            input.pressKey(InputConstants.KEY_RETURN);
            context.waitTicks(60);
            check("and Enter builds it: " + block(box.min().x(), box.min().y(), box.min().z()),
                    s.undoCount == undo + 1 && block(box.min().x(), box.min().y(), box.min().z()).contains("oak_planks")
                            && block(box.max().x(), box.max().y(), box.max().z()).contains("glass"));
            act("undo", ActionArgs.create());
        }
        // sorting
        String other = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.categories().get(1));
        var copy = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.duplicate(a));
        check("an asset is duplicated: " + (copy == null ? null : copy.name()), copy != null && copy.name().equals("lbtest house (2)"));
        var moved = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.move(copy, other));
        check("and moved to another category", moved != null && moved.category().equals(other) && java.nio.file.Files.exists(moved.file()));
        var renamed = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.rename(moved, "lbtest tower"));
        check("and renamed", renamed != null && renamed.name().equals("lbtest tower"));
        context.runOnClient(mc -> {
            dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.delete(renamed);
            dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.delete(a);
        });
        check("deleted assets go to the trash", context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.all().stream()
                .noneMatch(x -> x.name().startsWith("lbtest"))) && !java.nio.file.Files.exists(a.file()));
        act("select_clear", ActionArgs.create());
        // each property of a block: for the material, and for a block clicked with the inspect tool
        mode("EDIT");
        context.runOnClient(mc -> {
            s.pattern = "minecraft:oak_stairs[facing=east]";
            s.tool = Tool.INSPECT;
            s.inspectAt = new BlockPos(340, y, 400);
        });
        act("place_block", ActionArgs.create().put("block", "minecraft:oak_stairs[facing=west,half=top]").put("x", 340).put("y", y).put("z", 400));
        act("target_info", ActionArgs.create().put("x", 340).put("y", y).put("z", 400));
        input.setCursorPos(1450, 300);
        input.scroll(200);
        input.setCursorPos(150, 300);
        input.scroll(200);
        input.setCursorPos(800, 450);
        context.waitTicks(20);
        shot("srv_11_properties");
        check("the inspected block's properties are listed: " + s.listing("target_info"),
                !s.listing("target_info").isEmpty() && s.listing("target_info").getFirst().getOrDefault("state", "").contains("half=top"));
        act("break_block", ActionArgs.create().put("x", 340).put("y", y).put("z", 400));
        context.runOnClient(mc -> {
            s.tool = Tool.SELECT;
            s.pattern = "minecraft:stone";
        });
    }

    private void mcp(ClientState s, int ground) {
        String err = context.computeOnClient(mc -> {
            var t = dev.seraphicness.linkbuilder.mod.state.Prefs.get().theme;
            t.mcpEnabled = true;
            t.mcpPort = 46399;
            return String.valueOf(dev.seraphicness.linkbuilder.mod.mcp.McpServer.sync());
        });
        String token = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.mcp.McpServer.token());
        check("mcp server starts " + err, err.equals("null") && context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.mcp.McpServer.running()));
        String init = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}";
        check("mcp refuses no token", mcpCall(init, null, null)[0].equals("401"));
        check("mcp refuses a wrong token", mcpCall(init, "x" + token, null)[0].equals("401"));
        check("mcp refuses other sites", mcpCall(init, token, "https://evil.example")[0].equals("403"));
        String[] r = mcpCall(init, token, null);
        check("mcp initialize " + r[0] + " " + r[1].substring(0, Math.min(200, r[1].length())), r[0].equals("200") && r[1].contains("\"protocolVersion\":\"2025-06-18\"") && r[1].contains("linkbuilder"));
        check("mcp notification answers 202", mcpCall("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", token, null)[0].equals("202"));
        r = mcpCall("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", token, null);
        check("mcp lists tools", r[1].contains("\"run_action\"") && r[1].contains("\"read_blocks\"") && r[1].contains("\"screenshot\""));
        check("mcp get_state", mcpTool(token, "get_state", "{}").contains("plugin: connected"));
        check("mcp list_actions", mcpTool(token, "list_actions", "{}").contains("read_blocks"));
        int y = ground + 30;
        check("mcp set_selection", mcpTool(token, "set_selection", "{\"x1\":330,\"y1\":" + y + ",\"z1\":400,\"x2\":332,\"y2\":" + (y + 1) + ",\"z2\":401}").contains("Selected 330,"));
        int undo = s.undoCount;
        String res = mcpTool(token, "run_action", "{\"action\":\"set\",\"args\":{\"pattern\":\"minecraft:gold_block\"}}");
        check("mcp run_action set", res.contains("OK") && !res.contains("isError"));
        context.waitTicks(20);
        check("mcp set placed gold " + block(331, y, 400), block(331, y, 400).contains("gold_block") && s.undoCount == undo + 1);
        check("mcp place a CE block", !mcpTool(token, "run_action", "{\"action\":\"place_block\",\"args\":{\"x\":330,\"y\":" + (y + 2) + ",\"z\":400,\"block\":\"default:amethyst_torch\"}}").contains("isError"));
        res = mcpTool(token, "read_blocks", "{\"x1\":330,\"y1\":" + y + ",\"z1\":400,\"x2\":332,\"y2\":" + (y + 2) + ",\"z2\":401}");
        check("mcp read_blocks sees gold and the CE block", res.contains("minecraft:gold_block") && res.contains("default:amethyst_torch") && res.contains("size 3x3x2"));
        check("mcp read_blocks fails nicely", mcpTool(token, "run_action", "{\"action\":\"read_blocks\",\"args\":{\"area\":\"0,0,0,500,100,500\"}}").contains("isError"));
        check("mcp search_blocks finds CE", mcpTool(token, "search_blocks", "{\"query\":\"amethyst_torch\"}").contains("default:amethyst_torch"));
        check("mcp search_blocks finds vanilla", mcpTool(token, "search_blocks", "{\"query\":\"oak_stairs\"}").contains("minecraft:oak_stairs"));
        res = mcpTool(token, "preview", "{\"action\":\"shape\",\"args\":{\"x\":410,\"y\":" + (y + 4) + ",\"z\":410,\"type\":\"sphere\",\"rx\":3,\"ry\":3,\"rz\":3,\"pattern\":\"minecraft:glass\",\"thickness\":0}}");
        check("mcp preview shows real blocks " + ghosts(), res.contains("Shown") && ghosts() > 50 && block(410, y + 4, 410).contains("air"));
        res = mcpTool(token, "screenshot", "{\"scale\":2}");
        check("mcp screenshot is a png", res.contains("\"type\":\"image\"") && res.contains("iVBORw0KGgo"));
        shot("mcp_1_preview");
        check("mcp preview removed", mcpTool(token, "preview", "{}").contains("removed"));
        context.waitTicks(10);
        check("mcp preview gone " + ghosts(), ghosts() == 0);
        check("mcp unknown action fails", mcpTool(token, "run_action", "{\"action\":\"nope\"}").contains("isError"));
        res = mcpTool(token, "run_action", "{\"action\":\"undo\",\"args\":{\"count\":2}}");
        context.waitTicks(20);
        check("mcp undo " + block(331, y, 400), res.contains("OK") && block(331, y, 400).contains("air"));
        res = mcpTool(token, "describe_action", "{}");
        check("mcp describe_action overview", res.contains("[operations]") && res.contains("set(") );
        res = mcpTool(token, "describe_action", "{\"action\":\"shape\"}");
        check("mcp describe_action shape", res.contains("pattern: string, required") && res.contains("sphere") && res.contains("x: integer, required"));
        res = mcpTool(token, "run_batch", "{\"steps\":[{\"action\":\"place_block\",\"args\":{\"x\":331,\"y\":" + (y + 5) + ",\"z\":400,\"block\":\"minecraft:diamond_block\"}},"
                + "{\"action\":\"place_block\",\"args\":{\"x\":332,\"y\":" + (y + 5) + ",\"z\":400,\"block\":\"minecraft:emerald_block\"}},{\"action\":\"nope\"},{\"action\":\"undo\"}]}");
        context.waitTicks(20);
        check("mcp run_batch stops at the failure " + block(331, y + 5, 400), res.contains("2 succeeded, 1 failed") && res.contains("Stopped here; 1") && block(332, y + 5, 400).contains("emerald"));
        mcpTool(token, "run_action", "{\"action\":\"undo\",\"args\":{\"count\":2}}");
        check("mcp get_listing", mcpTool(token, "get_listing", "{\"kind\":\"blocks\"}").contains("palette"));
        context.runOnClient(mc -> {
            dev.seraphicness.linkbuilder.mod.state.Prefs.get().theme.mcpEnabled = false;
            dev.seraphicness.linkbuilder.mod.mcp.McpServer.sync();
            s.clearSelection();
        });
        check("mcp server stops", !context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.mcp.McpServer.running()));
    }

    private void additions(ClientState s, int ground) {
        for (String m : List.of("#surface", "stone,dirt", "!#air&below(#air)", "near(2,water)&!water", "y(0,64)|%50", "angle(60,90)&#surface", "offset(0,2,0,stone)")) {
            String n = context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.gui.MaskRules.normal(m));
            check("mask rules keep " + m + " -> " + n, context.computeOnClient(mc -> dev.seraphicness.linkbuilder.mod.gui.MaskRules.normal(n)).equals(n) && n.replace(" ", "").replace("minecraft:", "").equals(m));
        }
        act("teleport", ActionArgs.create().put("x", 300.5).put("y", ground + 14).put("z", 300.5).put("yaw", 0).put("pitch", 40));
        mode("BRUSH");
        for (String from : List.of("active", "stamped")) {
            context.runOnClient(mc -> {
                s.tool = Tool.BRUSH;
                s.brushAction = "paint";
                s.brushExtra = s.mask = "";
                s.brushRadius = 5;
                s.pattern = "70%minecraft:stone,30%minecraft:gold_block";
                dev.seraphicness.linkbuilder.mod.state.Options.set("paint.source", from);
            });
            input.setCursorPos(800, 450);
            context.waitTicks(40);
            check("the painter shows real blocks, " + from + " " + ghosts(), ghosts() > 10);
            shot("add_4_painter_" + from);
        }
        context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.state.Options.set("paint.source", "active"));
        context.waitTicks(40);
        var box = context.computeOnClient(mc -> Ghosts.layer().box());
        java.util.Map<BlockPos, String> shown = new java.util.HashMap<>();
        for (int x = box.min().x(); x <= box.max().x(); x++) {
            for (int z = box.min().z(); z <= box.max().z(); z++) {
                BlockPos p = new BlockPos(x, box.min().y(), z);
                String g = ghost(p);
                if (!g.equals("null")) {
                    shown.put(p, g);
                }
            }
        }
        click(RIGHT, 800, 450);
        context.waitTicks(30);
        long same = shown.entrySet().stream().filter(e -> e.getValue().contains(block(e.getKey().x(), e.getKey().y(), e.getKey().z()))).count();
        check("and makes just those " + same + " of " + shown.size(), same == shown.size() && same > 20);
        context.runOnClient(mc -> s.brushAction = "noise_paint");
        input.setCursorPos(1450, 600);
        context.waitTicks(5);
        shot("add_5_noise");

        // from the palette onto the selection
        int gx = 296, gz = 312;
        context.runOnClient(mc -> {
            s.tool = Tool.NONE;
            s.setPos(1, new BlockPos(gx, ground, gz));
            s.setPos(2, new BlockPos(gx + 9, ground, gz + 5));
            Prefs.get().used("minecraft:lapis_block");
        });
        context.waitTicks(20);
        double[] cell = cell("recent0");
        aim(gx + 5, ground + 1, gz + 3);
        shot("add_6_recent");
        drag(LEFT, (int) cell[0], (int) cell[1], 800, 450);
        context.waitTicks(40);
        check("a block dropped on the selection fills it " + block(gx, ground, gz), block(gx, ground, gz).contains("lapis_block"));
        drag(MIDDLE, 800, 450, 170, 112);
        check("a block pulled out of the world lands in the field " + s.pattern, s.pattern.contains("lapis_block"));
        act("select_hull", ActionArgs.create());

        // a wall for things on walls
        context.runOnClient(mc -> {
            s.setPos(1, new BlockPos(292, ground + 1, 320));
            s.setPos(2, new BlockPos(310, ground + 12, 320));
        });
        act("set", ActionArgs.create().put("pattern", "minecraft:white_concrete"));
        context.runOnClient(mc -> {
            s.clearSelection();
            s.tool = Tool.ANNOTATE;
            s.annotationText = "방향 고정 ABC";
            dev.seraphicness.linkbuilder.mod.state.Options.set("annotation.mode", "text");
            dev.seraphicness.linkbuilder.mod.state.Options.set("annotation.billboard", "fixed");
            dev.seraphicness.linkbuilder.mod.state.Options.set("annotation.shadow", "true");
            dev.seraphicness.linkbuilder.mod.state.Options.set("annotation.size", "4");
            dev.seraphicness.linkbuilder.mod.state.Options.set("annotation.color", "#D02020");
        });
        mode("WORLD");
        aim(301, ground + 7, 320);
        click(RIGHT, 800, 450);
        context.runOnClient(mc -> mc.player.setYRot(mc.player.getYRot() + 12));
        context.waitTicks(10);
        shot("add_7_fixed_text");
        check("the text keeps its direction", s.listing("annotations").stream().anyMatch(m -> "fixed".equals(m.get("billboard"))));
        act("annotation_clear", ActionArgs.create());

        context.runOnClient(mc -> {
            s.setPos(1, new BlockPos(gx, ground, gz));
            s.setPos(2, new BlockPos(gx + 1, ground, gz + 1));
        });
        act("copy", ActionArgs.create());
        context.runOnClient(mc -> {
            s.clearSelection();
            s.tool = Tool.PASTE;
            s.brushRadius = 4;
            dev.seraphicness.linkbuilder.mod.state.Options.set("stamp.onto", "walls");
            dev.seraphicness.linkbuilder.mod.input.Stamps.add(s, "");
        });
        mode("EDIT");
        context.waitTicks(20);
        aim(301, ground + 7, 320);
        input.setCursorPos(800, 450);
        context.waitTicks(5);
        input.holdMouse(RIGHT);
        context.waitTicks(30);
        input.releaseMouse(RIGHT);
        context.waitTicks(30);
        shot("add_8_stamps_on_wall");
        check("stamps on a wall " + block(301, ground + 7, 319), !block(301, ground + 7, 319).contains("air") || !block(300, ground + 7, 319).contains("air") || !block(302, ground + 7, 319).contains("air"));
        context.runOnClient(mc -> {
            dev.seraphicness.linkbuilder.mod.input.Stamps.drop();
            List.copyOf(dev.seraphicness.linkbuilder.mod.input.Stamps.kinds()).forEach(dev.seraphicness.linkbuilder.mod.input.Stamps::remove);
            s.tool = Tool.TEXT;
            s.text = "Own";
            dev.seraphicness.linkbuilder.mod.state.Options.set("text.file", "C:/Windows/Fonts/times.ttf");
        });
        mode("CREATE");
        aim(301, ground + 1, 314);
        input.setCursorPos(810, 455);
        context.waitTicks(40);
        shot("add_9_font");
        check("text in a font of this computer " + ghosts(), ghosts() > 20);
        context.runOnClient(mc -> {
            dev.seraphicness.linkbuilder.mod.state.Options.set("text.file", "");
            s.tool = Tool.NONE;
            s.showBiomes = true;
        });
        act("script_upload", ActionArgs.create().put("name", "broken").put("source", "local a = 1\nlocal b = = 2\n"));
        check("the line of a script error " + s.scriptError, s.scriptError == 2);
        shot("add_10_biomes");
        context.runOnClient(mc -> {
            s.showBiomes = false;
            Prefs.get().theme.lightBase = true;
            s.mask = "#surface&!water";
        });
        mode("WORLD");
        shot("add_11_light");
        input.setCursorPos(150, 600);
        for (int i = 0; i < 4; i++) {
            input.scroll(-8);
            shot("add_12_left_" + i);
        }
        input.scroll(60);
        context.runOnClient(mc -> {
            Prefs.get().theme.lightBase = false;
            s.mask = "";
            s.scriptError = 0;
        });
        for (String m : MODES) {
            mode(m);
            input.setCursorPos(1450, 600);
            input.scroll(60);
            for (int page = 0; page < 3; page++) {
                shot("add_13_" + m + "_" + page);
                input.scroll(-14);
            }
        }
    }

    /** Middle of a place blocks can be dragged from, in window pixels. */
    private double[] cell(String id) {
        try {
            Field f = EditorScreen.class.getDeclaredField("UI");
            f.setAccessible(true);
            var ui = (dev.seraphicness.linkbuilder.mod.gui.ui.Ui) f.get(null);
            context.waitTicks(2);
            return context.computeOnClient(mc -> {
                double[] at = ui.sourceAt(id);
                if (at == null) {
                    return null;
                }
                double k = mc.getWindow().getWidth() / (double) ui.width();
                return new double[] { at[0] * k, at[1] * k };
            });
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void onServer() {
        ClientState s = ClientState.get();
        input.resizeWindow(1600, 900);
        int ground = context.computeOnClient(mc -> mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, 8, 8)) - 1;
        act("teleport", ActionArgs.create().put("x", 8.5).put("y", ground + 45).put("z", -50.5).put("yaw", 0).put("pitch", 38));
        context.runOnClient(mc -> {
            mc.player.getAbilities().flying = true;
            mc.player.onUpdateAbilities();
        });
        context.waitTicks(60);
        int gameScale = context.computeOnClient(mc -> mc.getWindow().getGuiScale());
        input.pressKey(InputConstants.KEY_RSHIFT);
        context.waitForScreen(EditorScreen.class);
        context.waitTicks(5);
        int editorScale = context.computeOnClient(mc -> mc.getWindow().getGuiScale());
        check("the editor keeps the game's GUI scale " + gameScale + " -> " + editorScale, gameScale == editorScale);
        context.runOnClient(mc -> mc.gui.setScreen(null));
        context.waitTicks(5);
        check("closing the editor keeps the GUI scale", context.computeOnClient(mc -> mc.getWindow().getGuiScale()) == gameScale);
        input.pressKey(InputConstants.KEY_RSHIFT);
        context.waitForScreen(EditorScreen.class);
        mode("EDIT");
        context.runOnClient(mc -> ClientState.get().tool = Tool.SELECT);
        shot("srv_1_open");
        drag(RIGHT, 500, 620, 1050, 330);
        check("dragging selects a box " + s.selection(), s.selection() != null && s.selection().sizeX() > 20 && s.selection().sizeZ() > 10);
        shot("srv_2_selected");
        float yaw = context.computeOnClient(mc -> mc.player.getYRot());
        drag(LEFT, 700, 450, 800, 450);
        check("left-drag turns the view", context.computeOnClient(mc -> mc.player.getYRot()) != yaw);
        drag(LEFT, 800, 450, 700, 450);

        // typing into a field, and Ctrl+F with it
        input.setCursorPos(180, 112);
        context.waitTicks(2);
        shot("srv_3_field");
        input.pressMouse(LEFT);
        context.waitTicks(3);
        ctrl(InputConstants.KEY_A, 'a');
        input.typeChars("gold_block");
        context.waitTicks(3);
        check("typing changes the pattern: " + s.pattern, s.pattern.equals("gold_block"));
        input.pressKey(InputConstants.KEY_RETURN);
        context.waitTicks(2);
        int bx = s.selection().min().x(), by = s.selection().min().y(), bz = s.selection().min().z();
        ctrl(InputConstants.KEY_F, 'f');
        context.waitTicks(60);
        check("Ctrl+F fills " + block(bx, by, bz), block(bx, by, bz).contains("gold_block"));
        ctrl(InputConstants.KEY_Z, 'z');
        context.waitTicks(60);
        check("Ctrl+Z undoes " + block(bx, by, bz), !block(bx, by, bz).contains("gold_block"));

        ctrl(InputConstants.KEY_C, 'c');
        context.waitTicks(30);
        check("Ctrl+C copies", s.clipboard != null && s.clipboard.blockCount() > 400);
        input.setCursorPos(800, 600);
        context.waitTicks(5);
        ctrl(InputConstants.KEY_V, 'v');
        context.waitTicks(30);
        check("Ctrl+V floats the clipboard " + ghosts(), ghosts() > 400);
        shot("srv_3_paste");
        input.pressKey(InputConstants.KEY_BACKSPACE);
        context.waitTicks(10);
        String firstCustom = s.palette.stream().filter(e -> e.isBlock()).findFirst().orElseThrow().defaultState();
        double[] first = cell("=" + firstCustom);
        input.setCursorPos(first[0], first[1]);
        context.waitTicks(20);
        shot("srv_3_palette");
        input.pressMouse(LEFT);
        context.waitTicks(5);
        check("clicking the palette picks a CraftEngine block: " + s.pattern, !s.pattern.startsWith("minecraft:") && s.pattern.contains(":"));
        ctrl(InputConstants.KEY_F, 'f');
        context.waitTicks(80);
        input.setCursorPos(700, 800);
        shot("srv_3_ce_blocks");
        check("it fills with CraftEngine blocks: " + block(bx, by, bz), !block(bx, by, bz).contains("grass_block"));
        ctrl(InputConstants.KEY_Z, 'z');
        context.waitTicks(60);
        check("and undoes them", block(bx, by, bz).contains("grass_block"));
        context.runOnClient(mc -> s.tool = Tool.SELECT);

        // terrain
        mode("TERRAIN");
        input.setCursorPos(700, 800);
        context.waitTicks(60);
        shot("srv_4_terrain_preview");
        context.runOnClient(mc -> {
            s.terrainSculpt = true;
            s.terrainSculptKind = "raise";
            s.terrainSculptRadius = 10;
            s.terrainSculptStrength = 4;
            s.tool = Tool.SELECT;
        });
        var selBefore = context.computeOnClient(mc -> s.selection());
        drag(RIGHT, 640, 520, 860, 470);
        check("the selection tool keeps the area while the terrain is shaped: " + selBefore + " -> " + s.selection(),
                java.util.Objects.equals(selBefore, context.computeOnClient(mc -> s.selection())));
        context.waitTicks(10);
        int strokes = context.computeOnClient(mc -> s.terrainEdits.size());
        shot("srv_4_terrain_sculpted");
        check("dragging over the terrain preview shapes it: " + strokes + " strokes", strokes > 0);
        context.runOnClient(mc -> dev.seraphicness.linkbuilder.mod.input.TerrainSculpt.undo(s));
        check("and the drag is taken back in one step", context.computeOnClient(mc -> s.terrainEdits.size()) == 0);
        context.runOnClient(mc -> s.terrainSculpt = false);
        context.runOnClient(mc -> s.pattern = "minecraft:sand");
        double[] surface = reach("tg_ly_surface");
        check("the terrain block squares are shown", surface != null);
        if (surface != null) {
            click(LEFT, surface[0], surface[1]);
            shot("srv_4_terrain_blocks");
            check("a terrain block square takes the material in use: " + fields().get("ly_surface"), "minecraft:sand".equals(fields().get("ly_surface")));
        }
        context.runOnClient(mc -> fields().remove("ly_surface"));
        input.setCursorPos(1450, 600);
        input.scroll(80);
        context.waitTicks(5);
        context.runOnClient(mc -> s.action("terrain_generate", s.terrainSpec.write(ActionArgs.create()).put("surface", "grass_block")
                .put("under", "dirt").put("rock", "stone")));
        context.waitTicks(100);
        shot("srv_5_terrain_built");
        context.runOnClient(mc -> s.terrainPreview = false);
        context.waitTicks(5);
        shot("srv_6_terrain_only");
        int undo = s.undoCount;
        context.runOnClient(mc -> {
            s.tool = Tool.BRUSH;
            s.brushAction = "height_raise";
            s.brushRadius = 6;
            s.brushExtra = "amount=3";
        });
        drag(RIGHT, 600, 500, 900, 480);
        context.waitTicks(60);
        check("a brush stroke is one undo step " + undo + " -> " + s.undoCount, s.undoCount == undo + 1);
        shot("srv_7_brush");
        act("undo", ActionArgs.create());
        act("undo", ActionArgs.create());
        context.waitTicks(40);
        int other = 0;
        for (int x = bx; x < bx + 20; x++) {
            for (int z = bz; z < bz + 20; z++) {
                other += block(x, by, z).contains("grass_block") ? 0 : 1;
            }
        }
        check("the meadow is as before, other blocks: " + other, other == 0);

        // block conversion rows: click a square for the material in use
        mode("EDIT");
        context.runOnClient(mc -> {
            fields().put("cv_pairs", "minecraft:stone>");
            s.pattern = "minecraft:andesite";
        });
        double[] from = reach("cv0:from");
        check("the conversion rows are shown", from != null);
        if (from != null) {
            click(LEFT, from[0] + 50 * unit(), from[1]);
            shot("srv_7_convert");
            check("the new-block square takes the material in use: " + fields().get("cv_pairs"), "minecraft:stone>minecraft:andesite".equals(fields().get("cv_pairs")));
        }
        context.runOnClient(mc -> fields().remove("cv_pairs"));
        input.setCursorPos(1450, 600);
        input.scroll(80);
        context.waitTicks(5);
        mode("TERRAIN");

        // gizmo: drag the x arrow
        context.runOnClient(mc -> s.tool = Tool.GIZMO);
        input.pressKey(InputConstants.KEY_HOME);
        context.waitTicks(10);
        shot("srv_8_gizmo_orbit");
        input.pressKey(InputConstants.KEY_NUMPAD7);
        context.waitTicks(10);
        shot("srv_9_top_view");
        int minX = s.selection().min().x(), minZ = s.selection().min().z();
        drag(LEFT, 900, 450, 1000, 450);
        context.waitTicks(20);
        shot("srv_9_moved");
        check("dragging the red arrow moves the selection along x: " + minX + " -> " + s.selection().min().x(),
                s.selection().min().x() > minX && s.selection().min().z() == minZ);
        worldEdit(s, ground);
        playing(s, ground);
        entities(s, ground);
        input.pressKey(InputConstants.KEY_RSHIFT);
        context.waitForScreen(EditorScreen.class);
        input.pressKey(InputConstants.KEY_NUMPAD5);
        additions(s, ground);
        mcp(s, ground);
        assets(s, ground);
        studio(s, ground);
        files(s, ground);
        mode("LIBRARY");
        context.waitTicks(40);
        shot("srv_10_library");
        mode("SETTINGS");

        // render distance
        check("server offers a render distance " + s.viewMax, s.viewMax == 127);
        int before = context.computeOnClient(mc -> mc.options.getEffectiveRenderDistance());
        context.runOnClient(mc -> s.setViewDistance(44));
        context.waitTicks(40);
        check("render distance " + before + " -> 44", context.computeOnClient(mc -> mc.options.getEffectiveRenderDistance()) == 44);
        context.waitFor(mc -> mc.level.getChunkSource().hasChunk((mc.player.getBlockX() >> 4) + 42, mc.player.getBlockZ() >> 4), 20 * 240);
        check("a chunk 42 away arrived", true);
        context.waitTicks(40);
        System.out.println("LBTEST chunks " + context.computeOnClient(mc -> mc.level.getChunkSource().getLoadedChunksCount()));
        input.pressKey(InputConstants.KEY_ESCAPE);
        context.runOnClient(mc -> mc.player.setXRot(12));
        context.waitTicks(100);
        shot("srv_11_far");
        // dying makes a new player on the server: the own distance must come back by itself
        context.runOnClient(mc -> mc.player.connection.sendCommand("kill Player0"));
        context.waitFor(mc -> mc.player.isDeadOrDying() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen, 200);
        context.runOnClient(mc -> {
            mc.player.respawn();
            mc.gui.setScreen(null);
        });
        context.waitFor(mc -> mc.player != null && mc.player.isAlive() && !(mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen), 400);
        context.waitTicks(60);
        check("the own render distance survives a respawn: " + context.computeOnClient(mc -> mc.options.getEffectiveRenderDistance()),
                context.computeOnClient(mc -> mc.options.getEffectiveRenderDistance()) == 44);
        context.runOnClient(mc -> mc.player.connection.sendCommand("gamemode creative Player0"));
        context.runOnClient(mc -> s.setViewDistance(0));
        context.waitTicks(60);
        check("back to the server's distance", context.computeOnClient(mc -> mc.options.getEffectiveRenderDistance()) == before);
        if (failed) {
            throw new AssertionError("see the LBTEST lines");
        }
    }
}
