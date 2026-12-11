package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Options;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** The stamp tool's list of blueprints and the copies a stroke has put down but not sent yet. */
public final class Stamps {

    private static final int MAX = 512, MAX_NAMES = 64;

    /** One blueprint of the list. */
    public static final class Kind {
        public final String name;
        public double chance = 1;
        public int offset;

        Kind(String name) {
            this.name = name;
        }
    }

    /** @param up away from the surface it stands on */
    private record Look(Kind kind, int turns, boolean flipX, boolean flipZ, net.minecraft.core.Direction up) {
    }

    private static final List<Kind> KINDS = new ArrayList<>();
    /** Middle of each copy's lowest layer; the handles move these. */
    private static final List<double[]> PLACED = new ArrayList<>();
    private static final Map<double[], Look> LOOKS = new IdentityHashMap<>();
    /** Where this stroke has already decided, also against a copy. */
    private static final List<double[]> TRIED = new ArrayList<>();
    private static final Random RANDOM = new Random();
    private static int clips;
    private static boolean stroke;

    private Stamps() {
    }

    public static List<Kind> kinds() {
        return KINDS;
    }

    public static List<double[]> placed() {
        return PLACED;
    }

    public static void forget() {
        KINDS.clear();
        drop();
    }

    public static void drop() {
        PLACED.clear();
        LOOKS.clear();
        TRIED.clear();
        stroke = false;
    }

    /** @param name a blueprint on the server, or empty for the clipboard as it is now */
    public static void add(ClientState s, String name) {
        if (KINDS.size() >= MAX_NAMES || name.isEmpty() && s.clipboard == null) {
            return;
        }
        String n = name.isEmpty() ? "#" + ++clips : name;
        if (KINDS.stream().noneMatch(k -> k.name.equals(n)) && s.action("stamp_add", ActionArgs.create().put("names", n)) >= 0) {
            KINDS.add(new Kind(n));
        }
    }

    public static void remove(Kind k) {
        KINDS.remove(k);
        PLACED.removeIf(p -> LOOKS.get(p).kind == k);
    }

    private static boolean option(String arg) {
        return Boolean.parseBoolean(Options.raw("stamp." + arg, "false"));
    }

    private static double width(ClientState s, Kind k) {
        for (Map<String, String> r : s.listing("stamps")) {
            if (r.get("name").equals(k.name)) {
                return Math.max(Integer.parseInt(r.get("x")), Integer.parseInt(r.get("z")));
            }
        }
        return 0; // not loaded yet
    }

    /** Once per tick while the tool is held. */
    static void tick(ClientState s, Minecraft mc) {
        while (Pointer.nextUse(mc)) {
            stroke = true;
            TRIED.clear();
        }
        while (Pointer.nextAttack(mc)) {
            drop();
        }
        if (!stroke) {
            return;
        }
        Targeting.Target t = Targeting.current(1f);
        if (t != null && !t.angel()) {
            for (int i = 0; i < 4 && PLACED.size() < MAX; i++) {
                attempt(s, mc, t, i == 0 && TRIED.isEmpty());
            }
        }
        if (!Pointer.useDown(mc)) {
            stroke = false;
            if (!Options.raw("stamp.place", "immediate").equals("deferred")) {
                confirm(s);
            }
        }
    }

