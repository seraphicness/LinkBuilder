package dev.seraphicness.linkbuilder.paper.command;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.ItemBrush;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.session.Sessions;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * WorldEdit's commands ({@code //set}, {@code //copy}, {@code //schem}, {@code /brush}…), wand and
 * item brushes, mapped onto LinkBuilder actions: same limits, permissions, history and threads,
 * and CraftEngine blocks, furniture and entities everywhere.
 */
public final class WorldEditCommands implements Listener {

    @FunctionalInterface
    private interface Handler {
        void run(Call c);
    }

    /** One invocation: positional arguments and single-letter flags. */
    private final class Call {
        final Player player;
        final PlayerSession session;
        final List<String> args = new ArrayList<>();
        final Set<Character> flags = new HashSet<>();

        /** Value of {@code -m <mask>}. */
        String mask = "";

        Call(Player player, String[] raw, boolean withMask) {
            this.player = player;
            this.session = sessions.get(player);
            for (int i = 0; i < raw.length; i++) {
                String a = raw[i];
                if (withMask && a.equals("-m") && i + 1 < raw.length) {
                    mask = raw[++i];
                } else if (a.matches("-[a-zA-Z]+")) {
                    for (char f : a.substring(1).toCharArray()) {
                        flags.add(f);
                    }
                } else if (!a.isEmpty()) {
                    args.add(a);
                }
            }
        }

        boolean flag(char f) {
            return flags.contains(f);
        }

        String arg(int i, String def) {
            return i < args.size() ? args.get(i) : def;
        }

        String need(int i, String name) {
            if (i >= args.size()) {
                throw new IllegalArgumentException(Tr.t("command.value_required", name));
            }
            return args.get(i);
        }

        int integer(int i, int def) {
            return (int) number(i, def);
        }

        double number(int i, double def) {
            if (i >= args.size()) {
                return def;
            }
            try {
                return Double.parseDouble(args.get(i));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(Tr.t("command.not_a_number", args.get(i)));
            }
        }

        /** Remaining words; for masks joined with {@code &} (WorldEdit separates them with spaces). */
        String rest(int from, String joiner) {
            return from >= args.size() ? "" : String.join(joiner, args.subList(from, args.size()));
        }

        BlockPos feet() {
            if (session.placeAtPos1() && session.corner(true) != null) {
                return session.corner(true);
            }
            return Editor.blockPos(player.getLocation());
        }

        Direction dir(int i) {
            float yaw = player.getLocation().getYaw(), pitch = player.getLocation().getPitch();
            String d = arg(i, "me").toLowerCase(Locale.ROOT);
            return switch (d) {
                case "me", "m", "forward", "f" -> Direction.fromLook(yaw, pitch);
                case "back", "b" -> Direction.fromLook(yaw, pitch).opposite();
                case "left", "l" -> Direction.fromLook(yaw - 90, 0);
                case "right", "r" -> Direction.fromLook(yaw + 90, 0);
                case "n", "north" -> Direction.NORTH;
                case "s", "south" -> Direction.SOUTH;
                case "e", "east" -> Direction.EAST;
                case "w", "west" -> Direction.WEST;
                case "u", "up" -> Direction.UP;
                case "d", "down" -> Direction.DOWN;
                default -> throw new IllegalArgumentException(Tr.t("command.unknown_direction", d));
            };
        }

        void ok(String m) {
            LinkBuilderCommand.reply(player, true, m);
        }

        void act(String action, Object... kv) {
            ActionArgs a = ActionArgs.create();
            for (int i = 0; i < kv.length; i += 2) {
                a.put((String) kv[i], kv[i + 1]);
            }
            registry.dispatch(new Ctx(player, session, a, (ok, m, n) -> LinkBuilderCommand.reply(player, ok, m), editor), action);
        }

        /** Box of a radius around the player, as an {@code area} argument. */
        String around(int rx, int up, int down, int rz) {
            BlockPos p = feet();
            return (p.x() - rx) + "," + (p.y() - down) + "," + (p.z() - rz) + "," + (p.x() + rx) + "," + (p.y() + up) + "," + (p.z() + rz);
        }

        /** {@code 5} or {@code 5,3[,5]}. */
        double[] radii(int i, int n) {
            String[] p = need(i, "radius").split(",");
            double[] out = new double[n];
            for (int k = 0; k < n; k++) {
                try {
                    out[k] = Double.parseDouble(p.length == 1 ? p[0] : p[Math.min(k, p.length - 1)]);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(Tr.t("command.not_a_number", args.get(i)));
                }
            }
            return out;
        }

        BlockPos pos(int i) {
            String[] p = args.size() - i >= 3 ? args.subList(i, i + 3).toArray(String[]::new) : need(i, "x,y,z").split(",");
            if (p.length != 3) {
                throw new IllegalArgumentException(Tr.t("command.coordinates_x_y_z_required"));
            }
            try {
                return new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(Tr.t("command.coordinates_x_y_z_required"));
            }
        }

        Box box() {
            return editor.selectionBox(session);
        }

        void select(Box b, String what) {
            session.setSelection(Region.box(b));
            editor.sync().selection(player, session);
            ok(what + Tr.t("command.x_x_blocks", b.sizeX(), b.sizeY(), b.sizeZ(), b.volume()));
        }
    }

    private record Entry(String usage, Handler handler) {
    }

    private final Sessions sessions;
    private final ActionRegistry registry;
    private final Editor editor;
    private final Map<String, Entry> commands = new LinkedHashMap<>();
    private final Map<String, List<String>> aliases = new LinkedHashMap<>();

    public WorldEditCommands(Sessions sessions, ActionRegistry registry, Editor editor) {
        this.sessions = sessions;
        this.registry = registry;
        this.editor = editor;
        selection();
        region();
        generation();
        clipboard();
        utility();
        navigation();
        restoring();
        tools();
        information();
        brushes();
    }

    private void add(String name, String usage, Handler h, String... alias) {
        commands.put(name, new Entry(usage, h));
        aliases.put(name, List.of(alias));
    }

