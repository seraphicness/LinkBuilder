package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Long-range targeting (Axiom's "infinite reach") plus angel placement: when the ray hits
 * nothing, the target is the cell a fixed distance in front of the camera.
 *
 * <p>With "full-cube hitbox" or "solid fluids" on, a voxel walk replaces vanilla picking so
 * every non-air block (and optionally fluid) counts as a full cube.
 */
public final class Targeting {

    public static final double REACH = 512;
    public static final double ANGEL_DISTANCE = 5;

    /**
     * @param hit       block the ray hit (or the angel cell)
     * @param placeAt   cell against the hit face (or the angel cell)
     * @param hitVec    exact point hit
     * @param angel     true when nothing was hit
     */
    public record Target(BlockPos hit, BlockPos placeAt, Vec3 hitVec, boolean angel) {
    }

    private Targeting() {
    }

    public static Target current(float partialTick) {
        return within(partialTick, REACH);
    }

    public static Target within(float partialTick, double reach) {
        Minecraft mc = Minecraft.getInstance();
        Entity cam = mc.getCameraEntity();
        if (cam == null || mc.level == null) {
            return null;
        }
        ClientState s = ClientState.get();
        Vec3 eye = eye(partialTick);
        Vec3 dir = dir(partialTick);
        if (s.fullCubeHitbox) {
            Target t = voxelWalk(mc.level, eye, dir, s.solidFluids, reach);
            if (t != null) {
                return t;
            }
        } else {
            HitResult hr = CameraControl.active() || Pointer.inEditor()
                    ? mc.level.clip(new net.minecraft.world.level.ClipContext(eye, eye.add(dir.scale(reach)),
                            net.minecraft.world.level.ClipContext.Block.OUTLINE,
                            s.solidFluids ? net.minecraft.world.level.ClipContext.Fluid.ANY : net.minecraft.world.level.ClipContext.Fluid.NONE, cam))
                    : cam.pick(reach, partialTick, s.solidFluids);
            if (hr instanceof BlockHitResult bhr && hr.getType() == HitResult.Type.BLOCK) {
                net.minecraft.core.BlockPos p = bhr.getBlockPos();
                net.minecraft.core.BlockPos q = p.relative(bhr.getDirection());
                return new Target(new BlockPos(p.getX(), p.getY(), p.getZ()), new BlockPos(q.getX(), q.getY(), q.getZ()),
                        bhr.getLocation(), false);
            }
        }
        Vec3 v = eye.add(dir.scale(ANGEL_DISTANCE));
        BlockPos a = new BlockPos((int) Math.floor(v.x), (int) Math.floor(v.y), (int) Math.floor(v.z));
        return new Target(a, a, v, true);
    }

    /** Ray origin: the editor camera when active, otherwise the camera entity's eyes. */
    public static Vec3 eye(float partialTick) {
        if (CameraControl.active()) {
            return CameraControl.eye(partialTick).add(Pointer.orthoOffset());
        }
        Entity cam = Minecraft.getInstance().getCameraEntity();
        return cam == null ? Vec3.ZERO : cam.getEyePosition(partialTick).add(Pointer.orthoOffset());
    }

    public static Vec3 dir(float partialTick) {
        Vec3 cursor = Pointer.ray();
        if (cursor != null) {
            return cursor;
        }
        Entity cam = Minecraft.getInstance().getCameraEntity();
        return cam == null ? new Vec3(0, 0, 1) : cam.getViewVector(partialTick);
    }

    /** Amanatides–Woo grid traversal. */
    private static Target voxelWalk(Level level, Vec3 from, Vec3 dir, boolean fluids, double reach) {
        int x = (int) Math.floor(from.x), y = (int) Math.floor(from.y), z = (int) Math.floor(from.z);
        int sx = dir.x > 0 ? 1 : -1, sy = dir.y > 0 ? 1 : -1, sz = dir.z > 0 ? 1 : -1;
        double tdx = dir.x == 0 ? Double.MAX_VALUE : Math.abs(1 / dir.x);
        double tdy = dir.y == 0 ? Double.MAX_VALUE : Math.abs(1 / dir.y);
        double tdz = dir.z == 0 ? Double.MAX_VALUE : Math.abs(1 / dir.z);
        double tmx = dir.x == 0 ? Double.MAX_VALUE : ((sx > 0 ? x + 1 - from.x : from.x - x) * tdx);
        double tmy = dir.y == 0 ? Double.MAX_VALUE : ((sy > 0 ? y + 1 - from.y : from.y - y) * tdy);
        double tmz = dir.z == 0 ? Double.MAX_VALUE : ((sz > 0 ? z + 1 - from.z : from.z - z) * tdz);
        int px = x, py = y, pz = z;
        double t = 0;
        while (t <= reach) {
            if (tmx < tmy && tmx < tmz) {
                x += sx;
                t = tmx;
                tmx += tdx;
            } else if (tmy < tmz) {
                y += sy;
                t = tmy;
                tmy += tdy;
            } else {
                z += sz;
                t = tmz;
                tmz += tdz;
            }
            if (y < level.getMinY() || y > level.getMaxY()) {
                if ((sy > 0 && y > level.getMaxY()) || (sy < 0 && y < level.getMinY())) {
                    return null;
                }
            } else {
                BlockState st = level.getBlockState(new net.minecraft.core.BlockPos(x, y, z));
                boolean solid = !st.isAir() && (!st.liquid() || fluids);
                if (solid) {
                    return new Target(new BlockPos(x, y, z), new BlockPos(px, py, pz), from.add(dir.scale(t)), false);
                }
            }
            px = x;
            py = y;
            pz = z;
        }
        return null;
    }
}
