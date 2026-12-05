package com.frontline.client;

import com.frontline.Frontline;
import com.frontline.compat.Mods;
import com.frontline.entity.SoldierEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.PlayerModel;

/**
 * Soldiers holding a TACZ gun get the same third-person animations as players (idle, walk, run, crouch, ride, aim,
 * fire, reload) when Player Animator is installed. TACZ only plays them on players, so {@link TaczSoldierAnim} runs its
 * own copy of TACZ's animation layers per soldier. Without Player Animator soldiers keep TACZ's plain gun-hold pose.
 * This class has no TACZ / Player Animator imports, so it loads without them.
 */
public final class SoldierAnimations {
    private static boolean enabled = Mods.TACZ && Mods.PLAYER_ANIMATOR;

    private SoldierAnimations() {}

    /** Called once per frame before the soldier is rendered. */
    public static void beginRender(SoldierEntity e, float partialTick) {
        if (!enabled) return;
        try {
            TaczSoldierAnim.beginRender(e, partialTick);
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** At the end of SoldierModel#setupAnim: puts the animation's pose on the model parts. */
    public static void afterSetupAnim(PlayerModel<SoldierEntity> model, SoldierEntity e) {
        if (!enabled) return;
        try {
            TaczSoldierAnim.afterSetupAnim(model, e);
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** At the end of SoldierRenderer#setupRotations: the animation's whole-body move / turn. */
    public static void bodyTransform(SoldierEntity e, PoseStack pose, float partialTick) {
        if (!enabled) return;
        try {
            TaczSoldierAnim.bodyTransform(e, pose, partialTick);
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Every client tick. */
    public static void tick() {
        if (!enabled) return;
        try {
            TaczSoldierAnim.tick();
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** For tests and debugging: the animations a soldier is playing. */
    /** Dev only: log one soldier's pose every frame (-1 = off). */
    public static void trace(int entityId) {
        if (enabled) TaczSoldierAnim.traceId = entityId;
    }

    public static String describe(SoldierEntity e) {
        if (!enabled) return "disabled";
        try {
            return TaczSoldierAnim.describe(e);
        } catch (Throwable t) {
            return "error " + t;
        }
    }

    private static void fail(Throwable t) {
        enabled = false;
        Frontline.LOG.error("Soldier gun animations disabled (TACZ / Player Animator API mismatch)", t);
    }
}
