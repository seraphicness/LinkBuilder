package dev.seraphicness.linkbuilder.common.math;

import java.util.Locale;

/** The six block faces, with vanilla's ordering and names. */
public enum Direction {
    DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), WEST(-1, 0, 0), EAST(1, 0, 0);

    public final int dx, dy, dz;

    Direction(int dx, int dy, int dz) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public Direction opposite() {
        return switch (this) {
            case DOWN -> UP;
            case UP -> DOWN;
            case NORTH -> SOUTH;
            case SOUTH -> NORTH;
            case WEST -> EAST;
            case EAST -> WEST;
        };
    }

    public static Direction byId(String id) {
        return valueOf(id.toUpperCase(Locale.ROOT));
    }

    /** Facing that best matches a yaw/pitch look vector (vanilla conventions). */
    public static Direction fromLook(float yaw, float pitch) {
        if (pitch > 45) {
            return DOWN;
        }
        if (pitch < -45) {
            return UP;
        }
        int i = Math.floorMod(Math.round(yaw / 90f), 4);
        return switch (i) {
            case 0 -> SOUTH;
            case 1 -> WEST;
            case 2 -> NORTH;
            default -> EAST;
        };
    }
}
