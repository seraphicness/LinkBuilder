package dev.seraphicness.linkbuilder.paper.net;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.LinkBuilderProtocol;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.codec.ByteWriter;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.protocol.S2C;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.modules.SelectionModule;
import dev.seraphicness.linkbuilder.paper.modules.UtilityModule;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.ops.Ghosts;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.session.Sessions;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.view.ViewDistance;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Handles serverbound packets and pushes state back to the mod. */
public final class PacketRouter implements Editor.StateSync {

    private static final int REGISTRY_CHUNK_BYTES = 256 * 1024;
    /** Selections with more cells than this are synced as their bounds only. */
    private static final long MAX_SYNC_CELLS = 6_000_000L;
    /** Listing rows are sent in pages under the payload cap. */
    private static final int LISTING_PAGE_BYTES = 512 * 1024;

    private static final int GHOST_PART_BYTES = 512 * 1024;

    private final Sessions sessions;
    private final BlockCodec codec;
    private ActionRegistry registry;
    private Editor editor;
    private Messaging messaging;
    /** Last action request id per player, so progress packets can name it. */
    private final Map<UUID, Integer> lastRequest = new HashMap<>();

    public PacketRouter(Sessions sessions, BlockCodec codec) {
        this.sessions = sessions;
        this.codec = codec;
    }

    public void bind(ActionRegistry registry, Editor editor, Messaging messaging) {
        this.registry = registry;
        this.editor = editor;
        this.messaging = messaging;
    }

    public void handle(Player player, C2S packet) {
        PlayerSession s = sessions.get(player);
        if (packet instanceof C2S.ViewDistance v) {
            if (s.hasMod()) {
                viewDistance(player, v.chunks());
            }
            return;
        }
        if (!(packet instanceof C2S.Hello) && !s.modAccepted()) {
            return;
        }
        switch (packet) {
            case C2S.Hello hello -> hello(player, s, hello);
            case C2S.RequestRegistry r -> sendRegistry(player);
            case C2S.SetSelection sel -> s.enqueue(() -> true, () -> select(player, s, sel));
            case C2S.Action action -> {
                lastRequest.put(player.getUniqueId(), action.requestId());
                ActionArgs args = new ActionArgs(new HashMap<>(action.args()));
                registry.dispatch(new Ctx(player, s, args,
                        (ok, msg, n) -> messaging.send(player, new S2C.ActionResult(action.requestId(), ok, msg, n)), editor),
                        action.action());
            }
            case C2S.PickBlock pick -> pick(player, pick.pos());
            case C2S.ViewDistance v -> {
                // handled above: it needs no editing permission
            }
        }
    }

    private void select(Player player, PlayerSession s, C2S.SetSelection sel) {
        Region incoming = sel.box() == null ? null : Region.box(sel.box());
        if (sel.box() != null && sel.box().volume() > MAX_SYNC_CELLS * 64) {
            return; // absurd box from a modified client
        }
        if (sel.mode() == C2S.SetSelection.REPLACE) {
            s.setSelection(incoming);
            return;
        }
        Region current = s.selection();
        Ctx c = new Ctx(player, s, ActionArgs.create(), (ok, msg, n) -> {
        }, editor);
        editor.async(c, () -> java.util.Optional.ofNullable(SelectionModule.combine(current, incoming, sel.mode())), next -> {
            s.setSelection(next.orElse(null));
            selection(player, s);
        });
    }

    private void hello(Player player, PlayerSession s, C2S.Hello hello) {
        if (hello.protocolVersion() != LinkBuilderProtocol.PROTOCOL_VERSION) {
            messaging.send(player, new S2C.Welcome(false, LinkBuilderProtocol.PROTOCOL_VERSION,
                    Tr.t("server.protocol_version_mismatch_server_mod", LinkBuilderProtocol.PROTOCOL_VERSION, hello.protocolVersion()),
                    List.of(), 0, false));
            return;
        }
        s.setHasMod(true);
        messaging.send(player, new S2C.ViewDistance(0, maxViewDistance(player)));
        if (!player.hasPermission("linkbuilder.use")) {
            messaging.send(player, new S2C.Welcome(false, LinkBuilderProtocol.PROTOCOL_VERSION,
                    Tr.t("server.you_lack_the_permission_linkbuilder_use"), List.of(), 0, false));
            return;
        }
        s.setModAccepted(true);
        long max = player.hasPermission(ActionRegistry.PERMISSION_UNLIMITED) ? Long.MAX_VALUE : editor.settings().maxVolume();
        messaging.send(player, new S2C.Welcome(true, LinkBuilderProtocol.PROTOCOL_VERSION, "",
                registry.allowedActions(player), max, codec.craftEngine().present()));
        sendRegistry(player);
        history(player, s);
        clipboard(player, s);
        selection(player, s);
        listing(player, "annotations", UtilityModule.rows(player.getWorld().getName()));
    }

