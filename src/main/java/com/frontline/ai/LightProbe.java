package com.frontline.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Light level at a position, read straight from the light engine's stored section data.
 *
 * <p>Not through {@code Level.getMaxLocalRawBrightness}: Superb Warfare hooks that call ({@code LightEngine.getLightValue})
 * to add its dynamic lights from a map that the client thread writes to. In single player the server thread reading
 * it at the same moment crashes the game (ArrayIndexOutOfBoundsException in LightPositionRegistry), which large
 * battles with lots of muzzle flashes did within a minute.
 */
public final class LightProbe {
    private LightProbe() {}

    /** 0..15 like getMaxLocalRawBrightness: the larger of block light and sky light minus the current sky darkening. */
    public static int brightness(ServerLevel level, BlockPos pos) {
        var engine = level.getLightEngine();
        SectionPos sp = SectionPos.of(pos);
        int lx = pos.getX() & 15, ly = pos.getY() & 15, lz = pos.getZ() & 15;
        int block = 0;
        DataLayer bl = engine.getLayerListener(LightLayer.BLOCK).getDataLayerData(sp);
        if (bl != null) block = bl.get(lx, ly, lz);
        int sky;
        if (!level.dimensionType().hasSkyLight()) {
            sky = 0;
        } else {
            DataLayer sl = engine.getLayerListener(LightLayer.SKY).getDataLayerData(sp);
            if (sl != null) {
                sky = sl.get(lx, ly, lz);
            } else {
                // no stored section (above the terrain, or not lit yet): open sky if nothing is above
                LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                sky = chunk == null || pos.getY() >= chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, lx, lz) ? 15 : 0;
            }
            sky = Math.max(0, sky - level.getSkyDarken());
        }
        return Math.max(block, sky);
    }
}
