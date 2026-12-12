package dev.seraphicness.linkbuilder.paper;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.paper.ce.CraftEngineBridge;
import dev.seraphicness.linkbuilder.paper.command.LinkBuilderCommand;
import dev.seraphicness.linkbuilder.paper.command.WorldEditCommands;
import dev.seraphicness.linkbuilder.paper.edit.JobRunner;
import dev.seraphicness.linkbuilder.paper.edit.Workers;
import dev.seraphicness.linkbuilder.paper.modules.AdminModule;
import dev.seraphicness.linkbuilder.paper.modules.MarkerModule;
import dev.seraphicness.linkbuilder.paper.modules.AutoshadeModule;
import dev.seraphicness.linkbuilder.paper.modules.BlueprintModule;
import dev.seraphicness.linkbuilder.paper.modules.CameraModule;
import dev.seraphicness.linkbuilder.paper.modules.BuilderModule;
import dev.seraphicness.linkbuilder.paper.modules.ModifyModule;
import dev.seraphicness.linkbuilder.paper.modules.ClipboardModule;
import dev.seraphicness.linkbuilder.paper.modules.DisplayModule;
import dev.seraphicness.linkbuilder.paper.modules.FluidModule;
import dev.seraphicness.linkbuilder.paper.modules.GeneratorModule;
import dev.seraphicness.linkbuilder.paper.modules.HistoryModule;
import dev.seraphicness.linkbuilder.paper.modules.LandscapeModule;
import dev.seraphicness.linkbuilder.paper.modules.OperationsModule;
import dev.seraphicness.linkbuilder.paper.modules.ScriptModule;
import dev.seraphicness.linkbuilder.paper.modules.SculptModule;
import dev.seraphicness.linkbuilder.paper.modules.SelectionModule;
import dev.seraphicness.linkbuilder.paper.modules.TerrainModule;
import dev.seraphicness.linkbuilder.paper.modules.UtilityModule;
import dev.seraphicness.linkbuilder.paper.modules.FeatureModule;
import dev.seraphicness.linkbuilder.paper.modules.RestoreModule;
import dev.seraphicness.linkbuilder.paper.modules.ToolModule;
import dev.seraphicness.linkbuilder.paper.modules.WorldEditModule;
import dev.seraphicness.linkbuilder.paper.world.SideWorlds;
import dev.seraphicness.linkbuilder.paper.modules.WorldModule;
import dev.seraphicness.linkbuilder.paper.net.Messaging;
import dev.seraphicness.linkbuilder.paper.net.PacketRouter;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.session.Sessions;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.view.ViewDistance;
import org.bukkit.GameMode;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

/** LinkBuilder server side: the authority for every edit the mod requests. */
public final class LinkBuilderPlugin extends JavaPlugin implements Listener {

    private JobRunner runner;
    private Messaging messaging;
    private Sessions sessions;
    private PacketRouter router;
    private Editor editor;
    private ActionRegistry registry;
    private SideWorlds sideWorlds;

