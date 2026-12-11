package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.math.Lab;
import org.bukkit.Material;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Colours of blocks for tools that choose blocks by colour. The mod sends what its resource packs show, CraftEngine's blocks
 * included; without it the map colours of the vanilla blocks have to do.
 */
public final class BlockColors {

    /** Filters for {@link #nearest}: solid, opaque, full cube, the same on all sides, no ores, no glazed terracotta, no block entities. */
    public static final int SOLID = 1, OPAQUE = 2, FULL = 4, ALL_SIDES = 8, NO_ORES = 16, NO_GLAZED = 32, NO_TILES = 64;

    private record Colour(BlockData data, int rgb, Lab lab, int flags) {
    }

    private static final Map<UUID, BlockColors> SENT = new ConcurrentHashMap<>();
    private static volatile BlockColors plain;

    private final Map<String, Colour> byId = new ConcurrentHashMap<>();
    private final Map<Long, List<Colour>> nearest = new ConcurrentHashMap<>();

    private BlockColors() {
    }

    /** @param text {@code state=rrggbb;…}, possibly one part of several */
    public static int add(UUID player, BlockCodec codec, String text, boolean first) {
        BlockColors c = first ? new BlockColors() : SENT.computeIfAbsent(player, k -> new BlockColors());
        for (String s : text.split(";")) {
            int eq = s.lastIndexOf('=');
            if (eq > 0) {
                try {
                    c.put(codec.decode(s.substring(0, eq)), codec, Integer.parseInt(s.substring(eq + 1), 16));
                } catch (IllegalArgumentException unknown) {
                    // a block only the client knows
                }
            }
        }
        c.nearest.clear();
        SENT.put(player, c);
        return c.byId.size();
    }

    public static void forget(UUID player) {
        SENT.remove(player);
    }

    public static BlockColors of(UUID player, BlockCodec codec) {
        BlockColors c = SENT.get(player);
        if (c != null && !c.byId.isEmpty()) {
            return c;
        }
        if (plain == null) {
            BlockColors p = new BlockColors();
            for (Material m : Material.values()) {
                if (!m.isLegacy() && m.isBlock() && !m.isAir()) {
                    p.put(m.createBlockData(), codec, m.createBlockData().getMapColor().asRGB());
                }
            }
            plain = p;
        }
        return plain;
    }

    private void put(BlockData d, BlockCodec codec, int rgb) {
        Material m = d.getMaterial();
        String id = id(codec, d);
        int f = (m.isSolid() ? SOLID : 0) | (d.isOccluding() ? OPAQUE | FULL : 0) | (d.isOccluding() && !(d instanceof Directional) && !(d instanceof Orientable) ? ALL_SIDES : 0)
                | (id.endsWith("_ore") || id.contains("ancient_debris") ? 0 : NO_ORES) | (id.contains("glazed_terracotta") ? 0 : NO_GLAZED)
                | (d.createBlockState() instanceof TileState ? 0 : NO_TILES);
        byId.put(id, new Colour(d, rgb, Lab.of(rgb), f));
    }

    private static String id(BlockCodec codec, BlockData d) {
        String s = codec.encode(d);
        int b = s.indexOf('[');
        return b < 0 ? s : s.substring(0, b);
    }

    /** All blocks with all the {@code flags}, with their colours. */
    public Map<BlockData, Integer> all(int flags) {
        Map<BlockData, Integer> out = new java.util.LinkedHashMap<>();
        byId.entrySet().stream().sorted(Map.Entry.comparingByKey()).filter(e -> (e.getValue().flags & flags) == flags).forEach(e -> out.put(e.getValue().data, e.getValue().rgb));
        return out;
    }

    /** {@code 0xRRGGBB}, or -1. */
    public int rgb(BlockCodec codec, BlockData d) {
        Colour c = d.getMaterial().isAir() ? null : byId.get(id(codec, d));
        return c == null ? -1 : c.rgb;
    }

    /** The {@code index}-th best block for a colour (from 1) among those with all the {@code flags}, or {@code null}. */
    public BlockData nearest(int rgb, int flags, int index) {
        Lab want = Lab.of(rgb);
        if (nearest.size() > 20_000) {
            nearest.clear();
        }
        List<Colour> best = nearest.computeIfAbsent((long) flags << 32 | (rgb & 0xFFFFFF), k -> {
            List<Colour> all = new ArrayList<>(byId.values());
            all.removeIf(c -> (c.flags & flags) != flags);
            all.sort(Comparator.comparingDouble((Colour c) -> c.lab.distanceSq(want)).thenComparing(c -> c.data.getAsString()));
            return List.copyOf(all.subList(0, Math.min(64, all.size())));
        });
        return best.isEmpty() ? null : best.get(Math.clamp(index, 1, best.size()) - 1).data;
    }
}
