package dev.seraphicness.linkbuilder.mod.state;

import dev.seraphicness.linkbuilder.mod.Lang;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.seraphicness.linkbuilder.common.path.PathType;
import dev.seraphicness.linkbuilder.common.shape.PointShapes;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-side persistent settings in {@code config/linkbuilder/}: tool presets, camera views
 * (bookmarks) and the UI theme. Presets and themes can be shared as text (clipboard).
 */
public final class Prefs {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Prefs INSTANCE = new Prefs();

    public static Prefs get() {
        return INSTANCE;
    }

    /** UI colours (ARGB). */
    public static final class Theme {
        public int accent = 0xFF3E90FF;
        public int panel = 0x90000000;
        public int text = 0xFFFFFFFF;
        public int selection = 0xFFFFD54F;
        public int preview = 0xCC69F0AE;
        public boolean compactHud;
        /** Light instead of dark panels in the editor. */
        public boolean lightBase;
        /** Editor interface scale in percent (0 = chosen from the window size). */
        public int uiPercent;
        /** Editor side panels: width in interface units, and whether they are shown. */
        public int leftWidth = 290, rightWidth = 330;
        public boolean leftShown = true, rightShown = true;
        /** Secondary viewport: top, north, south, east, west. */
        public String viewportMode = "top";
        /** Blocks from centre to edge. */
        public int viewportRange = 32;
        /** Screen pixels per block. */
        public int viewportPixels = 2;
        /** Left uses the tool and right turns the camera, as in modelling programs; off = as in Axiom. */
        public boolean swapMouse, invertCamera, arcballCentre;
        // toolbox of the context menu
        public boolean keyHints, typeReplace, cameraFlight, autoCreative = true;
        /** Blocks; 0 = no limit. */
        public int reachLimit;
        /** Percent. */
        public int liquidOpacity = 100, minBrightness, flightMomentum = 60;
        /** Capabilities that are switched on, by name. */
        public java.util.Set<String> capabilities = new java.util.TreeSet<>();
        /** Loads pictures other players put into annotations. Their web server then sees this computer's address. */
        public boolean webImages;
        public boolean builderKeep, builderEntities, builderAir;
        /** Nodes on display entities and markers while playing. */
        public boolean entityNodes = true;
        /** Picking a block that another saved hotbar holds changes to that hotbar. */
        public boolean pickHotbar = true;
        /** Clicks on chests, doors… place and break blocks as anywhere else. */
        public boolean noInteractions;
        /** Brushes show the blocks they would make. */
        public boolean brushPreview = true;
        /** The keys pressed last, over the view. */
        public boolean keyPresses;
        /** Own render distance in chunks on servers with the plugin; 0 = the game's option. */
        public int viewDistance;
        /** The MCP server for AI clients (127.0.0.1 only, with a token). */
        public boolean mcpEnabled;
        public int mcpPort = 46315;
        public String mcpToken = "";
    }

    /** A dockable HUD panel: position as a fraction of the screen. */
    public static final class Panel {
        public boolean visible;
        public float x, y;

        public Panel() {
        }

        public Panel(boolean visible, float x, float y) {
            this.visible = visible;
            this.x = x;
            this.y = y;
        }
    }

    public static Map<String, Panel> defaultDock() {
        Map<String, Panel> d = new LinkedHashMap<>();
        d.put("info", new Panel(true, 0.005f, 0.005f));
        d.put("history", new Panel(false, 0.80f, 0.02f));
        d.put("viewport", new Panel(false, 0.78f, 0.35f));
        d.put("palette", new Panel(false, 0.005f, 0.55f));
        d.put("camera", new Panel(false, 0.40f, 0.005f));
        return d;
    }

    /** @param world dimension, {@code null} in older files @param pinned shown as a tab over the view */
    public record View(String name, double x, double y, double z, float yaw, float pitch, String world, boolean pinned) {
    }

    /** The player's own groups of blocks, and the blocks used last. */
    public static final class Blocks {
        public Map<String, java.util.List<String>> categories = new LinkedHashMap<>();
        public java.util.List<String> recent = new java.util.ArrayList<>();
    }

