package dev.seraphicness.linkbuilder.paper.ce;

/**
 * Everything needed to re-create one CraftEngine furniture exactly: its id, its complete
 * persistent data (variant, source item, custom data, anchor) as CraftEngine's own bytes,
 * and where it stood.
 *
 * @param x,y,z absolute world position, or offset from an anchor inside a clipboard
 */
public record FurnitureSnapshot(String id, byte[] data, double x, double y, double z, float yaw, float pitch) {

    public FurnitureSnapshot at(double nx, double ny, double nz, float nyaw) {
        return new FurnitureSnapshot(id, data, nx, ny, nz, nyaw, pitch);
    }
}
