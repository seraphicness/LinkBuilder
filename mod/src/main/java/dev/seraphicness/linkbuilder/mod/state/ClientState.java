package dev.seraphicness.linkbuilder.mod.state;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.common.LinkBuilderProtocol;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.path.PathType;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.protocol.S2C;
import dev.seraphicness.linkbuilder.common.shape.PointShapes;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.terrain.TerrainSpec;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.input.Placement;
import dev.seraphicness.linkbuilder.mod.net.ClientNet;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Everything the client knows about its LinkBuilder session. Client thread only. */
public final class ClientState {

    private static final ClientState INSTANCE = new ClientState();

    public static ClientState get() {
        return INSTANCE;
    }

    // ---- handshake ----
    public boolean accepted;
    public boolean helloSent;
    public String rejectReason = "";
    public List<String> allowedActions = List.of();
    public long maxVolume;
    public boolean craftEngine;
    /** Highest render distance the server lets this player choose; 0 = not offered. */
    public int viewMax;
    private long viewChangedAt;

    // ---- CraftEngine palette ----
    public final List<PaletteEntry> palette = new ArrayList<>();
    private final List<PaletteEntry> incoming = new ArrayList<>();
    /** CraftEngine state text → vanilla look, for previews. */
    public final Map<String, String> visualStates = new HashMap<>();
    /** Set when an action changed something; the display/marker tools re-list right away. */
    public volatile boolean listsStale;

    // ---- editing ----
    public boolean builderMode;
    public Tool tool = Tool.SELECT;
    /** The point whose handles are shown: a corner of the selection, a node of the path… -1 = none. */
    public int node = -1;
    public BlockPos pos1, pos2;
    /** Pattern text sent with fills (vanilla or CraftEngine ids, weights allowed). */
    public String pattern = "minecraft:stone";
    /** Mask text for replace / masked tools; empty = everything. */
    public String mask = "";
    /** Selected CraftEngine furniture id for the furniture tool. */
    public String furnitureId = "";
    public String furnitureVariant = "";

    // shape tool
    public ShapeType shapeType = ShapeType.SPHERE;
    public double rx = 5, ry = 5, rz = 5, param = 0, yaw = 0, pitch = 0, roll = 0;
    public int thickness = 0;

    // path tool
    public PathType pathType = PathType.CATMULL_ROM;
    public final List<double[]> pathPoints = new ArrayList<>();
    public double pathRadius = 0, pathSag = 3;
    /** Radius and blocks of single path points, by the point's array. */
    public final Map<double[], Double> nodeRadius = new java.util.WeakHashMap<>();
    public final Map<double[], String> nodeBlocks = new java.util.WeakHashMap<>();
    public boolean pathLoop, pathGround;

    // terrain generator
    public TerrainSpec terrainSpec;
    public String terrainMode = "blend";
    public boolean terrainPreview;
    /** The block the inspect tool last looked at. */
    public BlockPos inspectAt;
    /** Strokes made with the mouse on the terrain preview, and whether the mouse makes them. */
    public dev.seraphicness.linkbuilder.common.terrain.TerrainEdits terrainEdits = dev.seraphicness.linkbuilder.common.terrain.TerrainEdits.NONE;
    public final java.util.ArrayDeque<Integer> terrainEditMarks = new java.util.ArrayDeque<>();
    public boolean terrainSculpt;
    public String terrainSculptKind = "raise";
    public double terrainSculptRadius = 8, terrainSculptStrength = 1;

    public String pathStairs = "", pathSlab = "", pathEasing = "linear";
    public double pathRadiusEnd = -1;
    public boolean pathInvert;

    // quick tool
    /** tree, deltree, repl, cycler, floodfill, stacker, pick, build, feature or structure. */
    public String quickKind = "tree";
    public String quickTree = "tree", quickPick = "recursive", quickSecondary = "minecraft:air";
    public int quickRange = 5;
    public boolean quickFloating;
    public String featureId = "", structureId = "";

