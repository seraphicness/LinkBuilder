package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;

import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * World properties: time and weather (with freeze), block drops, fire spread, random tick
 * speed, mob spawning, falling-block gravity, farmland trampling, builder invulnerability.
 */
public final class WorldModule implements Listener {

    private final Set<UUID> noGravityWorlds = new HashSet<>();
    private final Set<UUID> noTrampleWorlds = new HashSet<>();
    private final Set<UUID> invulnerable = new HashSet<>();

    private WorldModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        WorldModule m = new WorldModule();
        ed.plugin().getServer().getPluginManager().registerEvents(m, ed.plugin());
        String cat = "world";
        r.register(cat, "world_time", c -> {
            World w = c.world();
            WorldSnap before = m.snap(w);
            if (c.args().has("time")) {
                w.setTime(parseTime(c.args().require("time")));
            }
            if (c.args().has("freeze")) {
                w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, !c.args().bool("freeze", false));
            }
            c.reply().ok(Tr.t("world.time", w.getTime(), (Boolean.FALSE.equals(w.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE)) ? Tr.t("world.locked") : "")), 0);
            m.recordChange(c, ed, w, before);
            m.state(c, ed);
        });
        r.register(cat, "world_weather", c -> {
            World w = c.world();
            WorldSnap before = m.snap(w);
            switch (c.args().string("weather", "")) {
                case "clear" -> {
                    w.setStorm(false);
                    w.setThundering(false);
                }
                case "rain" -> {
                    w.setStorm(true);
                    w.setThundering(false);
                }
                case "thunder" -> {
                    w.setStorm(true);
                    w.setThundering(true);
                }
                default -> {
                }
            }
            if (c.args().has("freeze")) {
                w.setGameRule(GameRule.DO_WEATHER_CYCLE, !c.args().bool("freeze", false));
            }
            c.reply().ok(Tr.t("world.weather", (w.isThundering() ? Tr.t("world.thunder") : w.hasStorm() ? Tr.t("world.rain") : Tr.t("world.clear"))), 0);
            m.recordChange(c, ed, w, before);
            m.state(c, ed);
        });
        r.register(cat, "world_rule", c -> {
            World w = c.world();
            WorldSnap before = m.snap(w);
            String rule = c.args().require("rule");
            String value = c.args().require("value");
            switch (rule) {
                case "block_drops" -> w.setGameRule(GameRule.DO_TILE_DROPS, Boolean.parseBoolean(value));
                case "fire_tick" -> w.setGameRule(GameRule.DO_FIRE_TICK, Boolean.parseBoolean(value));
                case "random_tick_speed" -> w.setGameRule(GameRule.RANDOM_TICK_SPEED, Math.clamp(Integer.parseInt(value), 0, 4096));
                case "mob_spawning" -> w.setGameRule(GameRule.DO_MOB_SPAWNING, Boolean.parseBoolean(value));
                case "mob_griefing" -> w.setGameRule(GameRule.MOB_GRIEFING, Boolean.parseBoolean(value));
                case "vines_spread" -> w.setGameRule(GameRule.DO_VINES_SPREAD, Boolean.parseBoolean(value));
                case "block_gravity" -> toggle(m.noGravityWorlds, w.getUID(), !Boolean.parseBoolean(value));
                case "trample_farmland" -> toggle(m.noTrampleWorlds, w.getUID(), !Boolean.parseBoolean(value));
                default -> throw new IllegalArgumentException(Tr.t("world.unknown_rule", rule));
            }
            c.reply().ok(Tr.t("world.world_setting", rule, value), 0);
            m.recordChange(c, ed, w, before);
            m.state(c, ed);
        });
        r.register(cat, "invulnerable", c -> {
            Player p = c.player();
            boolean on = c.args().bool("value", !m.invulnerable.contains(p.getUniqueId()));
            toggle(m.invulnerable, p.getUniqueId(), on);
            p.setInvulnerable(on);
            c.reply().ok(Tr.t("world.god_mode", (on ? Tr.t("camera.on") : Tr.t("camera.off"))), 0);
        });
        r.register(cat, "world_state", c -> m.state(c, ed));
    }

    /** Every world property the editor can change, for undo. */
    private record WorldSnap(long time, boolean storm, boolean thunder, Map<GameRule<?>, Object> rules, boolean gravity, boolean trample) {
    }

    private static final List<GameRule<?>> RULES = List.of(GameRule.DO_DAYLIGHT_CYCLE, GameRule.DO_WEATHER_CYCLE, GameRule.DO_TILE_DROPS,
            GameRule.DO_FIRE_TICK, GameRule.RANDOM_TICK_SPEED, GameRule.DO_MOB_SPAWNING, GameRule.MOB_GRIEFING, GameRule.DO_VINES_SPREAD);

    private WorldSnap snap(World w) {
        Map<GameRule<?>, Object> rules = new java.util.HashMap<>();
        for (GameRule<?> g : RULES) {
            Object v = w.getGameRuleValue(g);
            if (v != null) {
                rules.put(g, v);
            }
        }
        return new WorldSnap(w.getTime(), w.hasStorm(), w.isThundering(), rules, !noGravityWorlds.contains(w.getUID()),
                !noTrampleWorlds.contains(w.getUID()));
    }

    @SuppressWarnings("unchecked")
    private void restore(World w, WorldSnap s, boolean restoreTime) {
        if (restoreTime) {
            w.setTime(s.time());
        }
        w.setStorm(s.storm());
        w.setThundering(s.thunder());
        s.rules().forEach((g, v) -> w.setGameRule((GameRule<Object>) g, v));
        toggle(noGravityWorlds, w.getUID(), !s.gravity());
        toggle(noTrampleWorlds, w.getUID(), !s.trample());
    }

    private void recordChange(Ctx c, Editor ed, World w, WorldSnap before) {
        WorldSnap after = snap(w);
        // Time keeps running, so it is only restored when the action actually set it.
        boolean timeSet = c.args().has("time");
        ed.recordExtra(c, Tr.t("world.world_settings"), new ChangeSet.Extra() {
            public void undo() {
                restore(w, before, timeSet);
            }

            public void redo() {
                restore(w, after, timeSet);
            }
        });
    }

    private static void toggle(Set<UUID> set, UUID id, boolean add) {
        if (add) {
            set.add(id);
        } else {
            set.remove(id);
        }
    }

    private static long parseTime(String t) {
        return switch (t.toLowerCase()) {
            case "day" -> 1000;
            case "noon" -> 6000;
            case "sunset" -> 12000;
            case "night" -> 13000;
            case "midnight" -> 18000;
            case "sunrise" -> 23000;
            default -> Math.floorMod(Long.parseLong(t), 24000L);
        };
    }

    private void state(Ctx c, Editor ed) {
        World w = c.world();
        Map<String, String> row = new LinkedHashMap<>();
        row.put("time", Long.toString(w.getTime()));
        row.put("time_frozen", String.valueOf(Boolean.FALSE.equals(w.getGameRuleValue(GameRule.DO_DAYLIGHT_CYCLE))));
        row.put("weather", w.isThundering() ? "thunder" : w.hasStorm() ? "rain" : "clear");
        row.put("weather_frozen", String.valueOf(Boolean.FALSE.equals(w.getGameRuleValue(GameRule.DO_WEATHER_CYCLE))));
        row.put("block_drops", String.valueOf(w.getGameRuleValue(GameRule.DO_TILE_DROPS)));
        row.put("fire_tick", String.valueOf(w.getGameRuleValue(GameRule.DO_FIRE_TICK)));
        row.put("random_tick_speed", String.valueOf(w.getGameRuleValue(GameRule.RANDOM_TICK_SPEED)));
        row.put("mob_spawning", String.valueOf(w.getGameRuleValue(GameRule.DO_MOB_SPAWNING)));
        row.put("block_gravity", String.valueOf(!noGravityWorlds.contains(w.getUID())));
        row.put("trample_farmland", String.valueOf(!noTrampleWorlds.contains(w.getUID())));
        row.put("invulnerable", String.valueOf(invulnerable.contains(c.player().getUniqueId())));
        ed.sync().listing(c.player(), "world", List.of(row));
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onFall(EntityChangeBlockEvent e) {
        if (noGravityWorlds.contains(e.getBlock().getWorld().getUID()) && e.getEntity() instanceof FallingBlock
                && e.getTo() == Material.AIR) {
            e.setCancelled(true);
            e.getBlock().getState().update(true, false);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTrample(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL && e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.FARMLAND
                && noTrampleWorlds.contains(e.getClickedBlock().getWorld().getUID())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && invulnerable.contains(p.getUniqueId())) {
            e.setCancelled(true);
        }
    }
}
