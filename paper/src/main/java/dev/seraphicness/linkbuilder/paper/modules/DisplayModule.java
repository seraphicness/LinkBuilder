package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.EntityHistory;
import net.kyori.adventure.text.minimessage.MiniMessage;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueOutput;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Display entity editor: spawn, edit every property, list, select nearest, duplicate, remove.
 * Displays made here carry a {@code linkbuilder:display} tag.
 */
public final class DisplayModule {

    private DisplayModule() {
    }

    private static NamespacedKey key(Editor ed) {
        return new NamespacedKey(ed.plugin(), "display");
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "display";
        r.register(cat, "display_spawn", c -> {
            ActionArgs a = c.args();
            String type = a.string("type", "block").toLowerCase(Locale.ROOT);
            var pl = c.player().getLocation();
            Location at = new Location(c.world(), a.decimal("x", pl.getX()), a.decimal("y", pl.getY()), a.decimal("z", pl.getZ()));
            Class<? extends Display> cls = switch (type) {
                case "item" -> ItemDisplay.class;
                case "text" -> TextDisplay.class;
                default -> BlockDisplay.class;
            };
            Display d = c.world().spawn(at, cls, e -> {
                e.getPersistentDataContainer().set(key(ed), PersistentDataType.STRING, c.player().getName());
                if (e instanceof BlockDisplay bd) {
                    bd.setBlock(ed.codec().decode(a.string("block", "minecraft:stone")));
                } else if (e instanceof ItemDisplay id) {
                    id.setItemStack(item(c, ed, a.string("item", "minecraft:diamond")));
                } else if (e instanceof TextDisplay td) {
                    td.text(MiniMessage.miniMessage().deserialize(a.string("text", Tr.t("display.text"))));
                }
                apply(ed, e, a);
            });
            ed.recordExtra(c, Tr.t("display.create_display"), EntityHistory.change(c.world(), null, EntityHistory.snap(d)));
            c.reply().ok(Tr.t("display.display_created", type, d.getUniqueId()), 1);
            list(c, ed);
        });
        r.register(cat, "display_edit", c -> {
            Display d = find(c, ed);
            EntityHistory.Snap before = EntityHistory.snap(d);
            ActionArgs a = c.args();
            if (d instanceof BlockDisplay bd && a.has("block")) {
                bd.setBlock(ed.codec().decode(a.require("block")));
            }
            if (d instanceof ItemDisplay id && a.has("item")) {
                id.setItemStack(item(c, ed, a.require("item")));
            }
            if (d instanceof TextDisplay td && a.has("text")) {
                td.text(MiniMessage.miniMessage().deserialize(a.require("text")));
            }
            Matrix4f old = matrix(d);
            apply(ed, d, a);
            carry(ed, d, old);
            if (a.has("x") || a.has("y") || a.has("z")) {
                Location l = d.getLocation();
                d.teleport(new Location(d.getWorld(), a.decimal("x", l.getX()), a.decimal("y", l.getY()), a.decimal("z", l.getZ()), l.getYaw(), l.getPitch()));
            }
            ed.recordExtra(c, Tr.t("display.edit_display"), EntityHistory.change(c.world(), before, EntityHistory.snap(d)));
            c.reply().ok(Tr.t("display.display_edited", d.getUniqueId()), 1);
            list(c, ed);
        });
        r.register(cat, "display_duplicate", c -> {
            Display d = find(c, ed);
            Entity copy = EntityHistory.deserialize(EntityHistory.serialize(d), c.world(), false);
            if (!EntityHistory.spawn(copy, d.getLocation().add(c.args().decimal("dx", 1), c.args().decimal("dy", 0), c.args().decimal("dz", 0)))) {
                throw new IllegalArgumentException(Tr.t("display.display_not_found"));
            }
            ed.recordExtra(c, Tr.t("display.duplicate_display"), EntityHistory.change(c.world(), null, EntityHistory.snap(copy)));
            c.reply().ok(Tr.t("display.display_duplicated", copy.getUniqueId()), 1);
            list(c, ed);
        });
        r.register(cat, "display_remove", c -> {
            Display d = find(c, ed);
            ed.recordExtra(c, Tr.t("display.remove_display"), EntityHistory.change(c.world(), EntityHistory.snap(d), null));
            EntityHistory.remove(d);
            c.reply().ok(Tr.t("display.remove_display"), 1);
            list(c, ed);
        });
        r.register(cat, "display_group", c -> group(c, ed));
        r.register(cat, "display_ungroup", c -> ungroup(c, ed));
        // kind: summon or transform. The mod puts the answer on the computer's clipboard.
        r.register(cat, "display_command", c -> {
            Display d = find(c, ed);
            CompoundTag tag = tag(((CraftEntity) d).getHandle());
            String text;
            if (c.args().string("kind", "summon").equals("transform")) {
                text = "/data merge entity " + d.getUniqueId() + " {transformation:" + tag.get("transformation") + "}";
            } else {
                Location l = d.getLocation();
                tag.remove("id");
                text = String.format(Locale.ROOT, "/summon %s %.4f %.4f %.4f ", d.getType().getKey(), l.getX(), l.getY(), l.getZ()) + tag;
            }
            ed.sync().listing(c.player(), "copied", List.of(Map.of("text", text)));
            c.reply().result(true, "", 1);
        });
        r.register(cat, "display_list", c -> list(c, ed));
    }

