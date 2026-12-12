package dev.seraphicness.linkbuilder.mod;

import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.net.ClientNet;
import dev.seraphicness.linkbuilder.mod.render.BuilderHud;
import dev.seraphicness.linkbuilder.mod.render.WorldPreview;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client entrypoint: the editor UI. The server plugin does every actual edit. */
public final class LinkBuilderClient implements ClientModInitializer {

    public static final String MOD_ID = "linkbuilder";
    public static final Logger LOGGER = LoggerFactory.getLogger("LinkBuilder");

    public static String version() {
        return FabricLoader.getInstance().getModContainer(MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
    }

    @Override
    public void onInitializeClient() {
        ClientState state = ClientState.get();
        ClientNet.register(state::handle, state::reset, state::reset);
        // Paper announces its plugin channels after the join, so say hello as soon as the
        // channel becomes sendable. Without the plugin it never does and the mod stays idle.
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!state.helloSent && client.getConnection() != null && ClientNet.canSend()) {
                state.helloSent = true;
                state.hello();
            }
        });
        BuilderInput.register();
        dev.seraphicness.linkbuilder.mod.local.LocalWorlds.register();
        new WorldPreview().register();
        new BuilderHud().register();
        dev.seraphicness.linkbuilder.mod.mcp.McpServer.sync();
        LOGGER.info("LinkBuilder {} loaded", version());
    }

    /** Re-requests the CraftEngine palette (palette screen refresh button). */
    public static void refreshRegistry() {
        ClientNet.send(new C2S.RequestRegistry());
    }
}
