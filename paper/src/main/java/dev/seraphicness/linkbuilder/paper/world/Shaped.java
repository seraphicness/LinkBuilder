package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Half-block detail: chooses the full block, slab or stairs of a material whose eight corners come closest to the wanted ones.
 * Corner {@code i} has bit 1 for +x, 2 for +y and 4 for +z.
 */
public final class Shaped {

    private final Map<Integer, BlockData> forms = new HashMap<>();
    private final BlockData[] best = new BlockData[256];

    public Shaped(BlockCodec codec, BlockData full) {
        String id = BlockStateString.parse(codec.encode(full)).id();
        forms.put(0, BlockCodec.AIR);
        forms.put(255, full);
        if (find(codec, id, "_slab") instanceof Slab s) {
            Slab low = (Slab) s.clone(), high = (Slab) s.clone();
            low.setType(Slab.Type.BOTTOM);
            high.setType(Slab.Type.TOP);
            forms.put(corners(i -> (i & 2) == 0), low);
            forms.put(corners(i -> (i & 2) != 0), high);
        }
        if (find(codec, id, "_stairs") instanceof Stairs s) {
            for (BlockFace f : List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)) {
                for (Bisected.Half h : Bisected.Half.values()) {
                    for (Stairs.Shape shape : Stairs.Shape.values()) {
                        Stairs d = (Stairs) s.clone();
                        d.setFacing(f);
                        d.setHalf(h);
                        d.setShape(shape);
                        // Seen towards the facing direction, left is (dz, -dx).
                        forms.putIfAbsent(corners(i -> {
                            if ((i & 2) == 0 == (h == Bisected.Half.BOTTOM)) {
                                return true;
                            }
                            int x = (i & 1) * 2 - 1, z = (i >> 2 & 1) * 2 - 1;
                            boolean front = x * f.getModX() + z * f.getModZ() > 0, left = x * f.getModZ() - z * f.getModX() > 0;
                            return switch (shape) {
                                case STRAIGHT -> front;
                                case OUTER_LEFT -> front && left;
                                case OUTER_RIGHT -> front && !left;
                                case INNER_LEFT -> front || left;
                                case INNER_RIGHT -> front || !left;
                            };
                        }), d);
                    }
                }
            }
        }
        for (int want = 0; want < 256; want++) {
            int least = 9;
            for (Map.Entry<Integer, BlockData> e : forms.entrySet()) {
                int wrong = Integer.bitCount(want ^ e.getKey());
                if (wrong < least || wrong == least && Integer.bitCount(e.getKey()) > 4 && best[want].getMaterial().isAir()) {
                    least = wrong;
                    best[want] = e.getValue();
                }
            }
        }
    }

    /** Whether the material has slabs or stairs at all. */
    public boolean detailed() {
        return forms.size() > 2;
    }

    public BlockData of(int corners) {
        return best[corners & 255];
    }

    public static int corners(java.util.function.IntPredicate full) {
        int bits = 0;
        for (int i = 0; i < 8; i++) {
            bits |= full.test(i) ? 1 << i : 0;
        }
        return bits;
    }

    private static BlockData find(BlockCodec codec, String id, String kind) {
        for (String name : List.of(id, id.replaceAll("_(planks|block|log|wood|stem)$", ""), id.replaceAll("s$", ""))) {
            try {
                return codec.decode(name + kind);
            } catch (IllegalArgumentException none) {
                // next spelling
            }
        }
        return null;
    }
}
