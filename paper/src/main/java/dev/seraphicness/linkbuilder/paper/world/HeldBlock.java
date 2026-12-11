package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.paper.ce.CraftEngineBridge;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Snow;
import org.bukkit.block.data.type.Wall;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockDataMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Which block an item becomes when it is placed, asked of the game (or CraftEngine) without placing it. */
public final class HeldBlock {

    /** Exact state remembered by an item made with Ctrl+C. */
    private static final NamespacedKey STATE = new NamespacedKey("linkbuilder", "state");

    private static final Method PLACEMENT;

    static {
        try {
            PLACEMENT = BlockItem.class.getDeclaredMethod("getPlacementState", BlockPlaceContext.class);
            PLACEMENT.setAccessible(true);
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public interface Half {
        void at(int dx, int dy, int dz, BlockData data);
    }

    private HeldBlock() {
    }

    /** An item that places exactly this state, or {@code null} if the block has no item. */
    public static ItemStack withState(CraftEngineBridge ce, String state) {
        BlockStateString s = BlockStateString.parse(state);
        ItemStack item = plain(ce, state);
        if (item == null) {
            return null;
        }
        item.editMeta(meta -> {
            meta.getPersistentDataContainer().set(STATE, PersistentDataType.STRING, state);
            meta.lore(new TreeMap<>(s.properties()).entrySet().stream().map(e -> (Component) Component.text(e.getKey() + ": " + e.getValue(), NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false)).toList());
        });
        return item;
    }

    /** The ordinary item of a block, or {@code null}. */
    public static ItemStack plain(CraftEngineBridge ce, String state) {
        BlockStateString s = BlockStateString.parse(state);
        ItemStack item = ce.itemOf(s.id());
        if (item == null && s.isMinecraft()) {
            Material m = Material.matchMaterial(s.id());
            Material i = m == null ? null : m.isItem() ? m : Bukkit.createBlockData(m).getPlacementMaterial();
            item = i == null || i.isAir() ? null : new ItemStack(i);
        }
        return item;
    }

    /** @param force also where the game would refuse: in the air, inside somebody, without support */
    public static Target target(Editor ed, Player player, EquipmentSlot hand, ItemStack item, BlockPos at, Direction face,
                                double hx, double hy, double hz, boolean force) {
        if (item.isEmpty()) {
            return null;
        }
        String exact = item.hasItemMeta() ? item.getItemMeta().getPersistentDataContainer().get(STATE, PersistentDataType.STRING) : null;
        if (exact != null) {
            return Target.of(ed.codec().decode(exact));
        }
        BlockData custom = ed.ce().placed(player, hand, item, at, face, hx, hy, hz);
        if (custom != null) {
            return Target.of(custom);
        }
        var stack = CraftItemStack.asNMSCopy(item);
        if (!(stack.getItem() instanceof BlockItem block)) {
            return null;
        }
        var hit = new BlockHitResult(new Vec3(at.x() + hx, at.y() + hy, at.z() + hz), net.minecraft.core.Direction.byName(face.id()),
                new net.minecraft.core.BlockPos(at.x(), at.y(), at.z()), false);
        Context ctx = new Context(((CraftPlayer) player).getHandle(),
                hand == EquipmentSlot.OFF_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, stack, hit);
        BlockState s;
        try {
            s = (BlockState) PLACEMENT.invoke(block, ctx);
        } catch (ReflectiveOperationException | RuntimeException e) {
            s = null;
        }
        if (s == null && force) {
            try {
                s = block.getBlock().getStateForPlacement(ctx);
            } catch (RuntimeException e) {
                // needs something that is not there
            }
            s = s == null ? block.getBlock().defaultBlockState() : s;
        }
        if (s == null) {
            return null;
        }
        BlockData data = s.asBlockData();
        if (item.getItemMeta() instanceof BlockDataMeta m && m.hasBlockData()) {
            data = data.merge(m.getBlockData(data.getMaterial()));
        }
        org.bukkit.block.BlockState tile = item.getItemMeta() instanceof BlockStateMeta m && m.hasBlockState() && m.getBlockState() instanceof TileState t ? t : null;
        return new Target(data, tile);
    }

    /**
     * The block as the game would place it from the given look and click: stairs face away, slabs and stairs clicked high
     * go on top, logs follow the clicked face, CraftEngine blocks their own rules. Properties written in {@code written}
     * win over what the placing chose. {@code null} if the block has no item to place it with.
     */
    public static BlockData oriented(Editor ed, Player player, World world, String written, BlockPos at, Direction face, double hx, double hy, double hz,
                                     float yaw, float pitch) {
        ItemStack item = plain(ed.ce(), written);
        if (item == null) {
            return null;
        }
        Target t;
        if (!BlockStateString.parse(written).isMinecraft() && player instanceof CraftPlayer cp) {
            // CraftEngine decides from the player: it looks the editor camera's way while it does.
            var handle = cp.getHandle();
            float oldYaw = handle.getYRot(), oldPitch = handle.getXRot(), oldHead = handle.getYHeadRot();
            try {
                handle.setYRot(yaw);
                handle.setXRot(pitch);
                handle.setYHeadRot(yaw);
                t = target(ed, player, EquipmentSlot.HAND, item, at, face, hx, hy, hz, true);
            } finally {
                handle.setYRot(oldYaw);
                handle.setXRot(oldPitch);
                handle.setYHeadRot(oldHead);
            }
        } else {
            t = looking(world, item, at, face, hx, hy, hz, yaw, pitch);
        }
        if (t == null) {
            return null;
        }
        BlockData data = t.data();
        BlockStateString want = BlockStateString.parse(written);
        if (!want.properties().isEmpty()) {
            BlockStateString now = BlockStateString.parse(ed.codec().encode(data));
            if (now.id().equals(BlockStateString.parse(ed.codec().encode(ed.codec().decode(want.id()))).id())) {
                for (Map.Entry<String, String> e : want.properties().entrySet()) {
                    try {
                        data = ed.codec().decode(now.with(e.getKey(), e.getValue()).toString());
                        now = now.with(e.getKey(), e.getValue());
                    } catch (IllegalArgumentException other) {
                        // not a value of this block
                    }
                }
            } else {
                return null;
            }
        }
        return data;
    }

    /** A vanilla block placed by nobody in particular, looking along yaw and pitch. */
    private static Target looking(World world, ItemStack item, BlockPos at, Direction face, double hx, double hy, double hz, float yaw, float pitch) {
        var stack = CraftItemStack.asNMSCopy(item);
        if (!(stack.getItem() instanceof BlockItem block)) {
            return null;
        }
        var hit = new BlockHitResult(new Vec3(at.x() + hx, at.y() + hy, at.z() + hz), net.minecraft.core.Direction.byName(face.id()),
                new net.minecraft.core.BlockPos(at.x(), at.y(), at.z()), false);
        Looking ctx = new Looking(((CraftWorld) world).getHandle(), stack, hit, yaw, pitch);
        BlockState s;
        try {
            s = (BlockState) PLACEMENT.invoke(block, ctx);
        } catch (ReflectiveOperationException | RuntimeException e) {
            s = null;
        }
        if (s == null) {
            try {
                s = block.getBlock().getStateForPlacement(ctx);
            } catch (RuntimeException e) {
                // needs something that is not there
            }
        }
        return s == null ? null : Target.of(s.asBlockData());
    }

    /** Placing with a look given as numbers instead of a player. */
    private static final class Looking extends BlockPlaceContext {
        private final float yaw, pitch;

        Looking(net.minecraft.world.level.Level level, net.minecraft.world.item.ItemStack stack, BlockHitResult hit, float yaw, float pitch) {
            super(level, null, InteractionHand.MAIN_HAND, stack, hit);
            this.yaw = yaw;
            this.pitch = pitch;
        }

        @Override
        public net.minecraft.core.BlockPos getClickedPos() {
            return getHitResult().getBlockPos();
        }

        @Override
        public boolean canPlace() {
            return true;
        }

        @Override
        public boolean replacingClickedOnBlock() {
            return false;
        }

        @Override
        public net.minecraft.core.Direction getHorizontalDirection() {
            return net.minecraft.core.Direction.fromYRot(yaw);
        }

        @Override
        public float getRotation() {
            return yaw;
        }

        @Override
        public boolean isSecondaryUseActive() {
            return false;
        }

        private Vec3 look() {
            double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
            return new Vec3(-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p));
        }

        @Override
        public net.minecraft.core.Direction getNearestLookingVerticalDirection() {
            return look().y > 0 ? net.minecraft.core.Direction.UP : net.minecraft.core.Direction.DOWN;
        }

        @Override
        public net.minecraft.core.Direction getNearestLookingDirection() {
            return getNearestLookingDirections()[0];
        }

        @Override
        public net.minecraft.core.Direction[] getNearestLookingDirections() {
            Vec3 v = look();
            net.minecraft.core.Direction[] all = net.minecraft.core.Direction.values().clone();
            java.util.Arrays.sort(all, java.util.Comparator.comparingDouble(d -> -(d.getStepX() * v.x + d.getStepY() * v.y + d.getStepZ() * v.z)));
            // As the game does when not replacing: the side opposite the clicked face first.
            net.minecraft.core.Direction first = getClickedFace().getOpposite();
            List<net.minecraft.core.Direction> l = new java.util.ArrayList<>(List.of(all));
            int i = l.indexOf(first);
            if (i > 0) {
                l.remove(i);
                l.add(0, first);
            }
            return l.toArray(net.minecraft.core.Direction[]::new);
        }
    }

    /** Always places into the given cell, whatever is there. */
    private static final class Context extends BlockPlaceContext {
        Context(net.minecraft.world.entity.player.Player p, InteractionHand hand, net.minecraft.world.item.ItemStack stack, BlockHitResult hit) {
            super(p, hand, stack, hit);
        }

        @Override
        public net.minecraft.core.BlockPos getClickedPos() {
            return getHitResult().getBlockPos();
        }

        @Override
        public boolean canPlace() {
            return true;
        }

        @Override
        public boolean replacingClickedOnBlock() {
            return false;
        }
    }

    /** Doors, tall plants and beds are two blocks. */
    public static void otherHalf(BlockData data, Half out) {
        BlockState s = ((CraftBlockData) data).getState();
        if (s.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER) {
            out.at(0, 1, 0, s.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER).asBlockData());
        } else if (data instanceof Bed bed && bed.getPart() == Bed.Part.FOOT) {
            Bed head = (Bed) bed.clone();
            head.setPart(Bed.Part.HEAD);
            out.at(bed.getFacing().getModX(), 0, bed.getFacing().getModZ(), head);
        }
    }