    /** A vanilla item with its components ({@code minecraft:stone[...]}), a CraftEngine item, or {@code hand}. */
    private static ItemStack item(Ctx c, Editor ed, String text) {
        if (text.equals("hand")) {
            ItemStack held = c.player().getInventory().getItemInMainHand().clone();
            return held.isEmpty() ? new ItemStack(Material.BARRIER) : held.asOne();
        }
        ItemStack custom = text.indexOf('[') < 0 && text.indexOf(':') > 0 && !text.startsWith("minecraft:") ? ed.codec().craftEngine().itemOf(text) : null;
        return custom != null ? custom : Bukkit.getItemFactory().createItemStack(text);
    }

    // ------------------------------------------------------------------ groups

    /** From a display's own space to the world, seen from where it is. */
    private static Matrix4f matrix(Display d) {
        Transformation t = d.getTransformation();
        return facing(d).translate(t.getTranslation()).rotate(t.getLeftRotation()).scale(t.getScale()).rotate(t.getRightRotation());
    }

    private static Matrix4f facing(Display d) {
        return new Matrix4f().rotateY((float) Math.toRadians(-d.getYaw())).rotateX((float) Math.toRadians(d.getPitch()));
    }

    private static NamespacedKey offset(Editor ed) {
        return new NamespacedKey(ed.plugin(), "group_offset");
    }

    /** The displays riding a group's first one turn and grow with it. */
    private static void carry(Editor ed, Display d, Matrix4f old) {
        Matrix4f now = matrix(d);
        if (d.getPassengers().isEmpty() || now.equals(old, 1e-6f) || Math.abs(old.determinant()) < 1e-9) {
            return;
        }
        Matrix4f change = now.mul(old.invert(new Matrix4f()), new Matrix4f());
        for (Entity e : d.getPassengers()) {
            if (e instanceof Display child) {
                Matrix4f m = facing(child).invert().mul(change).mul(matrix(child));
                child.setTransformationMatrix(m);
                Vector3f at = change.transformPosition(vec(child.getPersistentDataContainer().get(offset(ed), PersistentDataType.STRING), new Vector3f()));
                child.getPersistentDataContainer().set(offset(ed), PersistentDataType.STRING, at.x + "," + at.y + "," + at.z);
            }
        }
    }