    private int maxViewDistance(Player player) {
        return player.hasPermission("linkbuilder.view-distance") ? Math.clamp(editor.settings().maxViewDistance(), 0, ViewDistance.limit()) : 0;
    }

    /** What each player asked for: a respawn or a world change makes a new loader that has forgotten it. */
    private final java.util.Map<UUID, Integer> wantedView = new java.util.concurrent.ConcurrentHashMap<>();

    /** After a respawn or a world change: the player's own distance again, once the new loader exists. */
    public void reapplyView(Player player) {
        Integer chunks = wantedView.get(player.getUniqueId());
        if (chunks != null && chunks > 0) {
            player.getScheduler().runDelayed(org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(PacketRouter.class), t -> {
                if (player.isOnline()) {
                    viewDistance(player, chunks);
                }
            }, null, 2L);
        }
    }

    public void forgetView(UUID id) {
        wantedView.remove(id);
    }

    private void viewDistance(Player player, int chunks) {
        int max = maxViewDistance(player), wanted = Math.clamp(chunks, 0, max);
        wantedView.put(player.getUniqueId(), wanted);
        try {
            int now = ViewDistance.set(player, wanted);
            messaging.send(player, new S2C.ViewDistance(wanted == 0 ? 0 : now, max));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sends the CraftEngine palette in slices under the payload cap. */
    public void sendRegistry(Player player) {
        List<PaletteEntry> all = codec.craftEngine().palette();
        List<List<PaletteEntry>> chunks = new ArrayList<>();
        List<PaletteEntry> cur = new ArrayList<>();
        int bytes = 0;
        for (PaletteEntry e : all) {
            ByteWriter w = new ByteWriter();
            e.write(w);
            if (!cur.isEmpty() && bytes + w.size() > REGISTRY_CHUNK_BYTES) {
                chunks.add(cur);
                cur = new ArrayList<>();
                bytes = 0;
            }
            cur.add(e);
            bytes += w.size();
        }
        chunks.add(cur);
        for (int i = 0; i < chunks.size(); i++) {
            messaging.send(player, new S2C.RegistryChunk(i, chunks.size(), chunks.get(i)));
        }
        listing(player, "furniture_looks", codec.craftEngine().looks());
    }

    /** Re-sends the palette to every connected mod user (CraftEngine reload). */
    public void broadcastRegistry() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerSession s = sessions.getIfPresent(p.getUniqueId());
            if (s != null && s.modAccepted()) {
                sendRegistry(p);
            }
        }
    }

    private void pick(Player player, BlockPos pos) {
        World world = player.getWorld();
        if (!world.isChunkLoaded(pos.x() >> 4, pos.z() >> 4)) {
            return;
        }
        BlockData data = world.getBlockAt(pos.x(), pos.y(), pos.z()).getBlockData();
        messaging.send(player, new S2C.PickResult(pos, codec.encode(data), codec.displayName(data), codec.isCustom(data)));
    }

    public void progress(UUID owner, long done, long total) {
        Player p = Bukkit.getPlayer(owner);
        PlayerSession s = sessions.getIfPresent(owner);
        if (p != null && s != null && s.modAccepted()) {
            messaging.send(p, new S2C.Progress(lastRequest.getOrDefault(owner, -1), done, total));
        }
    }

    public void forget(UUID uuid) {
        lastRequest.remove(uuid);
    }

    // ------------------------------------------------------------- StateSync

    @Override
    public void history(Player player, PlayerSession s) {
        if (s.modAccepted()) {
            messaging.send(player, new S2C.HistoryState(s.history().undoCount(), s.history().redoCount(), s.history().labels(10)));
        }
    }

