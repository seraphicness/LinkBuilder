package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.function.Consumer;

/**
 * Draws and edits a falloff curve: how strong a brush (or proportional editing) is from its middle (left) to its edge
 * (right). Drag the points up and down; the presets are Blender's.
 */
final class CurveEditor {

    private static String dragging;
    private static int dragIndex = -1;

    private CurveEditor() {
    }

    static double[] values(String text, int n) {
        double[] v = new double[n];
        List<Double> read = new ArrayList<>();
        for (String p : text.split(",")) {
            try {
                if (!p.isBlank()) {
                    read.add(Math.clamp(Double.parseDouble(p.trim()), 0, 1));
                }
            } catch (NumberFormatException ignored) {
                // skipped
            }
        }
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1);
            if (read.size() >= 2) {
                double at = t * (read.size() - 1);
                int k = Math.min(read.size() - 2, (int) at);
                v[i] = read.get(k) + (read.get(k + 1) - read.get(k)) * (at - k);
            } else {
                double x = 1 - t;
                v[i] = x * x * (3 - 2 * x); // smooth
            }
        }
        return v;
    }

    static String text(double[] v) {
        StringJoiner j = new StringJoiner(",");
        for (double d : v) {
            j.add(String.format(Locale.ROOT, "%.2f", d));
        }
        return j.toString();
    }

    private static String preset(String name) {
        int n = 7;
        double[] v = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1), x = 1 - t;
            v[i] = switch (name) {
                case "sharp" -> x * x * x;
                case "root" -> Math.sqrt(x);
                case "linear" -> x;
                case "constant" -> 1;
                case "sphere" -> Math.sqrt(Math.max(0, 1 - t * t));
                default -> x * x * (3 - 2 * x);
            };
        }
        return text(v);
    }

    static void draw(Ui ui, String id, String value, Consumer<String> set) {
        int n = 7, h = 96, x = ui.cursorX(), w = ui.columnWidth(), top = ui.reserve(h);
        double[] v = values(value, n);
        ui.rect(x, top, w, h, Ui.DARK);
        for (int g = 1; g < 4; g++) {
            ui.rect(x, top + h * g / 4, w, 1, 0x30FFFFFF);
        }
        int pad = 8, gw = w - 2 * pad, gh = h - 2 * pad;
        // the curve
        for (int px = 0; px < gw; px++) {
            double t = px / (double) gw, at = t * (n - 1);
            int k = Math.min(n - 2, (int) at);
            double y = v[k] + (v[k + 1] - v[k]) * (at - k);
            int yy = top + pad + (int) ((1 - y) * gh);
            ui.rect(x + pad + px, yy, 1, top + h - pad - yy, 0x40FFFFFF);
            ui.rect(x + pad + px, yy - 1, 1, 2, ui.accent());
        }
        double mx = ui.mouseX(), my = ui.mouseY();
        boolean down = Minecraft.getInstance().mouseHandler.isLeftPressed();
        for (int i = 0; i < n; i++) {
            int cx = x + pad + gw * i / (n - 1), cy = top + pad + (int) ((1 - v[i]) * gh);
            boolean hot = ui.hover(cx - 6, cy - 6, 12, 12) || id.equals(dragging) && dragIndex == i;
            ui.rect(cx - 4, cy - 4, 8, 8, hot ? Ui.TEXT : ui.accent());
            if (ui.press(cx - 7, cy - 7, 14, 14) > 0) {
                dragging = id;
                dragIndex = i;
            }
        }
        if (id.equals(dragging)) {
            if (!down) {
                dragging = null;
                dragIndex = -1;
            } else if (dragIndex >= 0) {
                v[dragIndex] = Math.clamp(1 - (my - top - pad) / gh, 0, 1);
                set.accept(text(v));
            }
        }
        ui.buttons(Button.of(Lang.t("curve.smooth"), () -> set.accept("")), Button.of(Lang.t("curve.sphere"), () -> set.accept(preset("sphere"))),
                Button.of(Lang.t("curve.root"), () -> set.accept(preset("root"))), Button.of(Lang.t("curve.sharp"), () -> set.accept(preset("sharp"))),
                Button.of(Lang.t("curve.linear"), () -> set.accept(preset("linear"))), Button.of(Lang.t("curve.constant"), () -> set.accept(preset("constant"))));
    }
}
