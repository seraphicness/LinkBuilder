package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.EntityHistory;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Marker;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Marker entities: invisible, server-only points with a name and free-form data (for map
 * makers' scripts and datapacks). The client draws them from the "markers" listing.
 */
public final class MarkerModule {

    private MarkerModule() {
    }

    private static NamespacedKey dataKey(Editor ed) {
        return new NamespacedKey(ed.plugin(), "marker_data");
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "marker";
        r.register(cat, "marker_add", c -> {
            ActionArgs a = c.args();
            OperationsModule.requirePos(c);
            Location at = new Location(c.world(), a.integer("x", 0) + 0.5, a.integer("y", 0), a.integer("z", 0) + 0.5);
            Marker m = c.world().spawn(at, Marker.class, e -> {
                e.customName(Component.text(a.string("name", "marker")));
                e.getPersistentDataContainer().set(dataKey(ed), PersistentDataType.STRING, a.string("data", ""));
                e.addScoreboardTag("linkbuilder_marker");
                for (String tag : a.string("tags", "").split(",")) {
                    if (!tag.isBlank()) {
                        e.addScoreboardTag(tag.trim());
                    }
                }
            });
            ed.recordExtra(c, Tr.t("marker.add_marker"), EntityHistory.change(c.world(), null, EntityHistory.snap(m)));
            c.reply().ok(Tr.t("marker.marker_added", a.string("name", "marker")), 1);
            list(c, ed);
        });
        r.register(cat, "marker_edit", c -> {
            Marker m = find(c);
            ActionArgs a = c.args();
            EntityHistory.Snap before = EntityHistory.snap(m);
            if (a.has("name")) {
                m.customName(Component.text(a.require("name")));
            }
            if (a.asMap().containsKey("tags")) {
                java.util.Set<String> tags = new java.util.TreeSet<>(List.of(a.string("tags", "").trim().split("[, ]+")));
                tags.remove("");
                List.copyOf(m.getScoreboardTags()).forEach(m::removeScoreboardTag);
                tags.forEach(m::addScoreboardTag);
            }
            if (a.asMap().containsKey("data")) {
                m.getPersistentDataContainer().set(dataKey(ed), PersistentDataType.STRING, a.string("data", ""));
            }
            if (a.has("x") || a.has("y") || a.has("z")) {
                Location l = m.getLocation();
                m.teleport(new Location(m.getWorld(), a.decimal("x", l.getX()), a.decimal("y", l.getY()), a.decimal("z", l.getZ())));
            }
            ed.recordExtra(c, Tr.t("marker.edit_marker"), EntityHistory.change(c.world(), before, EntityHistory.snap(m)));
            c.reply().ok(Tr.t("marker.edit_marker"), 1);
            list(c, ed);
        });
        r.register(cat, "marker_remove", c -> {
            Marker m = find(c);
            ed.recordExtra(c, Tr.t("marker.remove_marker"), EntityHistory.change(c.world(), EntityHistory.snap(m), null));
            m.remove();
            c.reply().ok(Tr.t("marker.remove_marker"), 1);
            list(c, ed);
        });
        r.register(cat, "marker_list", c -> list(c, ed));
    }

    private static Marker find(Ctx c) {
        ActionArgs a = c.args();
        if (a.has("uuid")) {
            Entity e = c.world().getEntity(UUID.fromString(a.require("uuid")));
            if (e instanceof Marker m) {
                return m;
            }
            throw new IllegalArgumentException(Tr.t("marker.marker_not_found"));
        }
        var pl = c.player().getLocation();
        Location at = a.has("x") ? new Location(c.world(), a.decimal("x", 0) + 0.5, a.decimal("y", 0), a.decimal("z", 0) + 0.5) : pl;
        return c.world().getNearbyEntitiesByType(Marker.class, at, Math.clamp(a.decimal("radius", 4), 1, 64)).stream()
                .min(Comparator.comparingDouble(m -> m.getLocation().distanceSquared(at)))
                .orElseThrow(() -> new IllegalArgumentException(Tr.t("marker.there_is_no_marker_nearby")));
    }

    static void list(Ctx c, Editor ed) {
        double r = Math.clamp(c.args().decimal("list_radius", 96), 1, 256);
        List<Map<String, String>> rows = new ArrayList<>();
        for (Marker m : c.world().getNearbyEntitiesByType(Marker.class, c.player().getLocation(), r)) {
            Map<String, String> row = new LinkedHashMap<>();
            Location l = m.getLocation();
            row.put("uuid", m.getUniqueId().toString());
            row.put("name", m.customName() == null ? "marker"
                    : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(m.customName()));
            row.put("data", m.getPersistentDataContainer().getOrDefault(dataKey(ed), PersistentDataType.STRING, ""));
            row.put("pos", String.format(Locale.ROOT, "%.4f,%.4f,%.4f", l.getX(), l.getY(), l.getZ()));
            row.put("tags", String.join(",", m.getScoreboardTags()));
            rows.add(row);
        }
        ed.sync().listing(c.player(), "markers", rows);
    }
}
