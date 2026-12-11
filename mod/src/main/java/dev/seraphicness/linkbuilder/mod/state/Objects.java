package dev.seraphicness.linkbuilder.mod.state;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.render.Visibility;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Objects as in Blender's outliner: named boxes of blocks with a collection, that can be hidden, locked, linked to
 * copies of themselves and given a modifier stack. They are kept on this computer for each server and dimension;
 * the blocks stay in the world.
 */
public final class Objects {

    public static final class Obj {
        public String id = UUID.randomUUID().toString();
        public String name = "";
        public String collection = "";
        public int x1, y1, z1, x2, y2, z2;
        public boolean hidden, locked;
        /** Copies made with Alt+D share it; empty = not linked. */
        public String link = "";
        /** Quarter turns around Y relative to the others of the link. */
        public int turns;
        /** The modifier stack, as the server reads it. */
        public String stack = "";

        public Box box() {
            return Box.of(new BlockPos(x1, y1, z1), new BlockPos(x2, y2, z2));
        }

        public void box(Box b) {
            x1 = b.min().x();
            y1 = b.min().y();
            z1 = b.min().z();
            x2 = b.max().x();
            y2 = b.max().y();
            z2 = b.max().z();
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static List<Obj> all = new ArrayList<>();
    private static String loadedFor;
    /** The active object: its box is the selection. */
    public static String active = "";

    private Objects() {
    }

    private static String place() {
        Minecraft mc = Minecraft.getInstance();
        String server = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "local";
        String dim = mc.level == null ? "none" : mc.level.dimension().identifier().toString();
        return (server + "_" + dim).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
    }

    private static Path file(String key) {
        return Prefs.dir().resolve("objects").resolve(key + ".json");
    }

    /** The objects of this server and dimension. */
    public static List<Obj> all() {
        String key = place();
        if (!key.equals(loadedFor)) {
            loadedFor = key;
            all = new ArrayList<>();
            active = "";
            try {
                Path f = file(key);
                if (Files.exists(f)) {
                    List<Obj> read = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), new TypeToken<List<Obj>>() { }.getType());
                    if (read != null) {
                        all.addAll(read);
                    }
                }
            } catch (Exception ignored) {
                // a broken file starts empty
            }
            showHidden();
        }
        return all;
    }

    public static void save() {
        if (loadedFor == null) {
            return;
        }
        try {
            Path f = file(loadedFor);
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(all), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // kept in memory
        }
        showHidden();
    }

    public static Obj find(String id) {
        return all().stream().filter(o -> o.id.equals(id)).findFirst().orElse(null);
    }

    public static Obj active() {
        return find(active);
    }

    public static List<String> collections() {
        Set<String> c = new LinkedHashSet<>();
        all().forEach(o -> c.add(o.collection));
        return new ArrayList<>(c);
    }

    public static Obj make(String name, Box b, String collection) {
        Obj o = new Obj();
        o.name = name.isBlank() ? next() : name.trim();
        o.collection = collection;
        o.box(b);
        all().add(o);
        active = o.id;
        save();
        return o;
    }

    private static String next() {
        for (int i = 1; ; i++) {
            String n = String.format(Locale.ROOT, "Object.%03d", i);
            if (all().stream().noneMatch(o -> o.name.equals(n))) {
                return n;
            }
        }
    }

    public static void remove(Obj o) {
        all().remove(o);
        if (active.equals(o.id)) {
            active = "";
        }
        save();
    }

    /** The object whose box is exactly this one. */
    public static Obj at(Box b) {
        return b == null ? null : all().stream().filter(o -> o.box().equals(b)).findFirst().orElse(null);
    }

    /** The topmost object under a block. */
    public static Obj containing(int x, int y, int z) {
        return all().stream().filter(o -> !o.hidden && o.box().contains(x, y, z)).min(java.util.Comparator.comparingLong(o -> o.box().volume())).orElse(null);
    }

    /** Blocks of an object were moved: its box goes along. */
    public static void moved(Box from, int dx, int dy, int dz) {
        Obj o = at(from);
        if (o != null && !o.locked) {
            o.box(from.offset(dx, dy, dz));
            save();
        }
    }

    public static List<Obj> linked(Obj o) {
        return o.link.isEmpty() ? List.of(o) : all().stream().filter(x -> x.link.equals(o.link)).toList();
    }

    public static void hide(Obj o, boolean hidden) {
        o.hidden = hidden;
        save();
    }

    public static void unhideAll() {
        all().forEach(o -> o.hidden = false);
        save();
    }

    /** Hides every object but this one. */
    public static void isolate(Obj keep) {
        all().forEach(o -> o.hidden = o != keep);
        save();
    }

    private static void showHidden() {
        Visibility.hidden(all.stream().filter(o -> o.hidden).map(Obj::box).toList());
    }
}
