package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import org.bukkit.Bukkit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Diagnostics for builders/admins. Config reload lives in the command (console-safe). */
public final class AdminModule {

    private AdminModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        r.register("admin", "diagnostics", c -> {
            Runtime rt = Runtime.getRuntime();
            Map<String, String> row = new LinkedHashMap<>();
            double[] tps = Bukkit.getTPS();
            row.put("tps", String.format("%.1f / %.1f / %.1f", tps[0], tps[1], tps[2]));
            row.put("mspt", String.format("%.2f", Bukkit.getAverageTickTime()));
            row.put("memory", String.format("%,d / %,d MB", (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20));
            row.put("craftengine", String.valueOf(ed.ce().present()));
            row.put("busy", String.valueOf(ed.runner().isBusy(c.player().getUniqueId())));
            row.put("history", c.session().history().undoCount() + " / " + c.session().history().redoCount());
            row.put("selection", String.valueOf(c.session().selection()));
            row.put("clipboard", c.session().clipboard() == null ? "-" : String.format("%,d", c.session().clipboard().nonAirCount()));
            row.put("max_volume", String.format("%,d", ed.settings().maxVolume()));
            row.put("blocks_per_tick", String.valueOf(ed.settings().blocksPerTick()));
            row.put("world_allowed", String.valueOf(ed.worldAllowed(c.world())));
            row.put("actions", String.valueOf(r.allowedActions(c.player()).size()));
            ed.sync().listing(c.player(), "diagnostics", List.of(row));
            StringBuilder sb = new StringBuilder(Tr.t("admin.diagnostics"));
            row.forEach((k, v) -> sb.append("\n ").append(k).append(": ").append(v));
            c.reply().ok(sb.toString(), 0);
        });
    }
}
