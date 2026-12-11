package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.action.ScriptTemplate;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.BlockColors;
import org.bukkit.block.data.BlockData;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LoadState;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.Bit32Lib;
import org.luaj.vm2.lib.DebugLib;
import org.luaj.vm2.lib.PackageLib;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.ZeroArgFunction;
import org.luaj.vm2.lib.jse.JseBaseLib;
import org.luaj.vm2.lib.jse.JseMathLib;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lua script brushes/operations. A script defines
 * <pre>
 * params = { height = 5 }            -- optional defaults (overridable with p_height=…)
 * function block(x, y, z, current, p) -- return a block state string, or nil to keep
 *   if y < p.height then return "minecraft:stone" end
 * end
 * </pre>
 * Scripts live in {@code plugins/LinkBuilder/scripts/}, are shared between builders, and run
 * in a sandbox (no io/os/luajava/require/load from files) with an instruction budget.
 */
public final class ScriptModule {

    private static final int MAX_SOURCE = 24 * 1024;
    private static final long INSTRUCTION_BUDGET = 50_000_000L;

    private ScriptModule() {
    }

    static File dir(Editor ed) {
        File d = new File(ed.plugin().getDataFolder(), "scripts");
        d.mkdirs();
        return d;
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "script";
        r.compute(cat, "script_upload", c -> {
            if (!ed.settings().allowScriptUpload()) {
                throw new IllegalStateException(Tr.t("script.script_upload_is_disabled_on_this"));
            }
            String name = BlueprintModule.safeName(c.args().require("name"));
            String src = c.args().require("source");
            if (src.length() > MAX_SOURCE) {
                throw new IllegalArgumentException(Tr.t("script.the_script_is_too_long_at"));
            }
            // Compile once to report syntax errors immediately.
            sandbox(new long[] { INSTRUCTION_BUDGET }).load(src, name);
            try {
                Files.writeString(new File(dir(ed), name + ".lua").toPath(), "-- author: " + c.player().getName() + "\n" + src,
                        StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException(Tr.t("script.saving_failed", e.getMessage()));
            }
            c.reply().ok(Tr.t("script.script_saved", name), 0);
        });
        r.compute(cat, "script_list", c -> {
            File[] files = dir(ed).listFiles((d, n) -> n.endsWith(".lua"));
            List<Map<String, String>> rows = new ArrayList<>();
            if (files != null) {
                for (File f : files) {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("name", f.getName().substring(0, f.getName().length() - 4));
                    try {
                        String src = Files.readString(f.toPath(), StandardCharsets.UTF_8);
                        row.put("author", src.startsWith("-- author: ") ? src.substring(11, Math.max(11, src.indexOf('\n'))) : "");
                        row.put("source", src.length() > 8000 ? src.substring(0, 8000) : src);
                    } catch (IOException e) {
                        row.put("error", e.getMessage());
                    }
                    rows.add(row);
                }
            }
            ed.sync().listing(c.player(), "scripts", rows);
            c.reply().ok(Tr.t("script.scripts", rows.size()), rows.size());
        });
        r.compute(cat, "script_delete", c -> {
            String name = BlueprintModule.safeName(c.args().require("name"));
            File f = new File(dir(ed), name + ".lua");
            if (!f.delete()) {
                throw new IllegalArgumentException(Tr.t("script.script_not_found", name));
            }
            c.reply().ok(Tr.t("script.script_deleted", name), 0);
        });
        r.compute(cat, "script_run", c -> run(c, ed));
        r.compute(cat, "block_colors", c -> c.reply().result(true, "",
                BlockColors.add(c.player().getUniqueId(), ed.codec(), c.args().require("blocks"), c.args().bool("first", true))));
    }

    static Globals sandbox(long[] budget) {
        Globals g = new Globals();
        g.load(new JseBaseLib());
        g.load(new PackageLib());
        g.load(new Bit32Lib());
        g.load(new TableLib());
        g.load(new StringLib());
        g.load(new JseMathLib());
        g.load(new DebugLib()); // needs "package"
        LoadState.install(g);
        LuaC.install(g);
        for (String unsafe : new String[] { "dofile", "loadfile", "require", "collectgarbage", "print" }) {
            g.set(unsafe, LuaValue.NIL);
        }
        g.set("package", LuaValue.NIL);
        // Instruction budget via a count hook, then hide the debug library.
        LuaValue sethook = g.get("debug").get("sethook");
        sethook.call(new ZeroArgFunction() {
            @Override
            public LuaValue call() {
                budget[0] -= 10_000;
                if (budget[0] < 0) {
                    throw new LuaError(Tr.t("script.the_script_exceeded_its_execution_limit"));
                }
                return NIL;
            }
        }, LuaValue.valueOf(""), LuaValue.valueOf(10_000));
        g.set("debug", LuaValue.NIL);
        return g;
    }

    /** Scripts that define {@code block(…)}; all others are written like Axiom's. */
    private static final java.util.regex.Pattern OWN_STYLE = java.util.regex.Pattern.compile("(?m)^\\s*(function\\s+block\\s*\\(|block\\s*=\\s*function)");

    private static String read(Editor ed, String name) {
        try {
            return Files.readString(new File(dir(ed), name + ".lua").toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalArgumentException(Tr.t("script.script_not_found", name));
        }
    }

    private static String inline(Editor ed, String src) {
        if (!ed.settings().allowScriptUpload()) {
            throw new IllegalStateException(Tr.t("script.script_upload_is_disabled_on_this"));
        }
        if (src.length() > MAX_SOURCE) {
            throw new IllegalArgumentException(Tr.t("script.the_script_is_too_long_at"));
        }
        return src;
    }

    private static void axiom(Ctx c, Editor ed, String name, ScriptTemplate t, long[] budget) {
        AxiomScript script = new AxiomScript(c, ed, name, t.fill(c.args()), budget);
        var reg = ed.target(c);
        if (t.once()) {
            var o = ed.centre(c, reg);
            script.run(o.x(), o.y(), o.z());
        } else {
            ed.checkVolume(c.player(), reg.volume());
            Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
            for (long packed : reg.packedPositions()) {
                var p = dev.seraphicness.linkbuilder.common.math.BlockPos.unpack(packed);
                if (c.view().inWorld(p.y()) && mask.test(p.x(), p.y(), p.z())) {
                    script.run(p.x(), p.y(), p.z());
                }
            }
        }
        ed.apply(c, Tr.t("script.script", name), script.plan(), List.of());
    }

    /** A mask written in Lua: {@code lua:} and the source, or {@code lua:@name} for a saved script. */
    public static Editor.BoundMask mask(Ctx c, Editor ed, String text) {
        String src = text.strip();
        ScriptTemplate t = ScriptTemplate.parse(src.startsWith("@") ? read(ed, BlueprintModule.safeName(src.substring(1))) : inline(ed, src));
        AxiomScript script = new AxiomScript(c, ed, "mask", t.fill(ActionArgs.create()), new long[] { INSTRUCTION_BUDGET });
        return script::test;
    }

    private static void run(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        boolean inline = a.has("source");
        String name = inline ? "brush" : BlueprintModule.safeName(a.require("script"));
        String src = inline ? inline(ed, a.require("source")) : read(ed, name);
        long[] budget = { INSTRUCTION_BUDGET };
        if (!OWN_STYLE.matcher(src).find()) {
            axiom(c, ed, name, ScriptTemplate.parse(src), budget);
            return;
        }
        Globals g = sandbox(budget);
        LuaValue fn;
        LuaTable params = new LuaTable();
        try {
            g.load(src, name).call();
            fn = g.get("block");
            if (!fn.isfunction()) {
                throw new IllegalArgumentException(Tr.t("script.the_script_has_no_block_x"));
            }
            LuaValue defaults = g.get("params");
            if (defaults.istable()) {
                Varargs k = LuaValue.NIL;
                while (!(k = defaults.next(k.arg1())).arg1().isnil()) {
                    params.set(k.arg1(), k.arg(2));
                }
            }
        } catch (LuaError e) {
            throw new IllegalArgumentException(Tr.t("script.script_error", e.getMessage()));
        }
        for (Map.Entry<String, String> e : a.asMap().entrySet()) {
            if (e.getKey().startsWith("p_")) {
                String v = e.getValue();
                LuaValue lv;
                try {
                    lv = LuaValue.valueOf(Double.parseDouble(v));
                } catch (NumberFormatException ex) {
                    lv = v.equals("true") || v.equals("false") ? LuaValue.valueOf(Boolean.parseBoolean(v)) : LuaValue.valueOf(v);
                }
                params.set(e.getKey().substring(2), lv);
            }
        }
        Map<String, BlockData> decoded = new HashMap<>();
        Map<BlockData, LuaValue> encoded = new HashMap<>();
        LuaValue script = fn;
        // Scripts may keep state between blocks, so they run on one worker, in order.
        ed.sequentialRegion(c, Tr.t("script.script", name), (x, y, z, cur) -> {
            try {
                LuaValue curV = encoded.computeIfAbsent(cur, d -> LuaValue.valueOf(ed.codec().encode(d)));
                LuaValue out = script.invoke(LuaValue.varargsOf(new LuaValue[] {
                        LuaValue.valueOf(x), LuaValue.valueOf(y), LuaValue.valueOf(z), curV, params })).arg1();
                if (out.isnil()) {
                    return null;
                }
                String s = out.tojstring();
                BlockData d = decoded.computeIfAbsent(s, k -> ed.codec().decode(k));
                return d.equals(cur) ? null : Target.of(d);
            } catch (LuaError | IllegalArgumentException e) {
                // Nothing has been written yet: the whole edit is dropped.
                throw new IllegalArgumentException(Tr.t("script.script_error_2", x, y, z, e.getMessage()));
            }
        });
    }
}
