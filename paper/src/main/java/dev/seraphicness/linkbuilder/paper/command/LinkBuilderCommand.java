package dev.seraphicness.linkbuilder.paper.command;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.session.Sessions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import dev.seraphicness.linkbuilder.paper.Lang;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code /lb} — every mod action is also reachable from chat, so the plugin is usable (and
 * testable) without the client mod.
 *
 * <pre>
 * /lb pos1 | pos2 | desel | sel | reload | actions [category]
 * /lb set stone                      /lb replace dirt 50%stone,50%andesite
 * /lb shape sphere 8 glass thickness=1
 * /lb height_raise amount=3 bx=… by=… bz=… radius=6 falloff=0.5
 * /lb blueprint_save house tags=medieval
 * </pre>
 */
public final class LinkBuilderCommand implements TabExecutor {

    /** Positional argument names per action. */
    private static final Map<String, String[]> POSITIONAL = new HashMap<>();
    /** Actions that default x,y,z to the targeted block. */
    private static final Set<String> TARGETED = Set.of("cylinder", "pyramid", "fill_hole", "drain_near", "fix_fluid", "shape", "place_block", "break_block", "set_state", "tinker",
            "magic_select", "shape_select", "fluid_fill", "fluid_ball", "rock", "text", "annotation_add", "annotation_remove",
            "target_info", "paste_stamp", "cone", "tool", "feature_place", "structure_place", "select_point");

