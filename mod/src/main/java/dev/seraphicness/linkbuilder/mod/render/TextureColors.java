package dev.seraphicness.linkbuilder.mod.render;

import com.mojang.blaze3d.platform.NativeImage;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.mod.mixin.SpriteContentsAccessor;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The colour a block actually shows on this client: the alpha-weighted average of every quad's
 * texture in its block model, multiplied by its tint (grass, leaves, water…), using the loaded
 * resource packs. CraftEngine blocks are sampled through their visual state, so they get the
 * colour of their own custom texture, not of the vanilla block they are carried on.
 *
 * <p>Used by autoshade's brightness sort, blueprint thumbnails and the HUD viewport.
 */
public final class TextureColors {

    private static final Map<Identifier, double[]> SPRITES = new HashMap<>();
    private static final Map<BlockState, Integer> BLOCKS = new HashMap<>();
    private static final Map<BlockState, Face[]> FACES = new HashMap<>();
    private static Object models;

    private record Face(TextureAtlasSprite sprite, int tint) {
    }

    private TextureColors() {
    }

    /** {@code rrggbb} per pattern entry, comma separated, {@code -} where the block is unknown here. */
    public static String forPattern(String pattern, ClientState s) {
        StringBuilder sb = new StringBuilder();
        try {
            for (Pattern.Entry e : Pattern.parse(pattern).entries()) {
                int c = of(e.state(), s);
                sb.append(sb.isEmpty() ? "" : ",").append(c < 0 ? "-" : String.format(Locale.ROOT, "%06x", c));
            }
        } catch (RuntimeException ex) {
            return "";
        }
        return sb.toString();
    }

    /** {@code 0xRRGGBB} of a block state text (vanilla or CraftEngine), or -1. */
    public static int of(String stateText, ClientState s) {
        BlockState state = state(stateText, s);
        return state == null ? -1 : of(state);
    }

    /**
     * The vanilla state the client draws for {@code text}. CraftEngine states resolve like the
     * server decodes them: the block's default state with the given properties laid over it.
     */
    private static String visual(String text, ClientState s) {
        BlockStateString want = BlockStateString.parse(text);
        for (PaletteEntry e : s.palette) {
            if (e.kind() != PaletteEntry.BLOCK || !e.id().equals(want.id()) || e.defaultState() == null) {
                continue;
            }
            Map<String, String> props = new TreeMap<>(BlockStateString.parse(e.defaultState()).properties());
            props.putAll(want.properties());
            String v = s.visualStates.get(new BlockStateString(want.id(), props).toString());
            return v != null ? v : e.visualState();
        }
        return text;
    }

    /** The state this client draws for a vanilla or CraftEngine state text, or {@code null}. */
    public static BlockState state(String text, ClientState s) {
        return parse(visual(text, s));
    }

    /** Identity of the loaded models: changes on every resource reload. */
    public static Object generation() {
        return Minecraft.getInstance().getModelManager().getBlockStateModelSet();
    }

    private static BlockState parse(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (Exception e) {
            return null;
        }
    }

    public static int of(BlockState state) {
        Minecraft mc = Minecraft.getInstance();
        Object current = mc.getModelManager().getBlockStateModelSet();
        if (current != models) {
            // Resource reload: atlases and models were rebuilt.
            SPRITES.clear();
            BLOCKS.clear();
            FACES.clear();
            models = current;
        }
        return BLOCKS.computeIfAbsent(state, TextureColors::sample);
    }

    /**
     * Colour of one face ({@code 0xRRGGBB}) inside the texture window u0..u1, v0..v1 (0–1), with the
     * block's tint at {@code pos} when a level is given. Blocks without such a face give their average.
     */
    public static int face(BlockState state, Direction side, double u0, double v0, double u1, double v1,
                           BlockAndTintGetter level, BlockPos pos) {
        of(state); // drops stale caches after a resource reload
        Face f = FACES.computeIfAbsent(state, k -> new Face[6])[side.ordinal()];
        if (f == null) {
            f = findFace(state, side);
            FACES.get(state)[side.ordinal()] = f;
        }
        if (f.sprite == null) {
            return of(state);
        }
        double[] c = u0 <= 0 && v0 <= 0 && u1 >= 1 && v1 >= 1 ? sprite(f.sprite) : window(f.sprite.contents(), u0, v0, u1, v1);
        if (c[3] <= 0) {
            return of(state);
        }
        int tint = f.tint < 0 ? 0xFFFFFF : tint(state, f.tint, level, pos);
        return ((int) (c[0] * ((tint >> 16) & 0xFF) / 255) << 16) | ((int) (c[1] * ((tint >> 8) & 0xFF) / 255) << 8)
                | (int) (c[2] * (tint & 0xFF) / 255);
    }