    @Override
    public void clipboard(Player player, PlayerSession s) {
        if (!s.modAccepted()) {
            return;
        }
        Clipboard c = s.clipboard();
        if (c == null) {
            messaging.send(player, new S2C.ClipboardState(false, BlockPos.ZERO, BlockPos.ZERO, 0, 0, Transform.IDENTITY));
        } else {
            messaging.send(player, new S2C.ClipboardState(true, c.size(), c.minOffset(), c.nonAirCount(),
                    c.furniture().size(), c.transform()));
            Transform turned = c.transform();
            dev.seraphicness.linkbuilder.paper.edit.Workers.submit(() -> java.util.Optional.ofNullable(Ghosts.clipboard(c, editor)))
                    .whenComplete((data, error) -> editor.main(() -> {
                        // Something newer is on its way when the clipboard changed meanwhile.
                        if (s.clipboard() == c && c.transform().equals(turned)) {
                            ghost(player, "clipboard", error == null ? data.orElse(null) : null);
                        }
                    }));
        }
    }

    private static String text(BlockPos p) {
        return p.x() + "," + p.y() + "," + p.z();
    }

    @Override
    public void placement(Player player, PlayerSession s) {
        PlayerSession.Placement p = s.placement();
        if (!s.modAccepted() || p == null) {
            return;
        }
        Clipboard c = p.clip();
        var box = c.placedBox(BlockPos.ZERO);
        listing(player, "placement", List.of(java.util.Map.of("min", text(box.min()), "size", text(new BlockPos(box.sizeX(), box.sizeY(), box.sizeZ())), "anchor", text(c.anchor()),
                "cut", Boolean.toString(p.cut() != null))));
        dev.seraphicness.linkbuilder.paper.edit.Workers.submit(() -> java.util.Optional.ofNullable(Ghosts.clipboard(c, editor)))
                .whenComplete((data, error) -> editor.main(() -> {
                    if (s.placement() != null && s.placement().clip() == c) {
                        ghost(player, "placement", error == null ? data.orElse(null) : null);
                    }
                }));
    }

    @Override
    public void selection(Player player, PlayerSession s) {
        if (!s.modAccepted()) {
            return;
        }
        Region r = s.selection();
        if (r == null) {
            messaging.send(player, new S2C.SelectionSync(null));
        } else if (r.isBox() || r.bounds().volume() > MAX_SYNC_CELLS) {
            messaging.send(player, new S2C.SelectionSync(r.bounds()));
        } else {
            byte[] cells = r.cells().toBytes();
            if (cells.length > LinkBuilderProtocol.MAX_CLIENTBOUND_BYTES - 64) {
                messaging.send(player, new S2C.SelectionSync(r.bounds()));
            } else {
                messaging.send(player, new S2C.SelectionSync(r.bounds(), cells));
            }
        }
    }

    @Override
    public void listing(Player player, String kind, List<Map<String, String>> rows) {
        PlayerSession s = sessions.getIfPresent(player.getUniqueId());
        if (s == null || !s.modAccepted()) {
            return;
        }
        // Page rows so a big listing never exceeds the clientbound cap; the first page has "page=0".
        List<Map<String, String>> page = new ArrayList<>();
        int bytes = 0;
        int index = 0;
        for (Map<String, String> row : rows) {
            int size = 16;
            for (Map.Entry<String, String> e : row.entrySet()) {
                size += e.getKey().length() + e.getValue().length() * 3 + 8;
            }
            if (!page.isEmpty() && bytes + size > LISTING_PAGE_BYTES) {
                messaging.send(player, new S2C.Listing(index == 0 ? kind : kind + "+", page));
                page = new ArrayList<>();
                bytes = 0;
                index++;
            }
            page.add(row);
            bytes += size;
        }
        messaging.send(player, new S2C.Listing(index == 0 ? kind : kind + "+", page));
    }

    @Override
    public void ghost(Player player, String key, byte[] data) {
        PlayerSession s = sessions.getIfPresent(player.getUniqueId());
        if (s == null || !s.modAccepted()) {
            return;
        }
        if (data == null) {
            messaging.send(player, new S2C.Ghost(key, 0, 0, new byte[0]));
            return;
        }
        int parts = Math.max(1, (data.length + GHOST_PART_BYTES - 1) / GHOST_PART_BYTES);
        for (int i = 0; i < parts; i++) {
            messaging.send(player, new S2C.Ghost(key, i, parts,
                    java.util.Arrays.copyOfRange(data, i * GHOST_PART_BYTES, Math.min(data.length, (i + 1) * GHOST_PART_BYTES))));
        }
    }

    @Override
    public void listingAll(String kind, List<Map<String, String>> rows) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            listing(p, kind, rows);
        }
    }
}