    // regeneration and snapshots
    public String regenSeed = "", snapshotName = "";
    public boolean regenBiomes, regenFurniture = true, regenChunks, snapshotBiomes, snapshotFurniture = true, snapshotEntities, snapshotChunks;

    // flood fill, extrude, slope, gradient, text, modify
    public int floodLimit = 1000, extrudeCount = 1, extrudeLimit = 65_536;
    public boolean floodUp, floodDown = true, floodLevel = true, floodCorners, extrudeDisplace;
    public String extrudeCompare = "type";
    /** First and second point of the slope and gradient tools. */
    public double[] lineA, lineB;
    /** none, first or both: which points stay after a stroke. */
    public String gradientLock = "none", gradientType = "plane", gradientCurve = "linear", slopeMode = "plane";
    public boolean gradientClamp;
    public String text = "LinkBuilder", textFont = "SansSerif", textFacing = "south";
    public int textSize = 12, textDepth = 1;
    public boolean textBold;
    /** revolve, rotate, translate or twist. */
    public String modifyMode = "revolve", modifyAxis = "y", modifyType = "equidistant";
    public double modifyAngle = 360, modifyX, modifyY, modifyZ;
    public int modifyCount = 4;
    public boolean modifyRelative = true;

    // morph brush
    public int morphErode = 1, morphErodeFaces = 3, morphDilate = 1, morphDilateFaces = 3;

    // paste options
    /** Copy and cut only what the mask matches / leave the pattern behind / take the biomes along. */
    public boolean copyMasked, leavePattern, pasteBiomes;
    /** Placements: existing blocks stay / blocks join by their shape / any angle; cutting also copies. */
    /** The request that loads a file into the clipboard: once it is done, the blocks float at {@link #placeAt}. */
    public int placeAfter = -1;
    /** Runs once the request with this id has succeeded. */
    public final java.util.Map<Integer, Runnable> afterSuccess = new java.util.HashMap<>();
    public BlockPos placeAt;
    public boolean placeKeep, placeMerge, freeRotation, cutCopies;
    /** Distance between stamps while dragging, in widths of the clipboard. */
    public double stampSpacing = 1;
    public String rotateAlgorithm = "rotsprite";
    public boolean pasteAir, pasteFurniture = true, pasteEntities = true, stampRandomRotation;

    // selection tools
    /** Non-box selection cells mirrored from the server ({@code null} = the whole box). */
    public VoxelSet selectionCells;
    /** replace / add / subtract / intersect for magic, lasso, brush and shape selections. */
    public String selMode = "replace";
    /** cuboid, extend, poly, ellipsoid, sphere, cyl or convex. */
    public String selType = "cuboid";
    /** Whether the next point adds to the shape on the server. */
    public boolean shapeStarted;
    public String magicMatch = "type";
    public int magicRadius = 64;
    public boolean magicDiagonal, magicSurface, magicUp = true, magicDown = true, magicLevel = true;
    public int magicLimit = 100_000, magicRange = 1;
    /** The loop on the screen while it is drawn: x and y from -1 to 1. */
    public final List<double[]> screenLoop = new ArrayList<>();
    public int lassoDepth = 1;
    public boolean lassoPlants;

    // brush tool
    public String brushAction = "paint";
    public double brushRadius = 4, brushFalloff = 0.3, brushStrength = 1;
    public String brushShape = "sphere";
    public String noiseType = "simplex";
    public double noiseScale = 8;
    public String brushBiome = "minecraft:plains";
    public String brushScript = "";
    /** Extra {@code key=value} pairs sent with every brush stroke. */
    public String brushExtra = "";

    // control-point shapes
    public final List<double[]> controlPoints = new ArrayList<>();
    public PointShapes.Kind pointKind = PointShapes.Kind.CONVEX_HULL;
    public double pointParam = 0;
    /** Row of each control point (by identity: the arrays move with the handles), and the row of the next one. */
    public final Map<double[], Integer> pointRows = new java.util.WeakHashMap<>();
    public int pointRow;

