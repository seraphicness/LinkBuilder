package dev.seraphicness.linkbuilder.paper.ops;

/** Where an action reports back: the mod (ActionResult packet) or chat (command). */
public interface Reply {

    void result(boolean success, String message, long affected);

    default void ok(String message, long affected) {
        result(true, message, affected);
    }

    default void fail(String message) {
        result(false, message, 0);
    }
}