    /** Every display within {@code range} rides this one and stays where it looks to be. */
    private static void group(Ctx c, Editor ed) {
        Display root = find(c, ed);
        double range = Math.clamp(c.args().decimal("range", 2), 0.1, 32);
        Location at = root.getLocation();
        List<Display> others = c.world().getNearbyEntitiesByType(Display.class, at, range).stream()
                .filter(d -> d != root && d.getVehicle() == null && d.getPassengers().isEmpty() && d.getLocation().distanceSquared(at) <= range * range).toList();
        if (others.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("display.nothing_to_group"));
        }
        EntityHistory.Snap before = EntityHistory.snap(root);
        List<ChangeSet.Extra> extras = new ArrayList<>();
        for (Display d : others) {
            extras.add(EntityHistory.change(c.world(), EntityHistory.snap(d), null));
            Vector3f away = d.getLocation().subtract(at).toVector().toVector3f();
            d.setTransformationMatrix(facing(d).invert().translate(away).mul(matrix(d)));
            d.getPersistentDataContainer().set(offset(ed), PersistentDataType.STRING, away.x + "," + away.y + "," + away.z);
            root.addPassenger(d);
        }
        extras.add(0, EntityHistory.change(c.world(), before, EntityHistory.snap(root)));
        ed.recordExtras(c, Tr.t("display.grouped", others.size()), extras);
        c.reply().ok(Tr.t("display.grouped", others.size()), others.size());
        list(c, ed);
    }

    private static void ungroup(Ctx c, Editor ed) {
        Display root = find(c, ed);
        List<Entity> riders = List.copyOf(root.getPassengers());
        if (riders.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("display.not_a_group"));
        }
        EntityHistory.Snap before = EntityHistory.snap(root);
        List<ChangeSet.Extra> extras = new ArrayList<>();
        for (Entity e : riders) {
            root.removePassenger(e);
            if (e instanceof Display d) {
                Vector3f away = vec(d.getPersistentDataContainer().get(offset(ed), PersistentDataType.STRING), new Vector3f());
                d.setTransformationMatrix(facing(d).invert().translate(new Vector3f(away).negate()).mul(matrix(d)));
                d.getPersistentDataContainer().remove(offset(ed));
                Location to = root.getLocation().add(away.x, away.y, away.z);
                to.setYaw(d.getYaw());
                to.setPitch(d.getPitch());
                d.teleport(to);
            }
            extras.add(EntityHistory.change(c.world(), null, EntityHistory.snap(e)));
        }
        extras.add(EntityHistory.change(c.world(), before, EntityHistory.snap(root)));
        ed.recordExtras(c, Tr.t("display.ungrouped", riders.size()), extras);
        c.reply().ok(Tr.t("display.ungrouped", riders.size()), riders.size());
        list(c, ed);
    }

    /** An entity's data as a command would give it, its riders included. */
    static CompoundTag tag(net.minecraft.world.entity.Entity e) {
        TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, e.registryAccess());
        e.saveWithoutId(out);
        CompoundTag tag = out.buildResult();
        tag.remove("Passengers");
        for (String k : List.copyOf(tag.keySet())) {
            if (k.startsWith("Bukkit") || k.startsWith("Paper") || k.startsWith("Spigot") || k.startsWith("WorldUUID")
                    || List.of("UUID", "Pos", "Motion", "OnGround", "Air", "Fire", "fall_distance", "Invulnerable", "PortalCooldown").contains(k)) {
                tag.remove(k);
            }
        }
        if (e.getYRot() == 0 && e.getXRot() == 0) {
            tag.remove("Rotation");
        }
        tag.putString("id", net.minecraft.world.entity.EntityType.getKey(e.getType()).toString());
        if (!e.getPassengers().isEmpty()) {
            ListTag riders = new ListTag();
            e.getPassengers().forEach(p -> riders.add(tag(p)));
            tag.put("Passengers", riders);
        }
        return tag;
    }

    /** By {@code uuid}, else the nearest display within {@code radius} of the player (or x,y,z). */
    private static Display find(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        if (a.has("uuid")) {
            Entity e = c.world().getEntity(UUID.fromString(a.require("uuid")));
            if (e instanceof Display d) {
                return d.getVehicle() instanceof Display root ? root : d;
            }
            throw new IllegalArgumentException(Tr.t("display.display_not_found"));
        }
        var pl = c.player().getLocation();
        Location at = new Location(c.world(), a.decimal("x", pl.getX()), a.decimal("y", pl.getY()), a.decimal("z", pl.getZ()));
        double r = Math.clamp(a.decimal("radius", 8), 0.5, 64);
        return c.world().getNearbyEntitiesByType(Display.class, at, r).stream().filter(e -> !(e.getVehicle() instanceof Display))
                .min(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(at)))
                .orElseThrow(() -> new IllegalArgumentException(Tr.t("display.there_is_no_display_nearby")));
    }

    static void list(Ctx c, Editor ed) {
        double r = Math.clamp(c.args().decimal("list_radius", 48), 1, 128);
        List<Map<String, String>> rows = new ArrayList<>();
        for (Display d : c.world().getNearbyEntitiesByType(Display.class, c.player().getLocation(), r)) {
            if (d.getVehicle() instanceof Display) {
                continue; // part of a group
            }
            Map<String, String> row = new LinkedHashMap<>();
            row.put("uuid", d.getUniqueId().toString());
            row.put("type", d instanceof BlockDisplay ? "block" : d instanceof ItemDisplay ? "item" : "text");
            Location l = d.getLocation();
            row.put("pos", String.format(Locale.ROOT, "%.4f,%.4f,%.4f", l.getX(), l.getY(), l.getZ()));
            row.put("content", d instanceof BlockDisplay bd ? ed.codec().encode(bd.getBlock())
                    : d instanceof ItemDisplay id ? itemId(ed, id.getItemStack())
                    : MiniMessage.miniMessage().serialize(((TextDisplay) d).text()));
            Transformation t = d.getTransformation();
            row.put("scale", String.format(Locale.ROOT, "%.4f,%.4f,%.4f", t.getScale().x, t.getScale().y, t.getScale().z));
            row.put("translation", String.format(Locale.ROOT, "%.4f,%.4f,%.4f", t.getTranslation().x, t.getTranslation().y, t.getTranslation().z));
            row.put("billboard", d.getBillboard().name().toLowerCase(Locale.ROOT));
            row.put("yaw", String.format(Locale.ROOT, "%.1f", l.getYaw()));
            row.put("pitch", String.format(Locale.ROOT, "%.1f", l.getPitch()));
            row.put("rotation", euler(t.getLeftRotation()));
            row.put("right_rotation", euler(t.getRightRotation()));
            row.put("brightness", d.getBrightness() == null ? "auto" : d.getBrightness().getBlockLight() + "," + d.getBrightness().getSkyLight());
            row.put("view_range", Float.toString(d.getViewRange()));
            row.put("width", Float.toString(d.getDisplayWidth()));
            row.put("height", Float.toString(d.getDisplayHeight()));
            row.put("shadow_radius", Float.toString(d.getShadowRadius()));
            row.put("shadow_strength", Float.toString(d.getShadowStrength()));
            row.put("interpolation", Integer.toString(d.getInterpolationDuration()));
            row.put("teleport_duration", Integer.toString(d.getTeleportDuration()));
            row.put("glow", !d.isGlowing() ? "none" : d.getGlowColorOverride() == null ? "true" : String.format("#%06X", d.getGlowColorOverride().asRGB()));
            row.put("group", Integer.toString(d.getPassengers().size()));
            if (d instanceof ItemDisplay id) {
                row.put("item_transform", id.getItemDisplayTransform().name().toLowerCase(Locale.ROOT));
            }
            if (d instanceof TextDisplay td) {
                row.put("line_width", Integer.toString(td.getLineWidth()));
                row.put("background", td.isDefaultBackground() || td.getBackgroundColor() == null ? "default" : String.format("#%08X", td.getBackgroundColor().asARGB()));
                row.put("text_shadow", Boolean.toString(td.isShadowed()));
                row.put("see_through", Boolean.toString(td.isSeeThrough()));
                row.put("opacity", Integer.toString(td.getTextOpacity() & 255));
                row.put("alignment", td.getAlignment().name().toLowerCase(Locale.ROOT));
            }
            row.put("mine", String.valueOf(d.getPersistentDataContainer().has(key(ed))));
            rows.add(row);
        }
        ed.sync().listing(c.player(), "displays", rows);
    }

    private static String itemId(Editor ed, ItemStack item) {
        String custom = ed.codec().craftEngine().itemId(item);
        return custom != null ? custom : item.getType().getKey().asString();
    }

    /** The opposite of {@link #rot}. */
    private static String euler(Quaternionf q) {
        Vector3f e = q.getEulerAnglesYXZ(new Vector3f());
        return String.format(Locale.ROOT, "%.2f,%.2f,%.2f", -Math.toDegrees(e.y), Math.toDegrees(e.x), Math.toDegrees(e.z));
    }

    private static Vector3f vec(String s, Vector3f def) {
        if (s == null) {
            return def;
        }
        String[] p = s.split(",");
        if (p.length == 1) {
            float v = Float.parseFloat(p[0].trim());
            return new Vector3f(v, v, v);
        }
        return new Vector3f(Float.parseFloat(p[0].trim()), Float.parseFloat(p[1].trim()), Float.parseFloat(p[2].trim()));
    }

    /** Euler degrees "yaw,pitch,roll" → quaternion. */
    private static Quaternionf rot(String s, Quaternionf def) {
        if (s == null) {
            return def;
        }
        Vector3f e = vec(s, new Vector3f());
        return new Quaternionf().rotateY((float) Math.toRadians(-e.x)).rotateX((float) Math.toRadians(e.y)).rotateZ((float) Math.toRadians(e.z));
    }

    private static Color color(String hex) {
        String h = hex.startsWith("#") ? hex.substring(1) : hex;
        long v = Long.parseLong(h, 16);
        return h.length() > 6 ? Color.fromARGB((int) v) : Color.fromRGB((int) v);
    }

    static void apply(Editor ed, Display d, ActionArgs a) {
        Map<String, String> m = a.asMap();
        Transformation t = d.getTransformation();
        if (m.containsKey("scale") || m.containsKey("translation") || m.containsKey("rotation") || m.containsKey("right_rotation")) {
            d.setTransformation(new Transformation(vec(m.get("translation"), t.getTranslation()), rot(m.get("rotation"), t.getLeftRotation()),
                    vec(m.get("scale"), t.getScale()), rot(m.get("right_rotation"), t.getRightRotation())));
        }
        if (m.containsKey("turn")) {
            // Any axis of the world: ax,ay,az,degrees.
            String[] v = m.get("turn").split(",");
            t = d.getTransformation();
            Quaternionf faces = new Quaternionf().rotateY((float) Math.toRadians(-d.getYaw())).rotateX((float) Math.toRadians(d.getPitch()));
            Vector3f axis = new Vector3f(Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2])).normalize();
            Quaternionf own = new Quaternionf(faces).invert().mul(new Quaternionf().rotateAxis((float) Math.toRadians(Float.parseFloat(v[3])), axis)).mul(faces);
            d.setTransformation(new Transformation(own.transform(new Vector3f(t.getTranslation())), new Quaternionf(own).mul(t.getLeftRotation()),
                    t.getScale(), t.getRightRotation()));
        }
        if (m.containsKey("turn_x") || m.containsKey("turn_z")) {
            // About the world's axes, whatever way the display already faces.
            t = d.getTransformation();
            Quaternionf faces = new Quaternionf().rotateY((float) Math.toRadians(-d.getYaw())).rotateX((float) Math.toRadians(d.getPitch()));
            Quaternionf turn = new Quaternionf().rotateX((float) Math.toRadians(-a.decimal("turn_x", 0))).rotateZ((float) Math.toRadians(-a.decimal("turn_z", 0)));
            Quaternionf own = new Quaternionf(faces).invert().mul(turn).mul(faces);
            d.setTransformation(new Transformation(own.transform(new Vector3f(t.getTranslation())), new Quaternionf(own).mul(t.getLeftRotation()),
                    t.getScale(), t.getRightRotation()));
        }
        if (m.containsKey("billboard")) {
            d.setBillboard(Display.Billboard.valueOf(m.get("billboard").toUpperCase(Locale.ROOT)));
        }
        if (m.containsKey("brightness")) {
            String b = m.get("brightness");
            if (b.equals("auto")) {
                d.setBrightness(null);
            } else {
                String[] p = b.split(",");
                int block = Math.clamp(Integer.parseInt(p[0].trim()), 0, 15);
                d.setBrightness(new Display.Brightness(block, p.length > 1 ? Math.clamp(Integer.parseInt(p[1].trim()), 0, 15) : block));
            }
        }
        if (m.containsKey("view_range")) {
            d.setViewRange((float) a.decimal("view_range", 1));
        }
        if (m.containsKey("width")) {
            d.setDisplayWidth((float) Math.max(0, a.decimal("width", 0)));
        }
        if (m.containsKey("height")) {
            d.setDisplayHeight((float) Math.max(0, a.decimal("height", 0)));
        }
        if (m.containsKey("shadow_radius")) {
            d.setShadowRadius((float) a.decimal("shadow_radius", 0));
        }
        if (m.containsKey("shadow_strength")) {
            d.setShadowStrength((float) a.decimal("shadow_strength", 1));
        }
        if (m.containsKey("glow")) {
            String g = m.get("glow");
            d.setGlowing(!g.equals("false") && !g.equals("none"));
            if (d.isGlowing()) {
                d.setGlowColorOverride(g.equals("true") ? null : color(g));
            }
        }
        if (m.containsKey("interpolation")) {
            d.setInterpolationDuration(a.integer("interpolation", 0));
            d.setInterpolationDelay(0);
        }
        if (m.containsKey("teleport_duration")) {
            d.setTeleportDuration(Math.clamp(a.integer("teleport_duration", 0), 0, 59));
        }
        if (d instanceof ItemDisplay id && m.containsKey("item_transform")) {
            id.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.valueOf(m.get("item_transform").toUpperCase(Locale.ROOT)));
        }
        if (d instanceof TextDisplay td) {
            if (m.containsKey("line_width")) {
                td.setLineWidth(a.integer("line_width", 200));
            }
            if (m.containsKey("background")) {
                String bg = m.get("background");
                td.setDefaultBackground(bg.equals("default"));
                if (!bg.equals("default")) {
                    td.setBackgroundColor(color(bg));
                }
            }
            if (m.containsKey("text_shadow")) {
                td.setShadowed(a.bool("text_shadow", false));
            }
            if (m.containsKey("see_through")) {
                td.setSeeThrough(a.bool("see_through", false));
            }
            if (m.containsKey("opacity")) {
                td.setTextOpacity((byte) Math.clamp(a.integer("opacity", 255), 0, 255));
            }
            if (m.containsKey("alignment")) {
                td.setAlignment(TextDisplay.TextAlignment.valueOf(m.get("alignment").toUpperCase(Locale.ROOT)));
            }
        }
        if (m.containsKey("yaw") || m.containsKey("pitch")) {
            d.setRotation((float) a.decimal("yaw", d.getYaw()), (float) a.decimal("pitch", d.getPitch()));
        }
    }

}
