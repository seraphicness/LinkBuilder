package dev.seraphicness.linkbuilder.common.state;

import dev.seraphicness.linkbuilder.common.math.Transform;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Rotates and mirrors block-state properties by name.
 *
 * <p>Vanilla blocks are rotated on the server by Bukkit's {@code BlockData.rotate/mirror},
 * which knows every vanilla block. CraftEngine blocks have no such hook, but their
 * properties follow the vanilla vocabulary ({@code facing}, {@code axis}, {@code rotation},
 * side booleans, stair {@code shape}, door {@code hinge}…), so mapping those names keeps a
 * rotated CraftEngine build looking right.
 */
public final class StateTransformer {

    private static final String[] HORIZONTAL = { "north", "east", "south", "west" };
    private static final Set<String> RAIL_SHAPES = Set.of(
            "north_south", "east_west", "ascending_east", "ascending_west", "ascending_north",
            "ascending_south", "south_east", "south_west", "north_west", "north_east");

    private StateTransformer() {
    }

    /** Maps a direction name through the transform; non-horizontal names pass through. */
    public static String direction(String dir, Transform t) {
        String d = dir;
        if (t.mirrorX()) {
            d = switch (d) {
                case "east" -> "west";
                case "west" -> "east";
                default -> d;
            };
        }
        if (t.mirrorZ()) {
            d = switch (d) {
                case "north" -> "south";
                case "south" -> "north";
                default -> d;
            };
        }
        for (int i = 0; i < 4; i++) {
            if (HORIZONTAL[i].equals(d)) {
                return HORIZONTAL[(i + t.quarterTurns()) & 3];
            }
        }
        return d;
    }

    /** True when the transform reverses handedness (exactly one mirror). */
    private static boolean flipsHandedness(Transform t) {
        return t.mirrorX() ^ t.mirrorZ();
    }

    public static BlockStateString apply(BlockStateString state, Transform t) {
        if (t.isIdentity() || state.properties().isEmpty()) {
            return state;
        }
        Map<String, String> in = state.properties();
        Map<String, String> out = new LinkedHashMap<>(in);

        for (Map.Entry<String, String> e : in.entrySet()) {
            String key = e.getKey();
            String value = e.getValue();
            switch (key) {
                case "facing", "horizontal_facing", "hopper_facing", "vertical_direction" ->
                        out.put(key, direction(value, t));
                case "axis", "horizontal_axis" -> {
                    if ((t.quarterTurns() & 1) == 1) {
                        out.put(key, switch (value) {
                            case "x" -> "z";
                            case "z" -> "x";
                            default -> value;
                        });
                    }
                }
                case "rotation" -> {
                    try {
                        int r = Integer.parseInt(value);
                        if (t.mirrorX()) {
                            r = 16 - r;
                        }
                        if (t.mirrorZ()) {
                            r = 8 - r;
                        }
                        r += 4 * t.quarterTurns();
                        out.put(key, Integer.toString(Math.floorMod(r, 16)));
                    } catch (NumberFormatException ignored) {
                        // Not a 16-step rotation; leave it.
                    }
                }
                case "shape" -> out.put(key, shape(value, t));
                case "hinge", "type", "chest_type" -> {
                    if (flipsHandedness(t)) {
                        out.put(key, switch (value) {
                            case "left" -> "right";
                            case "right" -> "left";
                            default -> value;
                        });
                    }
                }
                case "orientation" -> out.put(key, mapTokens(value, t));
                default -> {
                }
            }
        }
        // Side-connection properties (fences, walls, panes, vines, redstone, mushroom blocks…)
        // move to the side they now face.
        for (String side : HORIZONTAL) {
            if (in.containsKey(side)) {
                out.put(direction(side, t), in.get(side));
            }
        }
        return state.withProperties(out);
    }

    private static String shape(String value, Transform t) {
        // Stairs: handedness of the corner swaps under a mirror.
        switch (value) {
            case "inner_left", "inner_right", "outer_left", "outer_right", "straight" -> {
                if (!flipsHandedness(t)) {
                    return value;
                }
                return switch (value) {
                    case "inner_left" -> "inner_right";
                    case "inner_right" -> "inner_left";
                    case "outer_left" -> "outer_right";
                    case "outer_right" -> "outer_left";
                    default -> value;
                };
            }
            default -> {
                String mapped = mapTokens(value, t);
                if (RAIL_SHAPES.contains(mapped)) {
                    return mapped;
                }
                String[] parts = mapped.split("_");
                if (parts.length == 2) {
                    String swapped = parts[1] + "_" + parts[0];
                    if (RAIL_SHAPES.contains(swapped)) {
                        return swapped;
                    }
                }
                return RAIL_SHAPES.contains(value) ? mapped : value;
            }
        }
    }

    private static String mapTokens(String value, Transform t) {
        String[] parts = value.split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append('_');
            }
            sb.append(direction(parts[i], t));
        }
        return sb.toString();
    }
}