    public Blocks blocks = new Blocks();

    public void used(String state) {
        blocks.recent.remove(state);
        blocks.recent.addFirst(state);
        while (blocks.recent.size() > 16) {
            blocks.recent.removeLast();
        }
    }

    public Map<String, Map<String, String>> presets = new LinkedHashMap<>();
    public Map<String, View> views = new LinkedHashMap<>();
    public Theme theme = new Theme();
    /** Collapsed sections of the editor panels (for this session). */
    /** Folders of this computer shown in the asset library besides its own. */
    public final java.util.List<String> assetFolders = new java.util.ArrayList<>();
    /** Folders found by themselves (Litematica, WorldEdit, Axiom) that were taken off the library. */
    public final java.util.Set<String> hiddenFolders = new java.util.HashSet<>();
    /** The singleplayer dialog (local Paper server, Minecraft EULA) was accepted once. */
    public boolean localServerAccepted;
    public final java.util.Set<String> closedSections = new java.util.HashSet<>(java.util.List.of("mask_rules", "own_files", "colors", "gradients", "inventory", "gmask", "e_props"));
    public Map<String, Panel> dock = defaultDock();
    /** Settings of the tools, see {@link Options}. */
    public Map<String, String> options = new LinkedHashMap<>();
    /** Changed key combinations by binding id. */
    public Map<String, String> keys = new LinkedHashMap<>();

    private Prefs() {
        load();
    }

    public static Path dir() {
        Path d = FabricLoader.getInstance().getConfigDir().resolve("linkbuilder");
        try {
            Files.createDirectories(d.resolve("images"));
        } catch (IOException ignored) {
            // read-only config dir: features still work for this session
        }
        return d;
    }

    private void load() {
        try {
            Path p = dir().resolve("presets.json");
            if (Files.exists(p)) {
                Map<String, Map<String, String>> m = GSON.fromJson(Files.readString(p),
                        new TypeToken<LinkedHashMap<String, Map<String, String>>>() { }.getType());
                if (m != null) {
                    presets = m;
                }
            }
            Path v = dir().resolve("views.json");
            if (Files.exists(v)) {
                Map<String, View> m = GSON.fromJson(Files.readString(v), new TypeToken<LinkedHashMap<String, View>>() { }.getType());
                if (m != null) {
                    views = m;
                }
            }
            Path bl = dir().resolve("blocks.json");
            if (Files.exists(bl)) {
                Blocks b = GSON.fromJson(Files.readString(bl), Blocks.class);
                if (b != null && b.categories != null && b.recent != null) {
                    blocks = b;
                }
            }
            Path t = dir().resolve("theme.json");
            if (Files.exists(t)) {
                Theme th = GSON.fromJson(Files.readString(t), Theme.class);
                if (th != null) {
                    theme = th;
                }
            }
            Path ks = dir().resolve("keys.json");
            if (Files.exists(ks)) {
                Map<String, String> m = GSON.fromJson(Files.readString(ks), new TypeToken<LinkedHashMap<String, String>>() { }.getType());
                if (m != null) {
                    keys = m;
                }
            }
            Path op = dir().resolve("options.json");
            if (Files.exists(op)) {
                Map<String, String> m = GSON.fromJson(Files.readString(op), new TypeToken<LinkedHashMap<String, String>>() { }.getType());
                if (m != null) {
                    options = m;
                }
            }
            Path dk = dir().resolve("dock.json");
            if (Files.exists(dk)) {
                Map<String, Panel> m = GSON.fromJson(Files.readString(dk), new TypeToken<LinkedHashMap<String, Panel>>() { }.getType());
                if (m != null) {
                    defaultDock().forEach(m::putIfAbsent);
                    dock = m;
                }
            }
        } catch (Exception e) {
            LinkBuilderClient.LOGGER.warn("Could not read the LinkBuilder settings", e);
        }
    }