    static {
        for (String a : List.of("set", "walls", "outline", "fill_top", "fill_bottom", "fill_air", "paint", "noise_paint",
                "gradient", "sculpt_add", "fill_unreachable")) {
            POSITIONAL.put(a, new String[] { "pattern" });
        }
        POSITIONAL.put("replace", new String[] { "from", "to" });
        POSITIONAL.put("type_replace", new String[] { "from", "to" });
        POSITIONAL.put("hollow", new String[] { "thickness", "pattern" });
        POSITIONAL.put("stack", new String[] { "count", "dir" });
        POSITIONAL.put("move", new String[] { "dx", "dy", "dz" });
        POSITIONAL.put("select_shift", new String[] { "dx", "dy", "dz" });
        POSITIONAL.put("clipboard_rotate", new String[] { "turns" });
        POSITIONAL.put("clipboard_flip", new String[] { "axis" });
        POSITIONAL.put("clipboard_transform", new String[] { "yaw", "scale", "algorithm" });
        POSITIONAL.put("shape", new String[] { "type", "rx", "pattern" });
        POSITIONAL.put("shape_select", new String[] { "type", "rx" });
        POSITIONAL.put("set_biome", new String[] { "biome" });
        POSITIONAL.put("furniture_place", new String[] { "id", "variant" });
        POSITIONAL.put("place_block", new String[] { "block" });
        POSITIONAL.put("set_state", new String[] { "block" });
        POSITIONAL.put("modify", new String[] { "props" });
        POSITIONAL.put("undo", new String[] { "count" });
        POSITIONAL.put("redo", new String[] { "count" });
        POSITIONAL.put("select_expand", new String[] { "amount", "face" });
        POSITIONAL.put("select_filter", new String[] { "mask" });
        POSITIONAL.put("height_raise", new String[] { "amount" });
        POSITIONAL.put("height_lower", new String[] { "amount" });
        POSITIONAL.put("height_flatten", new String[] { "height", "direction" });
        POSITIONAL.put("heightmap_image", new String[] { "image", "scale" });
        POSITIONAL.put("extrude", new String[] { "dir", "amount" });
        POSITIONAL.put("text", new String[] { "text", "pattern", "size" });
        POSITIONAL.put("autoshade", new String[] { "palette", "mode" });
        POSITIONAL.put("palette_sort", new String[] { "pattern" });
        POSITIONAL.put("blueprint_save", new String[] { "name" });
        POSITIONAL.put("blueprint_load", new String[] { "name" });
        POSITIONAL.put("blueprint_delete", new String[] { "name" });
        POSITIONAL.put("blueprint_tag", new String[] { "name", "tags" });
        POSITIONAL.put("blueprint_list", new String[] { "filter" });
        POSITIONAL.put("schematic_export", new String[] { "name", "format" });
        POSITIONAL.put("schematic_import", new String[] { "name" });
        POSITIONAL.put("schematic_delete", new String[] { "name" });
        for (String a : List.of("center", "overlay", "generate")) {
            POSITIONAL.put(a, a.equals("generate") ? new String[] { "pattern", "expression" } : new String[] { "pattern" });
        }
        for (String a : List.of("feature_place", "structure_place")) {
            POSITIONAL.put(a, new String[] { "id" });
        }
        for (String a : List.of("snapshot_create", "snapshot_restore", "snapshot_use", "snapshot_delete")) {
            POSITIONAL.put(a, new String[] { "name" });
        }
        POSITIONAL.put("regen", new String[] { "seed" });
        POSITIONAL.put("cone", new String[] { "pattern", "rx", "height" });
        POSITIONAL.put("generate_biome", new String[] { "biome", "expression" });
        POSITIONAL.put("morph", new String[] { "erode", "dilate" });
        POSITIONAL.put("snow_smooth", new String[] { "passes" });
        POSITIONAL.put("tool", new String[] { "kind" });
        POSITIONAL.put("navigate", new String[] { "to", "distance" });
        POSITIONAL.put("global_mask", new String[] { "mask" });
        POSITIONAL.put("select_trim", new String[] { "mask" });
        POSITIONAL.put("select_point", new String[] { "type" });
        POSITIONAL.put("edit_limit", new String[] { "max" });
        POSITIONAL.put("calculate", new String[] { "expression" });
        POSITIONAL.put("search_item", new String[] { "query" });
        POSITIONAL.put("deform", new String[] { "expression" });
        POSITIONAL.put("forest", new String[] { "type", "density" });
        POSITIONAL.put("flora", new String[] { "density" });
        POSITIONAL.put("cylinder", new String[] { "pattern", "rx", "height" });
        POSITIONAL.put("pyramid", new String[] { "pattern", "size" });
        POSITIONAL.put("fill_hole", new String[] { "pattern", "radius", "depth" });
        POSITIONAL.put("count", new String[] { "mask" });
        POSITIONAL.put("butcher", new String[] { "radius" });
        POSITIONAL.put("remove_entities", new String[] { "type", "radius" });
        POSITIONAL.put("script_run", new String[] { "script" });
        POSITIONAL.put("script_delete", new String[] { "name" });
        POSITIONAL.put("display_spawn", new String[] { "type" });
        POSITIONAL.put("annotation_add", new String[] { "text" });
        POSITIONAL.put("world_time", new String[] { "time" });
        POSITIONAL.put("world_weather", new String[] { "weather" });
        POSITIONAL.put("world_rule", new String[] { "rule", "value" });
        POSITIONAL.put("fly_speed", new String[] { "speed" });
        POSITIONAL.put("scatter", new String[] { "count", "spacing" });
        POSITIONAL.put("waterlog", new String[] { "value" });
        POSITIONAL.put("fluid_fill", new String[] { "fluid", "radius" });
    }

    private final Sessions sessions;
    private final ActionRegistry registry;
    private final Editor editor;
    private final Runnable reload;

    public LinkBuilderCommand(Sessions sessions, ActionRegistry registry, Editor editor, Runnable reload) {
        this.sessions = sessions;
        this.registry = registry;
        this.editor = editor;
        this.reload = reload;
    }

    /** An action's answer in chat. */
    static void reply(Player p, boolean ok, String text) {
        if (text != null && !text.isEmpty()) {
            msg(p, ok ? NamedTextColor.GREEN : NamedTextColor.RED, "[LinkBuilder] " + text);
        }
    }

