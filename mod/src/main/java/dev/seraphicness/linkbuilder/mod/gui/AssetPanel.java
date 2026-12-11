package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.asset.AssetLibrary;
import dev.seraphicness.linkbuilder.mod.asset.AssetLibrary.Asset;
import dev.seraphicness.linkbuilder.mod.asset.AssetPreview;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Item;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The asset library in the editor: categories, a grid of pictures, a large picture of the chosen asset that can be
 * turned, and making, pasting and sorting assets. The assets are schematic files on this computer.
 */
final class AssetPanel {

    /** All categories at once. */
    static final String ALL = "";

    private final Ui ui;
    String category = ALL;
    String filter = "";
    String chosen;
    int turn;
    String newName = "", newCategory = "", rename = "";

    AssetPanel(Ui ui) {
        this.ui = ui;
    }

    private ClientState s() {
        return ClientState.get();
    }

    Asset chosen() {
        return chosen == null ? null : AssetLibrary.find(chosen);
    }

    List<Asset> shown() {
        String q = filter.toLowerCase(Locale.ROOT).trim();
        return AssetLibrary.all().stream().filter(a -> category.equals(ALL) || a.category().equals(category))
                .filter(a -> q.isEmpty() || a.name().toLowerCase(Locale.ROOT).contains(q) || a.category().toLowerCase(Locale.ROOT).contains(q)).toList();
    }

    // ------------------------------------------------------------------ library

    void library() {
        List<String> cats = AssetLibrary.categories();
        if (!category.equals(ALL) && !cats.contains(category)) {
            category = ALL;
        }
        List<Button> tabs = new ArrayList<>();
        tabs.add(new Button(null, Lang.t("asset.all", AssetLibrary.all().size()), () -> category = ALL, category.equals(ALL), false));
        for (String c : cats) {
            long n = AssetLibrary.all().stream().filter(a -> a.category().equals(c)).count();
            tabs.add(new Button(null, c + " " + n, () -> category = c, category.equals(c), false));
        }
        ui.buttons(tabs.toArray(Button[]::new));
        ui.text("asset_filter", "", filter, Lang.t("editor.search"), v -> filter = v);
        List<Asset> list = shown();
        if (list.isEmpty()) {
            ui.note(Lang.t(AssetLibrary.all().isEmpty() ? "asset.none_yet" : "asset.none_found"));
        } else {
            int rows = (list.size() + Math.max(1, (ui.columnWidth() - 12) / 76) - 1) / Math.max(1, (ui.columnWidth() - 12) / 76);
            int h = Math.clamp(rows * 76 + 8L, 90, 330);
            int hit = ui.grid("assets", list.size(), 76, h, (i, cx, cy, size, hot) -> cell(list.get(i), cx, cy, size, hot),
                    i -> list.get(i).token(), i -> ui.contextMenu("asset_menu", menu(list.get(i))));
            if (hit >= 0) {
                Asset a = list.get(hit);
                if (!a.token().equals(chosen)) {
                    rename = a.name();
                }
                chosen = a.token();
            }
        }
        ui.note(Lang.t("asset.hint"));
    }

    private void cell(Asset a, int cx, int cy, int size, boolean hot) {
        boolean on = a.token().equals(chosen);
        if (on) {
            ui.rect(cx, cy, size, size, ui.accent() & 0x60FFFFFF);
        }
        picture(a, cx + 2, cy + 2, size - 4, size - 18, 0);
        ui.text(ui.fit(a.name(), size - 4), cx + 3, cy + size - 18, 16, on || hot ? Ui.LIGHT : Ui.TEXT);
        if (hot) {
            AssetPreview.Schem info = AssetPreview.info(a);
            ui.tip(a.name() + (a.category().isEmpty() ? "" : "\n" + a.category())
                    + (info == null ? "" : "\n" + Lang.t("asset.size", info.w(), info.h(), info.l(), info.solid())) + "\n" + Lang.t("asset.cell_hint"));
        }
    }

    /** The picture of an asset fitted into a box; a quiet text while it is drawn. */
    private void picture(Asset a, int x, int y, int w, int h, int turn) {
        if (!ui.visible(x, y, w, h)) {
            return;
        }
        Identifier id = AssetPreview.picture(a, turn);
        int side = Math.min(w, h);
        if (id != null) {
            ui.graphics().blit(RenderPipelines.GUI_TEXTURED, id, x + (w - side) / 2, y + (h - side) / 2, 0f, 0f, side, side, side, side);
        } else {
            String err = AssetPreview.error(a);
            ui.text(err != null ? "!" : "…", x + w / 2 - 3, y + h / 2 - 9, 18, Ui.MUTED);
            if (err != null && ui.hover(x, y, w, h)) {
                ui.tip(Lang.t("asset.cannot_draw", err));
            }
        }
    }

    /** An asset being dragged, at the mouse. */
    static void carried(Ui ui, String token, int cx, int cy) {
        Asset a = AssetLibrary.find(token);
        Identifier id = a == null ? null : AssetPreview.picture(a, 0);
        if (id != null) {
            ui.graphics().blit(RenderPipelines.GUI_TEXTURED, id, cx - 24, cy - 24, 0f, 0f, 48, 48, 48, 48);
        }
    }

