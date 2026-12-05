package com.frontline.command;

import net.minecraft.server.MinecraftServer;

/**
 * Pause / play / speed for the whole battle. Pause uses the vanilla tick manager freeze (the same thing as
 * {@code /tick freeze}): every non-player entity, projectile and vehicle stops, while the commander camera
 * keeps flying because it is purely client-side.
 */
public final class BattleState {
    private static boolean aiPaused;

    private BattleState() {}

    public static boolean isAiPaused() {
        return aiPaused;
    }

    public static void setPaused(MinecraftServer server, boolean paused) {
        server.tickRateManager().setFrozen(paused);
        aiPaused = false; // the freeze already stops entity ticking
    }

    public static boolean isPaused(MinecraftServer server) {
        return server.tickRateManager().isFrozen();
    }

    public static void setSpeed(MinecraftServer server, float ticksPerSecond) {
        server.tickRateManager().setTickRate(Math.max(1f, Math.min(100f, ticksPerSecond)));
    }

    /** Freeze only Frontline AI (units stand still) without freezing the world. */
    public static void setAiOnlyPause(boolean paused) {
        aiPaused = paused;
    }
}
