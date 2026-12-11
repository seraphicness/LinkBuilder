package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.mixin.MinecraftAccessor;
import dev.seraphicness.linkbuilder.mod.render.Icons;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import dev.seraphicness.linkbuilder.mod.state.Symmetry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Building with the item in the hand under changed rules, in creative mode. Clicks that need none of it are left to
 * the game; the others go to the server as one edit that can be undone.
 */
public final class Capabilities {

    public enum Cap {
        BULLDOZER(""), REPLACE(""), FORCE_PLACE(""), NO_UPDATES(""), TINKER(""), INFINITE_REACH(""),
        FAST_PLACE(""), ANGEL(""), NO_CLIP("");

        public final String icon;

        Cap(String icon) {
            this.icon = icon;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public String label() {
            return Lang.t("cap." + id());
        }

        public String hint() {
            return Lang.t("cap.hint_" + id());
        }

        public boolean on() {
            return Prefs.get().theme.capabilities.contains(id());
        }
    }

    private static BlockPos lastUsed, lastBroken;
    private static int breakDelay;
    private static String stroke;
    private static boolean noClipSent;
    private static Object itemsFrom;
    private static final Set<String> CUSTOM = new HashSet<>();

    private Capabilities() {
    }

    public static void toggle(Cap c) {
        Set<String> on = Prefs.get().theme.capabilities;
        if (!on.remove(c.id())) {
            on.add(c.id());
        }
        mirror(ClientState.get());
        Prefs.get().save();
        ClientState.get().notify(c.label() + ": " + Lang.t(c.on() ? "ui.on" : "ui.off"));
    }

    /** The build tool of the editor follows the same switches. */
    public static void mirror(ClientState s) {
        s.bulldozer = Cap.BULLDOZER.on();
        s.replaceMode = Cap.REPLACE.on();
        s.fastPlace = Cap.FAST_PLACE.on();
    }

    static void tick(Minecraft mc) {
        ClientState s = ClientState.get();
        if (mc.player == null || !s.accepted) {
            noClipSent = false;
            return;
        }
        // The editor's camera moves go through blocks too.
        boolean clip = Cap.NO_CLIP.on() || Pointer.inEditor();
        if (clip != noClipSent && s.can("noclip")) {
            noClipSent = clip;
            s.action("noclip", ActionArgs.create().put("value", clip).put("client", true));
        }
        boolean use = mc.options.keyUse.isDown(), attack = mc.options.keyAttack.isDown();
        if (!use) {
            lastUsed = null;
        }
        if (!attack) {
            lastBroken = null;
            breakDelay = 0;
        }
        if (!use && !attack) {
            stroke = null;
        }
        if (use && Cap.FAST_PLACE.on() && usable(mc) && mc.hitResult instanceof BlockHitResult h && h.getType() == HitResult.Type.BLOCK) {
            BlockPos p = new BlockPos(h.getBlockPos().getX(), h.getBlockPos().getY(), h.getBlockPos().getZ());
            if (!p.equals(lastUsed)) {
                lastUsed = null;
                ((MinecraftAccessor) mc).linkbuilder$setRightClickDelay(0);
            }
        }
    }

    private static boolean usable(Minecraft mc) {
        ClientState s = ClientState.get();
        return s.accepted && !s.builderMode && mc.player != null && mc.player.isCreative() && mc.gui.screen() == null && !BuilderTools.active();
    }

    public static boolean noClip() {
        Minecraft mc = Minecraft.getInstance();
        return (Cap.NO_CLIP.on() || Pointer.inEditor()) && noClipSent && mc.player != null && mc.player.isCreative() && mc.player.getAbilities().flying;
    }

    /** Whether the item places a block: the game's own, or one of CraftEngine's. */
    private static boolean places(ItemStack item) {
        if (item.isEmpty()) {
            return false;
        }
        ClientState s = ClientState.get();
        Object first = s.palette.isEmpty() ? null : s.palette.getFirst();
        if (itemsFrom != first) {
            itemsFrom = first;
            CUSTOM.clear();
            s.palette.stream().filter(e -> e.isBlock() && e.iconBase() != null).map(Icons::of).forEach(i -> CUSTOM.add(look(i)));
        }
        return item.getItem() instanceof BlockItem || CUSTOM.contains(look(item));
    }

    private static String look(ItemStack i) {
        return i.getItem() + "|" + i.get(DataComponents.ITEM_MODEL) + "|" + i.get(DataComponents.CUSTOM_MODEL_DATA);
    }

    /** What the crosshair is on, within the reach allowed now; {@code null} = something for the game itself. */
    public static Targeting.Target target() {
        Minecraft mc = Minecraft.getInstance();
        if (!usable(mc) || mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.ENTITY) {
            return null;
        }
        double reach = mc.player.blockInteractionRange();
        int limit = Prefs.get().theme.reachLimit;
        double far = Cap.INFINITE_REACH.on() ? limit == 0 ? Targeting.REACH : Math.max(reach, limit) : reach;
        Targeting.Target t = Targeting.within(1f, far);
        return t == null || t.angel() && !Cap.ANGEL.on() ? null : t;
    }

    /** Whether the game itself could reach the block. */
    public static boolean near(Targeting.Target t) {
        Minecraft mc = Minecraft.getInstance();
        return !t.angel() && mc.hitResult instanceof BlockHitResult h && h.getType() == HitResult.Type.BLOCK
                && h.getBlockPos().equals(new net.minecraft.core.BlockPos(t.hit().x(), t.hit().y(), t.hit().z()));
    }