    /** Registers every command; names already taken by another plugin stay with that plugin. */
    public void register() {
        commands.forEach((name, e) -> {
            Command cmd = new Command(name, "LinkBuilder (WorldEdit)", "/" + name + " " + e.usage, aliases.get(name)) {
                @Override
                public boolean execute(CommandSender sender, String label, String[] args) {
                    if (!(sender instanceof Player p)) {
                        sender.sendMessage(dev.seraphicness.linkbuilder.paper.Lang.render(Tr.t("command.only_players_can_use_this_console"), sender));
                        return true;
                    }
                    if (!testPermission(sender)) {
                        return true;
                    }
                    run(p, e, label, args);
                    return true;
                }

                @Override
                public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
                    return complete(e.usage, args);
                }
            };
            cmd.setPermission("linkbuilder.use");
            editor.plugin().getServer().getCommandMap().register("linkbuilder", cmd);
        });
        editor.plugin().getServer().getPluginManager().registerEvents(this, editor.plugin());
        editor.plugin().getServer().getScheduler().runTaskTimer(editor.plugin(), this::draw, 20, 10);
    }

    private void run(Player p, Entry e, String label, String[] args) {
        // In the order typed: "//load" then "//paste" pastes what was loaded.
        sessions.get(p).enqueue(() -> true, () -> {
            try {
                if (!editor.worldAllowed(p.getWorld())) {
                    throw new IllegalStateException(Tr.t("command.linkbuilder_editing_is_not_allowed_in"));
                }
                e.handler.run(new Call(p, args, e.usage.contains("[-m")));
            } catch (IllegalArgumentException | IllegalStateException ex) {
                LinkBuilderCommand.reply(p, false, ex.getMessage());
                if (ex instanceof IllegalArgumentException && !e.usage.isEmpty()) {
                    LinkBuilderCommand.reply(p, false, "/" + label + " " + e.usage);
                }
            }
        });
    }

    // ----------------------------------------------------------- completion

    private List<String> blockIds(String prefix) {
        // Complete the last entry of "50%stone,30%an…".
        int cut = Math.max(prefix.lastIndexOf(','), Math.max(prefix.lastIndexOf('%'), prefix.lastIndexOf('!')));
        String head = prefix.substring(0, cut + 1), tail = prefix.substring(cut + 1).toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (PaletteEntry e : editor.ce().palette()) {
            if (e.isBlock() && (e.id().startsWith(tail) || e.id().contains(":" + tail))) {
                out.add(head + e.id());
            }
        }
        for (Material m : Material.values()) {
            if (!m.isLegacy() && m.isBlock() && (m.getKey().getKey().startsWith(tail) || m.getKey().asString().startsWith(tail))) {
                out.add(head + m.getKey().getKey());
            }
        }
        return out.size() > 80 ? out.subList(0, 80) : out;
    }

    private List<String> complete(String usage, String[] args) {
        String cur = args[args.length - 1];
        List<String> names = Arrays.stream(usage.replace("[-m <mask>]", "").split(" ")).filter(u -> !u.startsWith("[-") && !u.isEmpty()).toList();
        int i = (int) Arrays.stream(args, 0, args.length - 1).filter(a -> !a.matches("-[a-zA-Z]+")).count();
        if (names.isEmpty() || i >= names.size()) {
            return List.of();
        }
        String name = names.get(i).replaceAll("[<>\\[\\]]", "");
        if (args.length > 1 && args[args.length - 2].equals("-m") && usage.contains("[-m")) {
            name = "mask";
        }
        List<String> ids = name.equals("biome") ? dev.seraphicness.linkbuilder.paper.world.Biomes.all()
                : name.equals("feature") ? dev.seraphicness.linkbuilder.paper.modules.FeatureModule.ids(net.minecraft.core.registries.Registries.FEATURE)
                : name.equals("structure") ? dev.seraphicness.linkbuilder.paper.modules.FeatureModule.ids(net.minecraft.core.registries.Registries.STRUCTURE) : List.of();
        if (!ids.isEmpty()) {
            return ids.stream().filter(s -> s.contains(cur.toLowerCase(Locale.ROOT))).toList();
        }
        if (name.contains("|")) {
            return Arrays.stream(name.split("\\|")).filter(s -> s.startsWith(cur.toLowerCase(Locale.ROOT))).toList();
        }
        if (name.contains("pattern") || name.contains("mask")) {
            return blockIds(cur);
        }
        return cur.isEmpty() ? List.of("<" + name + ">") : List.of();
    }

    // ------------------------------------------------------------ selection

    private void corner(Call c, boolean first, BlockPos p) {
        c.session.setCorner(first, p);
        editor.sync().selection(c.player, c.session);
        c.ok((first ? "pos1 = " : "pos2 = ") + p.x() + ", " + p.y() + ", " + p.z()
                + Tr.t("command.blocks", c.session.selection().volume()));
    }

    private static BlockPos looked(Player p, int range) {
        Block b = p.getTargetBlockExact(range);
        if (b == null) {
            throw new IllegalArgumentException(Tr.t("command.you_are_not_looking_at_a"));
        }
        return new BlockPos(b.getX(), b.getY(), b.getZ());
    }

    private void selection() {
        add("/wand", "", c -> {
            c.player.getInventory().addItem(new ItemStack(editor.settings().wand()));
            c.ok(Tr.t("command.selection_wand_left_click_pos1_right"));
        });
        add("/pos1", "[x,y,z]", c -> corner(c, true, c.args.isEmpty() ? c.feet() : c.pos(0)), "/1");
        add("/pos2", "[x,y,z]", c -> corner(c, false, c.args.isEmpty() ? c.feet() : c.pos(0)), "/2");
        add("/hpos1", "", c -> corner(c, true, looked(c.player, 300)));
        add("/hpos2", "", c -> corner(c, false, looked(c.player, 300)));
        add("/desel", "", c -> c.act("select_clear"), "/deselect");
        add("/sel", "[cuboid|extend|poly|ellipsoid|sphere|cyl|convex]", c -> {
            if (c.args.isEmpty()) {
                c.session.shape().clear();
                c.act("select_clear");
                return;
            }
            String type = c.arg(0, "").toLowerCase(Locale.ROOT);
            type = switch (type) {
                case "hull", "polyhedron" -> "convex";
                case "cylinder" -> "cyl";
                default -> type;
            };
            if (!List.of("cuboid", "extend", "poly", "ellipsoid", "sphere", "cyl", "convex").contains(type)) {
                throw new IllegalArgumentException(Tr.t("selection.unknown_type", type));
            }
            c.session.setSelectionType(type);
            c.ok(Tr.t("command.selection_type", type));
        }, ";");
        add("/trim", "[mask]", c -> c.act("select_trim", "mask", c.rest(0, "&")));
        add("/chunk", "[-s]", c -> {
            World w = c.player.getWorld();
            Box from = c.flag('s') ? c.box() : new Box(c.feet(), c.feet());
            c.select(new Box(new BlockPos(from.min().x() >> 4 << 4, w.getMinHeight(), from.min().z() >> 4 << 4),
                    new BlockPos((from.max().x() >> 4 << 4) + 15, w.getMaxHeight() - 1, (from.max().z() >> 4 << 4) + 15)), Tr.t("command.chunk_selected"));
        });
        add("/expand", "<amount|vert> [reverse] [direction]", c -> {
            if (c.need(0, "amount").equalsIgnoreCase("vert")) {
                c.act("select_vertical");
            } else {
                resize(c, 1);
            }
        });
        add("/contract", "<amount> [reverse] [direction]", c -> resize(c, -1));
        add("/shift", "<amount> [direction]", c -> {
            int n = (int) c.number(0, 1);
            Direction d = c.dir(1);
            c.act("select_shift", "dx", d.dx * n, "dy", d.dy * n, "dz", d.dz * n);
        });
        add("/outset", "[-h] [-v] <amount>", c -> inset(c, c.integer(0, 1), Tr.t("command.selection_expanded")));
        add("/inset", "[-h] [-v] <amount>", c -> inset(c, -c.integer(0, 1), Tr.t("command.selection_contracted")));
        add("/size", "[-c]", c -> {
            Box b = c.box();
            if (c.flag('c')) {
                var clip = c.session.clipboard();
                if (clip == null) {
                    throw new IllegalStateException(Tr.t("command.the_clipboard_is_empty"));
                }
                BlockPos s = clip.size();
                c.ok(Tr.t("command.clipboard_x_x_blocks", s.x(), s.y(), s.z(), clip.nonAirCount()));
                return;
            }
            c.ok(Tr.t("command.selection_x_x_blocks", b.min(), b.max(), b.sizeX(), b.sizeY(), b.sizeZ(), c.session.selection().volume()));
        });
        add("/count", "<mask>", c -> c.act("count", "mask", need(c.rest(0, "&"), "mask")));
        add("/distr", "", c -> c.act("analyze"));
    }

    private static String need(String v, String name) {
        if (v.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("command.value_required", name));
        }
        return v;
    }

    private static Box checked(BlockPos min, BlockPos max) {
        if (min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
            throw new IllegalArgumentException(Tr.t("command.the_selection_is_too_small_to"));
        }
        return new Box(min, max);
    }

    /** {@code <amount> [reverse amount] [direction]}; a negative sign contracts from the far side. */
    private void resize(Call c, int sign) {
        c.need(0, "amount");
        boolean two = c.args.size() > 1 && c.args.get(1).matches("-?\\d+");
        int n = c.integer(0, 1) * sign, back = two ? c.integer(1, 0) * sign : 0;
        Direction d = c.dir(two ? 2 : 1);
        if (sign < 0) {
            // Contracting "north" moves the south side north, as in WorldEdit.
            d = d.opposite();
        }
        Region r = editor.selection(c.session);
        if (r.isBox()) {
            c.select(grow(grow(r.bounds(), d, n), d.opposite(), back), sign > 0 ? Tr.t("command.selection_expanded") : Tr.t("command.selection_contracted"));
            return;
        }
        c.act("select_expand", "face", d.id(), "amount", n);
        if (back != 0) {
            String other = d.opposite().id();
            c.session.enqueue(() -> true, () -> c.act("select_expand", "face", other, "amount", back));
        }
    }

    private static Box grow(Box b, Direction d, int n) {
        BlockPos by = new BlockPos(d.dx * n, d.dy * n, d.dz * n);
        return d.dx + d.dy + d.dz > 0 ? checked(b.min(), b.max().offset(by)) : checked(b.min().offset(by), b.max());
    }

    private void inset(Call c, int n, String what) {
        if (!editor.selection(c.session).isBox()) {
            c.act("select_expand", "face", "all", "amount", n);
            return;
        }
        c.select(inset(c, n), what);
    }

    private static Box inset(Call c, int n) {
        int h = c.flag('v') && !c.flag('h') ? 0 : n, v = c.flag('h') && !c.flag('v') ? 0 : n;
        Box b = c.box();
        return checked(b.min().offset(-h, -v, -h), b.max().offset(h, v, h));
    }

    // --------------------------------------------------------------- region

    private void region() {
        add("/set", "<pattern>", c -> c.act("set", "pattern", c.need(0, "pattern")));
        add("/replace", "[mask] <pattern>", c -> {
            c.need(0, "pattern");
            c.act("replace", "from", c.args.size() == 1 ? "#existing" : String.join("&", c.args.subList(0, c.args.size() - 1)),
                    "to", c.args.getLast());
        }, "/re", "/rep");
        add("/walls", "<pattern>", c -> c.act("walls", "pattern", c.need(0, "pattern")));
        add("/faces", "<pattern>", c -> c.act("outline", "pattern", c.need(0, "pattern")), "/outline");
        add("/hollow", "[thickness] [pattern]", c -> c.act("hollow", "thickness", c.integer(0, 1), "pattern", c.arg(1, "minecraft:air")));
        add("/center", "<pattern>", c -> c.act("center", "pattern", c.need(0, "pattern")), "/middle");
        add("/overlay", "<pattern>", c -> c.act("overlay", "pattern", c.need(0, "pattern")));
        add("/naturalize", "", c -> c.act("naturalize"));
        add("/smooth", "[iterations] [mask]", c -> c.act("height_smooth", "passes", c.integer(0, 1), "mask", c.rest(1, "&")));
        add("/line", "[-h] <pattern> [thickness]", c -> path(c, "line", List.of(corner(c, true), corner(c, false))));
        add("/curve", "[-h] <pattern> [thickness]", c -> {
            if (c.session.points().size() < 2) {
                throw new IllegalStateException(Tr.t("command.at_least_2_points_are_required"));
            }
            path(c, "catmull_rom", c.session.points());
        });
        add("/move", "[-a] [-s] [-e] [-m <mask>] [count] [direction] [pattern]", c -> {
            int n = c.integer(0, 1);
            Direction d = c.dir(1);
            c.act("move", "dx", d.dx * n, "dy", d.dy * n, "dz", d.dz * n, "air", !c.flag('a'), "entities", c.flag('e'), "furniture", true,
                    "mask", c.mask, "leave", c.arg(2, "minecraft:air"));
        });
        add("/stack", "[-a] [-e] [-m <mask>] [count] [direction]", c -> c.act("stack", "count", c.integer(0, 1), "dir", c.dir(1).id(),
                "air", !c.flag('a'), "entities", c.flag('e'), "mask", c.mask));
        add("/deform", "[-r] [-o] [-c] <expression>", c -> c.act("deform", "expression", need(c.rest(0, " "), "expression"), "space", space(c),
                "x", c.feet().x(), "y", c.feet().y(), "z", c.feet().z()));
        add("/forest", "[type] [density]", c -> c.act("forest", "type", c.arg(0, "tree"), "density", c.number(1, 5)));
        add("/flora", "[density]", c -> c.act("flora", "density", c.number(0, 5)));
        add("/setbiome", "<biome>", c -> c.act("set_biome", "biome", c.need(0, "biome")));
        add("/gmask", "[mask]", c -> {
            c.act("global_mask", "mask", c.rest(0, "&"));
        }, "gmask");
    }

    private static BlockPos corner(Call c, boolean first) {
        c.box();
        return c.session.corner(first);
    }

    private static String space(Call c) {
        return c.flag('r') ? "raw" : c.flag('o') ? "offset" : c.flag('c') ? "center" : "unit";
    }

    private static void path(Call c, String type, List<BlockPos> points) {
        c.act("path", "type", type, "pattern", c.need(0, "pattern"), "radius", c.number(1, 0), "points",
                ActionArgs.formatPoints(points.stream().map(p -> new double[] { p.x() + 0.5, p.y() + 0.5, p.z() + 0.5 }).toList()),
                "hollow", c.flag('h'));
    }

    // ----------------------------------------------------------- generation

    private void cylinder(Call c, boolean hollow) {
        double[] r = c.radii(1, 2);
        BlockPos p = c.feet();
        c.act("cylinder", "pattern", c.need(0, "pattern"), "rx", r[0], "rz", r[1], "height", c.integer(2, 1), "hollow", hollow || c.flag('h'),
                "x", p.x(), "y", p.y(), "z", p.z());
    }

    private void sphere(Call c, boolean hollow) {
        double[] r = c.radii(1, 3);
        boolean raised = c.flag('r') || c.arg(2, "").matches("true|yes");
        BlockPos p = c.feet();
        c.act("shape", "type", "sphere", "pattern", c.need(0, "pattern"), "rx", r[0], "ry", r[1], "rz", r[2],
                "thickness", hollow || c.flag('h') ? 1 : 0, "x", p.x(), "y", p.y() + (raised ? (int) r[1] : 0), "z", p.z());
    }

    private void pyramid(Call c, boolean hollow) {
        BlockPos p = c.feet();
        c.act("pyramid", "pattern", c.need(0, "pattern"), "size", c.integer(1, 5), "hollow", hollow || c.flag('h'),
                "x", p.x(), "y", p.y(), "z", p.z());
    }

    private void generation() {
        add("/cyl", "[-h] <pattern> <radius> [height]", c -> cylinder(c, false));
        add("/hcyl", "<pattern> <radius> [height]", c -> cylinder(c, true));
        add("/sphere", "[-h] [-r] <pattern> <radius>", c -> sphere(c, false));
        add("/hsphere", "[-r] <pattern> <radius>", c -> sphere(c, true));
        add("/pyramid", "[-h] <pattern> <size>", c -> pyramid(c, false));
        add("/hpyramid", "<pattern> <size>", c -> pyramid(c, true));
        add("/generate", "[-h] [-r] [-o] [-c] <pattern> <expression>", c -> c.act("generate", "pattern", c.need(0, "pattern"),
                "expression", need(c.rest(1, " "), "expression"), "space", space(c), "hollow", c.flag('h'),
                "x", c.feet().x(), "y", c.feet().y(), "z", c.feet().z()), "/gen", "/g");
        add("/cone", "[-h] <pattern> <radius> [height]", c -> {
            double[] r = c.radii(1, 2);
            BlockPos p = c.feet();
            c.act("cone", "pattern", c.need(0, "pattern"), "rx", r[0], "rz", r[1], "height", c.integer(2, (int) r[0]), "hollow", c.flag('h'),
                    "x", p.x(), "y", p.y(), "z", p.z());
        });
        add("/generatebiome", "[-r] [-o] [-c] <biome> <expression>", c -> c.act("generate_biome", "biome", c.need(0, "biome"),
                "expression", need(c.rest(1, " "), "expression"), "space", space(c), "x", c.feet().x(), "y", c.feet().y(), "z", c.feet().z()),
                "/genbiome", "/gb");
        add("/feature", "<feature>", c -> near(c, "feature_place", "id", c.need(0, "feature"), "on", false));
        add("/structure", "<structure>", c -> near(c, "structure_place", "id", c.need(0, "structure"), "on", false));
        add("forestgen", "[size] [type] [density]", c -> {
            int r = c.integer(0, 10);
            c.act("forest", "area", c.around(r, 10, 10, r), "type", c.arg(1, "tree"), "density", c.number(2, 5));
        });
    }

    // ------------------------------------------------------------ clipboard

    private void clipboard() {
        add("/copy", "[-e] [-b] [-m <mask>]", c -> near(c, "copy", "entities", c.flag('e'), "biomes", c.flag('b'), "mask", c.mask));
        add("/cut", "[-e] [-b] [-m <mask>] [pattern]", c -> near(c, "cut", "entities", c.flag('e'), "biomes", c.flag('b'), "mask", c.mask,
                "leave", c.arg(0, "minecraft:air")));
        add("/paste", "[-a] [-e] [-b] [-o] [-s] [-n] [-m <mask>]", c -> {
            var clip = c.session.clipboard();
            if (clip == null) {
                throw new IllegalStateException(Tr.t("command.the_clipboard_is_empty"));
            }
            BlockPos at = c.flag('o') ? clip.anchor() : c.feet();
            if (c.flag('n')) {
                c.select(clip.placedBox(at), Tr.t("command.paste_area_selected"));
                return;
            }
            c.act("paste", "x", at.x(), "y", at.y(), "z", at.z(), "air", !c.flag('a'), "entities", c.flag('e'), "select", c.flag('s'),
                    "biomes", c.flag('b'), "mask", c.mask.isEmpty() ? "" : "src(" + c.mask + ")");
        });
        add("/rotate", "<y> [x] [z]", c -> {
            c.need(0, "y");
            c.act("clipboard_transform", "yaw", c.number(0, 90), "rx", c.number(1, 0), "rz", c.number(2, 0));
        });
        add("/flip", "[direction]", c -> {
            Direction d = c.dir(0);
            c.act("clipboard_flip", "axis", d.dx != 0 ? "x" : d.dy != 0 ? "y" : "z");
        });
        add("clearclipboard", "", c -> c.act("clipboard_clear"), "/clearclipboard");
        add("/undo", "[times]", c -> c.act("undo", "count", c.integer(0, 1)));
        add("/redo", "[times]", c -> c.act("redo", "count", c.integer(0, 1)));
        add("clearhistory", "", c -> c.act("history_clear"), "/clearhistory");
        add("/schematic", "<save|load|list|delete|formats> [-f] [name] [format]", c -> {
            switch (c.need(0, "save|load|list|delete").toLowerCase(Locale.ROOT)) {
                case "save", "s" -> {
                    String format = c.arg(2, "schem").toLowerCase(Locale.ROOT);
                    c.act("schematic_export", "name", c.need(1, "name"), "overwrite", c.flag('f'),
                            "format", format.equals("nbt") || format.equals("structure") ? "nbt" : "schem");
                }
                case "load", "l" -> c.act("schematic_import", "name", need(c.rest(1, " "), "name"));
                case "list", "all", "ls" -> c.act("blueprint_list", "kind", "schematic", "filter", c.arg(1, ""));
                case "delete", "d" -> c.act("schematic_delete", "name", need(c.rest(1, " "), "name"));
                case "formats" -> c.ok("schem (Sponge v3), nbt (structure), schematic (MCEdit, load)");
                default -> throw new IllegalArgumentException(Tr.t("command.must_be_one_of_save_load"));
            }
        }, "/schem", "schematic", "schem");
        add("/load", "<name>", c -> c.act("schematic_import", "name", need(c.rest(0, " "), "name")));
        add("/save", "[-f] <name>", c -> c.act("schematic_export", "name", c.need(0, "name"), "overwrite", c.flag('f')));
    }

    // -------------------------------------------------------------- utility

    private void utility() {
        add("/fill", "<pattern> <radius> [depth]", c -> near(c, "fill_hole", "pattern", c.need(0, "pattern"), "radius", c.integer(1, 10),
                "depth", c.integer(2, 1)));
        add("/fillr", "<pattern> <radius> [depth]", c -> near(c, "fill_hole", "pattern", c.need(0, "pattern"), "radius", c.integer(1, 10),
                "depth", c.integer(2, Integer.MAX_VALUE), "recursive", true));
        add("/drain", "[-w] <radius>", c -> near(c, "drain_near", "radius", c.integer(0, 10), "waterlogged", c.flag('w')));
        add("fixwater", "<radius>", c -> near(c, "fix_fluid", "fluid", "water", "radius", c.integer(0, 10)), "/fixwater");
        add("fixlava", "<radius>", c -> near(c, "fix_fluid", "fluid", "lava", "radius", c.integer(0, 10)), "/fixlava");
        add("removeabove", "[size] [height]", c -> {
            int s = c.integer(0, 1) - 1, h = c.integer(1, 384);
            c.act("set", "pattern", "minecraft:air", "area", c.around(s, h - 1, 0, s));
        }, "/removeabove");
        add("removebelow", "[size] [height]", c -> {
            int s = c.integer(0, 1) - 1, h = c.integer(1, 384);
            c.act("set", "pattern", "minecraft:air", "area", c.around(s, 0, h - 1, s));
        }, "/removebelow");
        add("removenear", "<mask> [radius]", c -> {
            int r = c.integer(1, 50);
            c.act("replace", "from", c.need(0, "mask"), "to", "minecraft:air", "area", c.around(r, r, r, r));
        }, "/removenear");
        add("replacenear", "<radius> <mask> <pattern>", c -> {
            int r = c.integer(0, 10);
            boolean from = c.args.size() > 2;
            c.act("replace", "from", from ? c.need(1, "mask") : "#existing", "to", c.need(from ? 2 : 1, "pattern"), "area", c.around(r, r, r, r));
        }, "/replacenear");
        add("snow", "[radius] [height]", c -> surface(c, "snow"), "/snow");
        add("thaw", "[radius] [height]", c -> {
            int r = c.integer(0, 10), h = c.integer(1, 16);
            c.act("thaw", "area", c.around(r, h, h, r));
        }, "/thaw");
        add("green", "[-f] [radius] [height]", c -> surface(c, "green"), "/green");
        add("extinguish", "[radius]", c -> {
            int r = c.integer(0, 40);
            c.act("replace", "from", "fire,soul_fire", "to", "minecraft:air", "area", c.around(r, r, r, r));
        }, "/ex", "/ext", "/extinguish", "ex", "ext");
        // Flags as in WorldEdit: p(ets) n(pcs) g(olems) a(nimals) b (ambient) t (named) f (all of them).
        add("butcher", "[-p] [-n] [-g] [-a] [-b] [-t] [-f] [radius]", c -> near(c, "butcher", "radius", c.integer(0, -1),
                "pets", c.flag('p'), "npcs", c.flag('n'), "golems", c.flag('g'), "animals", c.flag('a'), "ambient", c.flag('b'),
                "named", c.flag('t'), "friendly", c.flag('f')));
        add("remove", "<type> <radius>", c -> near(c, "remove_entities", "type", c.need(0, "type"), "radius", c.integer(1, 10)), "rem", "rement");
    }

    /** An action at the player's feet. */
    private static void near(Call c, String action, Object... kv) {
        Object[] all = Arrays.copyOf(kv, kv.length + 6);
        BlockPos p = c.feet();
        System.arraycopy(new Object[] { "x", p.x(), "y", p.y(), "z", p.z() }, 0, all, kv.length, 6);
        c.act(action, all);
    }

    private static void surface(Call c, String action) {
        int r = c.integer(0, 10), h = c.integer(1, 16);
        c.act(action, "area", c.around(r, h, h, r), "coarse", c.flag('f'));
    }

    // ----------------------------------------------------------- navigation

    private void navigation() {
        add("up", "<distance>", c -> c.act("navigate", "to", "up", "distance", c.integer(0, 1)), "/up");
        add("ascend", "[levels]", c -> c.act("navigate", "to", "ascend", "distance", c.integer(0, 1)), "asc", "/ascend");
        add("descend", "[levels]", c -> c.act("navigate", "to", "descend", "distance", c.integer(0, 1)), "desc", "/descend");
        add("ceil", "[clearance]", c -> c.act("navigate", "to", "ceil", "clearance", c.integer(0, 0)), "/ceil");
        add("thru", "", c -> c.act("navigate", "to", "thru"), "/thru");
        add("jumpto", "", c -> c.act("navigate", "to", "jumpto"), "j", "/jumpto", "/j");
        add("unstuck", "", c -> c.act("navigate", "to", "unstuck"), "!", "/unstuck");
    }

    // -------------------------------------------------- regen and snapshots

    private void restoring() {
        add("/regen", "[-b] [seed]", c -> c.act("regen", "biomes", c.flag('b'), "seed", c.arg(0, "")));
        add("delchunks", "[-b]", c -> c.act("regen", "biomes", c.flag('b'), "chunks", true), "/delchunks");
        add("/restore", "[-b] [-e] [snapshot]", c -> {
            String name = c.rest(0, " ");
            if (name.isEmpty()) {
                c.act("snapshot_restore", "biomes", c.flag('b'), "entities", c.flag('e'));
            } else {
                c.act("snapshot_restore", "biomes", c.flag('b'), "entities", c.flag('e'), "name", name);
            }
        });
        add("snapshot", "<list|create|use|before|after|sel|delete> [-w] [name]", c -> {
            switch (c.need(0, "list|create|use|before|after|sel|delete").toLowerCase(Locale.ROOT)) {
                case "list" -> c.act("snapshot_list", "filter", c.arg(1, ""));
                // Without a selection there is nothing to choose from but the whole world.
                case "create", "save" -> c.act("snapshot_create", "name", c.rest(1, " "), "whole", c.flag('w') || c.session.selection() == null);
                case "use" -> c.act("snapshot_use", "name", need(c.rest(1, " "), "name"));
                case "before" -> c.act("snapshot_use", "before", need(c.rest(1, "_"), "date"));
                case "after" -> c.act("snapshot_use", "after", need(c.rest(1, "_"), "date"));
                case "sel" -> c.act("snapshot_restore");
                case "delete" -> c.act("snapshot_delete", "name", need(c.rest(1, " "), "name"));
                default -> throw new IllegalArgumentException(Tr.t("command.value_required", "list|create|use|before|after|sel|delete"));
            }
        }, "snap", "/snapshot", "/snap");
    }

    // ---------------------------------------------------------------- tools

    private void tool(Call c, String kind, Object... kv) {
        Map<String, String> a = new LinkedHashMap<>();
        a.put("kind", kind);
        for (int i = 0; i < kv.length; i += 2) {
            a.put((String) kv[i], String.valueOf(kv[i + 1]));
        }
        checkPattern(c, a);
        c.session.brushes().put(held(c), new ItemBrush("tool", a));
        c.ok(Tr.t("command.tool_set", kind, held(c).getKey().getKey()));
    }

    private void special(Call c, String action, int range, Map<String, String> args) {
        ItemBrush b = new ItemBrush(action, args);
        b.setRange(range);
        c.session.brushes().put(held(c), b);
        c.ok(Tr.t("command.tool_set", action.replace("@", ""), held(c).getKey().getKey()));
    }

    private void tools() {
        add("tool", "<tree|deltree|repl|cycler|floodfill|stacker|lrbuild|farwand|selwand|navwand|info|feature|structure|brush|none> [value] [value]", c -> {
            String kind = c.need(0, "tree|deltree|repl|…").toLowerCase(Locale.ROOT);
            switch (kind) {
                case "none", "unbind" -> {
                    c.session.brushes().remove(held(c));
                    c.ok(Tr.t("command.brush_removed"));
                }
                case "tree" -> tool(c, "tree", "type", c.arg(1, "tree"));
                case "deltree" -> tool(c, "deltree", "floating", true);
                case "repl" -> tool(c, "repl", "pattern", c.need(1, "pattern"));
                case "cycler" -> tool(c, "cycler");
                case "floodfill", "flood" -> tool(c, "floodfill", "pattern", c.need(1, "pattern"), "range", c.integer(2, 5));
                case "stacker" -> tool(c, "stacker", "range", c.integer(1, 10), "mask", c.arg(2, ""));
                case "lrbuild" -> {
                    tool(c, "build", "secondary", c.need(1, "pattern"), "pattern", c.need(2, "pattern"));
                    c.session.brushes().get(held(c)).setRange(300);
                }
                case "farwand" -> special(c, "@wand", 300, new LinkedHashMap<>());
                case "selwand" -> special(c, "@wand", 6, new LinkedHashMap<>());
                case "navwand" -> special(c, "@nav", 300, new LinkedHashMap<>());
                case "info" -> special(c, "target_info", 300, new LinkedHashMap<>());
                case "feature", "featureplacer" -> special(c, "feature_place", 300, new LinkedHashMap<>(Map.of("id", c.need(1, "feature"))));
                case "structure", "structureplacer" -> special(c, "structure_place", 300, new LinkedHashMap<>(Map.of("id", c.need(1, "structure"))));
                case "brush" -> {
                    c.args.removeFirst();
                    bind(c);
                }
                default -> throw new IllegalArgumentException(Tr.t("tool.unknown_tool", kind));
            }
        }, "/tool");
        add("none", "", c -> {
            c.session.brushes().remove(held(c));
            c.ok(Tr.t("command.brush_removed"));
        });
        add("/", "", c -> pickaxe(c, c.session.superPickaxe() == null ? Map.of("mode", "single") : null), ",");
        add("superpickaxe", "<single|area|recursive|off> [range]", c -> {
            String mode = c.need(0, "single|area|recursive|off").toLowerCase(Locale.ROOT);
            pickaxe(c, mode.equals("off") ? null : Map.of("mode", mode.startsWith("recur") ? "recursive" : mode,
                    "range", Integer.toString(Math.clamp(c.integer(1, 3), 0, 16))));
        }, "sp", "pickaxe", "/superpickaxe", "/sp");
        add("tracemask", "[mask]", c -> {
            String m = c.rest(0, "&");
            check(c, m);
            brush(c).args().put("tracemask", m);
            c.ok(m.isEmpty() ? Tr.t("command.brush_mask_cleared") : Tr.t("command.trace_mask", m));
        }, "/tracemask");
        add("toggleeditwand", "", c -> {
            c.session.setWandOff(!c.session.wandOff());
            c.ok(c.session.wandOff() ? Tr.t("command.wand_off") : Tr.t("command.wand_on"));
        }, "/toggleeditwand");
    }

    private void pickaxe(Call c, Map<String, String> args) {
        Map<String, String> a = args == null ? null : new LinkedHashMap<>(args);
        if (a != null) {
            a.put("kind", "pick");
        }
        c.session.setSuperPickaxe(a);
        c.ok(a == null ? Tr.t("command.super_pickaxe_off") : Tr.t("command.super_pickaxe_on", a.get("mode")));
    }

    private Ctx quiet(Player p, PlayerSession s) {
        return new Ctx(p, s, ActionArgs.create(), (ok, m, n) -> {
        }, editor);
    }

    private void check(Call c, String mask) {
        editor.mask(quiet(c.player, c.session), mask);
    }

    /** Tells about a typing mistake when the brush is made, not at the first click. */
    private void checkPattern(Call c, Map<String, String> a) {
        for (String k : new String[] { "pattern", "secondary" }) {
            // A clipboard or held block is only known when it is used.
            if (a.containsKey(k) && !a.get(k).matches(".*(#clip|#copy|hand|pos1).*")) {
                editor.fill(quiet(c.player, c.session), a.get(k));
            }
        }
    }

    // ----------------------------------------------------------- information

    private void information() {
        add("/calculate", "<expression>", c -> c.act("calculate", "expression", need(c.rest(0, " "), "expression")), "/calc", "/eval", "/solve");
        add("biomelist", "", c -> c.act("biome_list"), "biomels", "/biomelist");
        add("biomeinfo", "[-p] [-t]", c -> {
            if (c.flag('t')) {
                BlockPos p = looked(c.player, 300);
                c.act("biome_info", "x", p.x(), "y", p.y(), "z", p.z());
            } else {
                c.act("biome_info", "here", c.flag('p') || c.session.selection() == null);
            }
        }, "/biomeinfo");
        add("chunkinfo", "", c -> c.act("chunk_info"), "/chunkinfo");
        add("listchunks", "", c -> c.act("chunk_info", "list", true), "/listchunks");
        add("searchitem", "<text>", c -> c.act("search_item", "query", need(c.rest(0, "_"), "text")), "/search", "/l", "/searchitem");
        add("/limit", "[blocks]", c -> c.act("edit_limit", "max", c.number(0, -1)));
        add("/update", "", c -> c.act("trigger_updates"));
        add("toggleplace", "", c -> {
            c.session.setPlaceAtPos1(!c.session.placeAtPos1());
            c.ok(c.session.placeAtPos1() ? Tr.t("command.place_at_pos1") : Tr.t("command.place_at_player"));
        }, "/toggleplace");
        add("/placement", "<player|pos1>", c -> {
            c.session.setPlaceAtPos1(c.need(0, "player|pos1").equalsIgnoreCase("pos1"));
            c.ok(c.session.placeAtPos1() ? Tr.t("command.place_at_pos1") : Tr.t("command.place_at_player"));
        });
        add("/drawsel", "", c -> {
            c.session.setDrawSelection(!c.session.drawSelection());
            c.ok(c.session.drawSelection() ? Tr.t("command.drawing_selection") : Tr.t("command.not_drawing_selection"));
        });
        add("/help", "[text]", c -> {
            String q = c.arg(0, "");
            List<String> found = new ArrayList<>();
            commands.forEach((name, e) -> {
                if (name.contains(q) || aliases.get(name).stream().anyMatch(a -> a.equals(q))) {
                    found.add("/" + name + (q.isEmpty() ? "" : " " + e.usage()));
                }
            });
            c.ok(Tr.t("command.commands", found.size()) + "\n" + String.join(q.isEmpty() ? "  " : "\n", found));
        });
    }

    /** Edges of the selection as particles, for players without the mod ({@code //drawsel}). */
    private void draw() {
        for (Player p : editor.plugin().getServer().getOnlinePlayers()) {
            PlayerSession s = sessions.getIfPresent(p.getUniqueId());
            if (s == null || !s.drawSelection() || s.selection() == null) {
                continue;
            }
            Box b = s.selection().bounds();
            double[] lo = { b.min().x(), b.min().y(), b.min().z() }, hi = { b.max().x() + 1, b.max().y() + 1, b.max().z() + 1 };
            Location eye = p.getEyeLocation();
            for (int axis = 0; axis < 3; axis++) {
                double step = Math.max(1, (hi[axis] - lo[axis]) / 64);
                for (int corner = 0; corner < 4; corner++) {
                    for (double v = lo[axis]; v <= hi[axis]; v += step) {
                        double[] at = new double[3];
                        at[axis] = v;
                        at[(axis + 1) % 3] = (corner & 1) == 0 ? lo[(axis + 1) % 3] : hi[(axis + 1) % 3];
                        at[(axis + 2) % 3] = (corner & 2) == 0 ? lo[(axis + 2) % 3] : hi[(axis + 2) % 3];
                        if (eye.distanceSquared(new Location(p.getWorld(), at[0], at[1], at[2])) < 64 * 64) {
                            p.spawnParticle(org.bukkit.Particle.FLAME, at[0], at[1], at[2], 1, 0, 0, 0, 0);
                        }
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------- brushes

    private void brushes() {
        add("brush", "<sphere|cylinder|set|smooth|clipboard|gravity|extinguish|butcher|forest|deform|snow|paint|splatter|raise|lower|biome|erode|dilate|morph|snowsmooth|heightmap|feature|regen|restore|none> "
                + "[pattern] [radius] [value]", this::bind, "br", "/brush", "/br");
        add("mask", "[mask]", c -> {
            String m = c.rest(0, "&");
            check(c, m);
            brush(c).args().put("mask", m);
            c.ok(m.isEmpty() ? Tr.t("command.brush_mask_cleared") : Tr.t("command.brush_mask", m));
        }, "/mask");
        add("material", "<pattern>", c -> {
            checkPattern(c, Map.of("pattern", c.need(0, "pattern")));
            brush(c).args().put("pattern", c.need(0, "pattern"));
            c.ok(Tr.t("command.brush_block", c.need(0, "pattern")));
        }, "mat", "/material");
        add("size", "<radius>", c -> {
            c.need(0, "radius");
            double r = Math.clamp(c.number(0, 3), 0, editor.settings().maxBrushRadius());
            brush(c).args().put("radius", r == Math.rint(r) ? Integer.toString((int) r) : Double.toString(r));
            c.ok(Tr.t("command.brush_size", r));
        });
        add("range", "<distance>", c -> {
            brush(c).setRange(Math.clamp(c.integer(0, 200), 1, 512));
            c.ok(Tr.t("command.brush_range", brush(c).range()));
        });
    }

    private static Material held(Call c) {
        Material m = c.player.getInventory().getItemInMainHand().getType();
        if (m.isAir() || m.isBlock()) {
            throw new IllegalStateException(Tr.t("command.hold_an_item_that_is_not"));
        }
        return m;
    }

    private static ItemBrush brush(Call c) {
        ItemBrush b = c.session.brushes().get(held(c));
        if (b == null) {
            throw new IllegalStateException(Tr.t("command.this_item_has_no_brush_brush"));
        }
        return b;
    }

    private void bind(Call c) {
        Material item = held(c);
        String kind = c.need(0, "sphere|cylinder|…").toLowerCase(Locale.ROOT);
        Map<String, String> a = new LinkedHashMap<>();
        String action;
        a.put("brush_shape", "sphere");
        switch (kind) {
            case "none", "unbind" -> {
                c.session.brushes().remove(item);
                c.ok(Tr.t("command.brush_removed"));
                return;
            }
            case "sphere", "s" -> {
                action = c.flag('h') ? "outline" : "set";
                a.put("pattern", c.need(1, "pattern"));
                a.put("radius", c.arg(2, "2"));
            }
            case "cylinder", "cyl", "c" -> {
                action = "cylinder";
                a.put("pattern", c.need(1, "pattern"));
                a.put("radius", c.arg(2, "2"));
                a.put("height", c.arg(3, "1"));
                a.put("hollow", Boolean.toString(c.flag('h')));
            }
            case "set" -> {
                action = "set";
                a.put("pattern", c.need(1, "pattern"));
                a.put("radius", c.arg(2, "2"));
                a.put("brush_shape", c.arg(3, "cube"));
            }
            case "paint" -> {
                action = "paint";
                a.put("pattern", c.need(1, "pattern"));
                a.put("radius", c.arg(2, "3"));
                a.put("strength", Double.toString(c.number(3, 100) / 100));
            }
            case "splatter" -> {
                action = "noise_paint";
                a.put("pattern", c.need(1, "pattern"));
                a.put("radius", c.arg(2, "4"));
                a.put("threshold", "0.5");
                a.put("scale", c.arg(3, "3"));
            }
            case "smooth" -> {
                action = "height_smooth";
                a.put("radius", c.arg(1, "2"));
                a.put("passes", c.arg(2, "4"));
                a.put("brush_shape", "cylinder");
            }
            case "raise", "lower" -> {
                action = "height_" + kind;
                a.put("radius", c.arg(1, "5"));
                a.put("amount", c.arg(2, "1"));
                a.put("falloff", "0.7");
                a.put("brush_shape", "cylinder");
            }
            case "gravity", "grav" -> {
                action = "gravity";
                a.put("radius", c.arg(1, "5"));
                a.put("brush_shape", "cylinder");
            }
            case "extinguish", "ex" -> {
                action = "replace";
                a.put("from", "fire,soul_fire");
                a.put("to", "minecraft:air");
                a.put("radius", c.arg(1, "5"));
            }
            case "butcher", "kill" -> {
                action = "butcher";
                a.put("radius", c.arg(1, "5"));
                a.put("friendly", Boolean.toString(c.flag('f')));
                a.put("animals", Boolean.toString(c.flag('a')));
                a.put("pets", Boolean.toString(c.flag('p')));
            }
            case "forest" -> {
                action = "forest";
                a.put("type", c.arg(1, "tree"));
                a.put("radius", c.arg(2, "5"));
                a.put("density", c.arg(3, "5"));
            }
            case "deform" -> {
                action = "deform";
                a.put("radius", c.need(1, "radius"));
                a.put("expression", need(c.rest(2, " "), "expression"));
                a.put("space", space(c));
            }
            case "snow" -> {
                action = "snow";
                a.put("radius", c.arg(1, "5"));
            }
            case "biome" -> {
                action = "set_biome";
                a.put("biome", c.need(1, "biome"));
                a.put("radius", c.arg(2, "5"));
            }
            case "erode", "dilate", "morph" -> {
                action = "morph";
                a.put("radius", c.arg(1, "5"));
                boolean all = kind.equals("morph");
                a.put("erode_faces", c.arg(2, "3"));
                a.put("erode", all ? c.arg(3, "1") : kind.equals("erode") ? c.arg(3, "1") : "0");
                a.put("dilate_faces", all ? c.arg(4, "3") : c.arg(2, "3"));
                a.put("dilate", all ? c.arg(5, "1") : kind.equals("dilate") ? c.arg(3, "1") : "0");
            }
            case "snowsmooth" -> {
                action = "snow_smooth";
                a.put("radius", c.arg(1, "3"));
                a.put("passes", c.arg(2, "1"));
                a.put("brush_shape", "cylinder");
            }
            case "heightmap", "image" -> {
                action = "heightmap_image";
                a.put("image", c.need(1, "image"));
                a.put("radius", c.arg(2, "5"));
                a.put("scale", c.arg(3, "5"));
                a.put("mode", "add");
                a.put("brush_shape", "cylinder");
            }
            case "feature" -> {
                action = "feature_place";
                a.put("id", c.need(1, "feature"));
            }
            case "regen" -> {
                action = "regen";
                a.put("radius", c.arg(1, "5"));
            }
            case "restore" -> {
                action = "snapshot_restore";
                a.put("radius", c.arg(1, "5"));
                if (c.args.size() > 2) {
                    a.put("name", c.rest(2, " "));
                }
            }
            case "clipboard", "copy" -> {
                action = "paste";
                a.put("air", Boolean.toString(!c.flag('a')));
                a.put("entities", Boolean.toString(c.flag('e')));
                a.put("centred", Boolean.toString(!c.flag('o')));
            }
            default -> throw new IllegalArgumentException(Tr.t("command.unknown_brush", kind));
        }
        checkPattern(c, a);
        c.session.brushes().put(item, new ItemBrush(action, a));
        c.ok(Tr.t("command.brush_set", kind, item.getKey().getKey()));
    }

    /** Requests a fast clicker can pile up before further clicks are dropped. */
    private static final int MAX_WAITING = 16;

    /** The first block on the line of sight that passes the brush's trace mask. */
    private Block trace(Player p, PlayerSession s, int range, String mask) {
        Editor.BoundMask m = editor.mask(quiet(p, s), mask);
        var line = new org.bukkit.util.BlockIterator(p.getEyeLocation(), 0, Math.min(range, 512));
        while (line.hasNext()) {
            Block b = line.next();
            if (m.test(b.getX(), b.getY(), b.getZ())) {
                return b;
            }
        }
        return null;
    }

    private void use(Player p, PlayerSession s, ItemBrush b, boolean left) {
        if (b.action().equals("@nav")) {
            navigate(p, s, left);
            return;
        }
        String traced = b.args().getOrDefault("tracemask", "");
        RayTraceResult hit = p.rayTraceBlocks(b.range(), FluidCollisionMode.NEVER);
        Block at = !traced.isEmpty() ? trace(p, s, b.range(), traced) : hit == null ? null : hit.getHitBlock();
        if (at == null || s.waiting() >= MAX_WAITING) {
            return;
        }
        if (b.action().equals("@wand")) {
            wand(p, s, left, at);
            return;
        }
        ActionArgs a = new ActionArgs(new LinkedHashMap<>(b.args()));
        BlockPos pos = new BlockPos(at.getX(), at.getY(), at.getZ());
        if (b.action().equals("paste")) {
            if (s.clipboard() == null) {
                LinkBuilderCommand.reply(p, false, Tr.t("command.the_clipboard_is_empty"));
                return;
            }
            if (a.bool("centred", true)) {
                Box box = s.clipboard().placedBox(BlockPos.ZERO);
                pos = pos.subtract(new BlockPos((box.min().x() + box.max().x()) / 2, box.min().y() - 1, (box.min().z() + box.max().z()) / 2));
            }
            a.pos(pos);
        } else {
            a.pos(pos).put("bx", pos.x()).put("by", pos.y()).put("bz", pos.z());
            a.put("rx", a.string("radius", "3"));
            a.put("left", left);
            if (hit != null && hit.getHitBlockFace() != null) {
                a.put("face", hit.getHitBlockFace().name().toLowerCase(Locale.ROOT));
            }
        }
        Ctx ctx = new Ctx(p, s, a, (ok, m, n) -> {
            // What a tool answers is its result; a brush is seen.
            if (!ok || b.action().equals("target_info") || b.args().getOrDefault("kind", "").equals("cycler")) {
                LinkBuilderCommand.reply(p, ok, m);
            }
        }, editor);
        s.enqueue(() -> !editor.runner().isBusy(p.getUniqueId()), () -> registry.dispatch(ctx, b.action()));
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getHand() != EquipmentSlot.HAND || e.getItem() == null || !p.hasPermission("linkbuilder.use")) {
            return;
        }
        Material item = e.getItem().getType();
        boolean left = e.getAction().isLeftClick(), block = e.getClickedBlock() != null;
        PlayerSession s = sessions.get(p);
        ItemBrush b = s.brushes().get(item);
        if (b != null && (!left || b.action().equals("tool") || b.action().startsWith("@"))) {
            stop(e);
            use(p, s, b, left);
        } else if (left && block && s.superPickaxe() != null && org.bukkit.Tag.ITEMS_PICKAXES.isTagged(item)) {
            stop(e);
            Block at = e.getClickedBlock();
            ActionArgs a = new ActionArgs(new LinkedHashMap<>(s.superPickaxe()));
            a.pos(new BlockPos(at.getX(), at.getY(), at.getZ()));
            dispatch(p, s, a, "tool");
        } else if (item == editor.settings().wand() && block && !s.wandOff()) {
            if (!editor.worldAllowed(p.getWorld())) {
                return;
            }
            stop(e);
            wand(p, s, left, e.getClickedBlock());
        } else if (item == editor.settings().navigationWand() && e.getAction() != Action.PHYSICAL) {
            stop(e);
            navigate(p, s, left);
        }
    }

    private void dispatch(Player p, PlayerSession s, ActionArgs a, String action) {
        Ctx ctx = new Ctx(p, s, a, (ok, m, n) -> {
            if (!ok) {
                LinkBuilderCommand.reply(p, false, m);
            }
        }, editor);
        s.enqueue(() -> !editor.runner().isBusy(p.getUniqueId()), () -> registry.dispatch(ctx, action));
    }

    private void wand(Player p, PlayerSession s, boolean left, Block at) {
        BlockPos pos = new BlockPos(at.getX(), at.getY(), at.getZ());
        s.enqueue(() -> true, () -> {
            Call c = new Call(p, new String[0], false);
            if (s.selectionType().equals("cuboid")) {
                corner(c, left, pos);
            } else {
                c.act("select_point", "first", left, "x", pos.x(), "y", pos.y(), "z", pos.z());
            }
        });
    }

    /** Left click: onto the block looked at; right click: through the wall. */
    private void navigate(Player p, PlayerSession s, boolean left) {
        dispatch(p, s, ActionArgs.create().put("to", left ? "jumpto" : "thru"), "navigate");
    }

    private static void stop(PlayerInteractEvent e) {
        e.setUseInteractedBlock(Event.Result.DENY);
        e.setUseItemInHand(Event.Result.DENY);
        e.setCancelled(true);
    }
}
