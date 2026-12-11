package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseBlocks;
import dev.seraphicness.linkbuilder.common.noise.NoiseOptions;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Options;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** What a noise looks like: a picture of it in the blocks' colours, and how its values are spread. */
final class NoiseView {

    private static final int N = 64;

    private static Object key;
    private static int[] picture = new int[N * N];
    private static double[] sorted = new double[0], density = new double[40];

    private NoiseView() {
    }

    private static void update(String table, String pattern) {
        ActionArgs a = Options.add(table, ActionArgs.create());
        Object now = List.of(a.asMap(), pattern);
        if (now.equals(key)) {
            return;
        }
        key = now;
        NoiseType type;
        try {
            type = NoiseType.valueOf(a.string("noise", "simplex").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            type = NoiseType.SIMPLEX;
        }
        Noise noise = new Noise(type, NoiseOptions.read(a, 8), 1);
        List<Pattern.Entry> blocks = BlockList.entries(pattern);
        NoiseBlocks share = null;
        if (table.equals("noise_paint") && blocks.size() > 1) {
            try {
                share = a.string("spread", "share").equals("limit") ? NoiseBlocks.limits(blocks.size(), a.string("limits", ""))
                        : NoiseBlocks.shares(noise, blocks.stream().mapToDouble(Pattern.Entry::weight).toArray());
            } catch (RuntimeException unfinished) {
                // the limits are still being typed
            }
        }
        double threshold = a.decimal("threshold", 0);
        for (int i = 0; i < N * N; i++) {
            double v = noise.sample(i % N, 64, i / N);
            int grey = (int) (Math.clamp(v, 0, 1) * 255), c = grey << 16 | grey << 8 | grey;
            if (share != null) {
                int block = BlockList.color(blocks.get(share.at(v)).state());
                c = block < 0 ? c : block;
            }
            picture[i] = v < threshold ? 0 : 0xFF000000 | c;
        }
        sorted = noise.spread(4096).clone();
        Arrays.sort(sorted);
        density = new double[40];
        for (double v : sorted) {
            density[Math.clamp((int) (v * density.length), 0, density.length - 1)]++;
        }
    }

    private static int below(double v) {
        int at = Arrays.binarySearch(sorted, v);
        return at < 0 ? -at - 1 : at;
    }

    static void draw(Ui ui, String table, String pattern) {
        update(table, pattern);
        int w = ui.columnWidth(), cell = Math.clamp(w / 2 / N, 1, 3), size = N * cell, top = ui.reserve(size), x = ui.cursorX();
        if (!ui.visible(x, top, w, size)) {
            return;
        }
        for (int y = 0; y < N; y++) {
            for (int i = 0; i < N;) { // equal neighbours in one piece
                int c = picture[y * N + i], from = i;
                while (i < N && picture[y * N + i] == c) {
                    i++;
                }
                if (c != 0) {
                    ui.rect(x + from * cell, top + y * cell, (i - from) * cell, cell, c);
                }
            }
        }
        if (ui.hover(x, top, size, size)) {
            ui.tip(Lang.t("noise.picture", N));
        }
        int gx = x + size + 8, gw = w - size - 8, gh = (size - 6) / 2;
        if (gw < 30) {
            return;
        }
        // Share of the area below each value, and how often each value occurs.
        ui.rect(gx, top, gw, gh, Ui.DARK);
        ui.rect(gx, top + gh + 6, gw, gh, Ui.DARK);
        double most = Math.max(1, Arrays.stream(density).max().orElse(1));
        int last = 0;
        for (int i = 0; i < gw; i++) {
            double v = (i + 0.5) / gw;
            int h = (int) ((gh - 2) * below(v) / (double) Math.max(1, sorted.length));
            ui.rect(gx + i, top + gh - 2 - h, 1, Math.max(2, h - last + 1), ui.accent());
            last = h;
            int d = (int) ((gh - 2) * density[Math.min(density.length - 1, (int) (v * density.length))] / most);
            ui.rect(gx + i, top + gh * 2 + 6 - d, 1, d, ui.accent());
        }
        for (int k = 0; k < 2; k++) {
            int gy = top + k * (gh + 6);
            if (ui.hover(gx, gy, gw, gh)) {
                double v = Math.clamp((ui.mouseX() - gx) / gw, 0, 1);
                ui.rect((int) ui.mouseX(), gy, 1, gh, Ui.LIGHT);
                double part = k == 0 ? below(v) : density[Math.min(density.length - 1, (int) (v * density.length))];
                ui.tip(Lang.t(k == 0 ? "noise.cumulative" : "noise.density", String.format(Locale.ROOT, "%.2f", v), Math.round(part * 100 / Math.max(1, sorted.length))));
            }
        }
    }

    /** The blocks one below the other, each with its share or its limit. */
    static void blocks(Ui ui, ClientState s) {
        List<Pattern.Entry> all = BlockList.entries(s.pattern);
        if (all.size() < 2) {
            return;
        }
        boolean limits = Options.raw("noise_paint.spread", "share").equals("limit");
        double[] given = Arrays.stream(Options.raw("noise_paint.limits", "").split("[,; ]+")).mapToDouble(v -> Ui.parse(v, -1)).toArray();
        double[] now = new double[all.size() - 1];
        double before = 0;
        for (int i = 0; i < now.length; i++) {
            before = i < given.length && given[i] >= 0 ? given[i] : before + (1 - before) / (all.size() - i);
            now[i] = before;
        }
        for (int i = 0; i < all.size(); i++) {
            int k = i;
            String name = BlockList.name(all.get(i).state());
            if (ui.visible(ui.cursorX(), ui.cursorY(), 26, 26)) {
                BlockList.draw(ui, all.get(i).state(), ui.cursorX() + 13, ui.cursorY() + 13, 22);
            }
            ui.indent(30);
            if (!limits) {
                ui.number("nb" + i, name, all.get(i).weight(), 1, 1, 100, v -> {
                    List<Pattern.Entry> l = new ArrayList<>(all);
                    l.set(k, new Pattern.Entry(all.get(k).state(), Math.max(0.01, v)));
                    s.pattern = BlockList.join(l);
                });
            } else if (i < now.length) {
                ui.number("nb" + i, name, now[i], 0.01, 0, 1, v -> {
                    now[k] = v;
                    Options.set("noise_paint.limits", String.join(",", Arrays.stream(now).mapToObj(Ui::format).toList()));
                });
            } else {
                ui.note(name);
            }
            ui.indent(-30);
        }
    }
}
