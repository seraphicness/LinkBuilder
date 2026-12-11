package dev.seraphicness.linkbuilder.mod.input;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import dev.seraphicness.linkbuilder.mod.state.Symmetry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * The tenth hotbar slot: move, clone, stack, smear, extrude, erase and symmetry while playing normally.
 * Left and right click take corners, the middle button adds a block to the box, the wheel moves along the view.
 */
public final class BuilderTools {

    public enum Kind {
        MOVE(""), CLONE(""), STACK(""), SMEAR(""), EXTRUDE(""), ERASE(""), SYMMETRY("");

        public final String icon;

        Kind(String icon) {
            this.icon = icon;
        }

        public String label() {
            return Lang.t("builder." + name().toLowerCase(Locale.ROOT));
        }

        public String hint() {
            return Lang.t("builder.hint_" + name().toLowerCase(Locale.ROOT));
        }

        private boolean floats() {
            return this == MOVE || this == CLONE;
        }

        private boolean repeats() {
            return this == STACK || this == SMEAR;
        }
    }

    private static Kind kind = Kind.MOVE;
    private static boolean selected;
    /** Copies (stack) or blocks (smear) along each axis. */
    private static final int[] OFFSET = new int[3];

    private BuilderTools() {
    }

    public static boolean available() {
        Minecraft mc = Minecraft.getInstance();
        ClientState s = ClientState.get();
        return s.accepted && !s.builderMode && mc.player != null && mc.player.isCreative() && s.can("placement_begin");
    }

    /** Whether the tenth slot is in the hand. */
    public static boolean active() {
        return selected && available();
    }

    public static Kind kind() {
        return kind;
    }

    public static void select(boolean on) {
        if (selected && !on) {
            stop(ClientState.get());
        }
        selected = on;
    }

    public static void choose(Kind k) {
        if (k != kind) {
            stop(ClientState.get());
            kind = k;
        }
    }

    /** The wheel in the context menu. */
    public static void cycle(int by) {
        choose(Kind.values()[Math.floorMod(kind.ordinal() + by, Kind.values().length)]);
    }

    private static boolean shifted() {
        return OFFSET[0] != 0 || OFFSET[1] != 0 || OFFSET[2] != 0;
    }

    public static boolean moving() {
        return kind.floats() && Placement.get() != null || kind.repeats() && shifted();
    }

    private static void stop(ClientState s) {
        if (Placement.get() != null && !s.builderMode) {
            Placement.get().cancel(s);
        }
        OFFSET[0] = OFFSET[1] = OFFSET[2] = 0;
    }

    /** Above the hotbar: size and offset. */
    public static String status(ClientState s) {
        Box b = s.selection();
        if (kind == Kind.SYMMETRY) {
            return s.symNode ? Symmetry.label(s.symmetry) : "";
        }
        if (b == null || kind == Kind.EXTRUDE) {
            return "";
        }
        String t = b.sizeX() + " × " + b.sizeY() + " × " + b.sizeZ();
        if (kind.repeats() && shifted()) {
            return t + "   " + OFFSET[0] + " " + OFFSET[1] + " " + OFFSET[2];
        }
        Placement p = Placement.get();
        if (p != null && p.ready()) {
            BlockPos d = p.box().min().subtract(b.min());
            t += "   " + d.x() + " " + d.y() + " " + d.z();
        }
        return t;
    }

    // ---------------------------------------------------------------------- input

    /** Where the wheel pushes: the view direction, or the axis whose key (X, Y, Z) is held. */
    public static Direction direction() {
        var p = Minecraft.getInstance().player;
        Vec3 l = p.getLookAngle();
        if (InputConstants.isKeyDown(InputConstants.KEY_X)) {
            return l.x >= 0 ? Direction.EAST : Direction.WEST;
        }
        if (InputConstants.isKeyDown(InputConstants.KEY_Y)) {
            return l.y >= 0 ? Direction.UP : Direction.DOWN;
        }
        if (InputConstants.isKeyDown(InputConstants.KEY_Z)) {
            return l.z >= 0 ? Direction.SOUTH : Direction.NORTH;
        }
        return Direction.fromLook(p.getYRot(), p.getXRot());
    }

