package dev.seraphicness.linkbuilder.common.state;

import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.math.Rotation3;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Turns block-state properties about any axis: logs lie down, pistons look up, stairs change side
 * or half, buttons move from wall to floor. Vanilla has no such operation, so this works on
 * property names; CraftEngine blocks use the same ones.
 *
 * <p>Blocks that cannot take the new orientation (a door cannot lie down, a furnace cannot look up)
 * produce a state that does not exist; the caller then keeps the original.
 */
public final class StateTurner {

    private StateTurner() {
    }

    private static Direction dir(String name) {
        for (Direction d : Direction.values()) {
            if (d.id().equals(name)) {
                return d;
            }
        }
        return null;
    }

    private static boolean vertical(Direction d) {
        return d.dy != 0;
    }

    private static Direction half(String v) {
        return v.equals("top") || v.equals("upper") ? Direction.UP : Direction.DOWN;
    }

    /** @param r an exact rotation */
    public static BlockStateString apply(BlockStateString state, Rotation3 r) {
        Map<String, String> in = state.properties(), out = new LinkedHashMap<>(in);
        if (in.isEmpty()) {
            return state;
        }
        Direction facing = dir(in.getOrDefault("facing", ""));
        String half = in.get("half"), face = in.get("face");
        Direction upTo = r.apply(Direction.UP);

        if (in.containsKey("axis")) {
            Direction a = switch (in.get("axis")) {
                case "x" -> Direction.EAST;
                case "z" -> Direction.SOUTH;
                default -> Direction.UP;
            };
            Direction t = r.apply(a);
            out.put("axis", t.dx != 0 ? "x" : t.dy != 0 ? "y" : "z");
        }
        if (face != null && facing != null) {
            attached(out, r, face, facing);
        } else if (half != null && facing != null && in.containsKey("open") && !in.containsKey("hinge")) {
            trapdoor(out, r, half, facing, Boolean.parseBoolean(in.get("open")));
        } else if (half != null && facing != null && in.containsKey("shape")) {
            // Stairs have two closed sides; they fit whenever exactly one of them ends up vertical.
            Direction a = r.apply(facing), b = r.apply(half(half));
            if (vertical(a) != vertical(b)) {
                out.put("facing", (vertical(a) ? b : a).id());
                out.put("half", (vertical(a) ? a : b) == Direction.UP ? "top" : "bottom");
                if (upTo == Direction.DOWN) {
                    out.put("shape", mirror(in.get("shape")));
                }
            }
        } else if (facing != null) {
            Direction t = r.apply(facing);
            // Things that stand on the floor (chests, beds, doors) only turn with the floor.
            if (!vertical(t) || in.get("facing").equals("up") || in.get("facing").equals("down") || !in.containsKey("half")) {
                out.put("facing", t.id());
            }
            if (half != null && upTo == Direction.DOWN) {
                out.put("half", flip(half));
            }
        } else if (half != null && upTo == Direction.DOWN) {
            out.put("half", flip(half));
        }
        if (in.containsKey("type") && upTo == Direction.DOWN) {
            out.put("type", flip(in.get("type")));
        }
        if (in.containsKey("vertical_direction") && vertical(upTo)) {
            out.put("vertical_direction", r.apply(dir(in.get("vertical_direction"))).id());
        }
        if (in.containsKey("hanging") && upTo == Direction.DOWN) {
            out.put("hanging", Boolean.toString(!Boolean.parseBoolean(in.get("hanging"))));
        }
        if (in.containsKey("rotation") && vertical(upTo)) {
            rotation(out, r, in.get("rotation"));
        }
        if (in.containsKey("orientation")) {
            String[] p = in.get("orientation").split("_");
            if (p.length == 2 && dir(p[0]) != null && dir(p[1]) != null) {
                out.put("orientation", r.apply(dir(p[0])).id() + "_" + r.apply(dir(p[1])).id());
            }
        }
        sides(in, out, r);
        return state.withProperties(out);
    }

    private static String flip(String v) {
        return switch (v) {
            case "top" -> "bottom";
            case "bottom" -> "top";
            case "upper" -> "lower";
            case "lower" -> "upper";
            default -> v;
        };
    }

    private static String mirror(String shape) {
        return shape.endsWith("left") ? shape.replace("left", "right") : shape.replace("right", "left");
    }

    /** Buttons, levers, grindstones: where they are attached decides floor, wall or ceiling. */
    private static void attached(Map<String, String> out, Rotation3 r, String face, Direction facing) {
        Direction to = r.apply(switch (face) {
            case "floor" -> Direction.DOWN;
            case "ceiling" -> Direction.UP;
            default -> facing.opposite();
        });
        // On a wall the facing points away from it; the other free direction is "up along the wall".
        Direction along = r.apply(face.equals("wall") ? Direction.UP : facing);
        if (vertical(to)) {
            out.put("face", to == Direction.DOWN ? "floor" : "ceiling");
            out.put("facing", (vertical(along) ? facing : along).id());
        } else {
            out.put("face", "wall");
            out.put("facing", to.opposite().id());
        }
    }

    /** A trapdoor is a plate on one side of its cell. */
    private static void trapdoor(Map<String, String> out, Rotation3 r, String half, Direction facing, boolean open) {
        Direction plate = r.apply(open ? facing.opposite() : half(half));
        if (vertical(plate)) {
            out.put("open", "false");
            out.put("half", plate == Direction.UP ? "top" : "bottom");
            Direction f = r.apply(open ? half(half) : facing);
            out.put("facing", (vertical(f) ? facing : f).id());
        } else {
            out.put("open", "true");
            out.put("facing", plate.opposite().id());
            Direction h = r.apply(open ? half(half) : facing);
            out.put("half", h == Direction.UP ? "top" : h == Direction.DOWN ? "bottom" : half);
        }
    }

    private static void rotation(Map<String, String> out, Rotation3 r, String value) {
        try {
            // 0 = south, clockwise in 22.5° steps.
            double a = Math.toRadians(Integer.parseInt(value) * 22.5);
            double[] v = r.apply(-Math.sin(a), 0, Math.cos(a));
            out.put("rotation", Integer.toString(Math.floorMod(Math.round(Math.toDegrees(Math.atan2(-v[0], v[2])) / 22.5), 16)));
        } catch (NumberFormatException notSixteenSteps) {
            // leave it
        }
    }

    /** Covered sides (vines, lichen, mushroom blocks, chorus). Fences and walls connect by themselves. */
    private static void sides(Map<String, String> in, Map<String, String> out, Rotation3 r) {
        if (!in.containsKey("north") || !in.containsKey("up") || !in.get("north").matches("true|false")
                || !in.containsKey("down") && in.containsKey("waterlogged")) {
            return;
        }
        for (Direction d : Direction.values()) {
            if (in.containsKey(d.id())) {
                out.put(d.id(), "false");
            }
        }
        for (Direction d : Direction.values()) {
            String to = r.apply(d).id().toLowerCase(Locale.ROOT);
            if (Boolean.parseBoolean(in.get(d.id())) && out.containsKey(to)) {
                out.put(to, "true");
            }
        }
    }
}
