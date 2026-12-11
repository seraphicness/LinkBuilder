package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

/** Server half of the camera tools: noclip (spectator for players without the mod), flight speed, teleport/jump, views. */
public final class CameraModule {

    private CameraModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "camera";
        r.register(cat, "noclip", c -> {
            Player p = c.player();
            PlayerSession s = c.session();
            boolean on = c.args().bool("value", !s.noclip());
            if (c.args().bool("client", false)) {
                // The mod passes through blocks in creative mode; the server only has to let it.
                s.setNoclip(on, null);
            } else if (on && !s.noclip()) {
                s.setNoclip(true, p.getGameMode());
                p.setGameMode(GameMode.SPECTATOR);
            } else if (!on && s.noclip()) {
                GameMode back = s.noclipReturn() == null ? GameMode.CREATIVE : s.noclipReturn();
                s.setNoclip(false, null);
                p.setGameMode(back);
                if (back == GameMode.CREATIVE) {
                    p.setAllowFlight(true);
                    p.setFlying(true);
                }
            }
            if (c.args().bool("client", false)) {
                c.reply().result(true, "", 0);
                return;
            }
            c.reply().ok(Tr.t("camera.no_clip", (on ? Tr.t("camera.on") : Tr.t("camera.off"))), 0);
        });
        r.register(cat, "fly_speed", c -> {
            float v = (float) Math.clamp(c.args().decimal("speed", 0.1), 0.01, 1.0);
            c.player().setFlySpeed(v);
            c.reply().ok(Tr.t("camera.fly_speed", v), 0);
        });
        r.register(cat, "teleport", c -> {
            var a = c.args();
            Location l = c.player().getLocation();
            org.bukkit.World world = c.world();
            if (a.has("world")) {
                var key = org.bukkit.NamespacedKey.fromString(a.require("world"));
                world = key == null ? null : org.bukkit.Bukkit.getWorld(key);
                if (world == null) {
                    throw new IllegalArgumentException(Tr.t("camera.no_world", a.require("world")));
                }
            }
            Location to = new Location(world, a.decimal("x", l.getX()), a.decimal("y", l.getY()), a.decimal("z", l.getZ()),
                    (float) a.decimal("yaw", l.getYaw()), (float) a.decimal("pitch", l.getPitch()));
            if (Math.abs(to.getY()) > 4096 || Math.abs(to.getX()) > 30_000_000 || Math.abs(to.getZ()) > 30_000_000) {
                throw new IllegalArgumentException(Tr.t("camera.the_coordinates_are_out_of_range"));
            }
            c.player().teleport(to, PlayerTeleportEvent.TeleportCause.PLUGIN);
            c.reply().ok(Tr.t("camera.move"), 0);
        });
    }
}
