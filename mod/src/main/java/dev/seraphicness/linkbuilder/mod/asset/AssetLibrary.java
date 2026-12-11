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

    /** One asset file. */
    public record Asset(Path file, String category, String name, long modified, long bytes) {
        /** What is dragged out of the library. */
        public String token() {
            return "asset:" + category + "/" + name;
        }
    }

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

    private static void refresh(boolean now) {
        if (!now && System.currentTimeMillis() - listed < 2000) {
            return;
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
                        found.add(new Asset(f, cat, n.substring(0, n.lastIndexOf('.')), Files.getLastModifiedTime(f).toMillis(), Files.size(f)));
                    }
                }
            }
            try (Stream<Path> loose = Files.list(root)) {
                for (Path f : loose.filter(AssetLibrary::isAsset).toList()) {
                    String n = f.getFileName().toString();
                    found.add(new Asset(f, "", n.substring(0, n.lastIndexOf('.')), Files.getLastModifiedTime(f).toMillis(), Files.size(f)));
                }
            }
        } catch (IOException e) {
            LinkBuilderClient.LOGGER.warn("Could not list {}", root, e);
        }
        found.sort(Comparator.comparing((Asset a) -> a.category).thenComparing(a -> a.name.toLowerCase(Locale.ROOT)));
        assets = List.copyOf(found);
        categories = List.copyOf(cats);
    }

    private static boolean isAsset(Path f) {
        String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
        return Files.isRegularFile(f) && (n.endsWith(".schem") || n.endsWith(".schematic"));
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
        LocalFiles.open(Lang.t("files.schematics"), "schem;schematic", p -> {
            String n = p.getFileName().toString();
            Path to = free(category, n.substring(0, Math.max(1, n.lastIndexOf('.'))));
            try {
                Files.copy(p, to);
                changed();
                ClientState.get().notify(Lang.t("asset.imported", to.getFileName()));
            } catch (IOException e) {
                ClientState.get().notify(Lang.t("files.cannot_write", to.getFileName()));
            }
        });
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
        Path to = dir.resolve(name + EXTENSION);
        for (int i = 2; Files.exists(to); i++) {
            to = dir.resolve(name + " (" + i + ")" + EXTENSION);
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
        Path to = free(a.category, a.name);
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