    public void save() {
        try {
            Files.writeString(dir().resolve("presets.json"), GSON.toJson(presets), StandardCharsets.UTF_8);
            Files.writeString(dir().resolve("views.json"), GSON.toJson(views), StandardCharsets.UTF_8);
            Files.writeString(dir().resolve("blocks.json"), GSON.toJson(blocks), StandardCharsets.UTF_8);
            Files.writeString(dir().resolve("theme.json"), GSON.toJson(theme), StandardCharsets.UTF_8);
            Files.writeString(dir().resolve("keys.json"), GSON.toJson(keys), StandardCharsets.UTF_8);
            Files.writeString(dir().resolve("options.json"), GSON.toJson(options), StandardCharsets.UTF_8);
            Files.writeString(dir().resolve("dock.json"), GSON.toJson(dock), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LinkBuilderClient.LOGGER.warn("Could not save the LinkBuilder settings", e);
        }
    }

    // ------------------------------------------------------------ presets

    /** Snapshot of every tool setting worth keeping. */
    public static Map<String, String> capture(ClientState s) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("tool", s.tool.name());
        m.put("pattern", s.pattern);
        m.put("mask", s.mask);
        m.put("shape", s.shapeType.name());
        m.put("rx", Double.toString(s.rx));
        m.put("ry", Double.toString(s.ry));
        m.put("rz", Double.toString(s.rz));
        m.put("param", Double.toString(s.param));
        m.put("thickness", Integer.toString(s.thickness));
        m.put("yaw", Double.toString(s.yaw));
        m.put("pitch", Double.toString(s.pitch));
        m.put("roll", Double.toString(s.roll));
        m.put("path", s.pathType.name());
        m.put("pathRadius", Double.toString(s.pathRadius));
        m.put("pathSag", Double.toString(s.pathSag));
        m.put("brushAction", s.brushAction);
        m.put("brushRadius", Double.toString(s.brushRadius));
        m.put("brushFalloff", Double.toString(s.brushFalloff));
        m.put("brushStrength", Double.toString(s.brushStrength));
        m.put("brushShape", s.brushShape);
        m.put("noiseType", s.noiseType);
        m.put("noiseScale", Double.toString(s.noiseScale));
        m.put("brushExtra", s.brushExtra);
        m.put("brushScript", s.brushScript);
        m.put("pointKind", s.pointKind.name());
        m.put("symmetry", s.symmetry);
        m.put("fastPlace", Boolean.toString(s.fastPlace));
        m.put("replaceMode", Boolean.toString(s.replaceMode));
        m.put("bulldozer", Boolean.toString(s.bulldozer));
        m.put("bulldozerRadius", Integer.toString(s.bulldozerRadius));
        m.put("floodLimit", String.valueOf(s.floodLimit));
        m.put("extrudeCount", String.valueOf(s.extrudeCount));
        m.put("extrudeLimit", String.valueOf(s.extrudeLimit));
        m.put("floodUp", String.valueOf(s.floodUp));
        m.put("floodDown", String.valueOf(s.floodDown));
        m.put("floodLevel", String.valueOf(s.floodLevel));
        m.put("floodCorners", String.valueOf(s.floodCorners));
        m.put("extrudeDisplace", String.valueOf(s.extrudeDisplace));
        m.put("extrudeCompare", String.valueOf(s.extrudeCompare));
        m.put("gradientLock", String.valueOf(s.gradientLock));
        m.put("gradientType", String.valueOf(s.gradientType));
        m.put("gradientCurve", String.valueOf(s.gradientCurve));
        m.put("gradientClamp", String.valueOf(s.gradientClamp));
        m.put("text", String.valueOf(s.text));
        m.put("textFont", String.valueOf(s.textFont));
        m.put("textFacing", String.valueOf(s.textFacing));
        m.put("textSize", String.valueOf(s.textSize));
        m.put("textDepth", String.valueOf(s.textDepth));
        m.put("textBold", String.valueOf(s.textBold));
        m.put("modifyMode", String.valueOf(s.modifyMode));
        m.put("modifyAxis", String.valueOf(s.modifyAxis));
        m.put("modifyType", String.valueOf(s.modifyType));
        m.put("modifyAngle", String.valueOf(s.modifyAngle));
        m.put("modifyX", String.valueOf(s.modifyX));
        m.put("modifyY", String.valueOf(s.modifyY));
        m.put("modifyZ", String.valueOf(s.modifyZ));
        m.put("modifyCount", String.valueOf(s.modifyCount));
        m.put("modifyRelative", String.valueOf(s.modifyRelative));
        m.put("placeKeep", String.valueOf(s.placeKeep));
        m.put("placeMerge", String.valueOf(s.placeMerge));
        m.put("freeRotation", String.valueOf(s.freeRotation));
        m.put("stampSpacing", String.valueOf(s.stampSpacing));
        m.put("rotateAlgorithm", String.valueOf(s.rotateAlgorithm));
        m.put("pasteAir", String.valueOf(s.pasteAir));
        m.put("pasteFurniture", String.valueOf(s.pasteFurniture));
        m.put("pasteEntities", String.valueOf(s.pasteEntities));
        m.put("stampRandomRotation", String.valueOf(s.stampRandomRotation));
        m.put("selMode", String.valueOf(s.selMode));
        m.put("selType", String.valueOf(s.selType));
        m.put("magicMatch", String.valueOf(s.magicMatch));
        m.put("magicRadius", String.valueOf(s.magicRadius));
        m.put("magicDiagonal", String.valueOf(s.magicDiagonal));
        m.put("magicSurface", String.valueOf(s.magicSurface));
        m.put("magicUp", String.valueOf(s.magicUp));
        m.put("magicDown", String.valueOf(s.magicDown));
        m.put("magicLevel", String.valueOf(s.magicLevel));
        m.put("magicLimit", String.valueOf(s.magicLimit));
        m.put("magicRange", String.valueOf(s.magicRange));
        m.put("lassoDepth", String.valueOf(s.lassoDepth));
        m.put("lassoPlants", String.valueOf(s.lassoPlants));
        m.put("pathRadiusEnd", String.valueOf(s.pathRadiusEnd));
        m.put("pathEasing", String.valueOf(s.pathEasing));
        m.put("pathInvert", String.valueOf(s.pathInvert));
        m.put("pathLoop", String.valueOf(s.pathLoop));
        m.put("pathGround", String.valueOf(s.pathGround));
        m.put("pathStairs", String.valueOf(s.pathStairs));
        m.put("pathSlab", String.valueOf(s.pathSlab));
        m.put("pointParam", String.valueOf(s.pointParam));
        m.put("quickKind", String.valueOf(s.quickKind));
        m.put("quickTree", String.valueOf(s.quickTree));
        m.put("quickPick", String.valueOf(s.quickPick));
        m.put("quickRange", String.valueOf(s.quickRange));
        m.put("brushBiome", String.valueOf(s.brushBiome));
        m.put("morphErode", String.valueOf(s.morphErode));
        m.put("morphErodeFaces", String.valueOf(s.morphErodeFaces));
        m.put("morphDilate", String.valueOf(s.morphDilate));
        m.put("morphDilateFaces", String.valueOf(s.morphDilateFaces));
        m.putAll(Options.capture(Options.current(s)));
        return m;
    }

