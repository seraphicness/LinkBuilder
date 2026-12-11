package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.BlockColors;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.VarArgFunction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Scripts written for Axiom's script brush and script masks: the whole source runs once per block with {@code x}, {@code y}, {@code z},
 * the {@code blocks} table and the functions below. CraftEngine blocks are {@code blocks["namespace:id"]}.
 */
final class AxiomScript {

    private final Editor ed;
    private final WorldView view;
    private final Globals g;
    private final LuaValue body;
    private final Plans.MapPlan plan = new Plans.MapPlan();
    private final Map<BlockData, Integer> ids = new HashMap<>();
    private final List<BlockData> states = new ArrayList<>();
    private final Map<String, LuaValue> names = new HashMap<>();
    private final Map<Long, Noise> noises = new HashMap<>();
    private final BlockColors colors;
    private final long limit;
    private final int random;

    AxiomScript(Ctx c, Editor ed, String name, String source, long[] budget) {
        this.ed = ed;
        view = c.view();
        colors = BlockColors.of(c.player().getUniqueId(), ed.codec());
        limit = Math.min(ed.settings().maxVolume(), 4_000_000);
        random = (int) Editor.seed(c);
        g = ScriptModule.sandbox(budget);
        LuaTable blocks = new LuaTable(), meta = new LuaTable();
        meta.set("__index", fn(a -> names.computeIfAbsent(a.checkjstring(2), n -> id(ed.codec().decode(n)))));
        blocks.setmetatable(meta);
        g.set("blocks", blocks);
        g.set("getBlock", fn(a -> id(plain(at(a)))));
        g.set("getBlockState", fn(a -> id(at(a))));
        g.set("setBlock", fn(a -> {
            int y = floor(a, 2);
            if (view.inWorld(y) && !a.arg(4).isnil()) {
                plan.put(new BlockPos(floor(a, 1), y, floor(a, 3)), Target.of(state(a.arg(4))));
                if (plan.size() > limit) {
                    throw new LuaError(Tr.t("script.the_script_exceeded_its_execution_limit"));
                }
            }
            return LuaValue.NIL;
        }));
        g.set("isSolid", fn(a -> LuaValue.valueOf(state(a.arg1()).getMaterial().isSolid())));
        g.set("getHighestBlockYAt", fn(a -> LuaValue.valueOf(view.highest(floor(a, 1), floor(a, 2)))));
        g.set("withBlockProperty", fn(a -> {
            BlockStateString s = BlockStateString.parse(ed.codec().encode(state(a.arg1())));
            for (int i = 2; i <= a.narg(); i++) {
                for (String p : a.checkjstring(i).split(",")) {
                    int eq = p.indexOf('=');
                    if (eq > 0) {
                        s = s.with(p.substring(0, eq).trim(), p.substring(eq + 1).trim());
                    }
                }
            }
            return id(ed.codec().decode(s.toString()));
        }));
        g.set("getBlockProperty", fn(a -> {
            String v = BlockStateString.parse(ed.codec().encode(state(a.arg1()))).properties().get(a.checkjstring(2));
            return v == null ? LuaValue.NIL : LuaValue.valueOf(v);
        }));
        g.set("isBlockTagged", fn(a -> {
            NamespacedKey key = NamespacedKey.fromString(a.checkjstring(2).replace("#", ""));
            Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
            return LuaValue.valueOf(tag != null && tag.isTagged(state(a.arg1()).getMaterial()));
        }));
        g.set("findClosestBlockToRGB", fn(a -> {
            BlockData d = colors.nearest((int) a.checkdouble(1) & 0xFFFFFF, a.optint(2, 0), a.optint(3, 1));
            return d == null ? LuaValue.NIL : id(d);
        }));
        g.set("getBlockRGB", fn(a -> {
            int rgb = colors.rgb(ed.codec(), state(a.arg1()));
            return rgb < 0 ? LuaValue.NIL : LuaValue.valueOf(rgb);
        }));
        LuaValue edges = noise(NoiseType.VORONOI_EDGES);
        g.set("getSimplexNoise", noise(NoiseType.SIMPLEX));
        g.set("getVoroniEdgeNoise", edges);
        g.set("getVoronoiEdgeNoise", edges);
        try {
            body = g.load(source, name);
        } catch (LuaError e) {
            throw new IllegalArgumentException(Tr.t("script.script_error", e.getMessage()));
        }
    }

    private static VarArgFunction fn(Function<Varargs, LuaValue> f) {
        return new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs args) {
                return f.apply(args);
            }
        };
    }

    private VarArgFunction noise(NoiseType type) {
        return fn(a -> {
            int seed = a.arg(4).isnil() ? random : a.arg(4).isnumber() ? (int) a.arg(4).todouble() : 0;
            return LuaValue.valueOf(noises.computeIfAbsent((long) type.ordinal() << 32 | (seed & 0xFFFFFFFFL), k -> new Noise(type, 8, seed))
                    .sample(a.checkdouble(1), a.checkdouble(2), a.checkdouble(3)));
        });
    }

    private static int floor(Varargs a, int i) {
        return (int) Math.floor(a.checkdouble(i));
    }

    private BlockData at(Varargs a) {
        int y = floor(a, 2);
        return view.inWorld(y) ? view.data(floor(a, 1), y, floor(a, 3)) : BlockCodec.AIR;
    }

    /** The same block in its default state. */
    private BlockData plain(BlockData d) {
        String s = ed.codec().encode(d);
        int b = s.indexOf('[');
        return b < 0 ? d : ed.codec().decode(s.substring(0, b));
    }

    private LuaValue id(BlockData d) {
        return LuaValue.valueOf(ids.computeIfAbsent(d, k -> {
            states.add(k);
            return states.size(); // 0 is never a block
        }));
    }

    private BlockData state(LuaValue v) {
        if (v.type() == LuaValue.TSTRING) {
            return ed.codec().decode(v.tojstring());
        }
        int i = v.isnumber() ? (int) v.todouble() : 0;
        if (i < 1 || i > states.size()) {
            throw new LuaError(Tr.t("script.not_a_block", v.tojstring()));
        }
        return states.get(i - 1);
    }

    private LuaValue call(int x, int y, int z) {
        g.set("x", x);
        g.set("y", y);
        g.set("z", z);
        try {
            return body.call();
        } catch (LuaError | IllegalArgumentException e) {
            throw new IllegalArgumentException(Tr.t("script.script_error_2", x, y, z, e.getMessage()));
        }
    }

    /** Runs for one block; what the script returns becomes that block. */
    void run(int x, int y, int z) {
        LuaValue out = call(x, y, z);
        if (!out.isnil() && !out.isboolean()) {
            plan.put(new BlockPos(x, y, z), Target.of(state(out)));
        }
    }

    Plans.MapPlan plan() {
        return plan;
    }

    synchronized boolean test(int x, int y, int z) {
        return call(x, y, z).toboolean();
    }
}
