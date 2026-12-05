package com.frontline.client;

import com.frontline.entity.SoldierEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.compat.playeranimator.animation.AnimationManager;
import com.tacz.guns.compat.playeranimator.animation.PlayerAnimatorAssetManager;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.layered.AnimationStack;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.core.data.KeyframeAnimation;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.impl.IMutableModel;
import dev.kosmx.playerAnim.impl.animation.AnimationApplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Per-soldier copy of TACZ's Player Animator setup (com.tacz.guns.compat.playeranimator): the same layers and
 * priorities (lower body 93, upper-body loop 94, upper-body one-shot 95), the same animation choice
 * (AnimationManager#playLowerAnimation / playLoopUpperAnimation) and the same yaw / pitch adjustment as TACZ's
 * rotation layer (AdjustmentYRotModifier), applied directly (see turnYaw) and smoothed (see smoothFacing, smoothPart).
 * Fire and reload come from the synced soldier / TACZ data instead of TACZ's client events,
 * which only fire for the local player. Only loaded when TACZ and Player Animator are both installed.
 */
final class TaczSoldierAnim {
    private static final int FADE = 10;
    /** Moving: starts above 0.08 walk speed, stops below 0.02 (TACZ uses one 0.05 threshold, which flickers for mobs). */
    private static final float MOVE_START = 0.08f, MOVE_STOP = 0.02f;
    /** A different animation must be wanted this many ticks in a row before it replaces the current one. */
    private static final int SWITCH_TICKS = 3;
    /** ...and the current one must have played at least this long (no 3-tick run between two walks). */
    private static final int MIN_DWELL = 10;
    /** Smoothing time constants (seconds): facing / aim pitch, and the final limb pose. */
    private static final float FACE_TAU = 0.12f, POSE_TAU = 0.07f;
    private static final Map<SoldierEntity, State> STATES = new HashMap<>();
    private static Method getAnimations;

    /** Dev only (ClientAutoTest): log this soldier's pose every frame. */
    static int traceId = -1;

    private TaczSoldierAnim() {}

    private static final class State {
        final ModifierLayer<IAnimation> lower = new ModifierLayer<>();
        final ModifierLayer<IAnimation> loop = new ModifierLayer<>();
        final ModifierLayer<IAnimation> once = new ModifierLayer<>();
        final AnimationApplier applier;
        ResourceLocation gunId, set;
        String lowerName, loopName;
        boolean fixedHand, lie, wasReloading, hadGun;
        int lastAmmo = -1;
        long lastCooldown;
        float partialTick;
        long lastSeen;
        float lastBodyRotY;
        float[] lastBody;
        boolean moving;
        String pendingLower, pendingUpper;
        int lowerWait, upperWait, lowerAge, upperAge;
        // smoothing (per frame, real time)
        long lastFrame;
        boolean smoothInit;
        float smoothYaw, smoothPitch, poseAlpha;
        final float[] pose = new float[6 * 6];

        State(SoldierEntity e) {
            AnimationStack stack = new AnimationStack();
            stack.addAnimLayer(93, lower);
            stack.addAnimLayer(94, loop);
            stack.addAnimLayer(95, once);
            applier = new AnimationApplier(stack);
        }
    }

    static void beginRender(SoldierEntity e, float partialTick) {
        State st = STATES.get(e);
        if (st == null) {
            if (IGun.getIGunOrNull(e.getMainHandItem()) == null) return;
            st = new State(e);
            STATES.put(e, st);
            update(e, st);
        }
        st.lastSeen = e.level().getGameTime();
        st.partialTick = partialTick;
        smoothFacing(e, st, partialTick);
        st.applier.setTickDelta(partialTick);
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            STATES.clear();
            return;
        }
        if (mc.isPaused()) return;
        long now = mc.level.getGameTime();
        for (Iterator<Map.Entry<SoldierEntity, State>> it = STATES.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<SoldierEntity, State> en = it.next();
            SoldierEntity e = en.getKey();
            State st = en.getValue();
            if (e.isRemoved() || e.level() != mc.level || now - st.lastSeen > 200) {
                it.remove();
                continue;
            }
            update(e, st);
            st.applier.tick();
        }
    }

    // ---- animation choice (TACZ AnimationManager, with the soldier's synced state in place of the player's)

    private static void update(SoldierEntity e, State st) {
        ItemStack main = e.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(main);
        GunDisplayInstance display = gun == null ? null : TimelessAPI.getGunDisplay(main).orElse(null);
        if (display == null || !AnimationManager.hasPlayerAnimator3rd(display)) {
            if (st.hadGun) stopAll(st);
            st.hadGun = false;
            st.gunId = null;
            return;
        }
        ResourceLocation gunId = gun.getGunId(main);
        if (!Objects.equals(gunId, st.gunId)) {   // drawing another gun: like TACZ, fade the old animations out
            if (st.hadGun) stopAll(st);
            st.gunId = gunId;
            st.lastAmmo = -1;
        }
        st.hadGun = true;
        st.set = display.getPlayerAnimator3rd();
        st.fixedHand = display.is3rdFixedHand();

        IGunOperator op = IGunOperator.fromLivingEntity(e);
        boolean lie = e.getPose() == Pose.SWIMMING && !e.isSwimming();
        boolean crouch = e.getPose() == Pose.CROUCHING;
        float speed = e.walkAnimation.speed();
        st.moving = st.moving ? speed > MOVE_STOP : speed > MOVE_START;
        boolean moving = st.moving;
        boolean running = moving && e.isRunning();
        boolean aiming = op.getSynAimingProgress() > 0 || e.isAiming();
        st.lie = lie;

        // lower body
        String lower;
        if (lie) lower = null;
        else if (e.isPassenger()) lower = "ride_lower";
        else if (running) lower = crouch ? "crouch_walk_lower" : "run_lower";
        else if (moving) lower = crouch ? "crouch_walk_lower" : "walk_lower";
        else lower = crouch ? "crouch_lower" : "hold_lower";
        if (lower != null) {
            if (lower.equals(st.lowerName) || st.lowerName == null) st.lowerWait = 0;
            else if (lower.equals(st.pendingLower)) st.lowerWait++;
            else {
                st.pendingLower = lower;
                st.lowerWait = 1;
            }
            st.lowerAge++;
            if (st.lowerName == null || st.lowerWait == 0 || (st.lowerWait >= SWITCH_TICKS && st.lowerAge >= MIN_DWELL)) {
                if (!lower.equals(st.lowerName)) st.lowerAge = 0;
                st.lowerName = playLoop(st, st.lower, st.lowerName, lower);
            }
            else st.lowerName = playLoop(st, st.lower, st.lowerName, st.lowerName);   // keep the current one running
        }

        // upper body loop
        String upper;
        if (!aiming) {
            if (running) upper = lie ? "lie_move" : crouch ? "crouch_walk_upper" : "run_upper";
            else if (moving) upper = lie ? "lie_move" : crouch ? "crouch_walk_upper" : "walk_upper";
            else upper = lie ? "lie" : "hold_upper";
        } else {
            upper = lie ? (moving ? "lie_move" : "lie_aim") : "aim_upper";
        }
        if (upper.equals(st.loopName) || st.loopName == null) st.upperWait = 0;
        else if (upper.equals(st.pendingUpper)) st.upperWait++;
        else {
            st.pendingUpper = upper;
            st.upperWait = 1;
        }
        st.upperAge++;
        if (st.loopName == null || st.upperWait == 0 || (st.upperWait >= SWITCH_TICKS && st.upperAge >= MIN_DWELL)) {
            if (!upper.equals(st.loopName)) st.upperAge = 0;
            st.loopName = playLoop(st, st.loop, st.loopName, upper);
        }
        else st.loopName = playLoop(st, st.loop, st.loopName, st.loopName);

        // one-shot: reload, fire
        boolean reloading = op.getSynReloadState().getStateType().isReloading();
        int ammo = e.getAmmoSynced();
        long cooldown = op.getSynShootCoolDown();
        boolean fired = !reloading && ((st.lastAmmo >= 0 && ammo < st.lastAmmo) || cooldown > st.lastCooldown);
        if (reloading && !st.wasReloading) {
            anim(st.set, lie ? "lie_reload" : "reload_upper")
                    .ifPresent(a -> st.once.replaceAnimationWithFade(fade(), new KeyframeAnimationPlayer(a)));
        } else if (fired && (st.once.getAnimation() == null || !st.once.isActive())) {
            String name = aiming ? (lie ? "lie_aim_fire" : "aim_fire_upper") : (lie ? "lie_normal_fire" : "normal_fire_upper");
            anim(st.set, name).ifPresent(a -> st.once.replaceAnimationWithFade(fade(), new KeyframeAnimationPlayer(a)));
        }
        st.wasReloading = reloading;
        st.lastAmmo = ammo;
        st.lastCooldown = cooldown;
    }

    /** TACZ playLoopAnimation: keep the running animation, otherwise fade to the new one. Returns the name now playing. */
    private static String playLoop(State st, ModifierLayer<IAnimation> layer, String current, String name) {
        if (name.equals(current) && layer.getAnimation() != null && layer.isActive()) return current;
        Optional<KeyframeAnimation> a = anim(st.set, name);
        if (a.isEmpty()) return current;
        layer.replaceAnimationWithFade(fade(), new KeyframeAnimationPlayer(a.get()));
        return name;
    }

    private static void stopAll(State st) {
        for (ModifierLayer<IAnimation> layer : java.util.List.of(st.lower, st.loop, st.once)) {
            if (layer.isActive()) layer.replaceAnimationWithFade(fade(), null);
        }
        st.lowerName = st.loopName = null;
    }

    private static AbstractFadeModifier fade() {
        return AbstractFadeModifier.standardFadeIn(FADE, Ease.INOUTSINE);
    }

    @SuppressWarnings("unchecked")
    private static Optional<KeyframeAnimation> anim(ResourceLocation set, String name) {
        if (set == null) return Optional.empty();
        try {
            if (getAnimations == null) {
                Method m = PlayerAnimatorAssetManager.class.getDeclaredMethod("getAnimations", ResourceLocation.class, String.class);
                m.setAccessible(true);
                getAnimations = m;
            }
            return (Optional<KeyframeAnimation>) getAnimations.invoke(PlayerAnimatorAssetManager.get(), set, name);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * Once per frame (real time, so it is the same at any frame rate): ease the facing and aim pitch toward the head
     * yaw / pitch the server sends. A soldier's aim snaps (the AI turns its head straight onto a target and every shot
     * sets the rotation), which a player's mouse never does; eased, the body turns and the gun rises smoothly.
     * A second render of the same frame (shader shadow pass) gets dt = 0 and changes nothing.
     */
    private static void smoothFacing(SoldierEntity e, State st, float pt) {
        long now = System.nanoTime();
        float dt = st.lastFrame == 0 ? 1f : (now - st.lastFrame) / 1.0e9f;
        st.lastFrame = now;
        float headYaw = Mth.rotLerp(pt, e.yHeadRotO, e.yHeadRot);
        float pitch = Mth.wrapDegrees(Mth.lerp(pt, e.xRotO, e.getXRot()));
        if (!st.smoothInit || dt > 0.25f) {   // first frame, or not drawn for a while: start where it is
            st.smoothInit = true;
            st.smoothYaw = headYaw;
            st.smoothPitch = pitch;
            st.poseAlpha = -1;   // pose smoothing restarts too
            return;
        }
        float a = 1f - (float) Math.exp(-dt / FACE_TAU);
        st.smoothYaw = Mth.wrapDegrees(st.smoothYaw + Mth.wrapDegrees(headYaw - st.smoothYaw) * a);
        st.smoothPitch += (pitch - st.smoothPitch) * a;
        st.poseAlpha = 1f - (float) Math.exp(-dt / POSE_TAU);
    }

    /** Eases one model part toward the pose the animation computed (st.poseAlpha < 0: jump to it). */
    private static void smoothPart(State st, int i, net.minecraft.client.model.geom.ModelPart p) {
        float[] v = st.pose;
        int o = i * 6;
        float a = st.poseAlpha < 0 ? 1f : st.poseAlpha;
        p.x = ease(v, o, p.x, a, false);
        p.y = ease(v, o + 1, p.y, a, false);
        p.z = ease(v, o + 2, p.z, a, false);
        p.xRot = ease(v, o + 3, p.xRot, a, true);
        p.yRot = ease(v, o + 4, p.yRot, a, true);
        p.zRot = ease(v, o + 5, p.zRot, a, true);
    }

    /**
     * v[k] eased toward target by a. Player Animator now and then returns NaN (seen at partial tick 0 while a
     * one-shot animation starts); that frame keeps the last good value instead of drawing the limb nowhere.
     */
    private static float ease(float[] v, int k, float target, float a, boolean angle) {
        if (!Float.isFinite(target)) return Float.isFinite(v[k]) ? v[k] : 0f;
        if (!Float.isFinite(v[k]) || a >= 1f) return v[k] = target;
        float d = target - v[k];
        if (angle) d = Mth.wrapDegrees(d * Mth.RAD_TO_DEG) * Mth.DEG_TO_RAD;
        return v[k] += d * a;
    }

    /*
     * TACZ's AdjustmentYRotModifier (turn the whole body toward the head, add the pitch to head and arms), applied here
     * directly instead of as a Player Animator AdjustmentModifier layer: that layer scales the adjustment by a fade
     * tied to TACZ's "empty" placeholder animation, which changes every tick (and is 0/0 = NaN at its first frame).
     * Players barely notice because their body follows the head; a soldier's head is often 30-75 degrees off its body,
     * so the upper body pumped back and forth every tick.
     */

    /** Degrees to turn the model from its body yaw toward the (smoothed) head yaw, clamped like TACZ. */
    private static float turnYaw(SoldierEntity e, State st) {
        if (e.isPassenger()) return 0f;
        float pt = st.partialTick;
        float bodyYaw = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot);
        float headYaw = st.smoothInit ? st.smoothYaw : Mth.rotLerp(pt, e.yHeadRotO, e.yHeadRot);
        return Mth.clamp(Mth.wrapDegrees(headYaw - bodyYaw), -85f, 85f);
    }

    private static float pitchRad(SoldierEntity e, State st) {
        float pitch = st.smoothInit ? st.smoothPitch : Mth.wrapDegrees(Mth.lerp(st.partialTick, e.xRotO, e.getXRot()));
        return pitch * Mth.DEG_TO_RAD;
    }

    private static void trace(PlayerModel<SoldierEntity> m, SoldierEntity e, State st) {
        float pt = st.partialTick;
        com.frontline.Frontline.LOG.info(String.format(java.util.Locale.ROOT,
                "[animtrace] ms=%d gt=%d pt=%.3f body=%.1f hy=%.1f pitch=%.1f bodyRotY=%.3f rArm=%.3f/%.3f/%.3f lArm=%.3f/%.3f hd=%.3f/%.3f torso=%.3f lower=%s upper=%s once=%s aim=%s run=%s walk=%.2f",
                System.nanoTime() / 1_000_000, e.level().getGameTime(), pt, Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot), Mth.rotLerp(pt, e.yHeadRotO, e.yHeadRot),
                Mth.lerp(pt, e.xRotO, e.getXRot()), st.lastBodyRotY, m.rightArm.xRot, m.rightArm.yRot, m.rightArm.zRot, m.leftArm.xRot, m.leftArm.yRot,
                m.head.xRot, m.head.yRot, m.body.yRot, st.lowerName, st.loopName, st.once.getAnimation() != null && st.once.isActive(), e.isAiming(), e.isRunning(), e.walkAnimation.speed()));
    }

    static String describe(SoldierEntity e) {
        State st = STATES.get(e);
        if (st == null) return "none";
        return "active=" + st.applier.isActive() + " set=" + st.set + " lower=" + st.lowerName + " upper=" + st.loopName
                + " once=" + (st.once.getAnimation() != null && st.once.isActive()) + " walk=" + String.format("%.2f", e.walkAnimation.speed())
                + " running=" + e.isRunning() + " aiming=" + e.isAiming();
    }

    // ---- rendering (Player Animator's PlayerModelMixin#setEmote and PlayerRendererMixin#applyBodyTransforms)

    static void afterSetupAnim(PlayerModel<SoldierEntity> model, SoldierEntity e) {
        State st = STATES.get(e);
        if (st == null || !st.applier.isActive()) return;
        AnimationApplier a = st.applier;
        ((IMutableModel) model).getEmoteSupplier().set(a);
        a.updatePart("head", model.head);
        a.updatePart("leftArm", model.leftArm);
        a.updatePart("rightArm", model.rightArm);
        a.updatePart("leftLeg", model.leftLeg);
        a.updatePart("rightLeg", model.rightLeg);
        a.updatePart("torso", model.body);
        float pitch = pitchRad(e, st);   // head and (unless the gun fixes the hands) arms follow the aim pitch
        model.head.xRot += pitch;
        if (!st.fixedHand) {
            model.leftArm.xRot += pitch;
            model.rightArm.xRot += pitch;
        }
        // ease every limb toward its animated pose: no single-frame pops on animation switches or aim snaps
        smoothPart(st, 0, model.head);
        smoothPart(st, 1, model.leftArm);
        smoothPart(st, 2, model.rightArm);
        smoothPart(st, 3, model.leftLeg);
        smoothPart(st, 4, model.rightLeg);
        smoothPart(st, 5, model.body);
        if (st.poseAlpha < 0) st.poseAlpha = 0;   // initialised; the next frame smooths
        model.hat.copyFrom(model.head);
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightSleeve.copyFrom(model.rightArm);
        model.leftPants.copyFrom(model.leftLeg);
        model.rightPants.copyFrom(model.rightLeg);
        model.jacket.copyFrom(model.body);
        if (e.getId() == traceId) trace(model, e, st);
    }

    static void bodyTransform(SoldierEntity e, PoseStack pose, float partialTick) {
        State st = STATES.get(e);
        if (st == null || !st.applier.isActive()) return;
        AnimationApplier a = st.applier;
        Vec3f scale = a.get3DTransform("body", TransformType.SCALE, new Vec3f(1, 1, 1));
        Vec3f pos = a.get3DTransform("body", TransformType.POSITION, Vec3f.ZERO);
        Vec3f rot = a.get3DTransform("body", TransformType.ROTATION, Vec3f.ZERO);
        float[] b = {scale.getX(), scale.getY(), scale.getZ(), pos.getX(), pos.getY(), pos.getZ(), rot.getX(), rot.getY(), rot.getZ()};
        for (float f : b) {
            if (!Float.isFinite(f)) {   // a NaN frame (see ease): reuse the last good transform
                b = st.lastBody;
                break;
            }
        }
        if (b == null) return;
        st.lastBody = b;
        float turn = -turnYaw(e, st) * Mth.DEG_TO_RAD;   // lying: the turn is about Z, like TACZ
        float rotY = b[7] + (st.lie ? 0f : turn), rotZ = b[8] + (st.lie ? turn : 0f);
        st.lastBodyRotY = rotY;
        pose.scale(b[0], b[1], b[2]);
        pose.translate(b[3], b[4] + 0.7f, b[5]);
        pose.mulPose(Axis.ZP.rotation(rotZ));
        pose.mulPose(Axis.YP.rotation(rotY));
        pose.mulPose(Axis.XP.rotation(b[6]));
        pose.translate(0, -0.7f, 0);
    }
}
