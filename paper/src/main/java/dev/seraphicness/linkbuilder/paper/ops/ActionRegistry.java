package dev.seraphicness.linkbuilder.paper.ops;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Name → handler table that every feature module registers into. */
public final class ActionRegistry {

    public static final String PERMISSION_PREFIX = "linkbuilder.action.";
    public static final String PERMISSION_UNLIMITED = "linkbuilder.unlimited";

    private final Map<String, Consumer<Ctx>> handlers = new LinkedHashMap<>();
    private final Map<String, String> categories = new LinkedHashMap<>();

    public void register(String category, String name, Consumer<Ctx> handler) {
        if (handlers.put(name, handler) != null) {
            throw new IllegalStateException("Duplicate action " + name);
        }
        categories.put(name, category);
    }

    /**
     * An action whose handler runs on a worker thread: it may read the world through
     * {@code c.view()} and compute as long as it likes; {@link Editor} moves the results to the
     * main thread. The player's next request waits for it.
     */
    public void compute(String category, String name, Consumer<Ctx> handler) {
        register(category, name, c -> c.ed().offMain(c, handler));
    }

    public Consumer<Ctx> get(String name) {
        return handlers.get(name);
    }

    public List<String> names() {
        return Collections.unmodifiableList(new ArrayList<>(handlers.keySet()));
    }

    public String category(String name) {
        return categories.get(name);
    }

    public static boolean allowed(Player p, String action) {
        return p.hasPermission(PERMISSION_PREFIX + action) || p.hasPermission(PERMISSION_PREFIX + "*");
    }

    public List<String> allowedActions(Player p) {
        return handlers.keySet().stream().filter(a -> allowed(p, a)).toList();
    }

    /** Runs an action now, or after the player's earlier requests have been computed. */
    public void dispatch(Ctx ctx, String action) {
        String stroke = ctx.args().string("stroke", "");
        // A stamp of a running stroke reads the result of the stamp before it.
        ctx.session().enqueue(() -> stroke.isEmpty() || !stroke.equals(ctx.session().lastStroke())
                || !ctx.ed().runner().isBusy(ctx.player().getUniqueId()), () -> run(ctx, action));
    }

    private void run(Ctx ctx, String action) {
        Consumer<Ctx> h = handlers.get(action);
        if (h == null) {
            ctx.reply().fail(Tr.t("edit.unknown_action", action));
            return;
        }
        if (!allowed(ctx.player(), action)) {
            ctx.reply().fail(Tr.t("edit.you_do_not_have_permission", PERMISSION_PREFIX, action));
            return;
        }
        if (!ctx.ed().worldAllowed(ctx.world())) {
            ctx.reply().fail(Tr.t("command.linkbuilder_editing_is_not_allowed_in"));
            return;
        }
        if (Ghosts.wanted(ctx)) {
            String key = ctx.args().require("ghost");
            // Whatever goes wrong in a dry run only ends the preview; the real edit will say why.
            Ctx quiet = ctx.with((ok, message, n) -> {
                if (!ok) {
                    ctx.ed().sync().ghost(ctx.player(), key, null);
                }
                ctx.reply().result(true, "", 0);
            });
            quiet.ed().guard(quiet, () -> {
                if (!Ghosts.supports(action)) {
                    throw new IllegalArgumentException(action);
                }
                h.accept(quiet);
            });
            return;
        }
        ctx.session().clipLabel(action + "|" + ctx.args().string("name", ""));
        ctx.ed().guard(ctx, () -> h.accept(ctx));
    }
}
