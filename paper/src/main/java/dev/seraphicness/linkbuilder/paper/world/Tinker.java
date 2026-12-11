package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * What a right click with the empty hand turns a block into: the part aimed at decides, so full
 * blocks become stairs, stairs slabs, and fences and walls connect where they are clicked.
 * Works on state texts, so CraftEngine blocks with the same property names behave the same.
 */
public final class Tinker {

    private static final Map<String, String> SWAP = Map.ofEntries(
            Map.entry("minecraft:carved_pumpkin", "minecraft:jack_o_lantern"), Map.entry("minecraft:jack_o_lantern", "minecraft:carved_pumpkin"),
            Map.entry("minecraft:sand", "minecraft:suspicious_sand"), Map.entry("minecraft:suspicious_sand", "minecraft:sand"),
            Map.entry("minecraft:gravel", "minecraft:suspicious_gravel"), Map.entry("minecraft:suspicious_gravel", "minecraft:gravel"),
            Map.entry("minecraft:grass_block", "minecraft:dirt_path"), Map.entry("minecraft:dirt_path", "minecraft:grass_block"),
            Map.entry("minecraft:azalea", "minecraft:flowering_azalea"), Map.entry("minecraft:flowering_azalea", "minecraft:azalea"),
            Map.entry("minecraft:small_amethyst_bud", "minecraft:medium_amethyst_bud"), Map.entry("minecraft:medium_amethyst_bud", "minecraft:large_amethyst_bud"),
            Map.entry("minecraft:large_amethyst_bud", "minecraft:amethyst_cluster"), Map.entry("minecraft:amethyst_cluster", "minecraft:small_amethyst_bud"));

    private static final List<String> TOGGLES = List.of("extended", "lit", "eye", "has_book", "berries", "hanging", "powered", "honey_level", "bites", "eggs", "layers",
            "moisture", "leaves", "age", "level", "in_wall", "bottom", "open");
    private static final List<String> TURNS = List.of("facing", "rotation", "axis", "shape", "orientation");
    private static final List<String> AROUND = List.of("north", "east", "south", "west");

    private Tinker() {
    }

    /**
     * @param hx where the block was hit, 0–1 in each direction
     * @return {@code null} if there is nothing to change
     */
    public static BlockData next(BlockCodec codec, BlockData now, Direction face, double hx, double hy, double hz, Material held) {
        BlockStateString s = BlockStateString.parse(codec.encode(now));
        String id = s.id();
        Map<String, String> p = s.properties();
        if (held == Material.MOSS_BLOCK || held == Material.SHEARS) {
            return moss(codec, s, held == Material.MOSS_BLOCK);
        }
        if (!held.isAir()) {
            return null;
        }
        double dx = hx - 0.5, dy = hy - 0.5, dz = hz - 0.5;
        String side = Math.abs(dx) > Math.abs(dz) ? dx > 0 ? "east" : "west" : dz > 0 ? "south" : "north";
        if (p.containsKey("north") && p.containsKey("east")) {
            return connect(codec, s, side, dx, dy, dz);
        }
        if (id.endsWith("_slab") && p.containsKey("type")) {
            return set(codec, s, "type", p.get("type").equals("double") ? dy > 0 ? "bottom" : "top" : "double");
        }
        if (id.endsWith("_stairs") && p.containsKey("half")) {
            // On the step: a full block again; anywhere else: the slab that is left without the step.
            boolean step = p.get("half").equals("bottom") ? face == Direction.UP && hy < 0.6 : face == Direction.DOWN && hy > 0.4;
            String base = id.substring(0, id.length() - "_stairs".length());
            BlockData to = first(codec, step ? List.of(base + "_planks", base + "_block", base + "s", base) : List.of(base + "_slab[type=" + p.get("half") + "]"));
            return to != null ? to : cycle(codec, s, "facing", AROUND);
        }
        if (p.containsKey("has_bottle_0")) {
            int n = 1;
            for (int i = 0; i < 3; i++) {
                n += p.get("has_bottle_" + i).equals("true") ? 1 << i : 0;
            }
            for (int i = 0; i < 3; i++) {
                s = s.with("has_bottle_" + i, Boolean.toString((n >> i & 1) == 1));
            }
            return first(codec, List.of(s.toString()));
        }
        boolean rim = Math.max(face.dx != 0 ? Math.abs(dy) : Math.abs(dx), face.dz != 0 ? Math.abs(dy) : Math.abs(dz)) > 0.28;
        if (id.endsWith("bamboo_block") && !rim) {
            String to = id.contains("stripped_") ? id.replace("stripped_", "") : id.replace("minecraft:", "minecraft:stripped_");
            return first(codec, List.of(new BlockStateString(to, p).toString()));
        }
        if (SWAP.containsKey(id) && (!rim || p.keySet().stream().noneMatch(TURNS::contains))) {
            BlockData d = first(codec, List.of(SWAP.get(id)));
            return d == null ? null : HeldBlock.inherit(codec, d, now);
        }
        // The rim turns a block, its middle switches it; with only one of the two, either does.
        for (List<String> names : rim ? List.of(TURNS, TOGGLES) : List.of(TOGGLES, TURNS)) {
            for (String n : names) {
                BlockData d = p.containsKey(n) ? cycle(codec, s, n, values(n, p.get(n))) : null;
                if (d != null) {
                    return d;
                }
            }
        }
        String facing = AROUND.contains(face.id()) ? opposite(face.id()) : opposite(side);
        for (String base : List.of(id, id.replaceAll("_(planks|block)$", ""), id.replaceAll("s$", ""))) {
            BlockData d = first(codec, List.of(base + "_stairs[facing=" + facing + ",half=" + (hy > 0.5 ? "bottom" : "top") + "]"));
            if (d != null) {
                return d;
            }
        }
        for (Map.Entry<String, String> e : p.entrySet()) {
            BlockData d = e.getKey().equals("waterlogged") ? null : cycle(codec, s, e.getKey(), values(e.getKey(), e.getValue()));
            if (d != null) {
                return d;
            }
        }
        return null;
    }

