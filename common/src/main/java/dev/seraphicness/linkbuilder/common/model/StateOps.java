package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.math.Rotation3;

/**
 * What the voxel algorithms need to know about block states, which only the server can answer: state indices are its palette
 * indices. {@link #NONE} leaves every state alone (tests, shapes without orientation).
 */
public interface StateOps {

    /** Fills a cell: a pattern resolved to a state index for a position. */
    @FunctionalInterface
    interface Filler {
        int at(int x, int y, int z);
    }

    /** The state turned by an exact rotation (quarter turns; see {@link Rotation3}). */
    default int rotate(int state, Rotation3 r) {
        return state;
    }

    /** The state mirrored across a plane perpendicular to axis 0 = x, 1 = y, 2 = z. */
    default int mirror(int state, int axis) {
        return state;
    }

    /**
     * The stairs of the same material as {@code state}, its high side towards {@code facing}, upside down when {@code top};
     * -1 when the material has none.
     */
    default int stairs(int state, Direction facing, boolean top) {
        return -1;
    }

    /** The slab of the same material, in the top half when {@code top}; -1 when there is none. */
    default int slab(int state, boolean top) {
        return -1;
    }

    /** A pattern (as actions write them); blank = {@code null}, the caller then picks a default. */
    default Filler filler(String pattern) {
        return null;
    }

    StateOps NONE = new StateOps() {
    };

    /** Quarter turns clockwise about Y, seen from above. */
    default int turnY(int state, int quarters) {
        int q = Math.floorMod(quarters, 4);
        return q == 0 ? state : rotate(state, Rotation3.of(90 * q, 0, 0));
    }
}
