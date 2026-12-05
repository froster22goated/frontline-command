package com.frontline;

import net.neoforged.neoforge.common.ModConfigSpec;

/** config/frontline-common.toml */
public final class FrontlineConfig {
    public static final ModConfigSpec SPEC;
    private static final ModConfigSpec.IntValue BATTLE_VIEW_RANGE;
    private static final ModConfigSpec.BooleanValue KEEP_BATTLES_LOADED;
    private static final ModConfigSpec.IntValue PATHS_PER_TICK;
    private static final ModConfigSpec.IntValue SIGHT_RAYS_PER_TICK;
    private static final ModConfigSpec.BooleanValue SIM_ENABLED;
    private static final ModConfigSpec.IntValue DETAIL_RANGE;
    private static final ModConfigSpec.IntValue MAX_DETAILED;
    private static final ModConfigSpec.IntValue SWAPS_PER_TICK;
    private static final ModConfigSpec.IntValue SOLDIER_LOD;
    private static final ModConfigSpec.IntValue VEHICLE_LOD;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("battle");
        BATTLE_VIEW_RANGE = b.comment(
                        "How far away (blocks) soldiers and Superb Warfare vehicles stay visible and keep updating, instead of",
                        "vanishing at the vanilla entity distance (about 64 blocks for a soldier) or your render distance.",
                        "0 = vanilla behaviour. Large values cost network and render time in big battles.")
                .defineInRange("battleViewRange", 1024, 0, 4096);
        KEEP_BATTLES_LOADED = b.comment(
                        "Keep the chunks that soldiers and vehicles are in loaded and ticking while a player is within",
                        "battleViewRange, so distant units keep moving and fighting instead of freezing outside the simulation distance.")
                .define("keepBattlesLoaded", true);
        b.pop();

        b.push("performance");
        PATHS_PER_TICK = b.comment(
                        "Path searches the AI may start per server tick (all soldiers and vehicles together). Units over the",
                        "budget keep their current path and try again next tick. Lower = smoother server in huge battles.")
                .defineInRange("pathsPerTick", 40, 1, 1000);
        SIGHT_RAYS_PER_TICK = b.comment(
                        "Line-of-sight checks the AI may do per server tick for spotting enemies. Over the budget a soldier keeps",
                        "what it saw last time for a moment.")
                .defineInRange("sightRaysPerTick", 3000, 50, 100000);
        b.pop();

        b.push("mass_battle");
        SIM_ENABLED = b.comment(
                        "Mass battle simulation. Units far from every player are stored as lightweight records and fought out with",
                        "a fast abstract combat model; they become real soldiers and vehicles again as a player (or the commander",
                        "camera) comes near. This is what lets tens of thousands of units fight at once. Distant units are drawn",
                        "as simple shapes. false = every unit is always a full entity.")
                .define("enabled", true);
        DETAIL_RANGE = b.comment(
                        "Units within this many blocks of a player are full entities with the complete AI.",
                        "Units more than 48 blocks further out become lightweight records.")
                .defineInRange("detailRange", 128, 32, 1024);
        MAX_DETAILED = b.comment(
                        "At most this many units (soldiers + vehicles) are full entities at once; the nearest ones to players",
                        "win. Keeps the server fast however big the army is.")
                .defineInRange("maxDetailedUnits", 400, 10, 10000);
        SWAPS_PER_TICK = b.comment(
                        "Units turned from records into entities (or back) per tick, nearest first. Spreads the cost of a big",
                        "army coming into view over a few seconds.")
                .defineInRange("swapsPerTick", 12, 1, 500);
        b.pop();

        b.push("rendering");
        SOLDIER_LOD = b.comment(
                        "Soldiers further than this many blocks from the camera are drawn as simple team-coloured shapes instead",
                        "of their full models (much faster with hundreds on screen). 0 = always full models.")
                .defineInRange("soldierDetailDistance", 96, 0, 4096);
        VEHICLE_LOD = b.comment(
                        "Same for Superb Warfare vehicles (their models are the most expensive thing to draw in a big battle).")
                .defineInRange("vehicleDetailDistance", 160, 0, 4096);
        b.pop();
        SPEC = b.build();
    }

    private FrontlineConfig() {}

    public static int battleViewRange() {
        return SPEC.isLoaded() ? BATTLE_VIEW_RANGE.get() : BATTLE_VIEW_RANGE.getDefault();
    }

    public static boolean keepBattlesLoaded() {
        return SPEC.isLoaded() ? KEEP_BATTLES_LOADED.get() : KEEP_BATTLES_LOADED.getDefault();
    }

    public static int pathsPerTick() {
        return SPEC.isLoaded() ? PATHS_PER_TICK.get() : PATHS_PER_TICK.getDefault();
    }

    public static int sightRaysPerTick() {
        return SPEC.isLoaded() ? SIGHT_RAYS_PER_TICK.get() : SIGHT_RAYS_PER_TICK.getDefault();
    }

    public static boolean simEnabled() {
        return SPEC.isLoaded() ? SIM_ENABLED.get() : SIM_ENABLED.getDefault();
    }

    public static int detailRange() {
        return SPEC.isLoaded() ? DETAIL_RANGE.get() : DETAIL_RANGE.getDefault();
    }

    public static int maxDetailed() {
        return SPEC.isLoaded() ? MAX_DETAILED.get() : MAX_DETAILED.getDefault();
    }

    public static int swapsPerTick() {
        return SPEC.isLoaded() ? SWAPS_PER_TICK.get() : SWAPS_PER_TICK.getDefault();
    }

    public static int soldierDetailDistance() {
        return SPEC.isLoaded() ? SOLDIER_LOD.get() : SOLDIER_LOD.getDefault();
    }

    public static int vehicleDetailDistance() {
        return SPEC.isLoaded() ? VEHICLE_LOD.get() : VEHICLE_LOD.getDefault();
    }
}