    // display tool
    public String displayType = "block";
    public String displayContent = "minecraft:stone";
    public String displayExtra = "";

    // ruler
    public final List<double[]> ruler = new ArrayList<>();
    public boolean rulerCircle, showRuler = true;

    // annotations
    public String annotationText = "";

    // visualisers & targeting
    public boolean showLight, showCollision, showStructureVoid, showBiomes, fullCubeHitbox, solidFluids;
    public boolean showSelection = true, showAnnotations = true, showDisplays = true, showMarkers = true;

    // reference image
    public String refImage = "";
    public double refX, refY, refZ, refWidth = 16, refOpacity = 0.5;
    public boolean refVertical = true, refVisible, refInGame = true, refSmooth = true;
    public float refYaw;

    // ---- symmetry / capabilities ----
    /** See {@link Symmetry}. */
    public String symmetry = "none";
    public double symX, symY, symZ;
    /** Whether the symmetry node has been put somewhere. */
    public boolean symNode;
    public boolean fastPlace, replaceMode, bulldozer, forcePlace, noUpdates, tinker, infiniteReach, angel, noClip;
    public int bulldozerRadius;

    // ---- markers / displays ----
    public String markerName = "marker", markerData = "";
    public String selectedDisplay = "", selectedMarker = "";
    /** Whether the last copy while playing was a display or marker. */
    public boolean entityCopied;

    // ---- history preview (cells the chosen undo would touch) ----
    public VoxelSet historyPreview;
    public Box historyPreviewBox;
    public String historyPreviewText = "";
    /** Turns the camera to the previewed edit once its place is known. */
    public boolean lookAtPreview;

    /** Line of the script the server could not run; 0 = none. */
    public int scriptError;
    private int scriptRequest = -1;

    // ---- server listings (analyze, blueprints, displays, scripts, history, annotations…) ----
    public final Map<String, List<Map<String, String>>> listings = new HashMap<>();
    public long listingVersion;

    // ---- server mirrors ----
    public int undoCount, redoCount;
    public List<String> undoLabels = List.of();
    public S2C.ClipboardState clipboard;
    public long progressDone, progressTotal;
    public long progressUntil;

    // ---- messages ----
    public final Deque<String> log = new ArrayDeque<>();
    private int nextRequest = 1;
    /** Random patterns: the preview and the edit it shows are made with the same number. */
    private long seed = java.util.concurrent.ThreadLocalRandom.current().nextLong();
    private boolean previewing;
    private Object colorsFor;