    /** The new block keeps the old one's properties as far as it has them. */
    public static BlockData inherit(BlockCodec codec, BlockData data, BlockData old) {
        BlockStateString to = BlockStateString.parse(codec.encode(data)), from = BlockStateString.parse(codec.encode(old));
        for (Map.Entry<String, String> e : from.properties().entrySet()) {
            if (to.properties().containsKey(e.getKey())) {
                try {
                    data = codec.decode(to.with(e.getKey(), e.getValue()).toString());
                    to = to.with(e.getKey(), e.getValue());
                } catch (IllegalArgumentException otherValues) {
                    // same name, other values
                }
            }
        }
        return data;
    }

    private static final List<String> KINDS = List.of("_fence_gate", "_pressure_plate", "_wall_hanging_sign", "_hanging_sign", "_wall_sign", "_sign", "_trapdoor",
            "_stairs", "_slab", "_wall", "_fence", "_door", "_button", "_shelf");

    /** Spruce planks in hand, oak stairs replaced: spruce stairs. {@code null} if there is no such block. */
    public static BlockData variant(BlockCodec codec, BlockData old, BlockData held) {
        String from = BlockStateString.parse(codec.encode(old)).id(), base = BlockStateString.parse(codec.encode(held)).id();
        String kind = KINDS.stream().filter(from::endsWith).findFirst().orElse(null);
        if (kind == null) {
            return null;
        }
        for (String k : KINDS) {
            if (base.endsWith(k)) {
                base = base.substring(0, base.length() - k.length());
                break;
            }
        }
        for (String name : List.of(base, base.replaceAll("_(planks|block|log|wood|stem)$", ""), base.replaceAll("s$", ""))) {
            try {
                return codec.decode(name + kind);
            } catch (IllegalArgumentException none) {
                // next spelling
            }
        }
        return null;
    }