    public static void apply(ClientState s, Map<String, String> m) {
        try {
            s.tool = Tool.valueOf(m.getOrDefault("tool", s.tool.name()));
            s.pattern = m.getOrDefault("pattern", s.pattern);
            s.mask = m.getOrDefault("mask", s.mask);
            s.shapeType = ShapeType.valueOf(m.getOrDefault("shape", s.shapeType.name()));
            s.rx = d(m, "rx", s.rx);
            s.ry = d(m, "ry", s.ry);
            s.rz = d(m, "rz", s.rz);
            s.param = d(m, "param", s.param);
            s.thickness = (int) d(m, "thickness", s.thickness);
            s.yaw = d(m, "yaw", s.yaw);
            s.pitch = d(m, "pitch", s.pitch);
            s.roll = d(m, "roll", s.roll);
            s.pathType = PathType.valueOf(m.getOrDefault("path", s.pathType.name()));
            s.pathRadius = d(m, "pathRadius", s.pathRadius);
            s.pathSag = d(m, "pathSag", s.pathSag);
            s.brushAction = m.getOrDefault("brushAction", s.brushAction);
            s.brushRadius = d(m, "brushRadius", s.brushRadius);
            s.brushFalloff = d(m, "brushFalloff", s.brushFalloff);
            s.brushStrength = d(m, "brushStrength", s.brushStrength);
            s.brushShape = m.getOrDefault("brushShape", s.brushShape);
            s.noiseType = m.getOrDefault("noiseType", s.noiseType);
            s.noiseScale = d(m, "noiseScale", s.noiseScale);
            s.brushExtra = m.getOrDefault("brushExtra", s.brushExtra);
            s.brushScript = m.getOrDefault("brushScript", s.brushScript);
            s.pointKind = PointShapes.Kind.valueOf(m.getOrDefault("pointKind", s.pointKind.name()));
            s.symmetry = m.getOrDefault("symmetry", s.symmetry);
            s.fastPlace = Boolean.parseBoolean(m.getOrDefault("fastPlace", Boolean.toString(s.fastPlace)));
            s.replaceMode = Boolean.parseBoolean(m.getOrDefault("replaceMode", Boolean.toString(s.replaceMode)));
            s.bulldozer = Boolean.parseBoolean(m.getOrDefault("bulldozer", Boolean.toString(s.bulldozer)));
            s.bulldozerRadius = (int) d(m, "bulldozerRadius", s.bulldozerRadius);
            s.floodLimit = (int) d(m, "floodLimit", s.floodLimit);
            s.extrudeCount = (int) d(m, "extrudeCount", s.extrudeCount);
            s.extrudeLimit = (int) d(m, "extrudeLimit", s.extrudeLimit);
            s.floodUp = Boolean.parseBoolean(m.getOrDefault("floodUp", String.valueOf(s.floodUp)));
            s.floodDown = Boolean.parseBoolean(m.getOrDefault("floodDown", String.valueOf(s.floodDown)));
            s.floodLevel = Boolean.parseBoolean(m.getOrDefault("floodLevel", String.valueOf(s.floodLevel)));
            s.floodCorners = Boolean.parseBoolean(m.getOrDefault("floodCorners", String.valueOf(s.floodCorners)));
            s.extrudeDisplace = Boolean.parseBoolean(m.getOrDefault("extrudeDisplace", String.valueOf(s.extrudeDisplace)));
            s.extrudeCompare = m.getOrDefault("extrudeCompare", s.extrudeCompare);
            s.gradientLock = m.getOrDefault("gradientLock", s.gradientLock);
            s.gradientType = m.getOrDefault("gradientType", s.gradientType);
            s.gradientCurve = m.getOrDefault("gradientCurve", s.gradientCurve);
            s.gradientClamp = Boolean.parseBoolean(m.getOrDefault("gradientClamp", String.valueOf(s.gradientClamp)));
            s.text = m.getOrDefault("text", s.text);
            s.textFont = m.getOrDefault("textFont", s.textFont);
            s.textFacing = m.getOrDefault("textFacing", s.textFacing);
            s.textSize = (int) d(m, "textSize", s.textSize);
            s.textDepth = (int) d(m, "textDepth", s.textDepth);
            s.textBold = Boolean.parseBoolean(m.getOrDefault("textBold", String.valueOf(s.textBold)));
            s.modifyMode = m.getOrDefault("modifyMode", s.modifyMode);
            s.modifyAxis = m.getOrDefault("modifyAxis", s.modifyAxis);
            s.modifyType = m.getOrDefault("modifyType", s.modifyType);
            s.modifyAngle = d(m, "modifyAngle", s.modifyAngle);
            s.modifyX = d(m, "modifyX", s.modifyX);
            s.modifyY = d(m, "modifyY", s.modifyY);
            s.modifyZ = d(m, "modifyZ", s.modifyZ);
            s.modifyCount = (int) d(m, "modifyCount", s.modifyCount);
            s.modifyRelative = Boolean.parseBoolean(m.getOrDefault("modifyRelative", String.valueOf(s.modifyRelative)));
            s.placeKeep = Boolean.parseBoolean(m.getOrDefault("placeKeep", String.valueOf(s.placeKeep)));
            s.placeMerge = Boolean.parseBoolean(m.getOrDefault("placeMerge", String.valueOf(s.placeMerge)));
            s.freeRotation = Boolean.parseBoolean(m.getOrDefault("freeRotation", String.valueOf(s.freeRotation)));
            s.stampSpacing = d(m, "stampSpacing", s.stampSpacing);
            s.rotateAlgorithm = m.getOrDefault("rotateAlgorithm", s.rotateAlgorithm);
            s.pasteAir = Boolean.parseBoolean(m.getOrDefault("pasteAir", String.valueOf(s.pasteAir)));
            s.pasteFurniture = Boolean.parseBoolean(m.getOrDefault("pasteFurniture", String.valueOf(s.pasteFurniture)));
            s.pasteEntities = Boolean.parseBoolean(m.getOrDefault("pasteEntities", String.valueOf(s.pasteEntities)));
            s.stampRandomRotation = Boolean.parseBoolean(m.getOrDefault("stampRandomRotation", String.valueOf(s.stampRandomRotation)));
            s.selMode = m.getOrDefault("selMode", s.selMode);
            s.selType = m.getOrDefault("selType", s.selType);
            s.magicMatch = m.getOrDefault("magicMatch", s.magicMatch);
            s.magicRadius = (int) d(m, "magicRadius", s.magicRadius);
            s.magicDiagonal = Boolean.parseBoolean(m.getOrDefault("magicDiagonal", String.valueOf(s.magicDiagonal)));
            s.magicSurface = Boolean.parseBoolean(m.getOrDefault("magicSurface", String.valueOf(s.magicSurface)));
            s.magicUp = Boolean.parseBoolean(m.getOrDefault("magicUp", String.valueOf(s.magicUp)));
            s.magicDown = Boolean.parseBoolean(m.getOrDefault("magicDown", String.valueOf(s.magicDown)));
            s.magicLevel = Boolean.parseBoolean(m.getOrDefault("magicLevel", String.valueOf(s.magicLevel)));
            s.magicLimit = (int) d(m, "magicLimit", s.magicLimit);
            s.magicRange = (int) d(m, "magicRange", s.magicRange);
            s.lassoDepth = (int) d(m, "lassoDepth", s.lassoDepth);
            s.lassoPlants = Boolean.parseBoolean(m.getOrDefault("lassoPlants", String.valueOf(s.lassoPlants)));
            s.pathRadiusEnd = d(m, "pathRadiusEnd", s.pathRadiusEnd);
            s.pathEasing = m.getOrDefault("pathEasing", s.pathEasing);
            s.pathInvert = Boolean.parseBoolean(m.getOrDefault("pathInvert", String.valueOf(s.pathInvert)));
            s.pathLoop = Boolean.parseBoolean(m.getOrDefault("pathLoop", String.valueOf(s.pathLoop)));
            s.pathGround = Boolean.parseBoolean(m.getOrDefault("pathGround", String.valueOf(s.pathGround)));
            s.pathStairs = m.getOrDefault("pathStairs", s.pathStairs);
            s.pathSlab = m.getOrDefault("pathSlab", s.pathSlab);
            s.pointParam = d(m, "pointParam", s.pointParam);
            s.quickKind = m.getOrDefault("quickKind", s.quickKind);
            s.quickTree = m.getOrDefault("quickTree", s.quickTree);
            s.quickPick = m.getOrDefault("quickPick", s.quickPick);
            s.quickRange = (int) d(m, "quickRange", s.quickRange);
            s.brushBiome = m.getOrDefault("brushBiome", s.brushBiome);
            s.morphErode = (int) d(m, "morphErode", s.morphErode);
            s.morphErodeFaces = (int) d(m, "morphErodeFaces", s.morphErodeFaces);
            s.morphDilate = (int) d(m, "morphDilate", s.morphDilate);
            s.morphDilateFaces = (int) d(m, "morphDilateFaces", s.morphDilateFaces);
            Options.apply(m);
        } catch (IllegalArgumentException e) {
            s.notify(Lang.t("client.part_of_the_preset_could_not", e.getMessage()));
        }
    }

