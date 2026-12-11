package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.pattern.BlockMask;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.common.state.StateTransformer;
import dev.seraphicness.linkbuilder.common.state.StateTurner;
import dev.seraphicness.linkbuilder.paper.ce.CraftEngineBridge;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.Mirror;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.bukkit.block.structure.StructureRotation;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Text ↔ {@link BlockData} for vanilla and CraftEngine states, and the single place where
 * blocks are written to the world.
 */
public final class BlockCodec {

    public static final BlockData AIR = Material.AIR.createBlockData();

    private final CraftEngineBridge ce;
    private final Map<String, BlockData> decodeCache = new ConcurrentHashMap<>();
    private final Map<BlockData, String> encodeCache = new ConcurrentHashMap<>();

    public BlockCodec(CraftEngineBridge ce) {
        this.ce = ce;
    }

    public CraftEngineBridge craftEngine() {
        return ce;
    }

    /** Forget cached CraftEngine translations (after a CraftEngine reload). */
    public void invalidate() {
        decodeCache.clear();
        encodeCache.clear();
    }

    /**
     * @throws IllegalArgumentException for unknown blocks/properties — the message is shown
     *                                  to the player, so it names the offending text
     */
    public BlockData decode(String text) {
        String key = text.trim();
        BlockData cached = decodeCache.get(key);
        if (cached != null) {
            return cached;
        }
        BlockStateString parsed = BlockStateString.parse(key);
        BlockData data = null;
        if (!parsed.isMinecraft()) {
            data = ce.decode(parsed.toString());
        }
        if (data == null) {
            try {
                data = Bukkit.createBlockData(parsed.toString());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(Tr.t("edit.unknown_block", text));
            }
        }
        decodeCache.put(key, data);
        return data;
    }

    public String encode(BlockData data) {
        String cached = encodeCache.get(data);
        if (cached != null) {
            return cached;
        }
        String custom = ce.present() ? ce.encode(data) : null;
        String text = custom != null ? custom : data.getAsString();
        if (encodeCache.size() < 65_536) {
            encodeCache.put(data, text);
        }
        return text;
    }

    public boolean isCustom(BlockData data) {
        return ce.present() && ce.encode(data) != null;
    }

    public String displayName(BlockData data) {
        String custom = ce.present() ? ce.encode(data) : null;
        if (custom != null) {
            return ce.displayName(custom);
        }
        return "translate:" + data.getMaterial().translationKey() + "|" + data.getMaterial().getKey().asString();
    }

    public BlockData[] resolve(Pattern pattern) {
        BlockData[] out = new BlockData[pattern.entries().size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = decode(pattern.entries().get(i).state());
        }
        return out;
    }

    public boolean matches(BlockMask mask, BlockData data) {
        return mask.isMatchAll() || mask.matches(BlockStateString.parse(encode(data)));
    }

    /** Rotates/mirrors a state; CraftEngine states go through their property names. */
    public BlockData transform(BlockData data, Transform t) {
        if (t.isIdentity()) {
            return data;
        }
        String custom = ce.present() ? ce.encode(data) : null;
        if (custom != null) {
            BlockStateString turned = StateTransformer.apply(BlockStateString.parse(custom), t);
            BlockData out = ce.decode(turned.toString());
            return out != null ? out : data;
        }
        BlockData out = data.clone();
        // Transform = mirror first, then clockwise quarter turns.
        if (t.mirrorX()) {
            out.mirror(Mirror.FRONT_BACK);
        }
        if (t.mirrorZ()) {
            out.mirror(Mirror.LEFT_RIGHT);
        }
        switch (t.quarterTurns()) {
            case 1 -> out.rotate(StructureRotation.CLOCKWISE_90);
            case 2 -> out.rotate(StructureRotation.CLOCKWISE_180);
            case 3 -> out.rotate(StructureRotation.COUNTERCLOCKWISE_90);
            default -> {
            }
        }
        return out;
    }

    /**
     * Tips a state over by an exact rotation about X and/or Z ({@link StateTurner}). Blocks that
     * cannot stand that way stay as they are.
     */
    public BlockData turn(BlockData data, Rotation3 r) {
        BlockStateString from = BlockStateString.parse(encode(data)), to = StateTurner.apply(from, r);
        if (to.equals(from)) {
            return data;
        }
        try {
            BlockData out = decode(to.toString());
            return BlockStateString.parse(encode(out)).properties().equals(to.properties()) ? out : data;
        } catch (IllegalArgumentException impossible) {
            return data;
        }
    }

    /** Per-operation cache, so a large paste rotates each distinct state only once. */
    public final class TransformCache {
        private final Transform transform;
        private final Map<BlockData, BlockData> map = new ConcurrentHashMap<>();

        public TransformCache(Transform transform) {
            this.transform = transform;
        }

        public BlockData apply(BlockData d) {
            return map.computeIfAbsent(d, x -> transform(x, transform));
        }
    }

    /** Tells clients, but causes nothing else: in particular a replaced chest must not spill its contents. */
    public static final int FLAGS = net.minecraft.world.level.block.Block.UPDATE_CLIENTS
            | net.minecraft.world.level.block.Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

    private static void set(Block block, BlockData data) {
        CraftBlock b = (CraftBlock) block;
        b.getLevel().setBlock(b.getPosition(), ((CraftBlockData) data).getState(), FLAGS);
    }

    /**
     * Writes one block without physics, drops or neighbour updates.
     *
     * @param tile block-entity snapshot to restore (chest contents, sign text…), nullable
     */
    public void write(Block block, BlockData data, BlockState tile) {
        if (tile != null) {
            set(block, data);
            BlockState copy = tile.copy(block.getLocation());
            copy.setBlockData(data);
            copy.update(true, false);
            return;
        }
        if (ce.present() && ce.encode(data) != null && ce.place(block, data)) {
            return;
        }
        set(block, data);
    }
}
