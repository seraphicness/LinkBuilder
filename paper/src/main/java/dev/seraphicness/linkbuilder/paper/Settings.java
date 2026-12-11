package dev.seraphicness.linkbuilder.paper;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.List;
import java.util.Locale;

/** Values from {@code config.yml}. */
public record Settings(long maxVolume, int blocksPerTick, int millisPerTick, int historyLimit,
                       boolean requireMod, int maxShapeRadius, int maxBrushRadius, List<String> allowedWorlds,
                       String blueprintDirectory, boolean allowScriptUpload, int animatedRebuildSpeed, int threads, String worldEditCommands, Material wand, Material navigationWand, int maxViewDistance, String snapshotDirectory) {

    public static Settings load(FileConfiguration c) {
        return new Settings(
                c.getLong("limits.max-volume", 1_000_000L),
                c.getInt("performance.blocks-per-tick", 100_000),
                c.getInt("performance.millis-per-tick", 25),
                c.getInt("history.limit", 50),
                c.getBoolean("security.require-mod", false),
                c.getInt("limits.max-shape-radius", 128),
                c.getInt("limits.max-brush-radius", 32),
                c.getStringList("security.allowed-worlds"),
                c.getString("blueprints.directory", "blueprints"),
                c.getBoolean("scripts.allow-upload", true),
                c.getInt("performance.animated-rebuild-blocks-per-tick", 40),
                c.getInt("performance.threads", 0),
                c.getString("worldedit.commands", "auto").toLowerCase(Locale.ROOT),
                item(c.getString("worldedit.wand", "wooden_axe")),
                item(c.getString("worldedit.navigation-wand", "compass")),
                c.getInt("view-distance.max", 127),
                c.getString("snapshots.directory", "snapshots"));
    }

    /** @return air (never held) for "none" or an unknown name */
    private static Material item(String name) {
        Material m = Material.matchMaterial(name);
        return m == null ? Material.AIR : m;
    }
}
