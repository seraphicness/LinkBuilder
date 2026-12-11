package dev.seraphicness.linkbuilder.paper.session;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.History;
import org.bukkit.Material;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Server-side state of one builder. */
public final class PlayerSession {

    private final UUID uuid;
    private final History history;
    private boolean modAccepted;
    /** Has the mod with the right protocol version, whatever the permissions. */
    private boolean hasMod;
    private Region selection;
    private String lastStroke;
    private boolean noclip;
    private org.bukkit.GameMode noclipReturn;
    private Clipboard clipboard;
    private String globalMask = "";
    private BlockPos pos1, pos2;
    /** Points clicked for {@code //curve}: pos1 starts the list, every pos2 adds to it. */
    private final List<BlockPos> points = new ArrayList<>();
    /** Brushes bound to items ({@code /brush}). */
    private final Map<Material, ItemBrush> brushes = new HashMap<>();

    public PlayerSession(UUID uuid, int historyLimit) {
        this.uuid = uuid;
        this.history = new History(historyLimit);
    }

    // ------------------------------------------------------------- ordering

    private record Waiting(BooleanSupplier ready, Runnable task) {
    }

    private final Deque<Waiting> waiting = new ArrayDeque<>();
    private int blocked;
    private boolean running;

    /**
     * Runs the player's requests in the order they were made although their work is done by other
     * threads: while one is being computed the next ones wait. Main thread only.
     *
     * @param ready extra condition the request waits for, checked every tick
     */
    public void enqueue(BooleanSupplier ready, Runnable task) {
        if (running) {
            // Asked for by the request being run: part of it, so it goes before the others.
            if (blocked == 0 && ready.getAsBoolean()) {
                task.run();
            } else {
                waiting.addFirst(new Waiting(ready, task));
            }
            return;
        }
        waiting.add(new Waiting(ready, task));
        pump();
    }

    public void pump() {
        while (!running && blocked == 0 && !waiting.isEmpty() && waiting.peek().ready().getAsBoolean()) {
            running = true;
            try {
                waiting.poll().task().run();
            } finally {
                running = false;
            }
        }
    }

    public int waiting() {
        return waiting.size();
    }

    public void block() {
        blocked++;
    }

    public void unblock() {
        blocked--;
        pump();
    }

    public UUID uuid() {
        return uuid;
    }

    public History history() {
        return history;
    }

    public boolean hasMod() {
        return hasMod;
    }

    public void setHasMod(boolean v) {
        hasMod = v;
    }

    public boolean modAccepted() {
        return modAccepted;
    }

    public void setModAccepted(boolean v) {
        modAccepted = v;
    }

    /** Mask every edit respects ({@code //gmask}); empty = none. */
    public String globalMask() {
        return globalMask;
    }

    public void setGlobalMask(String mask) {
        globalMask = mask;
    }

    public Map<Material, ItemBrush> brushes() {
        return brushes;
    }

    // ------------------------------------------------------------ WorldEdit

    private String selectionType = "cuboid";
    /** Clicks the current non-box selection is made of. */
    private final List<BlockPos> shape = new ArrayList<>();
    /** What was selected before the shape was started, for adding to it. */
    private Region shapeBase;
    private String snapshot;
    /** Property the cycler tool changes, per block. */
    private final Map<String, String> cycled = new java.util.concurrent.ConcurrentHashMap<>();
    private Map<String, String> superPickaxe;
    private boolean drawSelection, wandOff, placeAtPos1;

    public String selectionType() {
        return selectionType;
    }

    public void setSelectionType(String type) {
        selectionType = type;
        shape.clear();
    }

    public List<BlockPos> shape() {
        return shape;
    }

    public Region shapeBase() {
        return shapeBase;
    }

    public void setShapeBase(Region r) {
        shapeBase = r;
    }

    /** Snapshot chosen with {@code /snapshot use}; {@code null} = the newest. */
    public String snapshot() {
        return snapshot;
    }

    public void setSnapshot(String name) {
        snapshot = name;
    }

    public Map<String, String> cycled() {
        return cycled;
    }

    /** Arguments of the pick tool, or {@code null} while the super pickaxe is off. */
    public Map<String, String> superPickaxe() {
        return superPickaxe;
    }

    public void setSuperPickaxe(Map<String, String> args) {
        superPickaxe = args;
    }

    public boolean drawSelection() {
        return drawSelection;
    }

    public void setDrawSelection(boolean v) {
        drawSelection = v;
    }

    public boolean wandOff() {
        return wandOff;
    }