    private static void attempt(ClientState s, Minecraft mc, Targeting.Target t, boolean middle) {
        BlockPos at = t.placeAt();
        List<Kind> ready = KINDS.stream().filter(k -> width(s, k) > 0).toList();
        if (ready.isEmpty()) {
            return;
        }
        Kind k = ready.get(RANDOM.nextInt(ready.size()));
        double angle = RANDOM.nextDouble() * 2 * Math.PI, far = middle ? 0 : Math.sqrt(RANDOM.nextDouble()) * s.brushRadius;
        String onto = Options.raw("stamp.onto", "ground");
        net.minecraft.core.Direction up = net.minecraft.core.Direction.byName(BuilderInput.side(t).id());
        boolean wall = up.getAxis().isHorizontal();
        if (onto.equals("ground") || onto.equals("walls") && !wall || onto.equals("ceiling") && up != net.minecraft.core.Direction.DOWN) {
            if (!onto.equals("ground")) {
                return;
            }
            up = net.minecraft.core.Direction.UP;
        }
        // Around the cell, in the plane of the surface.
        double da = Math.cos(angle) * far, db = Math.sin(angle) * far;
        net.minecraft.core.BlockPos c = new net.minecraft.core.BlockPos((int) Math.floor(at.x() + 0.5 + (up.getStepX() != 0 ? 0 : da)),
                (int) Math.floor(at.y() + 0.5 + (up.getStepY() != 0 ? 0 : up.getStepX() != 0 ? da : db)), (int) Math.floor(at.z() + 0.5 + (up.getStepZ() != 0 ? 0 : db)));
        c = far == 0 ? c : surface(mc, c, up, (int) Math.ceil(s.brushRadius) + 2);
        if (c == null) {
            return;
        }
        double[] p = { c.getX() + 0.5 + up.getStepX() * k.offset, c.getY() + up.getStepY() * k.offset, c.getZ() + 0.5 + up.getStepZ() * k.offset };
        double apart = number(Options.raw("stamp.spacing", "1")) * width(s, k);
        for (List<double[]> all : List.of(PLACED, TRIED)) {
            for (double[] q : all) {
                if ((up.getStepY() != 0 ? Math.hypot(p[0] - q[0], p[2] - q[2]) : Math.hypot(Math.hypot(p[0] - q[0], p[2] - q[2]), p[1] - q[1])) < apart) {
                    return;
                }
            }
        }
        TRIED.add(p.clone());
        if (RANDOM.nextDouble() >= k.chance * number(Options.raw("stamp.chance", "1"))) {
            return;
        }
        PLACED.add(p);
        LOOKS.put(p, new Look(k, option("random_yaw") ? RANDOM.nextInt(4) : 0, option("random_flip") && RANDOM.nextBoolean(),
                option("random_flip") && RANDOM.nextBoolean(), up));
    }

    private static double number(String v) {
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /** The free cell nearest to {@code c} whose neighbour against {@code up} is solid. */
    private static net.minecraft.core.BlockPos surface(Minecraft mc, net.minecraft.core.BlockPos c, net.minecraft.core.Direction up, int range) {
        for (int d = 0; d <= range; d++) {
            for (int q : new int[] { d, -d }) {
                net.minecraft.core.BlockPos p = c.relative(up, q);
                if (mc.level.getBlockState(p).canBeReplaced() && !mc.level.getBlockState(p.relative(up.getOpposite())).canBeReplaced()) {
                    return p;
                }
            }
        }
        return null;
    }

    /** Turns the chosen copy by a quarter. */
    public static boolean turn(ClientState s) {
        if (s.node < 0 || s.node >= PLACED.size()) {
            return false;
        }
        LOOKS.computeIfPresent(PLACED.get(s.node), (p, l) -> new Look(l.kind, l.turns + 1 & 3, l.flipX, l.flipZ, l.up));
        return true;
    }

    /** @return {@code null} if nothing is put down */
    public static ActionArgs args(ClientState s) {
        if (PLACED.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (double[] p : PLACED) {
            Look l = LOOKS.get(p);
            sb.append(sb.isEmpty() ? "" : ";").append(KINDS.indexOf(l.kind)).append(',').append((int) Math.floor(p[0])).append(',').append((int) Math.floor(p[1])).append(',')
                    .append((int) Math.floor(p[2])).append(',').append(l.turns).append(',').append(l.flipX ? 1 : 0).append(',').append(l.flipZ ? 1 : 0)
                    .append(',').append(l.up.ordinal());
        }
        return ActionArgs.create().put("names", String.join("|", KINDS.stream().map(k -> k.name).toList())).put("items", sb.toString()).put("keep", option("keep"))
                .put("foundation", option("foundation")).put("gravity", option("gravity")).put("air", s.pasteAir).put("furniture", s.pasteFurniture)
                .put("entities", s.pasteEntities).put("mask", s.mask);
    }

    public static boolean confirm(ClientState s) {
        ActionArgs a = args(s);
        if (a == null) {
            return false;
        }
        Ghosts.hold(s.action("stamp_place", s.seeded(a)));
        s.reseed();
        drop();
        s.node = -1;
        return true;
    }
}