    private static void msg(CommandSender s, NamedTextColor color, String text) {
        s.sendMessage(Component.text(Lang.render(text, s), color));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("linkbuilder.admin")) {
                msg(sender, NamedTextColor.RED, Tr.t("command.you_do_not_have_permission"));
                return true;
            }
            reload.run();
            msg(sender, NamedTextColor.GREEN, Tr.t("command.linkbuilder_configuration_reloaded"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Lang.render(Tr.t("command.only_players_can_use_this_console"), sender));
            return true;
        }
        if (!player.hasPermission("linkbuilder.use")) {
            msg(player, NamedTextColor.RED, Tr.t("command.you_do_not_have_permission"));
            return true;
        }
        if (args.length == 0) {
            msg(player, NamedTextColor.GOLD, Tr.t("command.linkbuilder_lb_pos1_pos2_desel_sel"));
            return true;
        }
        PlayerSession s = sessions.get(player);
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "pos1", "pos2" -> {
                BlockPos p = targetOrFeet(player);
                s.setCorner(sub.equals("pos1"), p);
                editor.sync().selection(player, s);
                msg(player, NamedTextColor.GREEN, Tr.t("command.selection", sub, p, s.selection()));
                return true;
            }
            case "desel" -> {
                s.setSelection(null);
                editor.sync().selection(player, s);
                msg(player, NamedTextColor.GREEN, Tr.t("command.selection_cleared"));
                return true;
            }
            case "sel" -> {
                msg(player, NamedTextColor.GREEN, Tr.t("command.selection_2", (s.selection() == null ? Tr.t("command.none") : s.selection().toString())));
                return true;
            }
            case "actions" -> {
                String cat = args.length > 1 ? args[1] : null;
                Map<String, List<String>> byCat = new java.util.TreeMap<>();
                for (String a : registry.allowedActions(player)) {
                    byCat.computeIfAbsent(registry.category(a), k -> new ArrayList<>()).add(a);
                }
                byCat.forEach((k, v) -> {
                    if (cat == null || cat.equalsIgnoreCase(k)) {
                        msg(player, NamedTextColor.GOLD, k + ": " + String.join(", ", v));
                    }
                });
                return true;
            }
            default -> {
            }
        }
        ActionArgs a = ActionArgs.create();
        String[] names = POSITIONAL.getOrDefault(sub, new String[0]);
        int positional = 0;
        StringBuilder rest = new StringBuilder();
        for (int i = 1; i < args.length; i++) {
            int eq = args[i].indexOf('=');
            if (eq > 0 && !args[i].startsWith("minecraft:") && !args[i].contains("[")) {
                a.put(args[i].substring(0, eq), args[i].substring(eq + 1));
            } else if (positional < names.length) {
                a.put(names[positional++], args[i]);
            } else {
                rest.append(rest.isEmpty() ? "" : " ").append(args[i]);
            }
        }
        // Free text (annotations, 3D text) may contain spaces.
        if (!rest.isEmpty() && names.length > 0 && (sub.equals("text") || sub.equals("annotation_add"))) {
            a.put(names[0], a.string(names[0], "") + " " + rest);
        }
        if (TARGETED.contains(sub) && !a.has("x")) {
            a.pos(targetOrFeet(player));
        }
        if (sub.equals("paste") && !a.has("x")) {
            a.pos(Editor.blockPos(player.getLocation()));
        }
        registry.dispatch(new Ctx(player, s, a, (ok, m, n) -> reply(player, ok, m), editor), sub);
        return true;
    }

    private static BlockPos targetOrFeet(Player p) {
        Block b = p.getTargetBlockExact(256);
        if (b == null) {
            return Editor.blockPos(p.getLocation());
        }
        return new BlockPos(b.getX(), b.getY(), b.getZ());
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            List<String> all = new ArrayList<>(List.of("pos1", "pos2", "desel", "sel", "actions", "reload"));
            if (sender instanceof Player p) {
                all.addAll(registry.allowedActions(p));
            }
            for (String s : all) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("shape") || args[0].equalsIgnoreCase("shape_select"))) {
            for (ShapeType t : ShapeType.values()) {
                if (t.id().startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(t.id());
                }
            }
        } else if (args.length >= 2) {
            String[] names = POSITIONAL.getOrDefault(args[0].toLowerCase(Locale.ROOT), new String[0]);
            if (args.length - 2 < names.length) {
                out.add("<" + names[args.length - 2] + ">");
            }
        }
        return out;
    }
}