    /** Texture of the first visible side, or {@code null} for blocks without a model. */
    public static TextureAtlasSprite sprite(BlockState state) {
        of(state); // drops stale caches after a resource reload
        Face[] faces = FACES.computeIfAbsent(state, k -> new Face[6]);
        for (Direction d : new Direction[] { Direction.NORTH, Direction.UP, Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.DOWN }) {
            if (faces[d.ordinal()] == null) {
                faces[d.ordinal()] = findFace(state, d);
            }
            if (faces[d.ordinal()].sprite != null) {
                return faces[d.ordinal()].sprite;
            }
        }
        return null;
    }

    /** Whether a block shows the same texture on all six sides. */
    public static boolean sameSides(BlockState state) {
        TextureAtlasSprite one = sprite(state);
        for (Direction d : Direction.values()) {
            Face f = findFace(state, d);
            if (f.sprite == null || f.sprite != one) {
                return false;
            }
        }
        return true;
    }

    private static Face findFace(BlockState state, Direction side) {
        List<BlockStateModelPart> parts = new ArrayList<>();
        Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state).collectParts(RandomSource.create(42L), parts);
        for (BlockStateModelPart part : parts) {
            for (Direction cull : new Direction[] { side, null }) {
                for (BakedQuad q : part.getQuads(cull)) {
                    if (q.direction() == side) {
                        return new Face(q.materialInfo().sprite(), q.materialInfo().isTinted() ? q.materialInfo().tintIndex() : -1);
                    }
                }
            }
        }
        return new Face(null, -1);
    }

    private static int sample(BlockState state) {
        Minecraft mc = Minecraft.getInstance();
        if (state.getBlock() instanceof LiquidBlock) {
            return state.getBlock().defaultMapColor().col & 0xFFFFFF; // fluids have no block model
        }
        BlockStateModel model = mc.getModelManager().getBlockStateModelSet().get(state);
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42L), parts);
        double r = 0, g = 0, b = 0, w = 0;
        Direction[] sides = { Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, null };
        for (BlockStateModelPart part : parts) {
            for (Direction d : sides) {
                for (BakedQuad q : part.getQuads(d)) {
                    var info = q.materialInfo();
                    double[] c = sprite(info.sprite());
                    if (c[3] <= 0) {
                        continue;
                    }
                    int tint = info.isTinted() ? tint(state, info.tintIndex(), null, null) : 0xFFFFFF;
                    r += c[0] * ((tint >> 16) & 0xFF) / 255.0;
                    g += c[1] * ((tint >> 8) & 0xFF) / 255.0;
                    b += c[2] * (tint & 0xFF) / 255.0;
                    w += 1;
                }
            }
        }
        if (w == 0) {
            double[] c = sprite(model.particleMaterial().sprite());
            if (c[3] <= 0) {
                return -1;
            }
            r = c[0];
            g = c[1];
            b = c[2];
            w = 1;
        }
        return ((int) Math.round(r / w) << 16) | ((int) Math.round(g / w) << 8) | (int) Math.round(b / w);
    }

    private static int tint(BlockState state, int index, BlockAndTintGetter level, BlockPos pos) {
        try {
            BlockTintSource src = Minecraft.getInstance().getBlockColors().getTintSource(state, index);
            return src == null ? 0xFFFFFF : (level == null ? src.color(state) : src.colorInWorld(state, level, pos)) & 0xFFFFFF;
        } catch (RuntimeException e) {
            return 0xFFFFFF;
        }
    }

    /** {r, g, b, coverage} of a sprite's first frame, alpha weighted. */
    private static double[] sprite(TextureAtlasSprite sprite) {
        SpriteContents contents = sprite.contents();
        return SPRITES.computeIfAbsent(contents.name(), k -> window(contents, 0, 0, 1, 1));
    }

    /** Same for part of the frame; always covers at least one pixel. */
    private static double[] window(SpriteContents contents, double u0, double v0, double u1, double v1) {
        NativeImage img = ((SpriteContentsAccessor) contents).linkbuilder$originalImage();
        if (img == null) {
            return new double[4];
        }
        int fw = Math.min(contents.width(), img.getWidth()), fh = Math.min(contents.height(), img.getHeight());
        int x0 = Math.clamp((int) (u0 * fw), 0, fw - 1), y0 = Math.clamp((int) (v0 * fh), 0, fh - 1);
        int x1 = Math.clamp((int) Math.ceil(u1 * fw), x0 + 1, fw), y1 = Math.clamp((int) Math.ceil(v1 * fh), y0 + 1, fh);
        double r = 0, g = 0, b = 0, a = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = img.getPixel(x, y); // ARGB
                double al = ((p >>> 24) & 0xFF) / 255.0;
                r += ((p >> 16) & 0xFF) * al;
                g += ((p >> 8) & 0xFF) * al;
                b += (p & 0xFF) * al;
                a += al;
            }
        }
        return a == 0 ? new double[4] : new double[] { r / a, g / a, b / a, a / ((x1 - x0) * (y1 - y0)) };
    }
}
