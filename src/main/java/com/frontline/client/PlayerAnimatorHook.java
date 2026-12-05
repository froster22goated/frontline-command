package com.frontline.client;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;

import java.lang.reflect.Method;

/**
 * Player Animator (KosmX, mod id {@code playeranimator}) hooks PlayerRenderer#renderHand: right before setupAnim it calls
 * {@code IPlayerModel#playerAnimator_prepForFirstPersonRender()} (unless the running animation wants first-person mode),
 * which tells the next setupAnim to skip the third-person animation and resets the bends. SleeveRenderer cancels renderHand
 * and does its own setup, so it has to make the same call. Reflection only: Player Animator is optional.
 */
final class PlayerAnimatorHook {
    private static boolean looked;
    private static Method prep, getAnimation, getFirstPersonMode, isEnabled;

    private PlayerAnimatorHook() {}

    static void prepForFirstPerson(PlayerModel<AbstractClientPlayer> model, AbstractClientPlayer player) {
        if (!looked) {
            looked = true;
            try {
                prep = model.getClass().getMethod("playerAnimator_prepForFirstPersonRender");
                getAnimation = player.getClass().getMethod("playerAnimator_getAnimation");
                getFirstPersonMode = getAnimation.getReturnType().getMethod("getFirstPersonMode");
                isEnabled = getFirstPersonMode.getReturnType().getMethod("isEnabled");
            } catch (Throwable notInstalled) {
                prep = null;
            }
        }
        if (prep == null) return;
        try {
            Object animation = getAnimation.invoke(player);
            if (animation != null && (boolean) isEnabled.invoke(getFirstPersonMode.invoke(animation))) return;
            prep.invoke(model);
        } catch (Throwable t) {
            prep = null;
            com.frontline.Frontline.LOG.warn("Player Animator first-person hook failed, disabled", t);
        }
    }
}
