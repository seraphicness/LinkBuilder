package dev.seraphicness.linkbuilder.mod.local;

import dev.seraphicness.linkbuilder.mod.Lang;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Shows a local server starting: downloading Paper, starting, then joining; its log tail when it fails. */
public final class LocalServerScreen extends Screen {

    private final Screen parent;
    private final LocalServer server;
    private Button cancel, folder;

    public LocalServerScreen(Screen parent, LocalServer server) {
        super(Component.literal(Lang.t("local.title", server.worldName)));
        this.parent = parent;
        this.server = server;
    }

    @Override
    protected void init() {
        cancel = addRenderableWidget(Button.builder(Component.literal(Lang.t("local.cancel")), b -> back())
                .bounds(width / 2 - 154, height - 32, 150, 20).build());
        folder = addRenderableWidget(Button.builder(Component.literal(Lang.t("local.open_folder")),
                b -> com.mojang.blaze3d.Blaze3D.openPath(LocalServer.folder())).bounds(width / 2 + 4, height - 32, 150, 20).build());
    }

    private void back() {
        if (!server.finished()) {
            Thread t = new Thread(() -> server.stop(20_000), "LinkBuilder local server stop");
            t.setDaemon(true);
            t.start();
        }
        minecraft.gui.setScreen(parent);
    }

    @Override
    public void onClose() {
        back();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }

    @Override
    public void tick() {
        if (cancel != null) {
            cancel.setMessage(Component.literal(server.finished() ? Lang.t("local.back") : Lang.t("local.cancel")));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        int y = 20;
        g.text(font, title.getString(), (width - font.width(title.getString())) / 2, y, 0xFFFFFFFF, true);
        y += 18;
        String status = server.status() + (server.finished() ? "" : "  (" + server.seconds() + "s)");
        g.text(font, status, (width - font.width(status)) / 2, y, server.stage() == LocalServer.Stage.FAILED ? 0xFFFF6B6B : 0xFFE0E0E0, true);
        y += 16;
        double p = server.progress();
        if (p >= 0) {
            int bw = Math.min(300, width - 40), bx = (width - bw) / 2;
            g.fill(bx, y, bx + bw, y + 6, 0xFF303030);
            g.fill(bx, y, bx + (int) (bw * p), y + 6, 0xFF4CAF50);
            y += 12;
        }
        if (server.error() != null) {
            for (var line : font.split(Component.literal(server.error()), width - 40)) {
                g.text(font, line, 20, y, 0xFFFF9E9E, false);
                y += 10;
            }
            y += 4;
        } else {
            String hint = Lang.t("local.hint");
            for (var line : font.split(Component.literal(hint), width - 40)) {
                g.text(font, line, (width - font.width(line)) / 2, y, 0xFFA0A0A0, false);
                y += 10;
            }
            y += 4;
        }
        // the server's own log, newest at the bottom
        int bottom = height - 40, rows = Math.max(0, (bottom - y) / 10);
        List<String> tail = new ArrayList<>(server.log);
        int from = Math.max(0, tail.size() - rows);
        g.fill(10, y - 2, width - 10, bottom + 2, 0x80000000);
        for (int i = from; i < tail.size(); i++) {
            g.text(font, font.plainSubstrByWidth(tail.get(i), width - 28), 14, y, 0xFF9A9A9A, false);
            y += 10;
        }
    }
}