    List<Item> menu(Asset a) {
        List<Item> out = new ArrayList<>();
        out.add(Item.of(Lang.t("asset.paste"), () -> AssetLibrary.paste(a, null)));
        out.add(Item.of(Lang.t("asset.copy"), () -> AssetLibrary.copy(a)));
        out.add(Item.of(Lang.t("asset.duplicate"), () -> {
            Asset d = AssetLibrary.duplicate(a);
            chosen = d == null ? chosen : d.token();
        }));
        out.add(Item.LINE);
        for (String c : AssetLibrary.categories()) {
            if (!c.equals(a.category())) {
                out.add(Item.of(Lang.t("asset.move_to", c), () -> {
                    Asset m = AssetLibrary.move(a, c);
                    chosen = m == null ? null : m.token();
                }));
            }
        }
        out.add(Item.LINE);
        out.add(Item.of(Lang.t("asset.delete"), () -> {
            AssetLibrary.delete(a);
            chosen = null;
        }));
        return out;
    }

    // ------------------------------------------------------------------- chosen

    void details() {
        Asset a = chosen();
        if (a == null) {
            ui.note(Lang.t("asset.choose"));
            return;
        }
        int w = ui.columnWidth(), h = Math.min(w, 240), top = ui.reserve(h);
        ui.rect(ui.cursorX(), top, w, h, Ui.DARK);
        picture(a, ui.cursorX() + 4, top + 4, w - 8, h - 8, turn);
        if (ui.hover(ui.cursorX(), top, w, h)) {
            ui.tip(Lang.t("asset.drag_hint"));
        }
        if (ui.source("asset_big", a.token(), ui.cursorX(), top, w, h) == 2) {
            AssetLibrary.paste(a, null);
        }
        ui.buttons(new Button(null, "↺", () -> turn = (turn + 3) & 3, false), new Button(null, "↻", () -> turn = (turn + 1) & 3, false));
        AssetPreview.Schem info = AssetPreview.info(a);
        ui.note(a.name() + "  ·  " + (a.category().isEmpty() ? "-" : a.category()) + (info == null ? ""
                : "\n" + Lang.t("asset.size", info.w(), info.h(), info.l(), info.solid()) + (info.entities() > 0 ? "\n" + Lang.t("asset.entities", info.entities()) : "")));
        ui.buttons(new Button(Icon.PASTE, Lang.t("asset.paste"), () -> AssetLibrary.paste(a, null), false, false),
                new Button(Icon.COPY, Lang.t("asset.copy"), () -> AssetLibrary.copy(a), false, false));
        ui.text("asset_rename", Lang.t("editor.name"), rename, "", v -> rename = v);
        List<String> cats = new ArrayList<>(AssetLibrary.categories());
        ui.select("asset_cat", Lang.t("asset.category"), a.category(), cats, c -> c, c -> {
            Asset m = AssetLibrary.move(a, c);
            chosen = m == null ? null : m.token();
        });
        ui.buttons(Button.of(Lang.t("asset.rename"), () -> {
            Asset m = AssetLibrary.rename(a, rename);
            chosen = m == null ? null : m.token();
        }), Button.of(Lang.t("asset.duplicate"), () -> {
            Asset d = AssetLibrary.duplicate(a);
            chosen = d == null ? chosen : d.token();
        }), new Button(Icon.DELETE, Lang.t("asset.delete"), () -> {
            AssetLibrary.delete(a);
            chosen = null;
        }, false));
    }

    // ------------------------------------------------------------------- making

    void create() {
        List<String> cats = AssetLibrary.categories();
        String into = category.equals(ALL) ? cats.isEmpty() ? "" : cats.getFirst() : category;
        ui.text("asset_new", Lang.t("editor.name"), newName, Lang.t("asset.name_hint"), v -> newName = v);
        ui.note(Lang.t("asset.into", into.isEmpty() ? "-" : into));
        ui.buttons(new Button(Icon.SELECT, Lang.t("asset.from_selection"), () -> make(into, true), false),
                new Button(Icon.COPY, Lang.t("asset.from_clipboard"), () -> make(into, false), false),
                new Button(Icon.FOLDER, Lang.t("asset.import"), () -> AssetLibrary.importFile(into), false));
    }

    private void make(String into, boolean selection) {
        AssetLibrary.create(into, newName, selection, p -> {
            String n = p.getFileName().toString();
            chosen = "asset:" + into + "/" + n.substring(0, n.lastIndexOf('.'));
            rename = n.substring(0, n.lastIndexOf('.'));
            newName = "";
        });
    }

    void categories() {
        ui.text("asset_newcat", Lang.t("asset.category"), newCategory, Lang.t("asset.category_hint"), v -> newCategory = v);
        ui.buttons(Button.of(Lang.t("asset.category_add"), () -> {
            AssetLibrary.newCategory(newCategory);
            category = AssetLibrary.clean(newCategory);
            newCategory = "";
        }), Button.of(Lang.t("asset.category_rename"), () -> {
            if (!category.equals(ALL) && AssetLibrary.renameCategory(category, newCategory)) {
                category = AssetLibrary.clean(newCategory);
                chosen = null;
                newCategory = "";
            }
        }), Button.of(Lang.t("asset.category_delete"), () -> {
            if (!category.equals(ALL) && AssetLibrary.deleteCategory(category)) {
                category = ALL;
            }
        }), new Button(Icon.FOLDER, Lang.t("files.folder"), () -> com.mojang.blaze3d.Blaze3D.openPath(AssetLibrary.root()), false));
        ui.note(Lang.t("asset.category_note"));
    }
}