    /** Walls, fences, panes, vines, chorus plants and mushroom blocks: the side clicked. */
    private static BlockData connect(BlockCodec codec, BlockStateString s, String side, double dx, double dy, double dz) {
        Map<String, String> p = s.properties();
        if (List.of("none", "low", "tall").contains(p.get("north")) && p.containsKey("up")) {
            return Math.max(Math.abs(dx), Math.abs(dz)) <= 0.26 ? set(codec, s, "up", p.get("up").equals("true") ? "false" : "true")
                    : cycle(codec, s, side, List.of("none", "low", "tall"));
        }
        if (p.containsKey("up") && Math.abs(dy) > Math.max(Math.abs(dx), Math.abs(dz))) {
            side = dy > 0 || !p.containsKey("down") ? "up" : "down";
        }
        return cycle(codec, s, side, List.of("false", "true", "side", "up", "none"));
    }

    private static String opposite(String side) {
        return AROUND.get((AROUND.indexOf(side) + 2) % 4);
    }

    private static BlockData moss(BlockCodec codec, BlockStateString s, boolean add) {
        if (add == s.id().contains("mossy_")) {
            return null;
        }
        String to = add ? s.id().replace("minecraft:", "minecraft:mossy_") : s.id().replace("mossy_", "");
        return first(codec, List.of(new BlockStateString(to, s.properties()).toString()));
    }

    private static BlockData first(BlockCodec codec, List<String> states) {
        for (String t : states) {
            try {
                return codec.decode(t);
            } catch (IllegalArgumentException none) {
                // next
            }
        }
        return null;
    }

    private static BlockData set(BlockCodec codec, BlockStateString s, String key, String value) {
        return first(codec, List.of(s.with(key, value).toString()));
    }

    private static List<String> values(String name, String now) {
        if (now.equals("true") || now.equals("false")) {
            return List.of("false", "true");
        }
        if (now.matches("\\d+")) {
            return IntStream.range(0, 26).mapToObj(Integer::toString).toList();
        }
        return switch (name) {
            case "axis" -> List.of("y", "x", "z");
            case "leaves" -> List.of("none", "small", "large");
            case "orientation" -> List.of("north_up", "east_up", "south_up", "west_up", "up_north", "up_east", "up_south", "up_west", "down_north", "down_east",
                    "down_south", "down_west");
            case "shape" -> List.of("north_south", "east_west", "ascending_east", "ascending_west", "ascending_north", "ascending_south", "south_east",
                    "south_west", "north_west", "north_east");
            default -> List.of("north", "east", "south", "west", "up", "down");
        };
    }

    private static BlockData cycle(BlockCodec codec, BlockStateString s, String key, List<String> values) {
        int at = values.indexOf(s.properties().get(key));
        for (int i = 1; i < values.size(); i++) {
            String v = values.get(Math.floorMod(at + i, values.size()));
            BlockData d = set(codec, s, key, v);
            // CraftEngine states ignore values they do not know: only a state that really has it counts.
            if (d != null && v.equals(BlockStateString.parse(codec.encode(d)).properties().get(key))) {
                return d;
            }
        }
        return null;
    }
}
