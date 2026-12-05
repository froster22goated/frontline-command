package com.frontline;

import net.neoforged.neoforge.common.ModConfigSpec;

/** config/frontline-common.toml */
public final class FrontlineConfig {
    public static final ModConfigSpec SPEC;
    private static final ModConfigSpec.IntValue BATTLE_VIEW_RANGE;
    private static final ModConfigSpec.BooleanValue KEEP_BATTLES_LOADED;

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
        SPEC = b.build();
    }

    private FrontlineConfig() {}

    public static int battleViewRange() {
        return SPEC.isLoaded() ? BATTLE_VIEW_RANGE.get() : BATTLE_VIEW_RANGE.getDefault();
    }

    public static boolean keepBattlesLoaded() {
        return SPEC.isLoaded() ? KEEP_BATTLES_LOADED.get() : KEEP_BATTLES_LOADED.getDefault();
    }
}