    /** Tells the server what the blocks look like here, for the tools that choose blocks by colour. */
    public void sendColors() {
        Object now = List.of(dev.seraphicness.linkbuilder.mod.render.TextureColors.generation(), palette.size());
        if (now.equals(colorsFor) || !can("block_colors")) {
            return;
        }
        colorsFor = now;
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        List<String> all = new ArrayList<>();
        net.minecraft.core.registries.BuiltInRegistries.BLOCK.forEach(b -> all.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).toString()));
        palette.stream().filter(e -> !e.visualStates().isEmpty()).forEach(e -> all.add(e.id()));
        for (String id : all) {
            int c = dev.seraphicness.linkbuilder.mod.render.TextureColors.of(id, this);
            if (c >= 0) {
                sb.append(id).append('=').append(String.format(java.util.Locale.ROOT, "%06x", c)).append(';');
            }
            if (sb.length() > 28_000) {
                action("block_colors", ActionArgs.create().put("blocks", sb.toString()).put("first", first));
                first = false;
                sb.setLength(0);
            }
        }
        if (!sb.isEmpty()) {
            action("block_colors", ActionArgs.create().put("blocks", sb.toString()).put("first", first));
        }
    }

    public ActionArgs seeded(ActionArgs a) {
        return a.put("rseed", Long.toString(seed));
    }

    public long seed() {
        return seed;
    }

    public void reseed() {
        seed = java.util.concurrent.ThreadLocalRandom.current().nextLong();
    }

    /** Runs something that would send an edit, but only shows what the edit would do. */
    public void preview(Runnable r) {
        previewing = true;
        try {
            r.run();
        } finally {
            previewing = false;
        }
    }

    public void reset() {
        colorsFor = null;
        accepted = false;
        viewMax = 0;
        viewChangedAt = 0;
        helloSent = false;
        rejectReason = "";
        allowedActions = List.of();
        palette.clear();
        incoming.clear();
        visualStates.clear();
        builderMode = false;
        pos1 = pos2 = null;
        pathPoints.clear();
        controlPoints.clear();
        ruler.clear();
        lineA = lineB = null;
        symNode = false;
        symmetry = "none";
        Placement.forget();
        dev.seraphicness.linkbuilder.mod.input.Stamps.forget();
        dev.seraphicness.linkbuilder.mod.input.Annotations.drop();
        Ghosts.forget();
        selectionCells = null;
        shapeStarted = false;
        listings.clear();
        historyPreview = null;
        historyPreviewBox = null;
        selectedDisplay = selectedMarker = "";
        entityCopied = false;
        clipboard = null;
        undoCount = redoCount = 0;
        undoLabels = List.of();
        log.clear();
    }

    public Box selection() {
        return pos1 != null && pos2 != null ? new Box(pos1, pos2) : null;
    }

    public void setPos(int which, BlockPos p) {
        selectionCells = null;
        if (which == 1) {
            pos1 = p;
        } else {
            pos2 = p;
        }
        if (pos1 == null) {
            pos1 = p;
        }
        if (pos2 == null) {
            pos2 = p;
        }
        ClientNet.send(new C2S.SetSelection(selection()));
    }

    public int selectionColor() {
        return Prefs.get().theme.selection;
    }

    /** Boxes are drawn at once; other shapes are made by the server from the points clicked. */
    public boolean plainBox() {
        return selType.equals("cuboid") && selMode.equals("replace");
    }

    public void selectionType(String type) {
        selType = type;
        endShape();
    }

    private void endShape() {
        shapeStarted = false;
        listings.remove("shape_points");
    }

    public void clearSelection() {
        endShape();
        pos1 = pos2 = null;
        selectionCells = null;
        ClientNet.send(new C2S.SetSelection(null));
    }

    public List<Map<String, String>> listing(String kind) {
        return listings.getOrDefault(kind, List.of());
    }

    /** Sends an action with args given as {@code key=value} pairs separated by spaces. */
    public static ActionArgs parseExtra(ActionArgs args, String extra) {
        if (extra == null || extra.isBlank()) {
            return args;
        }
        for (String kv : extra.trim().split("\\s+")) {
            int eq = kv.indexOf('=');
            if (eq > 0) {
                args.put(kv.substring(0, eq), kv.substring(eq + 1));
            }
        }
        return args;
    }

    public boolean can(String action) {
        return accepted && allowedActions.contains(action);
    }

    /** @return the number of the request, or -1 if nothing was sent */
    public int action(String action, ActionArgs args) {
        if (previewing) {
            Ghosts.show(action, seeded(args));
            return -1;
        }
        if (!accepted) {
            notify(Lang.t("client.this_server_has_no_linkbuilder_plugin"));
            return -1;
        }
        if (!allowedActions.contains(action)) {
            notify(Lang.t("client.no_permission", action));
            return -1;
        }
        long bytes = args.asMap().entrySet().stream().mapToLong(e -> e.getKey().length() + 4L + e.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).sum();
        if (bytes > 32_000) { // the game closes the connection over longer ones
            notify(Lang.t("client.too_long"));
            return -1;
        }
        if (action.equals("script_run") || action.equals("script_upload")) {
            scriptRequest = nextRequest;
        }
        ClientNet.send(new C2S.Action(nextRequest, action, args.asMap()));
        Studio.sent(action, args, nextRequest);
        return nextRequest++;
    }

    public void hello() {
        ClientNet.send(new C2S.Hello(LinkBuilderProtocol.PROTOCOL_VERSION, LinkBuilderClient.version()));
    }

    // ------------------------------------------------------------ packets

    public void handle(S2C packet) {
        switch (packet) {
            case S2C.Welcome w -> {
                accepted = w.accepted();
                rejectReason = w.reason();
                allowedActions = w.allowedActions();
                maxVolume = w.maxVolume();
                craftEngine = w.craftEngine();
                notify(w.accepted() ? Lang.t("client.linkbuilder_connected", (w.craftEngine() ? Lang.t("client.with_craftengine") : ""))
                        : Lang.t("client.linkbuilder_refused", w.reason()));
                if (accepted) {
                    dev.seraphicness.linkbuilder.mod.input.Capabilities.mirror(this);
                }
                if (accepted && selection() != null) {
                    ClientNet.send(new C2S.SetSelection(selection()));
                }
            }
            case S2C.RegistryChunk c -> {
                if (c.index() == 0) {
                    incoming.clear();
                }
                incoming.addAll(c.entries());
                if (c.index() == c.total() - 1) {
                    palette.clear();
                    palette.addAll(incoming);
                    incoming.clear();
                    visualStates.clear();
                    for (PaletteEntry e : palette) {
                        visualStates.putAll(e.visualStates());
                    }
                }
            }
            case S2C.Ghost g -> Ghosts.receive(g);
            case S2C.ActionResult r -> {
                Ghosts.result(r.requestId());
                dev.seraphicness.linkbuilder.mod.mcp.McpTools.result(r);
                if (r.requestId() == scriptRequest) {
                    var line = java.util.regex.Pattern.compile(":(\\d+)[: ]").matcher(r.message());
                    scriptError = !r.success() && line.find() ? Integer.parseInt(line.group(1)) : 0;
                }
                Runnable then = afterSuccess.remove(r.requestId());
                if (then != null && r.success()) {
                    then.run();
                }
                if (r.requestId() == placeAfter) {
                    placeAfter = -1;
                    if (r.success() && builderMode) {
                        Placement.begin(this, "clipboard", placeAt);
                    }
                }
                progressUntil = 0;
                if (r.success() && r.affected() > 0) {
                    // Something changed (an edit, an undo of a display…): refresh entity lists now.
                    listsStale = true;
                }
                if (r.message().isBlank()) {
                    return;
                }
                for (String line : r.message().split("\n")) {
                    log(line);
                }
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) {
                    mc.player.sendOverlayMessage(Component.literal((r.success() ? "§a" : "§c") + r.message().split("\n")[0]));
                    if (r.message().contains("\n")) {
                        mc.player.sendSystemMessage(Component.literal("§7[LinkBuilder] " + r.message()));
                    }
                }
            }
            case S2C.HistoryState h -> {
                undoCount = h.undoCount();
                redoCount = h.redoCount();
                undoLabels = h.undoLabels();
            }
            case S2C.ClipboardState c -> clipboard = c.present() ? c : null;
            case S2C.PickResult p -> {
                pattern = p.state();
                Prefs.get().used(p.state());
                notify(Lang.t("client.picked_block", p.state()));
            }
            case S2C.SelectionSync s -> {
                if (s.box() == null) {
                    pos1 = pos2 = null;
                    selectionCells = null;
                } else {
                    pos1 = s.box().min();
                    pos2 = s.box().max();
                    selectionCells = s.cells().length == 0 ? null : VoxelSet.fromBytes(s.box(), s.cells());
                }
            }
            case S2C.Listing l when l.kind().equals("download") -> dev.seraphicness.linkbuilder.mod.net.LocalFiles.receive(l.rows());
            case S2C.Listing l when l.kind().equals("copied") -> {
                if (!l.rows().isEmpty()) {
                    Minecraft.getInstance().keyboardHandler.setClipboard(l.rows().getFirst().getOrDefault("text", ""));
                    notify(Lang.t("entity.copied"));
                }
            }
            case S2C.Listing l -> {
                if (l.kind().endsWith("+")) {
                    String k = l.kind().substring(0, l.kind().length() - 1);
                    List<Map<String, String>> cur = new ArrayList<>(listing(k));
                    cur.addAll(l.rows());
                    listings.put(k, cur);
                } else {
                    listings.put(l.kind(), l.rows());
                }
                if (l.kind().equals("placement") && !l.rows().isEmpty()) {
                    Placement.listing(l.rows().getFirst());
                }
                if (l.kind().equals("history_preview")) {
                    historyPreview(l.rows());
                }
                listingVersion++;
            }
            case S2C.ViewDistance v -> {
                boolean first = viewMax == 0;
                viewMax = v.max();
                if (first && viewMax > 0 && Prefs.get().theme.viewDistance > 0) {
                    ClientNet.send(new C2S.ViewDistance(Prefs.get().theme.viewDistance));
                }
            }
            case S2C.Progress p -> {
                progressDone = p.done();
                progressTotal = p.total();
                progressUntil = System.currentTimeMillis() + 1500;
            }
        }
    }

    /** The chosen render distance (0 = the game's own option). Told to the server once it stops changing. */
    public void setViewDistance(int chunks) {
        Prefs.get().theme.viewDistance = chunks;
        viewChangedAt = System.currentTimeMillis();
    }

    public void tick() {
        dev.seraphicness.linkbuilder.mod.mcp.McpTools.tick();
        Ghosts.tick(Minecraft.getInstance());
        if (viewChangedAt != 0 && System.currentTimeMillis() - viewChangedAt > 400) {
            viewChangedAt = 0;
            Prefs.get().save();
            if (viewMax > 0) {
                ClientNet.send(new C2S.ViewDistance(Prefs.get().theme.viewDistance));
            }
        }
    }

    private void historyPreview(List<Map<String, String>> rows) {
        historyPreview = null;
        historyPreviewBox = null;
        historyPreviewText = "";
        if (rows.isEmpty()) {
            return;
        }
        Map<String, String> r = rows.getFirst();
        historyPreviewText = Lang.t("client.steps_blocks", r.getOrDefault("index", "?"), r.getOrDefault("label", ""), r.getOrDefault("blocks", "0"));
        try {
            if (r.containsKey("min")) {
                String[] a = r.get("min").split(","), b = r.get("max").split(",");
                historyPreviewBox = new Box(new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2])),
                        new BlockPos(Integer.parseInt(b[0]), Integer.parseInt(b[1]), Integer.parseInt(b[2])));
                if (r.containsKey("cells")) {
                    historyPreview = VoxelSet.fromBytes(historyPreviewBox, java.util.Base64.getDecoder().decode(r.get("cells")));
                }
            }
        } catch (RuntimeException e) {
            historyPreviewBox = null;
        }
        var player = Minecraft.getInstance().player;
        if (lookAtPreview && historyPreviewBox != null && player != null) {
            Box b = historyPreviewBox;
            player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, new net.minecraft.world.phys.Vec3((b.min().x() + b.max().x() + 1) / 2.0,
                    (b.min().y() + b.max().y() + 1) / 2.0, (b.min().z() + b.max().z() + 1) / 2.0));
        }
        lookAtPreview = false;
    }

    public void log(String line) {
        log.addFirst(line);
        while (log.size() > 50) {
            log.removeLast();
        }
    }

    public void notify(String message) {
        if (previewing) {
            return;
        }
        log(message);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendOverlayMessage(Component.literal(message));
        }
    }

    /** Display component for a palette name written as {@code translate:key|fallback} or plain text. */
    public static Component displayName(String name) {
        if (name.startsWith("translate:")) {
            String rest = name.substring("translate:".length());
            int bar = rest.indexOf('|');
            return bar < 0 ? Component.translatable(rest) : Component.translatableWithFallback(rest.substring(0, bar), rest.substring(bar + 1));
        }
        return Component.literal(name);
    }
}
