package dev.seraphicness.linkbuilder.mod.input;

import java.util.function.Consumer;

/** The next click on a block in the world goes to a waiting tool (inset picks a face this way), not to the current tool. */
public final class Picker {

    private static String kind;
    private static Consumer<Targeting.Target> then;

    private Picker() {
    }

    public static void want(String k, Consumer<Targeting.Target> use) {
        kind = k;
        then = use;
    }

    public static boolean wants(String k) {
        return k.equals(kind);
    }

    public static boolean active() {
        return kind != null;
    }

    public static void cancel() {
        kind = null;
        then = null;
    }

    /** @return whether the click was taken */
    public static boolean click() {
        if (kind == null) {
            return false;
        }
        Targeting.Target t = Targeting.current(1f);
        if (t == null || t.angel()) {
            return true;
        }
        Consumer<Targeting.Target> c = then;
        cancel();
        c.accept(t);
        return true;
    }
}
