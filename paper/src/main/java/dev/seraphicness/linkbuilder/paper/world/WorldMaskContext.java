package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.mask.MaskContext;
import dev.seraphicness.linkbuilder.paper.session.Region;

/** {@link MaskContext} over a live world, from any thread. */
public final class WorldMaskContext implements MaskContext {

    private final WorldView view;
    private final BlockCodec codec;
    private final Region selection;
    private java.util.function.IntFunction<String> source;
    private int sx, sy, sz;
    private String sourceState;

    public WorldMaskContext(WorldView view, BlockCodec codec, Region selection) {
        this.view = view;
        this.codec = codec;
        this.selection = selection;
    }

    /** Sets the clipboard source block for the position being tested (pastes only). */
    public void setSource(int x, int y, int z, String state) {
        sx = x;
        sy = y;
        sz = z;
        sourceState = state;
    }

    @Override
    public String stateAt(int x, int y, int z) {
        return codec.encode(view.data(x, y, z));
    }

    private static final java.util.Map<String, org.bukkit.Tag<org.bukkit.Material>> TAGS = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public boolean tagged(String state, String tag) {
        org.bukkit.Tag<org.bukkit.Material> t = TAGS.computeIfAbsent(tag, k -> {
            org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(k);
            org.bukkit.Tag<org.bukkit.Material> found = key == null ? null
                    : org.bukkit.Bukkit.getTag(org.bukkit.Tag.REGISTRY_BLOCKS, key, org.bukkit.Material.class);
            if (found == null) {
                throw new IllegalArgumentException(dev.seraphicness.linkbuilder.common.i18n.Tr.t("edit.unknown_tag", k));
            }
            return found;
        });
        int props = state.indexOf('[');
        org.bukkit.Material m = org.bukkit.Material.matchMaterial(props < 0 ? state : state.substring(0, props));
        return m != null && t.isTagged(m);
    }

    @Override
    public String biomeAt(int x, int y, int z) {
        return view.biome(x, y, z);
    }

    @Override
    public boolean inSelection(int x, int y, int z) {
        return selection != null && selection.contains(x, y, z);
    }

    @Override
    public boolean canSeeSky(int x, int y, int z) {
        return y >= view.highest(x, z);
    }

    @Override
    public boolean isSolid(int x, int y, int z) {
        return view.type(x, y, z).isSolid();
    }

    @Override
    public boolean isAir(int x, int y, int z) {
        return view.isAir(x, y, z);
    }

    @Override
    public String sourceAt(int x, int y, int z) {
        return sourceState != null && x == sx && y == sy && z == sz ? sourceState : null;
    }
}