    /** @return whether the wheel is used up: otherwise it changes the hotbar slot */
    static boolean scroll(double wheel) {
        Minecraft mc = Minecraft.getInstance();
        if (!available() || wheel == 0) {
            return false;
        }
        ClientState s = ClientState.get();
        int by = (int) Math.signum(wheel);
        var inv = mc.player.getInventory();
        if (!selected) {
            // The tenth slot is between the ninth and the first.
            if (by < 0 && inv.getSelectedSlot() == 8 || by > 0 && inv.getSelectedSlot() == 0) {
                selected = true;
                return true;
            }
            return false;
        }
        if (s.selection() != null && (kind.floats() || kind.repeats())) {
            Direction d = direction();
            if (kind.floats()) {
                if (Placement.get() == null) {
                    Placement.begin(s, kind == Kind.MOVE ? "cut" : "duplicate", null, true);
                }
                if (Placement.get() != null) {
                    Placement.get().move(d.dx * by, d.dy * by, d.dz * by);
                }
            } else {
                OFFSET[0] += d.dx * by;
                OFFSET[1] += d.dy * by;
                OFFSET[2] += d.dz * by;
            }
            return true;
        }
        select(false);
        inv.setSelectedSlot(by > 0 ? 8 : 0);
        return true;
    }

    /** Before the game handles its own clicks. */
    static void tick(Minecraft mc) {
        if (!active()) {
            if (selected && mc.player != null && !ClientState.get().builderMode) {
                select(false);
            }
            return;
        }
        if (mc.gui.screen() != null) {
            return;
        }
        ClientState s = ClientState.get();
        while (mc.options.keyAttack.consumeClick()) {
            left(s);
        }
        while (mc.options.keyUse.consumeClick()) {
            right(s);
        }
        while (mc.options.keyPickItem.consumeClick()) {
            middle(s);
        }
    }

    private static void corner(ClientState s, int which) {
        Targeting.Target t = Targeting.current(1f);
        if (t != null && !t.angel()) {
            s.selType = "cuboid";
            s.setPos(which, t.hit());
        }
    }

    private static void left(ClientState s) {
        if (moving()) {
            stop(s);
            s.clearSelection();
        } else if (kind == Kind.EXTRUDE) {
            extrude(s, true);
        } else if (kind != Kind.SYMMETRY) {
            corner(s, 1);
        }
    }

    private static void right(ClientState s) {
        switch (kind) {
            case EXTRUDE -> extrude(s, false);
            case SYMMETRY -> node(s);
            case ERASE -> {
                if (s.selection() != null) {
                    corner(s, 2);
                    return;
                }
                Targeting.Target t = Targeting.current(1f);
                if (t != null && !t.angel()) {
                    s.action("erase_connected", ActionArgs.create().pos(t.hit()));
                }
            }
            case MOVE, CLONE -> {
                Placement p = Placement.get();
                if (p == null) {
                    corner(s, 2);
                } else if (p.ready()) {
                    p.confirm(s, kind == Kind.CLONE, false);
                    if (kind == Kind.MOVE) {
                        s.clearSelection();
                    }
                }
            }
            default -> {
                if (!shifted()) {
                    corner(s, 2);
                    return;
                }
                Ghosts.hold(s.action(kind == Kind.STACK ? "builder_stack" : "builder_smear", repeatArgs()));
                stop(s);
                s.clearSelection();
            }
        }
    }

    private static void middle(ClientState s) {
        Targeting.Target t = Targeting.current(1f);
        if (t == null || kind == Kind.EXTRUDE || kind == Kind.SYMMETRY) {
            return;
        }
        Box b = s.selection();
        if (!moving()) {
            if (t.angel()) {
                return;
            }
            BlockPos p = t.hit();
            if (b == null) {
                corner(s, 1);
                return;
            }
            s.pos1 = new BlockPos(Math.min(b.min().x(), p.x()), Math.min(b.min().y(), p.y()), Math.min(b.min().z(), p.z()));
            s.setPos(2, new BlockPos(Math.max(b.max().x(), p.x()), Math.max(b.max().y(), p.y()), Math.max(b.max().z(), p.z())));
        } else if (kind.floats()) {
            Placement.get().stand(t.placeAt());
        } else {
            BlockPos p = t.hit();
            int[] d = { away(p.x(), b.min().x(), b.max().x()), away(p.y(), b.min().y(), b.max().y()), away(p.z(), b.min().z(), b.max().z()) };
            int[] size = { b.sizeX(), b.sizeY(), b.sizeZ() };
            for (int i = 0; i < 3; i++) {
                // As many copies as reach the block; a smear ends with its near side there.
                OFFSET[i] = kind == Kind.SMEAR ? d[i] : (int) (Math.signum(d[i]) * Math.ceil(Math.abs(d[i]) / (double) size[i]));
            }
        }
    }