    public void setWandOff(boolean v) {
        wandOff = v;
    }

    /** Generation commands work at pos1 instead of at the player ({@code /toggleplace}). */
    public boolean placeAtPos1() {
        return placeAtPos1;
    }

    public void setPlaceAtPos1(boolean v) {
        placeAtPos1 = v;
    }

    public List<BlockPos> points() {
        return points;
    }

    /** The two corners in click order, or the box corners if the selection came from elsewhere. */
    public BlockPos corner(boolean first) {
        if (selection == null) {
            return null;
        }
        Box b = selection.bounds();
        if (pos1 == null || pos2 == null || !Box.of(pos1, pos2).equals(b)) {
            pos1 = b.min();
            pos2 = b.max();
        }
        return first ? pos1 : pos2;
    }

    public void setCorner(boolean first, BlockPos p) {
        BlockPos other = corner(!first);
        if (other == null) {
            other = p;
        }
        pos1 = first ? p : other;
        pos2 = first ? other : p;
        selection = Region.box(Box.of(pos1, pos2));
        if (first) {
            points.clear();
        }
        points.add(p);
    }

    public Region selection() {
        return selection;
    }

    public void setSelection(Region region) {
        selection = region;
    }

    public String lastStroke() {
        return lastStroke;
    }

    public void setLastStroke(String s) {
        lastStroke = s;
    }

    public boolean noclip() {
        return noclip;
    }

    public void setNoclip(boolean v, org.bukkit.GameMode returnMode) {
        noclip = v;
        noclipReturn = returnMode;
    }

    public org.bukkit.GameMode noclipReturn() {
        return noclipReturn;
    }

    public Clipboard clipboard() {
        return clipboard;
    }

    /** New contents: also kept in the clipboard history. */
    public void setClipboard(Clipboard c) {
        clipboard = c;
        if (c != null) {
            remember(c);
        }
    }

    /** The same contents changed (turned, flipped, cleared): the history stays as it is. */
    public void replaceClipboard(Clipboard c) {
        clipboard = c;
    }

    /** One earlier clipboard; {@code label} is the action that made it and its file name, if any ("blueprint_load|house"). */
    public record ClipEntry(Clipboard clip, String label, long time, int blocks) {
    }

    private static final int HISTORY = 12;
    private static final long HISTORY_CELLS = 6L << 20, ENTRY_CELLS = 3L << 20;
    private final Deque<ClipEntry> clipHistory = new ArrayDeque<>();
    private volatile String clipLabel = "";

    /** What the next clipboard comes from, set when an action starts. */
    public void clipLabel(String label) {
        clipLabel = label;
    }

    private synchronized void remember(Clipboard c) {
        if (c.volume() > ENTRY_CELLS) {
            return;
        }
        clipHistory.removeIf(e -> e.clip() == c);
        clipHistory.addFirst(new ClipEntry(c, clipLabel, System.currentTimeMillis(), c.nonAirCount()));
        long cells = 0;
        int n = 0;
        for (var it = clipHistory.iterator(); it.hasNext(); ) {
            ClipEntry e = it.next();
            cells += e.clip().volume();
            if (++n > HISTORY || cells > HISTORY_CELLS) {
                it.remove();
            }
        }
    }

    public synchronized List<ClipEntry> clipHistory() {
        return List.copyOf(clipHistory);
    }

    /** Makes an earlier clipboard the current one again; {@code null} if there is no such entry. */
    public synchronized Clipboard restoreClip(int index) {
        List<ClipEntry> all = List.copyOf(clipHistory);
        if (index < 0 || index >= all.size()) {
            return null;
        }
        ClipEntry e = all.get(index);
        clipHistory.remove(e);
        clipHistory.addFirst(e);
        clipboard = e.clip();
        return clipboard;
    }

    public synchronized void forgetClip(int index) {
        List<ClipEntry> all = List.copyOf(clipHistory);
        if (index >= 0 && index < all.size()) {
            clipHistory.remove(all.get(index));
        }
    }

    /**
     * Blocks the player is positioning; nothing in the world changes before they are confirmed.
     *
     * @param cut      region they are taken out of when confirmed; {@code null} for a copy
     * @param original the contents as read, before any turning: says which cells {@code cut} empties
     */
    public record Placement(Clipboard clip, Region cut, Clipboard original, UUID world) {
        public Placement with(Clipboard c) {
            return new Placement(c, cut, original, world);
        }
    }

    private volatile Placement placement;

    public Placement placement() {
        return placement;
    }

    public void setPlacement(Placement p) {
        placement = p;
    }
}