    /** Chests, doors, buttons…: a click on them belongs to the game. */
    private static boolean interactive(Minecraft mc, BlockPos p) {
        var pos = new net.minecraft.core.BlockPos(p.x(), p.y(), p.z());
        BlockState b = mc.level.getBlockState(pos);
        return b.hasBlockEntity() || b.getMenuProvider(mc.level, pos) != null || b.is(BlockTags.DOORS) || b.is(BlockTags.TRAPDOORS)
                || b.is(BlockTags.FENCE_GATES) || b.is(BlockTags.BUTTONS) || b.is(BlockTags.BEDS) || b.is(Blocks.LEVER);
    }

    private static String copies(ClientState s, BlockPos p) {
        StringBuilder sb = new StringBuilder();
        for (Symmetry.Copy c : Symmetry.copies(s, p)) {
            if (!c.isIdentity()) {
                sb.append(c.pos().x()).append(',').append(c.pos().y()).append(',').append(c.pos().z()).append(',').append(c.transform().quarterTurns())
                        .append(',').append(c.transform().mirrorX() ? 1 : 0).append(',').append(c.transform().mirrorZ() ? 1 : 0)
                        .append(',').append(c.flipY() ? 1 : 0).append(';');
            }
        }
        return sb.toString();
    }

    private static ActionArgs args(Targeting.Target t) {
        if (stroke == null) {
            stroke = BuilderInput.newStroke();
        }
        return ActionArgs.create().pos(t.hit()).put("face", BuilderInput.side(t).id()).put("hx", frac(t.hitVec().x - t.hit().x()))
                .put("hy", frac(t.hitVec().y - t.hit().y())).put("hz", frac(t.hitVec().z - t.hit().z()))
                .put("updates", !Cap.NO_UPDATES.on()).put("stroke", stroke);
    }

    private static void swing(InteractionHand hand) {
        var p = Minecraft.getInstance().player;
        p.swing(hand, p.getItemInHand(hand).getInteractAnimation(), true);
    }

    private static double frac(double v) {
        return Math.clamp(v, 0, 1);
    }

    /** The use button (repeated by the game while held). @return whether the game must not handle it */
    public static boolean use() {
        Minecraft mc = Minecraft.getInstance();
        Targeting.Target t = target();
        if (t == null) {
            return false;
        }
        ClientState s = ClientState.get();
        ItemStack main = mc.player.getMainHandItem(), off = mc.player.getOffhandItem();
        if (Cap.TINKER.on() && !t.angel() && (main.isEmpty() && off.isEmpty() || main.is(Items.MOSS_BLOCK) && mc.player.isShiftKeyDown() || main.is(Items.SHEARS))) {
            if (lastUsed == null) {
                lastUsed = t.hit();
                s.action("use_tinker", args(t));
                swing(InteractionHand.MAIN_HAND);
            }
            return true;
        }
        InteractionHand hand = places(main) ? InteractionHand.MAIN_HAND : main.isEmpty() && places(off) ? InteractionHand.OFF_HAND : null;
        boolean special = Cap.REPLACE.on() || Cap.FORCE_PLACE.on() || Cap.NO_UPDATES.on() || !s.symmetry.equals("none") || !near(t)
                || Prefs.get().theme.noInteractions && interactive(mc, t.hit());
        if (hand == null || !special || near(t) && !Cap.REPLACE.on() && !Prefs.get().theme.noInteractions && !mc.player.isShiftKeyDown() && interactive(mc, t.hit())) {
            return false;
        }
        if (t.hit().equals(lastUsed)) {
            return true; // the server's block is still on its way
        }
        lastUsed = t.hit();
        boolean replace = Cap.REPLACE.on() && !t.angel();
        BlockState there = mc.level.getBlockState(new net.minecraft.core.BlockPos(t.hit().x(), t.hit().y(), t.hit().z()));
        BlockPos at = replace || t.angel() || there.canBeReplaced() ? t.hit() : t.placeAt();
        s.action("use_block", args(t).put("offhand", hand == InteractionHand.OFF_HAND).put("replace", replace).put("type", Prefs.get().theme.typeReplace)
                .put("angel", t.angel()).put("force", Cap.FORCE_PLACE.on()).put("copies", copies(s, at)));
        swing(hand);
        ((MinecraftAccessor) mc).linkbuilder$setRightClickDelay(Cap.FAST_PLACE.on() ? 0 : 4);
        return true;
    }

    /** The attack button. @param first a new click, not one held down @return whether the game must not handle it */
    public static boolean attack(boolean first) {
        Minecraft mc = Minecraft.getInstance();
        Targeting.Target t = target();
        ClientState s = ClientState.get();
        if (t == null || t.angel() || mc.player.getMainHandItem().is(ItemTags.SWORDS)
                || near(t) && !Cap.BULLDOZER.on() && !Cap.NO_UPDATES.on() && s.symmetry.equals("none")) {
            return false;
        }
        if (!first && (breakDelay-- > 0 || t.hit().equals(lastBroken))) {
            return true;
        }
        lastBroken = t.hit();
        breakDelay = Cap.BULLDOZER.on() ? 0 : 5;
        s.action("use_break", args(t).put("copies", copies(s, t.hit())));
        swing(InteractionHand.MAIN_HAND);
        return true;
    }
}
