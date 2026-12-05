package com.frontline.ai;

import com.frontline.FrontlineConfig;
import net.minecraft.world.level.Level;

/**
 * Per-tick budgets for the AI's expensive calls, so a big battle spreads the work over several ticks instead of
 * freezing the server. A soldier that finds the budget spent keeps its current path or what it saw last time and tries
 * again next tick.
 */
public final class AiBudget {
    private static long tick = Long.MIN_VALUE;
    private static int paths;
    private static int rays;

    private AiBudget() {}

    private static void roll(Level level) {
        long now = level.getGameTime();
        if (now != tick) {
            tick = now;
            paths = 0;
            rays = 0;
        }
    }

    /** A path search (A*, up to a couple of thousand nodes). */
    public static boolean tryPath(Level level) {
        roll(level);
        if (paths >= FrontlineConfig.pathsPerTick()) return false;
        paths++;
        return true;
    }

    /** A line-of-sight ray for spotting. */
    public static boolean tryRay(Level level) {
        roll(level);
        if (rays >= FrontlineConfig.sightRaysPerTick()) return false;
        rays++;
        return true;
    }
}
