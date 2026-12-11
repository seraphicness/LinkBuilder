package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.TileNbt;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Annotations (shared world notes rendered by the mod) and block inspection. */
public final class UtilityModule {

    private static YamlConfiguration annotations;
    private static File file;

    private UtilityModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        file = new File(ed.plugin().getDataFolder(), "annotations.yml");
        annotations = YamlConfiguration.loadConfiguration(file);
        String cat = "utility";
        r.register(cat, "annotation_add", c -> {
            ActionArgs a = c.args();
            String kind = a.string("kind", "text");
            List<double[]> points = kind.equals("text") || kind.equals("image") ? List.of() : a.points("points");
            BlockPos p = points.isEmpty() ? OperationsModule.requirePos(c) : new BlockPos((int) Math.floor(points.getFirst()[0]), (int) Math.floor(points.getFirst()[1]),
                    (int) Math.floor(points.getFirst()[2]));
            String text = switch (kind) {
                case "text", "image" -> a.require("text");
                case "line", "outline" -> a.string("text", "");
                default -> throw new IllegalArgumentException(Tr.t("utility.annotation_not_found"));
            };
            if (text.length() > (kind.equals("image") ? 1024 : 256)) {
                throw new IllegalArgumentException(Tr.t("utility.annotations_are_limited_to_256_characters"));
            }
            if (kind.equals("image") && !text.matches("https?://\\S+")) {
                throw new IllegalArgumentException(Tr.t("utility.image_address"));
            }
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("kind", kind);
            v.put("x", a.has("px") ? a.decimal("px", 0) : p.x());
            v.put("y", a.has("py") ? a.decimal("py", 0) : p.y());
            v.put("z", a.has("pz") ? a.decimal("pz", 0) : p.z());
            v.put("text", text);
            v.put("color", a.string("color", "#FFFF55"));
            v.put("width", Math.clamp(a.decimal("width", 1), 0.05, 64));
            v.put("yaw", a.decimal("yaw", 0));
            v.put("pitch", a.decimal("pitch", 0));
            v.put("shadow", a.bool("shadow", false));
            v.put("billboard", a.string("billboard", "center"));
            if (!points.isEmpty()) {
                v.put("points", a.require("points"));
            }
            v.put("author", c.player().getName());
            v.put("created", System.currentTimeMillis());
            String path = c.world().getName() + "." + UUID.randomUUID().toString().substring(0, 8);
            change(c, ed, Tr.t("utility.annotation_added", text), Map.of(path, v));
            c.reply().ok(text.isEmpty() ? "" : Tr.t("utility.annotation_added", text), 1);
        });
        r.register(cat, "annotation_edit", c -> {
            String path = c.world().getName() + "." + c.args().require("id");
            Map<String, Object> v = values(path);
            if (v.isEmpty()) {
                throw new IllegalArgumentException(Tr.t("utility.annotation_not_found"));
            }
            for (String k : List.of("x", "y", "z", "width", "yaw", "pitch")) {
                if (c.args().has(k)) {
                    v.put(k, c.args().decimal(k, 0));
                }
            }
            for (String k : List.of("text", "color", "billboard")) {
                if (c.args().has(k)) {
                    v.put(k, c.args().require(k).substring(0, Math.min(1024, c.args().require(k).length())));
                }
            }
            if (c.args().has("shadow")) {
                v.put("shadow", c.args().bool("shadow", false));
            }
            change(c, ed, Tr.t("utility.annotation_changed"), Map.of(path, v));
            c.reply().result(true, "", 1);
        });
        r.register(cat, "annotation_remove", c -> {
            ConfigurationSection w = annotations.getConfigurationSection(c.world().getName());
            if (w == null) {
                throw new IllegalArgumentException(Tr.t("utility.there_are_no_annotations_in_this"));
            }
            List<String> ids = new ArrayList<>(List.of(c.args().string("id", "").split(",")));
            ids.removeIf(id -> id.isEmpty() || !w.contains(id));
            if (ids.isEmpty() && !c.args().has("id")) {
                // Nearest to the given point within 8 blocks.
                BlockPos p = OperationsModule.requirePos(c);
                double best = 64;
                for (String k : w.getKeys(false)) {
                    double dx = w.getDouble(k + ".x") - p.x(), dy = w.getDouble(k + ".y") - p.y(), dz = w.getDouble(k + ".z") - p.z();
                    double d = dx * dx + dy * dy + dz * dz;
                    if (d <= best) {
                        best = d;
                        ids = new ArrayList<>(List.of(k));
                    }
                }
            }
            if (ids.isEmpty()) {
                throw new IllegalArgumentException(Tr.t("utility.annotation_not_found"));
            }
            Map<String, Map<String, Object>> gone = new LinkedHashMap<>();
            ids.forEach(id -> gone.put(c.world().getName() + "." + id, Map.of()));
            change(c, ed, Tr.t("utility.annotation_deleted"), gone);
            c.reply().ok(Tr.t("utility.annotation_deleted"), ids.size());
        });
        r.register(cat, "annotation_clear", c -> {
            annotations.set(c.world().getName(), null);
            save(ed);
            broadcast(ed);
            c.reply().ok(Tr.t("utility.all_annotations_in_this_world_were"), 0);
        });
        r.register(cat, "annotation_list", c -> {
            List<Map<String, String>> rows = rows(c.world().getName());
            ed.sync().listing(c.player(), "annotations", rows);
            c.reply().ok(Tr.t("utility.annotations", rows.size()), 0);
        });
        r.register(cat, "target_info", c -> {
            BlockPos p = OperationsModule.requirePos(c);
            World w = c.world();
            Block b = w.getBlockAt(p.x(), p.y(), p.z());
            StringBuilder sb = new StringBuilder();
            sb.append(ed.codec().encode(b.getBlockData())).append('\n');
            if (ed.codec().isCustom(b.getBlockData())) {
                sb.append(Tr.t("utility.actual_state")).append(b.getBlockData().getAsString()).append('\n');
            }
            sb.append(Tr.t("utility.position_biome", p.x(), p.y(), p.z(), w.getBiome(p.x(), p.y(), p.z()).getKey().asString()));
            sb.append(Tr.t("utility.block_light_sky_light_hardness_blast", b.getLightFromBlocks(), b.getLightFromSky(), b.getType().getHardness(), b.getType().getBlastResistance()));
            sb.append(Tr.t("utility.collision")).append(b.isPassable() ? Tr.t("utility.passable") : Tr.t("utility.solid")).append(Tr.t("utility.bounds")).append(b.getBoundingBox()).append('\n');
            if (b.getState(false) instanceof TileState ts) {
                String snbt = TileNbt.save(ts);
                if (snbt != null) {
                    sb.append("NBT: ").append(snbt.length() > 400 ? snbt.substring(0, 400) + "…" : snbt);
                }
            }
            Map<String, String> row = new LinkedHashMap<>();
            row.put("state", ed.codec().encode(b.getBlockData()));
            row.put("info", sb.toString());
            ed.sync().listing(c.player(), "target_info", List.of(row));
            c.reply().ok(sb.toString().trim(), 0);
        });
    }

    private static Map<String, Object> values(String path) {
        ConfigurationSection s = annotations.getConfigurationSection(path);
        return s == null ? new LinkedHashMap<>() : new LinkedHashMap<>(s.getValues(false));
    }

    /** Sets annotations (an empty map removes one) as one step of the player's history. */
    private static void change(Ctx c, Editor ed, String label, Map<String, Map<String, Object>> after) {
        Map<String, Map<String, Object>> before = new LinkedHashMap<>();
        after.keySet().forEach(k -> before.put(k, values(k)));
        ChangeSet.Extra e = new ChangeSet.Extra() {
            @Override
            public void undo() {
                set(before);
            }

            @Override
            public void redo() {
                set(after);
            }

            private void set(Map<String, Map<String, Object>> to) {
                to.forEach((path, v) -> {
                    annotations.set(path, null);
                    if (!v.isEmpty()) {
                        annotations.createSection(path, v);
                    }
                });
                save(ed);
                broadcast(ed);
            }
        };
        e.redo();
        ed.recordExtra(c, label, e);
    }

    private static void save(Editor ed) {
        try {
            annotations.save(file);
        } catch (IOException e) {
            ed.plugin().getLogger().warning(dev.seraphicness.linkbuilder.paper.Lang.console(Tr.t("utility.could_not_save_annotations_yml", e.getMessage())));
        }
    }

    private static String number(double d) {
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
    }

    /** Annotations of one world. */
    public static List<Map<String, String>> rows(String worldName) {
        return rows().stream().filter(r -> r.get("world").equals(worldName)).toList();
    }

    /** All annotations (every world). */
    public static List<Map<String, String>> rows() {
        List<Map<String, String>> out = new ArrayList<>();
        if (annotations == null) {
            return out;
        }
        for (String world : annotations.getKeys(false)) {
            ConfigurationSection w = annotations.getConfigurationSection(world);
            if (w == null) {
                continue;
            }
            for (String id : w.getKeys(false)) {
                Map<String, String> row = new LinkedHashMap<>();
                row.put("id", id);
                row.put("world", world);
                for (String k : List.of("x", "y", "z", "width", "yaw", "pitch")) {
                    row.put(k, number(w.getDouble(id + "." + k, k.equals("width") ? 1 : 0)));
                }
                for (String k : List.of("kind", "points", "shadow", "billboard")) {
                    if (w.contains(id + "." + k)) {
                        row.put(k, String.valueOf(w.get(id + "." + k)));
                    }
                }
                row.put("text", w.getString(id + ".text", ""));
                row.put("color", w.getString(id + ".color", "#FFFF55").toUpperCase(Locale.ROOT));
                row.put("author", w.getString(id + ".author", ""));
                out.add(row);
            }
        }
        return out;
    }

    /** Each mod user gets the annotations of the world they are in. */
    public static void broadcast(Editor ed) {
        for (org.bukkit.entity.Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            ed.sync().listing(p, "annotations", rows(p.getWorld().getName()));
        }
    }
}
