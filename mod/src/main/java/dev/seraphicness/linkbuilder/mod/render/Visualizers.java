package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * Block-attribute visualisers around the player: block light levels on walkable surfaces,
 * collision shapes of non-full blocks, and invisible blocks (structure void, barrier, light).
 * The scan is refreshed twice a second.
 */
final class Visualizers {

    private static final int RADIUS = 12;
    private static final int MAX = 2000;

    private record Mark(AABB box, GizmoStyle style) {
    }

    private List<Mark> marks = List.of();
    private long nextScan;

    void draw(ClientState s, Minecraft mc) {
        if (!s.showLight && !s.showCollision && !s.showStructureVoid && !s.showBiomes) {
            marks = List.of();
            return;
        }
        long now = System.currentTimeMillis();
        if (now >= nextScan) {
            nextScan = now + 500;
            marks = scan(s, mc);
            if (s.showBiomes) {
                marks = new ArrayList<>(marks);
                biomes(mc, marks);
            }
        }
        for (Mark m : marks) {
            Gizmos.cuboid(m.box, m.style);
        }
    }

    /** The ground in the colour of its biome, one plate for each 4×4 columns as the game stores them. */
    private static void biomes(Minecraft mc, List<Mark> out) {
        net.minecraft.world.phys.Vec3 eye = dev.seraphicness.linkbuilder.mod.input.Targeting.eye(1f);
        int cx = (int) Math.floor(eye.x) & ~3, cz = (int) Math.floor(eye.z) & ~3;
        for (int dx = -64; dx <= 64; dx += 4) {
            for (int dz = -64; dz <= 64; dz += 4) {
                int x = cx + dx, z = cz + dz;
                if (!mc.level.hasChunk(x >> 4, z >> 4)) {
                    continue;
                }
                int y = mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x + 2, z + 2);
                int hash = mc.level.getBiome(new BlockPos(x + 2, y, z + 2)).unwrapKey().map(k -> k.identifier().hashCode()).orElse(0);
                int col = java.awt.Color.HSBtoRGB((hash * 0x9E3779B9 >>> 16) / 65536f, 0.8f, 1f) & 0xFFFFFF;
                out.add(new Mark(new AABB(x, y + 0.05, z, x + 4, y + 0.1, z + 4), GizmoStyle.fill(col | 0x70000000)));
            }
        }
    }

    private static List<Mark> scan(ClientState s, Minecraft mc) {
        List<Mark> out = new ArrayList<>();
        var level = mc.level;
        BlockPos c = mc.player.blockPosition();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int dy = -RADIUS; dy <= RADIUS && out.size() < MAX; dy++) {
            for (int dx = -RADIUS; dx <= RADIUS && out.size() < MAX; dx++) {
                for (int dz = -RADIUS; dz <= RADIUS && out.size() < MAX; dz++) {
                    p.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    BlockState st = level.getBlockState(p);
                    if (s.showStructureVoid && (st.is(Blocks.STRUCTURE_VOID) || st.is(Blocks.BARRIER) || st.is(Blocks.LIGHT))) {
                        int col = st.is(Blocks.STRUCTURE_VOID) ? 0xFFFF4081 : st.is(Blocks.BARRIER) ? 0xFFFF1744 : 0xFFFFEA00;
                        out.add(new Mark(new AABB(p).deflate(0.25), GizmoStyle.strokeAndFill(col, 1.5f, (col & 0xFFFFFF) | 0x30000000)));
                    }
                    if (s.showCollision && !st.isAir()) {
                        var shape = st.getCollisionShape(level, p);
                        if (!shape.isEmpty() && !st.isCollisionShapeFullBlock(level, p)) {
                            for (AABB b : shape.toAabbs()) {
                                out.add(new Mark(b.move(p.getX(), p.getY(), p.getZ()), GizmoStyle.stroke(0xFF00E5FF, 1.5f)));
                            }
                        }
                    }
                    if (s.showLight && st.isAir()) {
                        BlockState below = level.getBlockState(p.below());
                        if (below.isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)) {
                            int light = level.getBrightness(LightLayer.BLOCK, p);
                            // 0 (red: mobs can spawn) → 15 (yellow-green).
                            int r = light == 0 ? 255 : (int) (255 * (1 - light / 15.0)), g = (int) (255 * light / 15.0);
                            int col = 0xFF000000 | (r << 16) | (g << 8) | 0x20;
                            out.add(new Mark(new AABB(p.getX() + 0.3, p.getY() + 0.01, p.getZ() + 0.3, p.getX() + 0.7, p.getY() + 0.05,
                                    p.getZ() + 0.7), GizmoStyle.fill((col & 0xFFFFFF) | 0xA0000000)));
                        }
                    }
                }
            }
        }
        return out;
    }
}
