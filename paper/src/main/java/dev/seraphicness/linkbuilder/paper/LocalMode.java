package dev.seraphicness.linkbuilder.paper;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * A server the Fabric mod started for a singleplayer world ({@code -Dlinkbuilder.local=<game pid>}): it stops when
 * its player leaves or the game exits, so the world is free again for singleplayer.
 */
final class LocalMode implements Listener {

    private final JavaPlugin plugin;
    private boolean joined;

    private LocalMode(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    static void install(JavaPlugin plugin) {
        String parent = System.getProperty("linkbuilder.local");
        if (parent == null) {
            return;
        }
        LocalMode mode = new LocalMode(plugin);
        Bukkit.getPluginManager().registerEvents(mode, plugin);
        try {
            ProcessHandle.of(Long.parseLong(parent.trim())).ifPresent(game -> game.onExit()
                    .thenRun(() -> Bukkit.getScheduler().runTask(plugin, () -> mode.stop("the game exited"))));
        } catch (NumberFormatException ignored) {
            // no game to watch: the server still stops when its player leaves
        }
        // Nobody joined within five minutes (the game failed to connect): don't hold the world forever.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!mode.joined && Bukkit.getOnlinePlayers().isEmpty()) {
                mode.stop("nobody joined");
            }
        }, 5 * 60 * 20L);
        plugin.getLogger().info("Local singleplayer server for game process " + parent);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        joined = true;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // The quitting player is still counted during the event.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (Bukkit.getOnlinePlayers().isEmpty()) {
                stop("the player left");
            }
        }, 20L);
    }

    private void stop(String why) {
        plugin.getLogger().info("Stopping the local server: " + why);
        Bukkit.shutdown();
    }
}
