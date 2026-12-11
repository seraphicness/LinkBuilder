package dev.seraphicness.linkbuilder.mod.asset;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.net.LocalFiles;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * The player's own assets: schematics ({@code .schem}) on this computer, one folder per category under
 * {@code config/linkbuilder/assets}. They are made from the selection or the clipboard, pasted by loading them into the
 * clipboard, and kept apart from the server.
 */
public final class AssetLibrary {

    public static final String EXTENSION = ".schem";
    private static final String TRASH = ".trash";

    /**
     * One asset file.
     *
     * @param external whether it lies in a folder of this computer outside the library (Litematica, WorldEdit, Axiom or
     *                 one the player added): those files are only read, never moved or deleted from here
     */
    public record Asset(Path file, String category, String name, long modified, long bytes, boolean external) {
        /** What is dragged out of the library. */
        public String token() {
            return "asset:" + category + "/" + name;
        }

        /** schem, litematic, bp, nbt, lbp … */
        public String format() {
            String n = file.getFileName().toString();
            return n.substring(n.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        }
    }

    /** A folder of this computer shown as a category. {@code auto}: found by itself, not added by the player. */
    public record Folder(String label, Path path, boolean auto) {
        public String category() {
            return dev.seraphicness.linkbuilder.mod.gui.ui.Icon.FOLDER + " " + label;
        }
    }

    /** The folders other mods keep schematics in, below the game folder. */
    private static final String[][] KNOWN = { { "Litematica", "schematics" }, { "WorldEdit", "config/worldedit/schematics" },
            { "Axiom", "axiom/blueprints" }, { "Axiom", "config/axiom/blueprints" } };
    private static final int MAX_EXTERNAL = 4000;
    private static List<Folder> folders = List.of();
    private static long walked;
    private static List<Asset> externalAssets = List.of();

    private static List<Asset> assets = List.of();
    private static List<String> categories = List.of();
    private static long listed;

    private AssetLibrary() {
    }

    public static Path root() {
        Path d = Prefs.dir().resolve("assets");
        try {
            if (!Files.isDirectory(d)) {
                Files.createDirectories(d);
                for (String c : List.of("buildings", "nature", "props", "misc")) {
                    Files.createDirectories(d.resolve(clean(Lang.t("asset.cat_" + c))));
                }
            }
        } catch (IOException e) {
            LinkBuilderClient.LOGGER.warn("Could not create {}", d, e);
        }
        return d;
    }

    /** The list is read again now and then, so files put there by hand show up. */
    public static List<Asset> all() {
        refresh(false);
        return assets;
    }

    public static List<String> categories() {
        refresh(false);
        return categories;
    }

    public static void changed() {
        refresh(true);
    }

    /** Every outside folder, found or added, that exists. */
    public static List<Folder> folders() {
        refresh(false);
        return folders;
    }

    /** Also the ones the player took off, to bring them back. */
    public static List<Folder> knownFolders() {
        List<Folder> out = new ArrayList<>();
        Path game = net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath();
        for (String[] k : KNOWN) {
            Path p = game.resolve(k[1]);
            if (Files.isDirectory(p) && out.stream().noneMatch(f -> f.label().equals(k[0]))) {
                out.add(new Folder(k[0], p, true));
            }
        }
        Path own = LocalFiles.own();
        out.add(new Folder("LinkBuilder", own, true));
        for (String s : Prefs.get().assetFolders) {
            Path p = Path.of(s);
            if (Files.isDirectory(p)) {
                String label = p.getFileName() == null ? s : p.getFileName().toString();
                while (true) {
                    String l = label;
                    if (out.stream().noneMatch(f -> f.label().equals(l))) {
                        break;
                    }
                    label = label + "'";
                }
                out.add(new Folder(label, p, false));
            }
        }
        return out;
    }

    public static boolean isFolderCategory(String category) {
        return category.startsWith(dev.seraphicness.linkbuilder.mod.gui.ui.Icon.FOLDER + " ");
    }

    public static Folder folder(Asset a) {
        return folders.stream().filter(f -> f.category().equals(a.category)).findFirst().orElse(null);
    }

    public static void addFolder(Path p) {
        String s = p.toAbsolutePath().toString();
        if (!Prefs.get().assetFolders.contains(s)) {
            Prefs.get().assetFolders.add(s);
        }
        Prefs.get().hiddenFolders.remove(s);
        Prefs.get().save();
        walked = 0;
        changed();
    }

    /** Takes a folder off the library; its files stay where they are. */
    public static void removeFolder(Folder f) {
        String s = f.path().toAbsolutePath().toString();
        if (!Prefs.get().assetFolders.remove(s)) {
            Prefs.get().hiddenFolders.add(s);
        }
        Prefs.get().save();
        walked = 0;
        changed();
    }