    private static int away(int p, int min, int max) {
        return p > max ? p - max : p < min ? p - min : 0;
    }

    private static ActionArgs repeatArgs() {
        Prefs.Theme t = Prefs.get().theme;
        String[] names = kind == Kind.STACK ? new String[] { "nx", "ny", "nz" } : new String[] { "dx", "dy", "dz" };
        ActionArgs a = ActionArgs.create().put("keep", t.builderKeep).put("entities", t.builderEntities).put("air", t.builderAir);
        for (int i = 0; i < 3; i++) {
            a.put(names[i], OFFSET[i]);
        }
        return a;
    }

    private static ActionArgs faceArgs(boolean shrink) {
        Targeting.Target t = Targeting.current(1f);
        return t == null || t.angel() ? null : ActionArgs.create().pos(t.hit()).put("face", BuilderInput.side(t).id()).put("shrink", shrink);
    }

    private static void extrude(ClientState s, boolean shrink) {
        ActionArgs a = faceArgs(shrink);
        if (a != null) {
            s.action("extrude_face", a);
        }
    }

    /** Puts the symmetry node on the nearest half block: the middle of a face, an edge or a corner. */
    private static void node(ClientState s) {
        Targeting.Target t = Targeting.current(1f);
        if (t == null || t.angel()) {
            return;
        }
        s.symX = Math.round(t.hitVec().x * 2) / 2.0;
        s.symY = Math.round(t.hitVec().y * 2) / 2.0;
        s.symZ = Math.round(t.hitVec().z * 2) / 2.0;
        s.symNode = true;
    }

    /** A key while no screen is open. @return whether it is used up */
    static boolean key(KeyEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (!available()) {
            return false;
        }
        for (var slot : mc.options.keyHotbarSlots) {
            if (slot.matches(e)) {
                select(false);
                return false;
            }
        }
        if (e.key() == InputConstants.KEY_0 && !e.hasControlDown()) {
            select(true);
            return true;
        }
        for (String id : Keys.pressed(e)) {
            if (Handles.command(ClientState.get(), id) || command(ClientState.get(), mc, id)) {
                return true;
            }
        }
        return false;
    }

    private static boolean command(ClientState s, Minecraft mc, String id) {
        Placement floating = active() && kind.floats() ? Placement.get() : null;
        switch (id) {
            case "undo", "redo" -> s.action(id, ActionArgs.create());
            case "copy" -> {
                Targeting.Target t = Targeting.current(1f);
                if (t == null || t.angel()) {
                    return false;
                }
                s.action("copy_state", ActionArgs.create().pos(t.hit()));
            }
            case "rotate_placement" -> {
                if (floating != null) {
                    floating.rotate(s, 1, 90);
                } else if (s.symNode) {
                    s.symmetry = Symmetry.rotate(s.symmetry);
                    s.notify(Symmetry.label(s.symmetry));
                } else {
                    return false;
                }
            }
            case "flip_placement" -> {
                Direction d = Direction.fromLook(mc.player.getYRot(), mc.player.getXRot());
                if (floating != null) {
                    floating.flip(s, d);
                } else if (s.symNode) {
                    s.symmetry = Symmetry.flip(s.symmetry, d.dx != 0 ? 0 : d.dy != 0 ? 1 : 2);
                    s.notify(Symmetry.label(s.symmetry));
                } else {
                    return false;
                }
            }
            case "delete", "delete_2" -> {
                if (!active()) {
                    return false;
                }
                if (moving()) {
                    stop(s);
                } else if (kind == Kind.SYMMETRY) {
                    s.symNode = false;
                    s.symmetry = "none";
                } else if (s.selection() != null) {
                    s.action("clear", ActionArgs.create());
                    s.clearSelection();
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    // -------------------------------------------------------------------- preview

    /** Every frame while the slot is in the hand. */
    public static void show(ClientState s) {
        if (kind.repeats() && shifted() && s.selection() != null) {
            Ghosts.show(kind == Kind.STACK ? "builder_stack" : "builder_smear", repeatArgs());
        } else if (kind == Kind.EXTRUDE) {
            ActionArgs a = faceArgs(false);
            if (a != null) {
                Ghosts.show("extrude_face", a);
            }
        }
    }
}
