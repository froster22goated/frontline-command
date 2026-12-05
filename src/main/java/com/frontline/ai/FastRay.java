package com.frontline.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Line-of-sight test that does what {@code Level.clip(COLLIDER, Fluid.NONE)} does for "is anything in the way", several
 * times faster: a voxel walk that reads block states straight from the chunk sections (one chunk lookup per chunk
 * crossed instead of one per block), skips empty sections and air without touching shapes, and stops at the first hit.
 * Unloaded chunks count as clear. Server thread only.
 */
public final class FastRay {
    private FastRay() {}

    public static boolean blocked(Level level, Vec3 from, Vec3 to) {
        if (!(level instanceof ServerLevel sl)) {
            return level.clip(new net.minecraft.world.level.ClipContext(from, to, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, CollisionContext.empty())).getType() != net.minecraft.world.phys.HitResult.Type.MISS;
        }
        if (from.equals(to)) return false;
        // same nudge as BlockGetter.traverseBlocks, so a ray starting exactly on a block face behaves the same
        double x0 = Mth.lerp(-1.0E-7, from.x, to.x), y0 = Mth.lerp(-1.0E-7, from.y, to.y), z0 = Mth.lerp(-1.0E-7, from.z, to.z);
        double x1 = Mth.lerp(-1.0E-7, to.x, from.x), y1 = Mth.lerp(-1.0E-7, to.y, from.y), z1 = Mth.lerp(-1.0E-7, to.z, from.z);
        int x = Mth.floor(x0), y = Mth.floor(y0), z = Mth.floor(z0);
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        int sx = Mth.sign(dx), sy = Mth.sign(dy), sz = Mth.sign(dz);
        double tdx = sx == 0 ? Double.MAX_VALUE : sx / dx;
        double tdy = sy == 0 ? Double.MAX_VALUE : sy / dy;
        double tdz = sz == 0 ? Double.MAX_VALUE : sz / dz;
        double tx = tdx * (sx > 0 ? 1.0 - Mth.frac(x0) : Mth.frac(x0));
        double ty = tdy * (sy > 0 ? 1.0 - Mth.frac(y0) : Mth.frac(y0));
        double tz = tdz * (sz > 0 ? 1.0 - Mth.frac(z0) : Mth.frac(z0));
        int minY = sl.getMinBuildHeight(), maxY = sl.getMaxBuildHeight();
        int cx = Integer.MIN_VALUE, cz = Integer.MIN_VALUE;
        LevelChunk chunk = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int guard = 2048;
        while (guard-- > 0) {
            if (y >= minY && y < maxY) {
                if ((x >> 4) != cx || (z >> 4) != cz) {
                    cx = x >> 4;
                    cz = z >> 4;
                    chunk = sl.getChunkSource().getChunkNow(cx, cz);
                }
                if (chunk != null) {
                    LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
                    if (!section.hasOnlyAir()) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        if (!state.isAir()) {
                            pos.set(x, y, z);
                            VoxelShape shape = state.getCollisionShape(sl, pos);
                            if (shape == Shapes.block()) return true;
                            if (!shape.isEmpty() && shape.clip(from, to, pos) != null) return true;
                        }
                    }
                }
            }
            if (tx > 1 && ty > 1 && tz > 1) return false;
            if (tx < ty) {
                if (tx < tz) {
                    x += sx;
                    tx += tdx;
                } else {
                    z += sz;
                    tz += tdz;
                }
            } else if (ty < tz) {
                y += sy;
                ty += tdy;
            } else {
                z += sz;
                tz += tdz;
            }
        }
        return false;
    }
}