    public static void showFolder(Folder f) {
        Prefs.get().hiddenFolders.remove(f.path().toAbsolutePath().toString());
        Prefs.get().save();
        walked = 0;
        changed();
    }

    private static void walkFolders() {
        List<Folder> shown = knownFolders().stream().filter(f -> !Prefs.get().hiddenFolders.contains(f.path().toAbsolutePath().toString())).toList();
        List<Asset> found = new ArrayList<>();
        for (Folder f : shown) {
            int[] n = { 0 };
            try (Stream<Path> all = Files.walk(f.path(), 5)) {
                all.filter(p -> Files.isRegularFile(p) && LocalFiles.isSchematic(p) && !p.toString().contains(TRASH)).limit(MAX_EXTERNAL).forEach(p -> {
                    try {
                        String rel = f.path().relativize(p).toString().replace('\\', '/');
                        found.add(new Asset(p, f.category(), rel.substring(0, rel.lastIndexOf('.')), Files.getLastModifiedTime(p).toMillis(), Files.size(p), true));
                        n[0]++;
                    } catch (IOException ignored) {
                        // gone meanwhile
                    }
                });
            } catch (IOException | java.io.UncheckedIOException e) {
                LinkBuilderClient.LOGGER.warn("Could not list {}", f.path(), e);
            }
        }
        folders = shown;
        externalAssets = found;
    }

    private static void refresh(boolean now) {
        if (!now && System.currentTimeMillis() - listed < 2000) {
            return;
        }
        if (now || System.currentTimeMillis() - walked > 15_000) {
            walked = System.currentTimeMillis();
            walkFolders();
        }
        listed = System.currentTimeMillis();
        Path root = root();
        List<String> cats = new ArrayList<>();
        List<Asset> found = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(root)) {
            for (Path d : dirs.filter(Files::isDirectory).sorted().toList()) {
                String cat = d.getFileName().toString();
                if (cat.startsWith(".")) {
                    continue;
                }
                cats.add(cat);
                try (Stream<Path> files = Files.list(d)) {
                    for (Path f : files.filter(AssetLibrary::isAsset).toList()) {
                        String n = f.getFileName().toString();
                        found.add(new Asset(f, cat, n.substring(0, n.lastIndexOf('.')), Files.getLastModifiedTime(f).toMillis(), Files.size(f), false));
                    }
                }
            }
            try (Stream<Path> loose = Files.list(root)) {
                for (Path f : loose.filter(AssetLibrary::isAsset).toList()) {
                    String n = f.getFileName().toString();
                    found.add(new Asset(f, "", n.substring(0, n.lastIndexOf('.')), Files.getLastModifiedTime(f).toMillis(), Files.size(f), false));
                }
            }
        } catch (IOException e) {
            LinkBuilderClient.LOGGER.warn("Could not list {}", root, e);
        }
        found.sort(Comparator.comparing((Asset a) -> a.category).thenComparing(a -> a.name.toLowerCase(Locale.ROOT)));
        found.addAll(externalAssets);
        assets = List.copyOf(found);
        categories = List.copyOf(cats);
    }

    private static boolean isAsset(Path f) {
        String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
        return Files.isRegularFile(f) && LocalFiles.isSchematic(f);
    }

    public static Asset find(String token) {
        if (token == null || !token.startsWith("asset:")) {
            return null;
        }
        String rest = token.substring(6);
        return all().stream().filter(a -> (a.category + "/" + a.name).equals(rest)).findFirst().orElse(null);
    }

    /** A name a file can have on every system. */
    public static String clean(String name) {
        String n = name.trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        n = n.replaceAll("^\\.+", "");
        return n.isEmpty() ? "_" : n.length() > 80 ? n.substring(0, 80) : n;
    }

    private static Path folder(String category) {
        Path d = category.isBlank() ? root() : root().resolve(clean(category));
        try {
            Files.createDirectories(d);
        } catch (IOException e) {
            LinkBuilderClient.LOGGER.warn("Could not create {}", d, e);
        }
        return d;
    }

    /** A file for a new asset that takes nothing's place: {@code name (2)} when the name is taken. */
    public static Path free(String category, String name) {
        Path d = folder(category);
        String base = clean(name.isBlank() ? Lang.t("asset.unnamed") : name);
        Path p = d.resolve(base + EXTENSION);
        for (int i = 2; Files.exists(p); i++) {
            p = d.resolve(base + " (" + i + ")" + EXTENSION);
        }
        return p;
    }

    // ------------------------------------------------------------------ making

    /** Saves the selection ({@code selection}) or the clipboard as a new asset. */
    public static void create(String category, String name, boolean selection, java.util.function.Consumer<Path> done) {
        ClientState s = ClientState.get();
        if (selection && s.selection() == null) {
            s.notify(Lang.t("asset.need_selection"));
            return;
        }
        Path to = free(category, name);
        LocalFiles.download(to, "schem", selection, () -> {
            changed();
            AssetPreview.forget(to);
            if (done != null) {
                done.accept(to);
            }
        });
    }

