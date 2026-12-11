package dev.seraphicness.linkbuilder.mod.gui.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;

import java.util.ArrayDeque;
import java.util.Deque;

/** Contents, caret and selection of the text field being edited. */
final class TextEdit {

    private static final int MAX_UNDO = 100;

    final boolean multiline;
    private final int limit;
    String text;
    int caret, anchor;
    private final Deque<String> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();

    TextEdit(String text, boolean multiline, int limit) {
        this.text = text;
        this.multiline = multiline;
        this.limit = limit;
        this.caret = text.length();
        this.anchor = multiline ? caret : 0;
    }

    int from() {
        return Math.min(caret, anchor);
    }

    int to() {
        return Math.max(caret, anchor);
    }

    void insert(String s) {
        StringBuilder clean = new StringBuilder();
        s.replace("\r\n", "\n").replace("\t", "  ").codePoints()
                .filter(c -> c == '\n' ? multiline : c >= ' ' && c != 127).forEach(clean::appendCodePoint);
        int room = limit - (text.length() - (to() - from()));
        replace(from(), to(), clean.length() > room ? clean.substring(0, Math.max(0, room)) : clean.toString());
    }

    private void replace(int from, int to, String with) {
        if (from == to && with.isEmpty()) {
            return;
        }
        remember(undo);
        redo.clear();
        text = text.substring(0, from) + with + text.substring(to);
        caret = anchor = from + with.length();
    }

    private void remember(Deque<String> stack) {
        stack.push(text);
        while (stack.size() > MAX_UNDO) {
            stack.removeLast();
        }
    }

    private void restore(Deque<String> from, Deque<String> to) {
        if (!from.isEmpty()) {
            remember(to);
            text = from.pop();
            caret = anchor = Math.min(caret, text.length());
        }
    }

    void move(int to, boolean select) {
        caret = Math.clamp(to, 0, text.length());
        if (caret > 0 && caret < text.length() && Character.isLowSurrogate(text.charAt(caret))) {
            caret--;
        }
        if (!select) {
            anchor = caret;
        }
    }

    void selectWord() {
        anchor = word(Math.min(caret + 1, text.length()), -1);
        caret = word(anchor, 1);
    }

    private int word(int i, int dir) {
        while (dir < 0 ? i > 0 && !part(i - 1) : i < text.length() && !part(i)) {
            i += dir;
        }
        while (dir < 0 ? i > 0 && part(i - 1) : i < text.length() && part(i)) {
            i += dir;
        }
        return i;
    }

    private boolean part(int i) {
        return Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_';
    }

    private int step(int dir) {
        if (dir < 0) {
            return caret == 0 ? 0 : text.offsetByCodePoints(caret, -1);
        }
        return caret == text.length() ? caret : text.offsetByCodePoints(caret, 1);
    }

    /** Moves the selected lines by one step. */
    private void indent(boolean back) {
        int from = lineStart(from()), to = lineEnd(to());
        String old = text.substring(from, to), now = back ? old.replaceAll("(?m)^ {1,2}", "") : old.replaceAll("(?m)^", "  ");
        replace(from, to, now);
        anchor = from;
    }

    int lineStart(int i) {
        return text.lastIndexOf('\n', i - 1) + 1;
    }

    int lineEnd(int i) {
        int e = text.indexOf('\n', i);
        return e < 0 ? text.length() : e;
    }

    private void line(int dir, boolean select) {
        int start = lineStart(caret), column = caret - start;
        if (dir < 0) {
            move(start == 0 ? 0 : Math.min(lineStart(start - 1) + column, start - 1), select);
        } else {
            int next = lineEnd(caret) + 1;
            move(next > text.length() ? text.length() : Math.min(next + column, lineEnd(next)), select);
        }
    }

    /** @return false when the key means the field is finished (Enter, Escape, Tab) */
    boolean key(KeyEvent e) {
        boolean shift = e.hasShiftDown(), ctrl = e.hasControlDownWithQuirk();
        var clipboard = Minecraft.getInstance().keyboardHandler;
        if (e.isSelectAll()) {
            anchor = 0;
            caret = text.length();
        } else if (e.isCopy() || e.isCut()) {
            if (from() != to()) {
                clipboard.setClipboard(text.substring(from(), to()));
                if (e.isCut()) {
                    replace(from(), to(), "");
                }
            }
        } else if (e.isPaste()) {
            insert(clipboard.getClipboard());
        } else if (ctrl && e.shortcutKey() == 'z') {
            restore(shift ? redo : undo, shift ? undo : redo);
        } else if (ctrl && e.shortcutKey() == 'y') {
            restore(redo, undo);
        } else {
            switch (e.key()) {
                case InputConstants.KEY_LEFT -> move(from() != to() && !shift ? from() : ctrl ? word(caret, -1) : step(-1), shift);
                case InputConstants.KEY_RIGHT -> move(from() != to() && !shift ? to() : ctrl ? word(caret, 1) : step(1), shift);
                case InputConstants.KEY_UP -> line(-1, shift);
                case InputConstants.KEY_DOWN -> line(1, shift);
                case InputConstants.KEY_HOME -> move(ctrl ? 0 : lineStart(caret), shift);
                case InputConstants.KEY_END -> move(ctrl ? text.length() : lineEnd(caret), shift);
                case InputConstants.KEY_BACKSPACE -> replace(from() != to() ? from() : ctrl ? word(caret, -1) : step(-1), to(), "");
                case InputConstants.KEY_DELETE -> replace(from(), from() != to() ? to() : ctrl ? word(caret, 1) : step(1), "");
                case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    if (!multiline) {
                        return false;
                    }
                    // The next line starts below this one.
                    String before = text.substring(lineStart(from()), from());
                    insert("\n" + before.substring(0, before.length() - before.stripLeading().length()));
                }
                case InputConstants.KEY_TAB -> {
                    if (!multiline) {
                        return false;
                    }
                    if (from() == to() && !shift) {
                        insert("  ");
                    } else {
                        indent(shift);
                    }
                }
                case InputConstants.KEY_ESCAPE -> {
                    return false;
                }
                default -> {
                }
            }
        }
        return true;
    }
}
