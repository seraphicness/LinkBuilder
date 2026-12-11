package dev.seraphicness.linkbuilder.paper.ops;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Everything one action invocation needs. The world is the one the player was in when the action
 * started, even if they leave it while workers are busy.
 */
public record Ctx(Player player, PlayerSession session, ActionArgs args, Reply reply, Editor ed, World world, WorldView view) {

    public Ctx(Player player, PlayerSession session, ActionArgs args, Reply reply, Editor ed) {
        this(player, session, args, reply, ed, player.getWorld(), new WorldView(player.getWorld()));
    }

    /** The same action reporting elsewhere. */
    public Ctx with(Reply r) {
        return new Ctx(player, session, args, r, ed, world, view);
    }

    /** The same invocation with other arguments. */
    public Ctx with(ActionArgs a) {
        return new Ctx(player, session, a, reply, ed, world, view);
    }
}
