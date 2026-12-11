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

import java.nio.file.Path;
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
    /** name, recent, size or format */
    String sort = "name";
    static final List<String> SORTS = List.of("name", "recent", "size", "format");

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
        java.util.Comparator<Asset> order = switch (sort) {
            case "recent" -> java.util.Comparator.comparingLong(Asset::modified).reversed();
            case "size" -> java.util.Comparator.comparingLong(Asset::bytes).reversed();
            case "format" -> java.util.Comparator.comparing(Asset::format).thenComparing(a -> a.name().toLowerCase(Locale.ROOT));
            default -> java.util.Comparator.comparing((Asset a) -> a.name().toLowerCase(Locale.ROOT));
        };
        return AssetLibrary.all().stream().filter(a -> category.equals(ALL) ? !a.external() : a.category().equals(category))
                .filter(a -> q.isEmpty() || a.name().toLowerCase(Locale.ROOT).contains(q) || a.category().toLowerCase(Locale.ROOT).contains(q)
                        || a.format().equals(q))
                .sorted(order).toList();
    }

    // ------------------------------------------------------------------ library

    void library() {
        List<String> cats = new ArrayList<>(AssetLibrary.categories());
        AssetLibrary.folders().forEach(f -> cats.add(f.category()));
        if (!category.equals(ALL) && !cats.contains(category)) {
            category = ALL;
        }
        List<Button> tabs = new ArrayList<>();
        tabs.add(new Button(null, Lang.t("asset.all", AssetLibrary.all().stream().filter(a -> !a.external()).count()), () -> category = ALL, category.equals(ALL), false));
        for (String c : cats) {
            long n = AssetLibrary.all().stream().filter(a -> a.category().equals(c)).count();
            tabs.add(new Button(null, c + " " + n, () -> category = c, category.equals(c), false));
        }
        ui.buttons(tabs.toArray(Button[]::new));
        ui.text("asset_filter", "", filter, Lang.t("asset.search_hint"), v -> filter = v);
        ui.select("asset_sort", Lang.t("asset.sort"), sort, SORTS, v -> Lang.t("asset.sort_" + v), v -> sort = v);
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
        ui.buttons(new Button(Icon.FOLDER, Lang.t("asset.open_file"), dev.seraphicness.linkbuilder.mod.net.LocalFiles::chooseSchematic, false),
                new Button(Icon.ADD, Lang.t("asset.add_folder"), () -> dev.seraphicness.linkbuilder.mod.net.LocalFiles.chooseFolder(p -> {
                    AssetLibrary.addFolder(p);
                    category = AssetLibrary.folders().stream().filter(f -> f.path().equals(p)).map(AssetLibrary.Folder::category).findFirst().orElse(ALL);
                }), false));
    }

    /** Into the clipboard, then saved as a blueprint of the server under the asset's name. */
    static void toServer(Asset a) {
        String name = a.name().substring(a.name().lastIndexOf('/') + 1);
        dev.seraphicness.linkbuilder.mod.net.LocalFiles.uploadThen(a.file(), () -> ClientState.get().action("blueprint_save",
                dev.seraphicness.linkbuilder.common.action.ActionArgs.create().put("name", name).put("overwrite", false)));
    }

    /** Shows the file in the system's file window. */
    static void reveal(Asset a) {
        com.mojang.blaze3d.Blaze3D.openPath(a.file().getParent());
    }

    private void cell(Asset a, int cx, int cy, int size, boolean hot) {
        boolean on = a.token().equals(chosen);
        if (on) {
            ui.rect(cx, cy, size, size, ui.accent() & 0x60FFFFFF);
        }
        picture(a, cx + 2, cy + 2, size - 4, size - 18, 0);
        String label = a.name().substring(a.name().lastIndexOf('/') + 1);
        ui.text(ui.fit(label, size - 4), cx + 3, cy + size - 18, 16, on || hot ? Ui.LIGHT : Ui.TEXT);
        if (!a.format().equals("schem")) {
            String f = a.format();
            int fw = ui.textWidth(f) + 6;
            ui.rect(cx + size - fw - 2, cy + 2, fw, 14, 0xC0202830);
            ui.text(f, cx + size - fw + 1, cy + 1, 16, Ui.MUTED);
        }
        if (hot) {
            AssetPreview.Schem info = AssetPreview.info(a);
            ui.tip(a.name() + "." + a.format() + (a.category().isEmpty() ? "" : "\n" + a.category())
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
        out.add(Item.of(Lang.t("asset.to_server"), () -> toServer(a)));
        out.add(Item.of(Lang.t("asset.reveal"), () -> reveal(a)));
        if (a.external()) {
            out.add(Item.LINE);
            for (String c : AssetLibrary.categories()) {
                out.add(Item.of(Lang.t("asset.copy_into", c), () -> AssetLibrary.copyIn(a.file(), c)));
            }
            return out;
        }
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
        ui.note(a.name() + "." + a.format() + "  ·  " + (a.category().isEmpty() ? "-" : a.category()) + "  ·  " + bytes(a.bytes()) + (info == null ? ""
                : "\n" + Lang.t("asset.size", info.w(), info.h(), info.l(), info.solid()) + (info.entities() > 0 ? "\n" + Lang.t("asset.entities", info.entities()) : "")));
        ui.buttons(new Button(Icon.PASTE, Lang.t("asset.paste"), () -> AssetLibrary.paste(a, null), false, false),
                new Button(Icon.COPY, Lang.t("asset.copy"), () -> AssetLibrary.copy(a), false, false),
                new Button(Icon.UPLOAD, Lang.t("asset.to_server"), () -> toServer(a), false),
                new Button(Icon.FOLDER, Lang.t("asset.reveal"), () -> reveal(a), false));
        if (a.external()) {
            ui.note(Lang.t("asset.external_note", a.file().toString()));
            List<String> into = AssetLibrary.categories();
            if (!into.isEmpty()) {
                ui.select("asset_into", Lang.t("asset.copy_into_lib"), "", into, c -> c, c -> {
                    Path to = AssetLibrary.copyIn(a.file(), c);
                    if (to != null) {
                        String n = to.getFileName().toString();
                        chosen = "asset:" + c + "/" + n.substring(0, n.lastIndexOf('.'));
                        category = c;
                    }
                });
            }
            return;
        }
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

    private static String bytes(long b) {
        return b < 1024 ? b + " B" : b < 1 << 20 ? (b >> 10) + " KB" : String.format(Locale.ROOT, "%.1f MB", b / 1048576.0);
    }

    /** The folders of this computer in the library: found ones (Litematica, WorldEdit, Axiom) and added ones. */
    void folders() {
        ui.note(Lang.t("asset.folders_note"));
        var shown = AssetLibrary.folders();
        for (AssetLibrary.Folder f : AssetLibrary.knownFolders()) {
            boolean on = shown.stream().anyMatch(x -> x.path().equals(f.path()));
            long n = AssetLibrary.all().stream().filter(a -> a.category().equals(f.category())).count();
            ui.note(f.label() + (f.auto() ? "  · " + Lang.t("asset.found") : "") + (on ? "  · " + Lang.t("asset.files", n) : "  · " + Lang.t("asset.hidden")) + "\n" + f.path());
            List<Button> row = new ArrayList<>();
            row.add(on ? Button.of(Lang.t("asset.show_files"), () -> category = f.category()) : Button.of(Lang.t("asset.show_again"), () -> AssetLibrary.showFolder(f)));
            row.add(new Button(Icon.FOLDER, Lang.t("files.folder"), () -> com.mojang.blaze3d.Blaze3D.openPath(f.path()), false));
            if (on) {
                row.add(new Button(Icon.DELETE, f.auto() ? Lang.t("asset.hide_folder") : Lang.t("asset.remove_folder"), () -> AssetLibrary.removeFolder(f), false));
            }
            ui.buttons(row.toArray(Button[]::new));
        }
        ui.buttons(new Button(Icon.ADD, Lang.t("asset.add_folder"), () -> dev.seraphicness.linkbuilder.mod.net.LocalFiles.chooseFolder(AssetLibrary::addFolder), false),
                Button.of(Lang.t("editor.refresh"), AssetLibrary::changed));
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