    private static double d(Map<String, String> m, String k, double def) {
        try {
            return Double.parseDouble(m.getOrDefault(k, Double.toString(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Shareable text: {@code lbpreset:<base64 json>}. */
    public static String export(String name, Map<String, String> preset) {
        Map<String, Object> wrap = new LinkedHashMap<>();
        wrap.put("name", name);
        wrap.put("preset", preset);
        return "lbpreset:" + Base64.getEncoder().encodeToString(GSON.toJson(wrap).getBytes(StandardCharsets.UTF_8));
    }

    public boolean importText(String text) {
        try {
            String t = text.trim();
            if (t.startsWith("lbpreset:")) {
                String json = new String(Base64.getDecoder().decode(t.substring(9)), StandardCharsets.UTF_8);
                Map<String, Object> wrap = GSON.fromJson(json, new TypeToken<Map<String, Object>>() { }.getType());
                @SuppressWarnings("unchecked")
                Map<String, Object> raw = (Map<String, Object>) wrap.get("preset");
                Map<String, String> p = new LinkedHashMap<>();
                raw.forEach((k, v) -> p.put(k, String.valueOf(v)));
                presets.put(String.valueOf(wrap.get("name")), p);
                save();
                return true;
            }
            if (t.startsWith("lblayout:")) {
                Map<String, Panel> d = GSON.fromJson(new String(Base64.getDecoder().decode(t.substring(9)), StandardCharsets.UTF_8),
                        new TypeToken<LinkedHashMap<String, Panel>>() { }.getType());
                Panel left = d.remove("editor_left"), right = d.remove("editor_right");
                theme.leftShown = left.visible;
                theme.leftWidth = (int) left.x;
                theme.rightShown = right.visible;
                theme.rightWidth = (int) right.x;
                defaultDock().forEach(d::putIfAbsent);
                dock = d;
                save();
                return true;
            }
            if (t.startsWith("lbblocks:")) {
                Map<String, java.util.List<String>> c = GSON.fromJson(new String(Base64.getDecoder().decode(t.substring(9)), StandardCharsets.UTF_8),
                        new TypeToken<LinkedHashMap<String, java.util.List<String>>>() { }.getType());
                blocks.categories.putAll(c);
                save();
                return true;
            }
            if (t.startsWith("lbtheme:")) {
                Theme th = GSON.fromJson(new String(Base64.getDecoder().decode(t.substring(8)), StandardCharsets.UTF_8), Theme.class);
                if (th != null) {
                    theme = th;
                    save();
                    return true;
                }
            }
        } catch (RuntimeException e) {
            LinkBuilderClient.LOGGER.warn(Lang.t("client.import_failed"), e);
        }
        return false;
    }

    private static String pack(String kind, Object o) {
        return kind + ":" + Base64.getEncoder().encodeToString(GSON.toJson(o).getBytes(StandardCharsets.UTF_8));
    }

    /** Where the panels are: the editor's and those of the game. */
    public String exportLayout() {
        Map<String, Panel> d = new LinkedHashMap<>(dock);
        d.put("editor_left", new Panel(theme.leftShown, theme.leftWidth, 0));
        d.put("editor_right", new Panel(theme.rightShown, theme.rightWidth, 0));
        return pack("lblayout", d);
    }

    public String exportCategory(String name) {
        return pack("lbblocks", Map.of(name, blocks.categories.get(name)));
    }

    public String exportTheme() {
        return "lbtheme:" + Base64.getEncoder().encodeToString(GSON.toJson(theme).getBytes(StandardCharsets.UTF_8));
    }
}
