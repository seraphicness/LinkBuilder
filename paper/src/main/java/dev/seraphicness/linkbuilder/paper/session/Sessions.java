package dev.seraphicness.linkbuilder.paper.session;

import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class Sessions {

    private final Map<UUID, PlayerSession> map = new HashMap<>();
    private final int historyLimit;

    public Sessions(int historyLimit) {
        this.historyLimit = historyLimit;
    }

    public PlayerSession get(Player player) {
        return map.computeIfAbsent(player.getUniqueId(), id -> new PlayerSession(id, historyLimit));
    }

    public PlayerSession getIfPresent(UUID uuid) {
        return map.get(uuid);
    }

    public void remove(UUID uuid) {
        map.remove(uuid);
    }

    /** Starts requests whose turn has come. */
    public void pump() {
        java.util.List.copyOf(map.values()).forEach(PlayerSession::pump);
    }

    public Iterable<PlayerSession> all() {
        return map.values();
    }
}