    /** Two blocks in one cell: slabs join, connections and layers add up, and a thinner block does not push out a full one. */
    public static Target merge(BlockData old, Target placed) {
        BlockData now = placed.data();
        if (old.getMaterial().isAir()) {
            return placed;
        }
        if (now.getMaterial().isAir()) {
            return Target.of(old);
        }
        if (old.getMaterial() != now.getMaterial()) {
            return old.isOccluding() && !now.isOccluding() ? Target.of(old) : placed;
        }
        BlockData d = now.clone();
        if (old instanceof Slab a && d instanceof Slab b && a.getType() != b.getType()) {
            b.setType(Slab.Type.DOUBLE);
        } else if (old instanceof MultipleFacing a && d instanceof MultipleFacing b) {
            a.getFaces().forEach(f -> b.setFace(f, true));
        } else if (old instanceof Wall a && d instanceof Wall b) {
            for (BlockFace f : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) {
                if (a.getHeight(f).ordinal() > b.getHeight(f).ordinal()) {
                    b.setHeight(f, a.getHeight(f));
                }
            }
            b.setUp(a.isUp() || b.isUp());
        } else if (old instanceof Snow a && d instanceof Snow b) {
            b.setLayers(Math.max(a.getLayers(), b.getLayers()));
        }
        return new Target(d, placed.tile());
    }

    /** What the blocks next to a small edit turn into, added to the same edit. Main thread. */
    public static void reshape(World world, Plans.MapPlan plan) {
        ServerLevel level = ((CraftWorld) world).getHandle();
        Map<BlockPos, BlockState> next = new HashMap<>();
        plan.forEach((p, t) -> next.put(p, ((CraftBlockData) t.data()).getState()));
        for (BlockPos p : List.copyOf(next.keySet())) {
            for (var d : net.minecraft.core.Direction.values()) {
                BlockPos q = p.offset(d.getStepX(), d.getStepY(), d.getStepZ());
                if (next.containsKey(q) || q.y() < level.getMinY() || q.y() > level.getMaxY()) {
                    continue;
                }
                var here = new net.minecraft.core.BlockPos(q.x(), q.y(), q.z());
                BlockState s = level.getBlockState(here);
                if (s.isAir() || s.liquid()) {
                    continue;
                }
                try {
                    BlockState shaped = s.updateShape(level, level, here, d.getOpposite(), new net.minecraft.core.BlockPos(p.x(), p.y(), p.z()), next.get(p),
                            level.getRandom());
                    if (shaped != s) {
                        plan.put(q, Target.of(shaped.asBlockData()));
                    }
                } catch (RuntimeException custom) {
                    // keeps its shape
                }
            }
        }
    }
}
