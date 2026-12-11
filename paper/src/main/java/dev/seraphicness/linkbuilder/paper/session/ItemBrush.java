package dev.seraphicness.linkbuilder.paper.session;

import java.util.HashMap;
import java.util.Map;

/** A brush bound to an item: an action and its arguments, run where the player looks. */
public final class ItemBrush {

    private final String action;
    private final Map<String, String> args;
    private int range = 200;

    public ItemBrush(String action, Map<String, String> args) {
        this.action = action;
        this.args = new HashMap<>(args);
    }

    public String action() {
        return action;
    }

    public Map<String, String> args() {
        return args;
    }

    public int range() {
        return range;
    }

    public void setRange(int range) {
        this.range = range;
    }
}
