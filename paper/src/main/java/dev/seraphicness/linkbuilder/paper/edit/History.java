package dev.seraphicness.linkbuilder.paper.edit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/** Per-player undo/redo stacks of {@link ChangeSet}s. */
public final class History {

    private final int limit;
    private final Deque<ChangeSet> undo = new ArrayDeque<>();
    private final Deque<ChangeSet> redo = new ArrayDeque<>();

    public History(int limit) {
        this.limit = Math.max(1, limit);
    }

    public void record(ChangeSet set) {
        if (set.isEmpty()) {
            return;
        }
        undo.push(set);
        redo.clear();
        while (undo.size() > limit) {
            undo.removeLast();
        }
    }

    /** Folds a continuing brush stroke into the newest entry so one undo removes the whole stroke. */
    public boolean mergeIntoLast(ChangeSet set) {
        ChangeSet top = undo.peek();
        if (top == null || !top.world().equals(set.world()) || top.stroke() == null || !top.stroke().equals(set.stroke())) {
            return false;
        }
        top.changes().addAll(set.changes());
        top.furniture().addAll(set.furniture());
        top.extras().addAll(set.extras());
        redo.clear();
        return true;
    }

    /** Entry {@code index} (1 = newest) of the undo stack, or null. */
    public ChangeSet undoAt(int index) {
        int i = 1;
        for (ChangeSet c : undo) {
            if (i++ == index) {
                return c;
            }
        }
        return null;
    }

    public ChangeSet peekUndo() {
        return undo.peek();
    }

    public ChangeSet popUndo() {
        return undo.poll();
    }

    public void pushRedo(ChangeSet set) {
        redo.push(set);
    }

    public ChangeSet popRedo() {
        return redo.poll();
    }

    /** After a redo the entry becomes undoable again without clearing the redo stack. */
    public void pushUndoKeepRedo(ChangeSet set) {
        undo.push(set);
    }

    public int undoCount() {
        return undo.size();
    }

    public int redoCount() {
        return redo.size();
    }

    public List<String> labels(int max) {
        List<String> out = new ArrayList<>();
        Iterator<ChangeSet> it = undo.iterator();
        while (it.hasNext() && out.size() < max) {
            out.add(it.next().label());
        }
        return out;
    }

    public void clear() {
        undo.clear();
        redo.clear();
    }
}