    @Override
    public void onLoad() {
        try {
            ViewDistance.install();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            getLogger().log(Level.WARNING, "Render distances beyond " + ViewDistance.limit() + " are not available on this server version", e);
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Lang.load(this);
        Settings settings = Settings.load(getConfig());

        CraftEngineBridge ce = CraftEngineBridge.NONE;
        BlockCodec[] codecRef = new BlockCodec[1];
        PacketRouter[] routerRef = new PacketRouter[1];
        if (getServer().getPluginManager().isPluginEnabled("CraftEngine")) {
            try {
                // Loaded by name only here, so a server without CraftEngine never links its classes.
                var hook = new dev.seraphicness.linkbuilder.paper.ce.CraftEngineHook(this, () -> {
                    if (codecRef[0] != null) {
                        codecRef[0].invalidate();
                    }
                    if (routerRef[0] != null) {
                        routerRef[0].broadcastRegistry();
                    }
                });
                hook.enable();
                ce = hook;
            } catch (Throwable t) {
                getLogger().log(Level.SEVERE, Lang.console(Tr.t("server.craftengine_integration_failed_only_vanilla_blocks")), t);
            }
        } else {
            getLogger().info(Lang.console(Tr.t("server.craftengine_not_found_only_vanilla_blocks")));
        }

        BlockCodec codec = new BlockCodec(ce);
        codecRef[0] = codec;
        sessions = new Sessions(settings.historyLimit());
        router = new PacketRouter(sessions, codec);
        routerRef[0] = router;
        Workers.start(settings.threads());
        runner = new JobRunner(this, settings.blocksPerTick(), settings.millisPerTick(),
                (owner, job, done, total) -> router.progress(owner, done, total));
        editor = new Editor(this, settings, codec, runner, router);
        registry = new ActionRegistry();
        OperationsModule.register(registry, editor);
        ClipboardModule.register(registry, editor);
        dev.seraphicness.linkbuilder.paper.modules.StampModule.register(registry, editor);
        BuilderModule.register(registry, editor);
        ModifyModule.register(registry, editor);
        HistoryModule.register(registry, editor);
        GeneratorModule.register(registry, editor);
        SelectionModule.register(registry, editor);
        TerrainModule.register(registry, editor);
        LandscapeModule.register(registry, editor);
        SculptModule.register(registry, editor);
        FluidModule.register(registry, editor);
        AutoshadeModule.register(registry, editor);
        BlueprintModule.register(registry, editor);
        DisplayModule.register(registry, editor);
        MarkerModule.register(registry, editor);
        dev.seraphicness.linkbuilder.paper.modules.EntityClipModule.register(registry, editor, sessions::get);
        UtilityModule.register(registry, editor);
        WorldModule.register(registry, editor);
        CameraModule.register(registry, editor);
        ScriptModule.register(registry, editor);
        AdminModule.register(registry, editor);
        WorldEditModule.register(registry, editor);
        ToolModule.register(registry, editor);
        FeatureModule.register(registry, editor);
        dev.seraphicness.linkbuilder.paper.modules.ModelModule.register(registry, editor);
        LocalMode.install(this);
        sideWorlds = new SideWorlds(this);
        RestoreModule.register(registry, editor, sideWorlds);
        getLogger().info(Lang.console(Tr.t("server.actions_registered", registry.names().size())));

        messaging = new Messaging(this, router::handle);
        router.bind(registry, editor, messaging);
        messaging.register();
        runner.start();
        // Requests waiting for a running job are looked at every tick.
        getServer().getScheduler().runTaskTimer(this, sessions::pump, 1L, 1L);

        var cmd = getCommand("linkbuilder");
        if (cmd != null) {
            LinkBuilderCommand executor = new LinkBuilderCommand(sessions, registry, editor, this::reloadSettings);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }
        var pm = getServer().getPluginManager();
        boolean worldEdit = pm.getPlugin("WorldEdit") != null || pm.getPlugin("FastAsyncWorldEdit") != null;
        // With the real WorldEdit installed its commands and wand stay its own, unless told otherwise.
        if (settings.worldEditCommands().equals("true") || settings.worldEditCommands().equals("auto") && !worldEdit) {
            new WorldEditCommands(sessions, registry, editor).register();
        }
        pm.registerEvents(this, this);
    }

    private void reloadSettings() {
        reloadConfig();
        Lang.load(this);
        editor.setSettings(Settings.load(getConfig()));
    }

    public ActionRegistry registry() {
        return registry;
    }

    @Override
    public void onDisable() {
        if (runner != null) {
            runner.stop();
        }
        Workers.stop();
        if (sideWorlds != null) {
            sideWorlds.closeAll();
        }
        if (messaging != null) {
            messaging.unregister();
        }
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent e) {
        router.reapplyView(e.getPlayer());
        PlayerSession s = sessions.getIfPresent(e.getPlayer().getUniqueId());
        if (s != null && s.modAccepted()) {
            router.listing(e.getPlayer(), "annotations", UtilityModule.rows(e.getPlayer().getWorld().getName()));
        }
    }

    /** Respawning makes a new player inside the server, whose chunk loader has the server's distance again. */
    @EventHandler
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        router.reapplyView(e.getPlayer());
    }

    /** The mod moves the player through blocks itself; without this the server would push them back. */
    @EventHandler
    public void onFailMove(io.papermc.paper.event.player.PlayerFailMoveEvent e) {
        PlayerSession s = sessions.getIfPresent(e.getPlayer().getUniqueId());
        if (s != null && s.noclip() && e.getPlayer().getGameMode() == GameMode.CREATIVE
                && e.getFailReason() != io.papermc.paper.event.player.PlayerFailMoveEvent.FailReason.MOVED_INTO_UNLOADED_CHUNK) {
            e.setAllowed(true);
            e.setLogWarning(false);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        router.forgetView(e.getPlayer().getUniqueId());
        runner.cancel(e.getPlayer().getUniqueId());
        router.forget(e.getPlayer().getUniqueId());
        dev.seraphicness.linkbuilder.paper.modules.TransferModule.forget(e.getPlayer().getUniqueId());
        dev.seraphicness.linkbuilder.paper.modules.StampModule.forget(e.getPlayer().getUniqueId());
        dev.seraphicness.linkbuilder.paper.world.BlockColors.forget(e.getPlayer().getUniqueId());
        dev.seraphicness.linkbuilder.paper.modules.ModelModule.forget(e.getPlayer().getUniqueId());
        PlayerSession s = sessions.getIfPresent(e.getPlayer().getUniqueId());
        if (s != null && s.noclip() && s.noclipReturn() != null) {
            e.getPlayer().setGameMode(s.noclipReturn());
        }
        // History is kept for the session lifetime; drop it on quit to free memory.
        sessions.remove(e.getPlayer().getUniqueId());
    }
}
