package dev.seraphicness.linkbuilder.common.mask;

/**
 * World access for mask evaluation. The server implements it over the live world; tests
 * implement it over maps.
 */
public interface MaskContext {

    /** Full state text of the block at a position ({@code minecraft:stone}, {@code default:palm_log[axis=y]}). */
    String stateAt(int x, int y, int z);

    String biomeAt(int x, int y, int z);

    boolean inSelection(int x, int y, int z);

    /** True if nothing but air/transparent blocks lies above (heightmap check). */
    boolean canSeeSky(int x, int y, int z);

    boolean isSolid(int x, int y, int z);

    boolean isAir(int x, int y, int z);

    /** Whether a block state belongs to a block tag. */
    default boolean tagged(String state, String tag) {
        return false;
    }

    /** Source block during clipboard pastes, {@code null} otherwise. */
    default String sourceAt(int x, int y, int z) {
        return null;
    }
}