    /** Copies schematic files of this computer into a category. */
    public static void importFile(String category) {
        LocalFiles.open(Lang.t("files.schematics"), LocalFiles.SCHEMATICS, p -> copyIn(p, category));
    }

    /** A copy of a file of this computer in a category of the library. */
    public static Path copyIn(Path p, String category) {
        String n = p.getFileName().toString();
        String ext = n.substring(Math.max(0, n.lastIndexOf('.')));
        Path d = folder(category);
        String base = clean(n.substring(0, Math.max(1, n.lastIndexOf('.'))));
        Path to = d.resolve(base + ext);
        for (int i = 2; Files.exists(to); i++) {
            to = d.resolve(base + " (" + i + ")" + ext);
        }
        try {
            Files.copy(p, to);
            changed();
            ClientState.get().notify(Lang.t("asset.imported", to.getFileName()));
            return to;
        } catch (IOException e) {
            ClientState.get().notify(Lang.t("files.cannot_write", to.getFileName()));
            return null;
        }
    }

    // ----------------------------------------------------------------- using

    /** The blocks float to be placed, at {@code at} or in front of the player. */
    public static void paste(Asset a, BlockPos at) {
        LocalFiles.upload(a.file, true, at);
    }

    /** Only into the clipboard: Ctrl+V or the paste tool puts it down. */
    public static void copy(Asset a) {
        LocalFiles.upload(a.file, false, null);
        ClientState.get().notify(Lang.t("asset.copied", a.name));
    }

    // -------------------------------------------------------------- managing

    public static Asset rename(Asset a, String name) {
        if (name.isBlank() || clean(name).equals(a.name)) {
            return a;
        }
        return moveTo(a, folder(a.category), clean(name));
    }

    public static Asset move(Asset a, String category) {
        if (category.equals(a.category)) {
            return a;
        }
        return moveTo(a, folder(category), a.name);
    }

    private static Asset moveTo(Asset a, Path dir, String name) {
        if (a.external) {
            return a;
        }
        String ext = "." + a.format();
        Path to = dir.resolve(name + ext);
        for (int i = 2; Files.exists(to); i++) {
            to = dir.resolve(name + " (" + i + ")" + ext);
        }
        try {
            Files.move(a.file, to);
            AssetPreview.forget(a.file);
            changed();
            Path done = to;
            return all().stream().filter(x -> x.file.equals(done)).findFirst().orElse(null);
        } catch (IOException e) {
            ClientState.get().notify(Lang.t("files.cannot_write", to.getFileName()));
            return a;
        }
    }

    public static Asset duplicate(Asset a) {
        if (a.external) {
            return a;
        }
        Path schem = free(a.category, a.name);
        Path to = schem.resolveSibling(schem.getFileName().toString().replaceFirst("\\.schem$", "." + a.format()));
        try {
            Files.copy(a.file, to);
            changed();
            return all().stream().filter(x -> x.file.equals(to)).findFirst().orElse(null);
        } catch (IOException e) {
            ClientState.get().notify(Lang.t("files.cannot_write", to.getFileName()));
            return a;
        }
    }

    /** Into {@code assets/.trash}, where it can still be found. */
    public static void delete(Asset a) {
        if (a.external) {
            return;
        }
        Path trash = root().resolve(TRASH);
        try {
            Files.createDirectories(trash);
            Files.move(a.file, trash.resolve(System.currentTimeMillis() + " " + a.file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            AssetPreview.forget(a.file);
            changed();
            ClientState.get().notify(Lang.t("asset.deleted", a.name));
        } catch (IOException e) {
            ClientState.get().notify(Lang.t("files.cannot_write", a.file.getFileName()));
        }
    }

    public static void newCategory(String name) {
        if (!name.isBlank()) {
            folder(name);
            changed();
        }
    }

    public static boolean renameCategory(String from, String to) {
        if (from.isBlank() || to.isBlank() || Files.exists(root().resolve(clean(to)))) {
            return false;
        }
        try {
            Files.move(root().resolve(from), root().resolve(clean(to)));
            AssetPreview.forgetAll();
            changed();
            return true;
        } catch (IOException e) {
            ClientState.get().notify(Lang.t("files.cannot_write", to));
            return false;
        }
    }

    /** Only an empty category goes. */
    public static boolean deleteCategory(String name) {
        if (name.isBlank() || all().stream().anyMatch(a -> a.category.equals(name))) {
            ClientState.get().notify(Lang.t("asset.category_not_empty"));
            return false;
        }
        try {
            Files.deleteIfExists(root().resolve(name));
            changed();
            return true;
        } catch (IOException e) {
            ClientState.get().notify(Lang.t("asset.category_not_empty"));
            return false;
        }
    }
}
