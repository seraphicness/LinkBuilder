package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.mod.Lang;
import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.gui.ContextMenu;
import dev.seraphicness.linkbuilder.mod.gui.EditorScreen;
import dev.seraphicness.linkbuilder.mod.gui.PanelScreen;
import dev.seraphicness.linkbuilder.mod.net.ClientNet;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import dev.seraphicness.linkbuilder.mod.state.Options;
import dev.seraphicness.linkbuilder.mod.state.Symmetry;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import net.minecraft.world.phys.Vec3;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The game's key settings of the mod, and what the tools of the editor do: {@link #right} is the tool's own action
 * (right button), {@link #left} its second one (Shift + right button).
 */
public final class BuilderInput {

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(LinkBuilderClient.MOD_ID, "main"));

    /** Brush actions and what the other mouse button does. */
    private static final Map<String, String> INVERSE = Map.of(
            "height_raise", "height_lower", "height_lower", "height_raise",
            "sculpt_add", "sculpt_remove", "sculpt_remove", "sculpt_add",
            "grow", "melt", "melt", "grow", "sculpt_field:inflate", "sculpt_field:deflate", "sculpt_field:deflate", "sculpt_field:inflate");

    private static final java.util.Set<String> CONTINUOUS = java.util.Set.of("height_raise", "height_lower", "height_smooth", "sculpt_field:inflate",
            "sculpt_field:deflate", "sculpt_field:blob");

    /** Without a preview: they change no blocks, need a direction, or only go by what is there at the time. */
    private static final java.util.Set<String> NO_PREVIEW = java.util.Set.of("brush_select", "smear", "set_biome", "generate_biome", "butcher", "regen");

    private static KeyMapping editor, menu, colors, gradient;
    private static final Map<Capabilities.Cap, KeyMapping> CAPS = new java.util.EnumMap<>(Capabilities.Cap.class);

    private static int brushCooldown;
    private static String stroke;
    private static BlockPos lastStamp;
    /** Fast place / bulldozer: one stroke per held button. */
    private static String holdStroke;
    private static int holdCooldown;
    private static BlockPos lastHoldPos;
    private static long lastListPoll;
    /** Blocks the magic selection has taken since the button went down. */
    private static final java.util.Set<Object> MAGIC = new java.util.HashSet<>();
    private static boolean looping;

    private BuilderInput() {
    }

    private static KeyMapping key(String name, int code) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.linkbuilder." + name,
                InputConstants.Type.KEYBOARD, code, CATEGORY));
    }

    public static void register() {
        editor = key("editor", InputConstants.KEY_RSHIFT);
        menu = key("menu", InputConstants.KEY_LALT);
        colors = key("colors", InputConstants.UNKNOWN.getValue());
        gradient = key("gradient", InputConstants.UNKNOWN.getValue());
        for (Capabilities.Cap c : Capabilities.Cap.values()) {
            CAPS.put(c, key("cap_" + c.id(), c == Capabilities.Cap.REPLACE ? InputConstants.KEY_R : InputConstants.UNKNOWN.getValue()));
        }
        // START: before vanilla's handleKeybinds sees the clicks.
        ClientTickEvents.START_CLIENT_TICK.register(BuilderInput::beforeTick);
        ClientTickEvents.END_CLIENT_TICK.register(BuilderInput::afterTick);
    }

    public static boolean isEditorKey(KeyEvent e) {
        return editor.matches(e);
    }

    public static boolean isMenuKey(KeyEvent e) {
        return menu.matches(e);
    }

    /** A key while playing (see {@code KeyboardMixin}). @return whether the game must not see it */
    public static boolean gameKey(KeyEvent e) {
        return BuilderTools.key(e);
    }

    private static void beforeTick(Minecraft mc) {
        ClientState s = ClientState.get();
        Capabilities.tick(mc);
        BuilderTools.tick(mc);
        Handles.tick(mc);
        if (!s.builderMode || !Pointer.inEditor() || mc.player == null) {
            stroke = null;
            return;
        }
        if (Gizmo.dragging()) {
            Gizmo.tick(s, Pointer.grabbing());
        }
        while (Pointer.nextPick(mc)) {
            Targeting.Target t = Targeting.current(1f);
            if (t != null && !t.angel()) {
                ClientNet.send(new C2S.PickBlock(t.hit()));
            }
        }
        if (Placement.get() != null) {
            while (Pointer.nextUse(mc)) {
                Targeting.Target t = Targeting.current(1f);
                if (t != null && Placement.get().ready()) {
                    Placement.get().stand(t.placeAt());
                }
            }
            while (Pointer.nextAttack(mc)) {
                // nothing else while something floats
            }
            return;
        }
        if (TerrainSculpt.active(s)) {
            TerrainSculpt.tick(s, mc);
            return;
        }
        switch (s.tool) {
            case BRUSH -> {
                brushTick(s, mc);
                return;
            }
            case SLOPE, GRADIENT -> {
                lineTick(s, mc);
                return;
            }
            case LASSO -> {
                lassoTick(s, mc);
                return;
            }
            case PLACE -> holdTick(s, mc);
            case MAGIC_SELECT -> magicTick(s, mc);
            case ANNOTATE -> {
                Annotations.tick(s, mc);
                return;
            }
            case PASTE -> {
                if (!Stamps.kinds().isEmpty()) {
                    Stamps.tick(s, mc);
                    return;
                }
                stampTick(s, mc);
            }
            default -> {
            }
        }
        while (Pointer.nextAttack(mc)) {
            left(s, mc);
        }
        while (Pointer.nextUse(mc)) {
            right(s, mc);
        }
    }

    private static BlockPos hit() {
        Targeting.Target t = Targeting.current(1f);
        return t == null || t.angel() ? null : t.hit();
    }

    /** Slope and gradient: the first click sets one end, the next one the other end, and dragging paints between them. */
    private static void lineTick(ClientState s, Minecraft mc) {
        boolean down = Pointer.useDown(mc);
        boolean click = false;
        while (Pointer.nextUse(mc)) {
            click = true;
        }
        while (Pointer.nextAttack(mc)) {
            s.lineA = s.lineB = null;
        }
        if (click) {
            Targeting.Target t = Targeting.current(1f);
            if (t == null || t.angel()) {
                return;
            }
            double[] at = { t.hit().x() + 0.5, t.hit().y() + (s.tool == Tool.SLOPE ? 0 : 0.5), t.hit().z() + 0.5 };
            if (s.lineA == null) {
                s.lineA = at;
                return;
            }
            if (s.lineB == null) {
                s.lineB = at;
            }
            stroke = newStroke();
            lastStamp = null;
            brushCooldown = 0;
        } else if (!down) {
            if (stroke != null && s.lineB != null) {
                String lock = s.tool == Tool.GRADIENT ? s.gradientLock : "none";
                if (!lock.equals("both")) {
                    s.lineB = null;
                }
                if (lock.equals("none")) {
                    s.lineA = null;
                }
            }
            stroke = null;
            return;
        }
        BlockPos c = hit();
        if (stroke == null || c == null || brushCooldown-- > 0 || !moved(s, c)) {
            return;
        }
        lastStamp = c;
        brushCooldown = 3;
        Ghosts.hold(s.action(s.tool == Tool.SLOPE ? "height_slope" : "gradient", s.seeded(lineArgs(s, c))));
    }

    private static boolean moved(ClientState s, BlockPos c) {
        // Stamps that barely moved would just repaint the same blocks; "space" strokes keep the distance chosen.
        double min = Studio.stroke.equals("space") ? Math.max(1, 2 * s.brushRadius * Math.max(0.05, Studio.strokeSpacing))
                : s.brushAction.equals("sculpt_field:grab") ? 1 : Math.max(1, s.brushRadius * 0.4);
        return lastStamp == null || lastStamp.distanceSq(c) >= min * min;
    }

    public static ActionArgs lineArgs(ClientState s, BlockPos c) {
        ActionArgs a = brushArgs(s, c);
        double[] p = s.lineA, q = s.lineB == null ? new double[] { c.x() + 0.5, c.y() + 0.5, c.z() + 0.5 } : s.lineB;
        a.put("x1", p[0]).put("y1", p[1]).put("z1", p[2]).put("x2", q[0]).put("y2", q[1]).put("z2", q[2]);
        return s.tool == Tool.SLOPE ? a : a.put("axis", s.gradientType).put("interpolation", s.gradientCurve).put("clamp", s.gradientClamp);
    }

    /** The loop is drawn with the button held and cast onto the blocks in view when it is released. */
    private static void lassoTick(ClientState s, Minecraft mc) {
        while (Pointer.nextUse(mc)) {
            s.screenLoop.clear();
            looping = true;
        }
        while (Pointer.nextAttack(mc)) {
            s.screenLoop.clear();
            looping = true;
        }
        if (!looping) {
            return;
        }
        double[] at = Pointer.screen();
        double[] last = s.screenLoop.isEmpty() ? null : s.screenLoop.getLast();
        if (last == null || Math.hypot(at[0] - last[0], at[1] - last[1]) > 0.008) {
            s.screenLoop.add(at);
        }
        if (Pointer.useDown(mc) || Pointer.attackDown(mc)) {
            return;
        }
        looping = false;
        if (s.screenLoop.size() >= 3) {
            Vec3[] v = Pointer.view();
            s.action("lasso_screen", ActionArgs.create().put("points", ActionArgs.formatPoints(s.screenLoop)).put("eye", one(Targeting.eye(1f)))
                    .put("forward", one(v[0])).put("right", one(v[1])).put("up", one(v[2])).put("depth", s.lassoDepth).put("non_solid", s.lassoPlants)
                    .put("range", 256).put("selmode", mc.hasShiftDown() ? "subtract" : s.selMode));
        }
        s.screenLoop.clear();
    }

    private static String one(Vec3 v) {
        return ActionArgs.formatPoints(List.of(new double[] { v.x, v.y, v.z }));
    }

    /** Dragging over other kinds of blocks adds them too. */
    private static void magicTick(ClientState s, Minecraft mc) {
        if (!Pointer.useDown(mc) && !Pointer.attackDown(mc)) {
            MAGIC.clear();
            return;
        }
        BlockPos p = hit();
        if (p == null || MAGIC.isEmpty()) {
            return;
        }
        if (MAGIC.add(mc.level.getBlockState(new net.minecraft.core.BlockPos(p.x(), p.y(), p.z())).getBlock())) {
            magic(s, p, Pointer.attackDown(mc) ? "subtract" : "add");
        }
    }

    /** Dragging stamps again whenever the last one is far enough away. */
    private static void stampTick(ClientState s, Minecraft mc) {
        if (!Pointer.useDown(mc)) {
            lastStamp = null;
            return;
        }
        Targeting.Target t = Targeting.current(1f);
        if (t == null || t.angel() || lastStamp == null || s.clipboard == null) {
            return;
        }
        double apart = Math.max(1, Math.max(s.clipboard.size().x(), s.clipboard.size().z()) * s.stampSpacing);
        if (lastStamp.distanceSq(t.placeAt()) >= apart * apart) {
            stamp(s, t.placeAt());
        }
    }

    private static void stamp(ClientState s, BlockPos at) {
        if (stroke == null) {
            stroke = newStroke();
        }
        lastStamp = at;
        Ghosts.hold(s.action("paste_stamp", s.seeded(stampArgs(s, at)).put("stroke", stroke)));
        s.reseed();
    }

    public static ActionArgs stampArgs(ClientState s, BlockPos at) {
        return ActionArgs.create().pos(at).put("air", s.pasteAir).put("furniture", s.pasteFurniture).put("entities", s.pasteEntities)
                .put("biomes", s.pasteBiomes).put("random_rotation", s.stampRandomRotation).put("mask", s.mask);
    }

    /** Holding a mouse button paints continuously; one stroke = one undo step. */
    private static void brushTick(ClientState s, Minecraft mc) {
        boolean useDown = Pointer.useDown(mc), attackDown = Pointer.attackDown(mc);
        // A click shorter than a tick is over by now, but still counts as one stamp.
        while (Pointer.nextUse(mc)) {
            useDown = true;
        }
        while (Pointer.nextAttack(mc)) {
            attackDown = true;
        }
        if (!useDown && !attackDown) {
            if (lineFrom != null && lineTo != null) {
                // Line stroke: the stamps go down along the line once the button is let go.
                double step = Math.max(1, s.brushRadius * Math.max(0.1, Studio.strokeSpacing));
                double len = Math.sqrt(lineFrom.distanceSq(lineTo));
                int n = (int) Math.max(1, Math.ceil(len / step));
                BlockPos prevStamp = null;
                for (int i = 0; i <= n; i++) {
                    double f = i / (double) n;
                    BlockPos at = new BlockPos((int) Math.round(lineFrom.x() + (lineTo.x() - lineFrom.x()) * f),
                            (int) Math.round(lineFrom.y() + (lineTo.y() - lineFrom.y()) * f), (int) Math.round(lineFrom.z() + (lineTo.z() - lineFrom.z()) * f));
                    stamp(s, at, prevStamp, lineAction, lineSubtract);
                    prevStamp = at;
                }
            }
            lineFrom = lineTo = null;
            if (stroke != null) {
                s.reseed(); // the stroke was made with the numbers of its preview
            }
            stroke = null;
            lastStamp = null;
            return;
        }
        if (stroke == null) {
            stroke = newStroke();
            brushCooldown = 0;
        }
        if (brushCooldown-- > 0) {
            return;
        }
        Targeting.Target t = Targeting.current(1f);
        if (t == null || t.angel()) {
            return;
        }
        BlockPos c = t.hit();
        boolean line = Studio.stroke.equals("line");
        // Elevation goes on while the button is held; the others wait until the mouse has moved.
        if (!line && !CONTINUOUS.contains(s.brushAction) && !moved(s, c)) {
            return;
        }
        BlockPos prev = lastStamp;
        lastStamp = c;
        brushCooldown = 3;
        String action = s.brushAction;
        if (action.equals("smear") && prev == null) {
            return; // smear needs a drag direction
        }
        boolean subtract = false;
        if (attackDown && !useDown) {
            if (action.equals("brush_select")) {
                subtract = true;
            } else if (INVERSE.containsKey(action)) {
                action = INVERSE.get(action);
            } else {
                return;
            }
        }
        if (line) {
            if (lineFrom == null) {
                lineFrom = c;
                lineAction = action;
                lineSubtract = subtract;
            }
            lineTo = c;
            brushCooldown = 0;
            return;
        }
        stamp(s, c, prev, action, subtract);
    }

    private static BlockPos lineFrom, lineTo;
    private static String lineAction;
    private static boolean lineSubtract;

    /** The line of a line stroke being drawn, for the preview: {@code null} if none. */
    public static BlockPos[] strokeLine() {
        return lineFrom == null || lineTo == null ? null : new BlockPos[] { lineFrom, lineTo };
    }

    private static void stamp(ClientState s, BlockPos c, BlockPos prev, String action, boolean subtract) {
        String kind = null;
        if (action.startsWith("sculpt_field:")) {
            kind = action.substring(13);
            action = "sculpt_field";
            if (kind.equals("grab") && prev == null) {
                return; // grab needs a drag direction
            }
        }
        List<Symmetry.Copy> copies = Symmetry.copies(s, c);
        for (Symmetry.Copy copy : copies) {
            ActionArgs args = brushArgs(s, copy.pos());
            if (kind != null) {
                args.put("kind", kind).put("falloff", Studio.falloff);
                if (prev != null) {
                    args.put("dx", c.x() - prev.x()).put("dy", c.y() - prev.y()).put("dz", c.z() - prev.z());
                }
            }
            if (subtract) {
                args.put("selmode", "subtract");
            }
            if (prev != null && action.equals("smear")) {
                double[] r = copy.transform().apply(prev.x() + 0.5 - s.symX, prev.z() + 0.5 - s.symZ);
                args.put("fx", (int) Math.floor(s.symX + r[0])).put("fy", copy.flipY() ? (int) Math.floor(2 * s.symY - prev.y() - 0.5) : prev.y()).put("fz", (int) Math.floor(s.symZ + r[1]));
                if (copy.transform().isIdentity()) {
                    args.put("fx", prev.x()).put("fz", prev.z());
                }
            }
            int id = s.action(action, s.seeded(args));
            if (copy.isIdentity() && (action.equals(s.brushAction) || kind != null)) {
                Ghosts.hold(id);
            }
        }
    }

    /** What the next stamp of the brush would do; {@code null} if that cannot be shown. */
    public static ActionArgs brushPreview(ClientState s, BlockPos c) {
        if (!dev.seraphicness.linkbuilder.mod.state.Prefs.get().theme.brushPreview || NO_PREVIEW.contains(s.brushAction) || s.brushAction.startsWith("sculpt_field:")) {
            return null;
        }
        ActionArgs a = s.tool == Tool.BRUSH ? brushArgs(s, c) : lineArgs(s, c);
        a.asMap().remove("stroke");
        return s.seeded(a);
    }

    /** Fast place (hold right) and bulldozer (hold left) for the place tool. */
    private static void holdTick(ClientState s, Minecraft mc) {
        boolean use = s.fastPlace && Pointer.useDown(mc);
        boolean attack = s.bulldozer && Pointer.attackDown(mc);
        if (s.fastPlace) {
            while (Pointer.nextUse(mc)) {
                use = true;
            }
        }
        if (s.bulldozer) {
            while (Pointer.nextAttack(mc)) {
                attack = true;
            }
        }
        if (!use && !attack) {
            holdStroke = null;
            lastHoldPos = null;
            return;
        }
        if (holdStroke == null) {
            holdStroke = newStroke();
            holdCooldown = 0;
        }
        if (holdCooldown-- > 0) {
            return;
        }
        Targeting.Target t = Targeting.current(1f);
        if (t == null) {
            return;
        }
        BlockPos p = use ? (s.replaceMode && !t.angel() ? t.hit() : t.placeAt()) : t.hit();
        if (p.equals(lastHoldPos) || (attack && t.angel())) {
            return;
        }
        lastHoldPos = p;
        holdCooldown = 1;
        if (use) {
            place(s, p, holdStroke);
        } else {
            breakAt(s, p, holdStroke);
        }
    }

    static String newStroke() {
        return Long.toHexString(ThreadLocalRandom.current().nextLong());
    }

    /** One block of the pattern, the same one until it has been placed. @return {@code null} for a wrong pattern */
    public static ActionArgs placeArgs(ClientState s, BlockPos p) {
        try {
            return oriented(ActionArgs.create().pos(p).put("block", Pattern.parse(s.pattern).pick(p.x(), p.y(), p.z(), s.seed())), p);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Whether placed blocks turn like the game turns them: away from the view, on top when clicked high. */
    public static boolean autoOrient() {
        return Boolean.parseBoolean(Options.raw("place.auto_orient", "true"));
    }

    /** The look and the clicked face, for the server to turn stairs, logs and the like as the game would. */
    static ActionArgs oriented(ActionArgs a, BlockPos p) {
        if (!autoOrient()) {
            return a;
        }
        Targeting.Target t = Targeting.current(1f);
        Vec3 dir = Targeting.dir(1f);
        String face = "up";
        double hx = 0.5, hy = 0, hz = 0.5;
        if (t != null && !t.angel()) {
            int dx = t.placeAt().x() - t.hit().x(), dy = t.placeAt().y() - t.hit().y(), dz = t.placeAt().z() - t.hit().z();
            face = dy > 0 ? "up" : dy < 0 ? "down" : dx > 0 ? "east" : dx < 0 ? "west" : dz > 0 ? "south" : dz < 0 ? "north" : "up";
            hx = t.hitVec().x - p.x();
            hy = t.hitVec().y - p.y();
            hz = t.hitVec().z - p.z();
        }
        double yaw = Math.toDegrees(Math.atan2(-dir.x, dir.z)), pitch = Math.toDegrees(-Math.asin(Math.clamp(dir.y, -1, 1)));
        return a.put("auto", true).put("face", face).put("hx", Math.rint(hx * 1000) / 1000).put("hy", Math.rint(hy * 1000) / 1000)
                .put("hz", Math.rint(hz * 1000) / 1000).put("yaw", Math.rint(yaw * 10) / 10).put("pitch", Math.rint(pitch * 10) / 10);
    }

    /** Places the pattern's block at p and its symmetry copies (turned to match). */
    private static void place(ClientState s, BlockPos p, String strokeId) {
        String block;
        try {
            block = Pattern.parse(s.pattern).pick(p.x(), p.y(), p.z(), s.seed());
        } catch (IllegalArgumentException e) {
            s.notify(Lang.t("input.pattern_error", e.getMessage()));
            return;
        }
        for (Symmetry.Copy c : Symmetry.copies(s, p)) {
            int id = s.action("place_block", image(c, oriented(ActionArgs.create().pos(c.pos()).put("block", block).put("stroke", strokeId), p)));
            if (c.isIdentity()) {
                Ghosts.hold(id);
            }
        }
        s.reseed();
    }

    private static ActionArgs image(Symmetry.Copy c, ActionArgs a) {
        return c.isIdentity() ? a : a.put("turns", c.transform().quarterTurns()).put("mirror_x", c.transform().mirrorX()).put("mirror_z", c.transform().mirrorZ())
                .put("mirror_y", c.flipY());
    }

    private static void breakAt(ClientState s, BlockPos p, String strokeId) {
        for (Symmetry.Copy c : Symmetry.copies(s, p)) {
            if (s.bulldozer && s.bulldozerRadius > 0) {
                s.action("clear", ActionArgs.create().put("bx", c.pos().x()).put("by", c.pos().y()).put("bz", c.pos().z())
                        .put("radius", s.bulldozerRadius).put("brush_shape", "sphere").put("mask", s.mask).put("stroke", strokeId));
            } else {
                s.action("break_block", ActionArgs.create().pos(c.pos()).put("stroke", strokeId));
            }
        }
    }

    public static ActionArgs brushArgs(ClientState s, BlockPos c) {
        ActionArgs a = ActionArgs.create()
                .put("bx", c.x()).put("by", c.y()).put("bz", c.z())
                .put("radius", s.brushRadius).put("falloff", s.brushFalloff).put("strength", s.brushStrength)
                .put("brush_shape", s.brushShape)
                .put("noise", s.noiseType).put("scale", s.noiseScale)
                .put("pattern", s.pattern).put("mask", s.mask)
                .put("biome", s.brushBiome).put("script", s.brushScript)
                .put("selmode", s.brushAction.equals("brush_select") && !s.selMode.equals("replace") ? s.selMode : "add")
                .put("x", c.x()).put("y", c.y()).put("z", c.z());
        switch (s.brushAction) {
            case "morph" -> a.put("erode", s.morphErode).put("erode_faces", s.morphErodeFaces).put("dilate", s.morphDilate)
                    .put("dilate_faces", s.morphDilateFaces);
            case "feature_place" -> a.put("id", s.featureId);
            case "structure_place" -> a.put("id", s.structureId);
            case "regen" -> regenArgs(s, a);
            case "snapshot_restore" -> snapshotArgs(s, a);
            default -> {
            }
        }
        String table = Options.current(s);
        Options.add(table.isEmpty() ? s.brushAction : table, a);
        if (s.brushAction.equals("script_run")) {
            Options.script(a);
        }
        if (s.brushAction.startsWith("height_") && !Options.raw("height.picture", "").isEmpty()) {
            a.put("picture", Options.raw("height.picture", ""));
        }
        if (stroke != null) {
            a.put("stroke", stroke);
        }
        return ClientState.parseExtra(a, s.brushExtra);
    }

    public static ActionArgs regenArgs(ClientState s, ActionArgs a) {
        return a.put("seed", s.regenSeed).put("biomes", s.regenBiomes).put("furniture", s.regenFurniture);
    }

    public static ActionArgs snapshotArgs(ClientState s, ActionArgs a) {
        if (!s.snapshotName.isEmpty()) {
            a.put("name", s.snapshotName);
        }
        return a.put("biomes", s.snapshotBiomes).put("furniture", s.snapshotFurniture).put("entities", s.snapshotEntities);
    }

    private static void afterTick(Minecraft mc) {
        ClientState s = ClientState.get();
        s.tick();
        while (editor.consumeClick()) {
            if (mc.gui.screen() == null && mc.player != null) {
                mc.gui.setScreen(new EditorScreen());
            }
        }
        while (menu.consumeClick()) {
            if (mc.gui.screen() == null && s.accepted) {
                mc.gui.setScreen(new ContextMenu());
            }
        }
        for (KeyMapping k : new KeyMapping[] { colors, gradient }) {
            while (k.consumeClick()) {
                if (mc.gui.screen() == null && s.accepted) {
                    mc.gui.setScreen(new PanelScreen(k == colors ? PanelScreen.Kind.COLORS : PanelScreen.Kind.GRADIENT));
                }
            }
        }
        CAPS.forEach((c, k) -> {
            while (k.consumeClick()) {
                if (s.accepted && mc.player != null && mc.player.isCreative()) {
                    Capabilities.toggle(c);
                }
            }
        });
        long sinceList = System.currentTimeMillis() - lastListPoll;
        if (s.builderMode && mc.player != null && (sinceList > 4000 || (s.listsStale && sinceList > 200))) {
            s.listsStale = false;
            if (s.tool == Tool.DISPLAY) {
                lastListPoll = System.currentTimeMillis();
                s.action("display_list", ActionArgs.create());
            } else if (s.tool == Tool.MARKER) {
                lastListPoll = System.currentTimeMillis();
                s.action("marker_list", ActionArgs.create());
            }
        }
    }

    /** Moves what has the handles one block, seen from the camera. */
    public static void nudge(ClientState s, Minecraft mc, int right, int up, int fwd) {
        Direction f = Direction.fromLook(mc.player.getYRot(), 0);
        int n = mc.hasControlDown() ? 5 : 1;
        // Right of facing: (dx, dz) turned clockwise is (-dz, dx).
        int dx = (f.dx * fwd - f.dz * right) * n, dz = (f.dz * fwd + f.dx * right) * n;
        if (!Gizmo.nudge(s, dx, up * n, dz) && CameraControl.active()) {
            CameraControl.pan(dx, up * n, dz);
        }
    }

    private static void left(ClientState s, Minecraft mc) {
        Targeting.Target t = Targeting.current(1f);
        if (t == null) {
            return;
        }
        switch (s.tool) {
            case SELECT -> {
                if (!s.plainBox()) {
                    point(s, t.hit(), true);
                    return;
                }
                s.setPos(s.pos1 == null ? 1 : 2, t.hit());
            }
            case MAGIC_SELECT -> {
                MAGIC.add(mc.level.getBlockState(new net.minecraft.core.BlockPos(t.hit().x(), t.hit().y(), t.hit().z())).getBlock());
                magic(s, t.hit(), "subtract");
            }
            case PLACE -> {
                if (!t.angel()) {
                    breakAt(s, t.hit(), newStroke());
                }
            }
            case MARKER -> s.action("marker_remove", ActionArgs.create().put("x", t.hit().x()).put("y", t.hit().y() + 1)
                    .put("z", t.hit().z()).put("radius", 4));
            case PATH, POINTS, RULER -> {
                List<double[]> pts = Gizmo.points(s);
                if (!pts.isEmpty()) {
                    pts.removeLast();
                    s.node = pts.size() - 1;
                }
            }
            case PASTE -> {
                if (s.clipboard != null) {
                    s.action("paste", stampArgs(s, t.placeAt()));
                }
            }
            case EXTRUDE -> {
                if (!t.angel()) {
                    s.action("extrude_face", extrudeArgs(s, t, true));
                }
            }
            case FURNITURE -> s.action("furniture_remove", ActionArgs.create());
            case DISPLAY -> {
                if (mc.hasShiftDown()) {
                    s.action("display_remove", ActionArgs.create()
                            .put("x", t.hitVec().x).put("y", t.hitVec().y).put("z", t.hitVec().z).put("radius", 3));
                } else {
                    selectDisplay(s);
                }
            }
            case GIZMO -> face(s, mc, -1);
            case INSPECT -> {
                if (!t.angel()) {
                    s.action("tinker", ActionArgs.create().pos(t.hit()));
                }
            }
            case QUICK -> quick(s, t, true);
            case FLUID -> s.action("fluid_ball", ActionArgs.create().pos(t.placeAt()).put("radius", s.brushRadius)
                    .put("fluid", s.brushExtra.contains("lava") ? "lava" : "water"));
            default -> {
            }
        }
    }

    private static void right(ClientState s, Minecraft mc) {
        Targeting.Target t = Targeting.current(1f);
        if (t == null) {
            return;
        }
        BlockPos at = t.placeAt();
        switch (s.tool) {
            case SELECT -> {
                if (!s.plainBox()) {
                    point(s, t.hit(), !s.shapeStarted);
                    return;
                }
                s.pos1 = t.hit();
                s.setPos(2, t.hit());
                s.node = 0;
            }
            case MAGIC_SELECT -> {
                if (!t.angel()) {
                    MAGIC.add(mc.level.getBlockState(new net.minecraft.core.BlockPos(t.hit().x(), t.hit().y(), t.hit().z())).getBlock());
                    magic(s, t.hit(), s.selMode);
                }
            }
            case PLACE -> place(s, s.replaceMode && !t.angel() ? t.hit() : at, newStroke());
            case SHAPE -> {
                if (s.symmetry.equals("none")) {
                    Placement.made("shape", p -> shapeArgs(s, p), (axis, deg) -> {
                        switch (axis) {
                            case 0 -> s.pitch = turned(s.pitch, deg);
                            case 1 -> s.yaw = turned(s.yaw, deg);
                            default -> s.roll = turned(s.roll, deg);
                        }
                    }, at);
                    return;
                }
                String strokeId = newStroke();
                for (Symmetry.Copy c : Symmetry.copies(s, at)) {
                    // The server mirrors and turns the voxels themselves (exact, keeps handedness).
                    s.action("shape", image(c, shapeArgs(s, c.pos()).put("stroke", strokeId)));
                }
            }
            case TEXT -> {
                if (s.text.isBlank()) {
                    s.notify(Lang.t("ui.enter_text"));
                    return;
                }
                Placement.made("text", p -> textArgs(s, p), (axis, deg) -> turnText(s, deg), at);
            }
            case EXTRUDE -> {
                if (!t.angel()) {
                    Ghosts.hold(s.action("extrude_face", extrudeArgs(s, t, false)));
                }
            }
            case MODIFY -> {
                s.lineA = new double[] { t.hit().x() + 0.5, t.hit().y() + 0.5, t.hit().z() + 0.5 };
                s.node = 0;
            }
            case MARKER -> s.action("marker_add", ActionArgs.create().pos(at).put("name", s.markerName).put("data", s.markerData));
            case PATH, POINTS, RULER -> {
                BlockPos p = s.tool == Tool.RULER ? t.hit() : at;
                List<double[]> pts = Gizmo.points(s);
                // After the chosen point, so paths can be refined in the middle.
                int i = s.node >= 0 && s.node < pts.size() ? s.node + 1 : pts.size();
                double[] made = { p.x() + 0.5, p.y() + 0.5, p.z() + 0.5 };
                pts.add(i, made);
                if (s.tool == Tool.POINTS) {
                    s.pointRows.put(made, s.pointRow);
                }
                s.node = i;
            }
            case PASTE -> {
                if (s.clipboard == null) {
                    s.notify(Lang.t("command.the_clipboard_is_empty"));
                } else {
                    stroke = null;
                    stamp(s, at);
                }
            }
            case FURNITURE -> {
                if (s.furnitureId.isEmpty()) {
                    s.notify(Lang.t("input.choose_furniture_in_the_palette_n"));
                    return;
                }
                float yaw = Math.round((mc.player.getYRot() + 180f) / 90f) * 90f;
                s.action("furniture_place", ActionArgs.create()
                        .put("id", s.furnitureId).put("variant", s.furnitureVariant)
                        .put("x", at.x() + 0.5).put("y", at.y()).put("z", at.z() + 0.5).put("yaw", yaw));
            }
            case DISPLAY -> dev.seraphicness.linkbuilder.mod.gui.EntityPanels.spawn(s, at);
            case GIZMO -> face(s, mc, 1);
            case INSPECT -> {
                if (!t.angel()) {
                    s.inspectAt = t.hit();
                    s.action("target_info", ActionArgs.create().pos(t.hit()));
                }
            }
            case FLUID -> s.action("fluid_fill", Options.add("fluid_fill", ActionArgs.create().pos(at)));
            case QUICK -> quick(s, t, false);
            default -> {
                // the tools that are held down have their own methods
            }
        }
    }

    private static double turned(double angle, double by) {
        return ((angle + by) % 360 + 360) % 360;
    }

    private static void turnText(ClientState s, double degrees) {
        List<String> order = List.of("south", "west", "north", "east");
        int i = order.indexOf(s.textFacing);
        if (i >= 0) {
            s.textFacing = order.get(Math.floorMod(i + (int) Math.signum(degrees) * (int) Math.max(1, Math.round(Math.abs(degrees) / 90)), 4));
        }
    }

    public static ActionArgs textArgs(ClientState s, BlockPos at) {
        ActionArgs a = ActionArgs.create();
        dev.seraphicness.linkbuilder.mod.net.LocalFiles.drawText(s, a);
        return a.pos(at).put("text", s.text).put("font", s.textFont).put("size", s.textSize).put("depth", s.textDepth)
                .put("bold", s.textBold).put("facing", s.textFacing).put("pattern", s.pattern).put("mask", s.mask).put("full_blocks", Options.raw("text.full_blocks", "true"))
                .put("keep", Options.raw("text.keep", "false"));
    }

    /** Where something new appears: at the crosshair, or a few blocks ahead. */
    public static BlockPos front() {
        Targeting.Target t = Targeting.current(1f);
        if (t != null) {
            return t.placeAt();
        }
        Minecraft mc = Minecraft.getInstance();
        net.minecraft.world.phys.Vec3 v = mc.player.getEyePosition().add(mc.player.getLookAngle().scale(8));
        return new BlockPos((int) Math.floor(v.x), (int) Math.floor(v.y), (int) Math.floor(v.z));
    }

    public static ActionArgs extrudeArgs(ClientState s, Targeting.Target t, boolean shrink) {
        return ActionArgs.create().pos(t.hit()).put("face", side(t).id()).put("shrink", shrink).put("compare", s.extrudeCompare)
                .put("displace", s.extrudeDisplace).put("count", s.extrudeCount).put("limit", s.extrudeLimit);
    }

    public static ActionArgs floodArgs(ClientState s, BlockPos at) {
        return ActionArgs.create().pos(at).put("limit", s.floodLimit).put("up", s.floodUp).put("down", s.floodDown).put("horizontal", s.floodLevel)
                .put("corners", s.floodCorners).put("pattern", s.pattern);
    }

    /** @return {@code null} while something is missing */
    public static ActionArgs modifyArgs(ClientState s) {
        boolean around = s.modifyMode.equals("revolve") || s.modifyMode.equals("rotate");
        if (s.selection() == null || around && s.lineA == null) {
            return null;
        }
        ActionArgs a = ActionArgs.create().put("axis", s.modifyAxis).put("angle", s.modifyAngle).put("count", s.modifyCount).put("type", s.modifyType)
                .put("relative", s.modifyRelative).put("tx", s.modifyX).put("ty", s.modifyY).put("tz", s.modifyZ).put("keep", s.placeKeep).put("air", s.pasteAir);
        return around ? a.put("cx", s.lineA[0]).put("cy", s.lineA[1]).put("cz", s.lineA[2]) : a;
    }

    /** Enter: finishes what the tool has prepared. @return whether there was something */
    public static boolean confirm(ClientState s) {
        switch (s.tool) {
            case PASTE -> {
                return Stamps.confirm(s);
            }
            case ANNOTATE -> {
                return Annotations.finish(s);
            }
            case PATH -> {
                if (s.pathPoints.isEmpty()) {
                    return false;
                }
                submitPath(s);
            }
            case POINTS -> {
                if (s.controlPoints.isEmpty()) {
                    return false;
                }
                submitPoints(s);
            }
            case MODIFY -> {
                ActionArgs a = modifyArgs(s);
                if (a == null) {
                    return false;
                }
                Ghosts.hold(s.action("modify_" + s.modifyMode, a));
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Delete: takes back what the tool has prepared. @return whether there was something */
    public static boolean delete(ClientState s) {
        if (s.tool == Tool.ANNOTATE && !Annotations.blocks().isEmpty()) {
            Annotations.drop();
            return true;
        }
        List<double[]> pts = s.tool == Tool.MODIFY ? null : Gizmo.points(s);
        if (pts != null && !pts.isEmpty()) {
            if (s.node >= 0 && s.node < pts.size()) {
                pts.remove(s.node);
                s.node = Math.min(s.node, pts.size() - 1);
            } else {
                pts.clear();
            }
            return true;
        }
        if (s.lineA != null) {
            s.lineA = s.lineB = null;
            return true;
        }
        if (s.tool == Tool.DISPLAY && !s.selectedDisplay.isEmpty()) {
            s.action("display_remove", ActionArgs.create().put("uuid", s.selectedDisplay));
            s.selectedDisplay = "";
            return true;
        }
        if (s.tool == Tool.MARKER && !s.selectedMarker.isEmpty()) {
            s.action("marker_remove", ActionArgs.create().put("uuid", s.selectedMarker));
            s.selectedMarker = "";
            return true;
        }
        return false;
    }

    /** A new point where the chosen one is, ready to be dragged away. */
    public static boolean extrudePoint(ClientState s) {
        List<double[]> pts = s.tool == Tool.PATH || s.tool == Tool.POINTS ? Gizmo.points(s) : null;
        if (pts == null || pts.isEmpty()) {
            return false;
        }
        int i = s.node >= 0 && s.node < pts.size() ? s.node : pts.size() - 1;
        pts.add(i + 1, pts.get(i).clone());
        s.node = i + 1;
        return true;
    }

    private static void point(ClientState s, BlockPos p, boolean first) {
        s.shapeStarted = true;
        s.action("select_point", ActionArgs.create().pos(p).put("type", s.selType).put("first", first).put("selmode", s.selMode));
    }

    /** The side of the block that was hit. */
    public static Direction side(Targeting.Target t) {
        for (Direction d : Direction.values()) {
            if (t.hit().offset(d.dx, d.dy, d.dz).equals(t.placeAt())) {
                return d;
            }
        }
        return Direction.UP;
    }

    /** One click of the quick tool. {@code other}: the second mouse button. */
    private static void quick(ClientState s, Targeting.Target t, boolean other) {
        if (t.angel()) {
            return;
        }
        switch (s.quickKind) {
            case "feature", "structure" -> {
                String id = s.quickKind.equals("feature") ? s.featureId : s.structureId;
                if (other) {
                    s.action("undo", ActionArgs.create());
                } else if (id.isEmpty()) {
                    s.notify(Lang.t("ui.choose_feature"));
                } else {
                    s.action(s.quickKind + "_place", ActionArgs.create().pos(t.hit()).put("id", id));
                }
            }
            case "floodfill" -> {
                if (other) {
                    ClientNet.send(new C2S.PickBlock(t.hit()));
                } else {
                    Ghosts.hold(s.action("floodfill", s.seeded(floodArgs(s, t.placeAt()))));
                    s.reseed();
                }
            }
            case "repl" -> {
                if (other) {
                    ClientNet.send(new C2S.PickBlock(t.hit()));
                } else {
                    quickAction(s, t, false);
                }
            }
            case "cycler", "build" -> quickAction(s, t, other);
            default -> {
                if (!other) {
                    quickAction(s, t, false);
                }
            }
        }
    }

    private static void quickAction(ClientState s, Targeting.Target t, boolean other) {
        int id = s.action("tool", s.seeded(quickArgs(s, t, other)));
        if (!other) {
            Ghosts.hold(id);
        }
        s.reseed();
    }

    public static ActionArgs quickArgs(ClientState s, Targeting.Target t, boolean other) {
        return ActionArgs.create().pos(t.hit()).put("kind", s.quickKind).put("left", other).put("face", side(t).id())
                .put("range", s.quickRange).put("pattern", s.pattern).put("secondary", s.quickSecondary).put("mask", s.mask)
                .put("mode", s.quickPick).put("type", s.quickTree).put("floating", s.quickFloating);
    }

    /** Chooses the display whose position is closest to the look ray. */
    public static void selectDisplay(ClientState s) {
        Vec3 eye = Targeting.eye(1f), dir = Targeting.dir(1f);
        String best = null;
        double bestD = 2.0;
        for (Map<String, String> row : s.listing("displays")) {
            try {
                String[] p = row.get("pos").split(",");
                Vec3 v = new Vec3(Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
                double along = v.subtract(eye).dot(dir);
                if (along < 0 || along > 128) {
                    continue;
                }
                double d = eye.add(dir.scale(along)).distanceTo(v) / Math.max(1, along * 0.05);
                if (d < bestD) {
                    bestD = d;
                    best = row.get("uuid");
                }
            } catch (RuntimeException ignored) {
                // malformed row
            }
        }
        s.selectedDisplay = best == null ? "" : best;
        s.notify(best == null ? Lang.t("input.you_are_not_pointing_at_a") : Lang.t("input.display_selected_drag_the_handles_to"));
        if (best == null) {
            s.action("display_list", ActionArgs.create());
        }
    }

    public static void selectMarker(ClientState s) {
        Vec3 eye = Targeting.eye(1f), dir = Targeting.dir(1f);
        s.selectedMarker = "";
        double least = 1;
        for (Map<String, String> row : s.listing("markers")) {
            Vec3 v = Handles.at(row).add(0, 0.25, 0);
            double along = v.subtract(eye).dot(dir), d = eye.add(dir.scale(along)).distanceTo(v) / Math.max(1, along * 0.05);
            if (along > 0 && along < 128 && d < least) {
                least = d;
                s.selectedMarker = row.get("uuid");
            }
        }
    }

    public static void cycleCamera(ClientState s, Minecraft mc) {
        if (mc.player == null) {
            return;
        }
        switch (CameraControl.mode()) {
            case NORMAL -> {
                Vec3 pivot;
                var sel = s.selection();
                if (sel != null) {
                    pivot = new Vec3((sel.min().x() + sel.max().x() + 1) / 2.0, (sel.min().y() + sel.max().y() + 1) / 2.0,
                            (sel.min().z() + sel.max().z() + 1) / 2.0);
                } else {
                    Targeting.Target t = Targeting.current(1f);
                    pivot = t == null ? mc.player.getEyePosition() : new Vec3(t.hit().x() + 0.5, t.hit().y() + 0.5, t.hit().z() + 0.5);
                }
                CameraControl.orbit(pivot, Math.max(6, pivot.distanceTo(mc.player.getEyePosition())));
                s.notify(Lang.t("input.camera_orbit_look_to_rotate_wheel"));
            }
            case ORBIT -> {
                CameraControl.pin(CameraControl.eye(1f));
                s.notify(Lang.t("input.camera_pinned_watch_from_here_while"));
            }
            case PINNED -> {
                CameraControl.reset();
                s.notify(Lang.t("input.camera_normal"));
            }
        }
    }

    /** The wheel while playing (see {@code MouseScrollMixin}). @return true if consumed */
    public static boolean onScroll(double wheel) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.gui.screen() == null && (Handles.scroll(wheel) || BuilderTools.scroll(wheel));
    }

    public static void radius(ClientState s, double by) {
        s.brushRadius = Math.clamp(s.brushRadius + by, 0, 32);
        s.bulldozerRadius = (int) Math.clamp(s.bulldozerRadius + by, 0, 16);
    }

    /** The wheel over the world: orbit zoom, or Ctrl for the brush radius. */
    public static boolean onEditorScroll(double wheel) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || wheel == 0) {
            return false;
        }
        ClientState s = ClientState.get();
        if (mc.hasControlDown()) {
            radius(s, Math.signum(wheel));
            return true;
        }
        if (CameraControl.mode() == CameraControl.Mode.ORBIT) {
            CameraControl.zoom(wheel);
            return true;
        }
        return false;
    }

    private static void magic(ClientState s, BlockPos p, String mode) {
        s.action("magic_select", ActionArgs.create().pos(p).put("match", s.magicMatch).put("mask", s.mask)
                .put("radius", s.magicRadius).put("diagonal", s.magicDiagonal).put("selmode", mode)
                .put("limit", s.magicLimit).put("range", s.magicRange).put("up", s.magicUp).put("down", s.magicDown)
                .put("horizontal", s.magicLevel).put("surface", s.magicSurface));
    }

    /** Push/pull the selection face the camera looks at. */
    private static void face(ClientState s, Minecraft mc, int amount) {
        if (s.selection() == null) {
            s.notify(Lang.t("editor.there_is_no_selection"));
            return;
        }
        Direction d = Direction.fromLook(mc.player.getYRot(), mc.player.getXRot());
        int n = mc.hasShiftDown() ? amount * 5 : amount;
        s.action("select_expand", ActionArgs.create().put("face", d.id()).put("amount", n));
    }

    /** Where the middle of the shape is when it is put on a cell. */
    public static BlockPos shapeCentre(ClientState s, BlockPos at) {
        return Options.raw("shape.pivot", "centre").equals("base") && !s.shapeType.flat() ? at.offset(0, (int) Math.round(s.ry), 0) : at;
    }

    /** A shape floating at a point, as if the shape tool had been used there (Shift+A). */
    public static void shapeAt(ClientState s, BlockPos at) {
        Placement.made("shape", p -> shapeArgs(s, p), (axis, deg) -> {
            switch (axis) {
                case 0 -> s.pitch = turned(s.pitch, deg);
                case 1 -> s.yaw = turned(s.yaw, deg);
                default -> s.roll = turned(s.roll, deg);
            }
        }, at);
    }

    public static ActionArgs shapeArgs(ClientState s, BlockPos at) {
        return Options.add("shape", ActionArgs.create()).pos(shapeCentre(s, at))
                .put("type", s.shapeType.id())
                .put("rx", s.rx).put("ry", s.ry).put("rz", s.rz)
                .put("param", s.param).put("thickness", s.thickness)
                .put("yaw", s.yaw).put("pitch", s.pitch).put("roll", s.roll)
                .put("pattern", s.pattern).put("mask", s.mask);
    }

    public static ActionArgs pathArgs(ClientState s) {
        ActionArgs a = ActionArgs.create()
                .put("type", s.pathType.name().toLowerCase())
                .put("points", ActionArgs.formatPoints(s.pathPoints))
                .put("radius", s.pathRadius).put("loop", s.pathLoop).put("sag", s.pathSag)
                .put("ground", s.pathGround).put("pattern", s.pattern).put("mask", s.mask)
                .put("radius_end", s.pathRadiusEnd).put("easing", s.pathEasing).put("invert", s.pathInvert);
        Options.add("path", a);
        if (s.pathPoints.stream().anyMatch(p -> s.nodeRadius.containsKey(p))) {
            a.put("node_radius", String.join(";", s.pathPoints.stream().map(p -> s.nodeRadius.containsKey(p) ? Double.toString(s.nodeRadius.get(p)) : "").toList()));
        }
        if (s.pathPoints.stream().anyMatch(p -> !s.nodeBlocks.getOrDefault(p, "").isBlank())) {
            a.put("node_blocks", String.join("|", s.pathPoints.stream().map(p -> s.nodeBlocks.getOrDefault(p, "")).toList()));
        }
        if (!s.pathStairs.isBlank()) {
            a.put("stairs", s.pathStairs).put("headroom", 2);
            if (!s.pathSlab.isBlank()) {
                a.put("slab", s.pathSlab);
            }
        }
        return a;
    }

    public static void submitPath(ClientState s) {
        submitPath(s, false);
    }

    /** @param again the points stay for another one */
    public static void submitPath(ClientState s, boolean again) {
        if (s.pathPoints.isEmpty()) {
            s.notify(Lang.t("input.there_are_no_path_points"));
            return;
        }
        Ghosts.hold(s.action("path", s.seeded(pathArgs(s))));
        s.reseed();
        if (!again) {
            s.pathPoints.clear();
            s.node = -1;
        }
    }

    public static ActionArgs pointArgs(ClientState s) {
        ActionArgs a = Options.add("points", ActionArgs.create()).put("kind", s.pointKind.name().toLowerCase())
                .put("points", ActionArgs.formatPoints(s.controlPoints)).put("param", s.pointParam)
                .put("pattern", s.pattern).put("mask", s.mask);
        if (s.controlPoints.stream().anyMatch(p -> s.pointRows.getOrDefault(p, 0) > 0)) {
            a.put("rows", String.join(",", s.controlPoints.stream().map(p -> Integer.toString(s.pointRows.getOrDefault(p, 0))).toList()));
        }
        return a;
    }

    public static void submitPoints(ClientState s) {
        submitPoints(s, false);
    }

    public static void submitPoints(ClientState s, boolean again) {
        if (s.controlPoints.isEmpty()) {
            s.notify(Lang.t("input.there_are_no_control_points"));
            return;
        }
        Ghosts.hold(s.action("point_shape", s.seeded(pointArgs(s))));
        s.reseed();
        if (!again) {
            s.controlPoints.clear();
            s.node = -1;
        }
    }
}
