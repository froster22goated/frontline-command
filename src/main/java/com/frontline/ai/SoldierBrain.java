package com.frontline.ai;

import com.frontline.command.Order;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.GrenadeEntity;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.Teams;
import com.frontline.entity.UnitEnums.FireDiscipline;
import com.frontline.entity.UnitEnums.Mode;
import com.frontline.entity.UnitEnums.State;
import com.frontline.weapon.WeaponHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The infantry AI. One instance per soldier, ticked from {@link SoldierEntity#customServerAiStep()}.
 *
 * <p>Every soldier has a "smartness" s in 0..1 that scales almost every decision:
 * reaction time, aim error, target leading, burst discipline, cover use, peeking, flanking, grenades,
 * suppressive fire, call-outs to allies, tactical reloads and bandaging.
 *
 * <p>Senses: sight (field of view, distance, light level, stance and movement of the target), hearing
 * (gunshots, explosions, impacts, footsteps) and light (flashlights, lasers, muzzle flashes in the dark).
 */
public final class SoldierBrain {
    private final SoldierEntity s;
    private final Map<UUID, Contact> contacts = new HashMap<>();
    @Nullable private Contact primary;
    private State state = State.IDLE;
    private int stateTicks;
    private long lastHeardCheck;

    // combat
    private int reactionDelay;
    private int burstLeft;
    private int burstPause;
    private int settleTicks;
    @Nullable private Entity settleTarget;
    private float suppression;
    private int ticksSinceHit = 1000;
    private int ticksSinceShotAt = 1000;
    private int strafeCooldown;
    private int grenadeCooldown = 100;
    private int evadeTicks;
    @Nullable private Vec3 evadeFrom;

    // cover
    @Nullable private CoverFinder.Cover cover;
    private int coverTicks;
    private int coverSearchCooldown;
    private int peekTicks;
    private int peeksLeft;
    private int coverMinHold;
    /** Full cover: where to sidestep to for a peek (null = stand up in place, for half cover). */
    @Nullable private BlockPos peekSpot;
    /** Full cover with no spot to shoot from: tried and failed to find one. */
    private boolean noPeekSpot;

    // movement
    @Nullable private Vec3 investigatePos;
    private int investigateTicks;
    @Nullable private Vec3 flankPos;
    @Nullable private Vec3 patrolTarget;
    private int patrolWait;
    private int repath;
    private int healTicks;
    private Vec3 lastPos = Vec3.ZERO;
    private int stuckTicks;
    @Nullable private Vec3 moveGoal;
    /** A short sidestep (strafe, clearing a friendly's line of fire) is under way: don't cancel its path. */
    private int sidestepTicks;
    /** Was in combat; used to re-anchor attacking units when the fight ends. */
    private boolean fought;

    public SoldierBrain(SoldierEntity s) {
        this.s = s;
    }

    // ================================================================== external hooks

    public void onOrder(@Nullable Order order) {
        repath = 0;
        flankPos = null;
        if (order != null && order.type != Order.Type.STOP) leaveCover();
        if (order != null && order.type == Order.Type.STOP) {
            s.getNavigation().stop();
            s.setAnchor(s.position());
        }
    }

    public void onModeChanged() {
        flankPos = null;
        patrolTarget = null;
    }

    public void onKnockedDown() {
        leaveCover();
        burstLeft = 0;
    }

    public void onHurt(DamageSource source, float amount) {
        ticksSinceHit = 0;
        float ratio = amount / Math.max(1f, s.getMaxHealth());
        suppression = Math.min(1f, suppression + 0.25f + ratio * 1.5f);
        Entity attacker = source.getEntity();
        if (attacker != null && attacker != s && Teams.isHostile(s, attacker)) {
            Contact c = contacts.computeIfAbsent(attacker.getUUID(), k -> new Contact(attacker));
            c.awareness = Math.max(c.awareness, 1f);
            c.lastShotAtUsTick = s.level().getGameTime();
            c.lastKnownPos = estimate(attacker.position(), 0.5);
            if (primary == null || !primary.visible) primary = c;
            callout(c);
        }
        reactionDelay = Math.min(reactionDelay, 4);
    }

    /** An ally told us about an enemy. */
    public void shareContact(Entity enemy, Vec3 pos) {
        if (!Teams.isHostile(s, enemy)) return;
        Contact c = contacts.computeIfAbsent(enemy.getUUID(), k -> new Contact(enemy));
        if (!c.visible) c.lastKnownPos = pos;
        c.awareness = Math.max(c.awareness, 1f);
        c.lastHeardTick = s.level().getGameTime();
    }

    public Map<UUID, Contact> contacts() {
        return contacts;
    }

    @Nullable
    public Contact primary() {
        return primary;
    }

    public float suppression() {
        return suppression;
    }

    // ================================================================== main tick

    public void tick() {
        if (!(s.level() instanceof ServerLevel level)) return;
        float smart = s.smart();
        stateTicks++;
        ticksSinceHit++;
        ticksSinceShotAt++;
        if (grenadeCooldown > 0) grenadeCooldown--;
        if (strafeCooldown > 0) strafeCooldown--;
        if (coverSearchCooldown > 0) coverSearchCooldown--;
        // suppression decays faster in cover and for brave soldiers
        float decay = 0.004f + 0.006f * (s.loadout().courage / 100f) + (state == State.COVER ? 0.006f : 0f);
        suppression = Math.max(0, suppression - decay);
        s.setSuppressionSynced(suppression);

        // staggered heavy work
        if ((s.tickCount + s.getId()) % 4 == 0) perceive(level, smart);
        if ((s.tickCount + s.getId()) % 3 == 0) hear(level, smart);

        // vehicle crew have their own logic
        if (s.getVehicle() != null) {
            crewTick(level, smart);
            return;
        }

        // grenade nearby -> run
        if (evadeTicks > 0) {
            evadeTicks--;
            set(State.RETREAT);
            if (evadeFrom != null && (s.getNavigation().isDone() || stateTicks % 10 == 0)) {
                Vec3 away = s.position().subtract(evadeFrom).normalize().scale(7);
                moveTo(s.position().add(away), 1.5);
            }
            return;
        }

        WeaponHandler w = s.weapon();
        handleReload(w, smart);

        Order order = s.getOrder();
        if (order != null && handleOrder(order, w, smart)) return;

        if (handleHealing(smart)) return;

        // State.COVER without a cover spot (hiding from armour) must not re-run the cover search every tick
        if ((state == State.COVER && cover != null) || needsCover(w, smart)) {
            if (coverTick(w, smart)) return;
        }

        if (s.getMode() == Mode.RETREAT || shouldBreak(smart)) {
            retreatTick(w, smart);
            return;
        }

        if (primary != null && primary.detected()) {
            fought = true;
            combatTick(w, smart);
            return;
        }

        s.setAimingSynced(false);
        w.setAiming(s, false);
        w.releaseTrigger(s);
        sidestepTicks = 0;
        if (fought) {
            // fight over: attacking units hold the ground they took instead of walking back to where they spawned
            fought = false;
            if (s.getMode() == Mode.ATTACK || s.getMode() == Mode.FLANK) s.setAnchor(s.position());
        }
        if (investigatePos != null && s.getMode() != Mode.HOLD && s.getMode() != Mode.AMBUSH) {
            investigateTick(smart);
            return;
        }
        idleTick(smart);
    }

    // ================================================================== perception

    private void perceive(ServerLevel level, float smart) {
        long now = level.getGameTime();
        double range = Math.min(s.loadout().viewRange, 256);
        // aircrew look down on the battlefield from far away
        Entity ride = s.getVehicle();
        boolean aircrew = ride != null && isVehicleEntity(ride)
                && (SuperbCompat.kind(ride) == SuperbCompat.Kind.HELICOPTER || SuperbCompat.kind(ride) == SuperbCompat.Kind.JET);
        if (aircrew) range = Math.max(range, 192);
        double vRange = aircrew ? range : Math.min(range, 64);
        // the nearest few enemies only (crew inside a vehicle are left out: the vehicle itself is the contact)
        List<UnitIndex.Hit> seen = UnitIndex.of(level).nearest(s.getX(), s.getY(), s.getZ(), range + 1, vRange + 1, MAX_CANDIDATES, false,
                UnitIndex.enemiesOf(s.getTeamId(), s.loadout().engageMonsters), e -> Teams.isHostile(s, e));
        if (primary != null) {
            // the current target is looked at first, so it always gets a line-of-sight check
            for (int i = 1; i < seen.size(); i++) {
                if (seen.get(i).entity() == primary.entity) {
                    seen = new ArrayList<>(seen);
                    seen.add(0, seen.remove(i));
                    break;
                }
            }
        }
        int rays = 3 + (int) (5 * smart);
        Vec3 eye = s.getEyePosition();
        Vec3 look = Vec3.directionFromRotation(0, s.getYHeadRot());
        for (UnitIndex.Hit hit : seen) {
            Entity e = hit.entity();
            Vec3 center = e.getBoundingBox().getCenter();
            Vec3 to = center.subtract(eye);
            double dist = to.length();
            if (dist > range) continue;
            double cos = to.horizontalDistance() < 1e-3 ? 1 : (to.x * look.x + to.z * look.z) / to.horizontalDistance();
            double angle = Math.toDegrees(Math.acos(Mth.clamp(cos, -1, 1)));
            // central vision 120 deg, peripheral up to 200 deg at half range, behind = only very close
            double fovFactor = angle <= 60 ? 1.0 : angle <= 100 ? 0.45 : (dist < 3.5 ? 1 : 0);
            if (s.isPassenger()) fovFactor = Math.max(fovFactor, 0.85); // vehicle crews: several crewmen, periscopes, all-round view
            float light = lightFactor(level, e);
            double stance = e.isCrouching() ? 0.65 : 1.0;
            double motion = e.getDeltaMovement().horizontalDistanceSqr() > 0.01 ? 1.15 : 0.85;
            double size = isVehicleEntity(e) ? 2.2 : 1.0;
            double effective = range * fovFactor * light * stance * motion * size;
            boolean firing = firedRecently(e);
            if (firing) effective = Math.max(effective, range * fovFactor * 0.9);
            Contact c = contacts.get(e.getUUID());
            boolean visible = false;
            if (dist <= effective) {
                if (rays > 0 && AiBudget.tryRay(level)) {
                    rays--;
                    visible = hasLos(level, eye, e);
                } else {
                    // out of sight checks for now: keep what we knew about it
                    if (c != null) {
                        c.perceivedTick = now;
                        c.distance = dist;
                        if (c.visible) {
                            c.lastSeenTick = now;
                            c.lastKnownPos = e.position();
                        }
                    }
                    continue;
                }
            }
            if (c != null) c.perceivedTick = now;
            if (visible) {
                if (c == null) {
                    c = new Contact(e);
                    contacts.put(e.getUUID(), c);
                }
                c.perceivedTick = now;
                boolean wasDetected = c.detected();
                c.visible = true;
                c.lastSeenTick = now;
                c.lastKnownPos = e.position();
                c.distance = dist;
                // awareness builds faster when close, bright, moving, firing, and for smarter soldiers
                float gain = (float) ((0.18 + 0.5 * smart) * (1.2 - dist / Math.max(1, effective)) * (firing ? 3 : 1));
                if (dist < 6) gain = 1;
                c.awareness = Math.min(2f, c.awareness + Math.max(0.05f, gain));
                if (!wasDetected && c.detected()) onDetected(c, smart);
            } else if (c != null) {
                c.visible = false;
                c.distance = dist;
                // close enemies are heard moving even when not seen (footsteps)
                boolean audible = dist < (e.isCrouching() ? 4 : e.isSprinting() ? 16 : 10)
                        && e.getDeltaMovement().horizontalDistanceSqr() > 0.003;
                if (audible) {
                    c.lastHeardTick = now;
                    c.lastKnownPos = estimate(e.position(), 0.25 * (1 - smart));
                    c.awareness = Math.min(2f, c.awareness + 0.12f);
                }
            } else if (dist < 8 && e.getDeltaMovement().horizontalDistanceSqr() > 0.003 && !e.isCrouching()) {
                c = new Contact(e);
                c.awareness = 0.4f;
                c.lastHeardTick = now;
                contacts.put(e.getUUID(), c);
                investigate(e.position(), smart);
            }
            // someone shining a light straight at us
            if (!visible && dist < 48 && emitsLight(e) && fovFactor > 0) {
                Vec3 theirLook = e.getLookAngle();
                Vec3 toUs = eye.subtract(e.getEyePosition()).normalize();
                if (theirLook.dot(toUs) > 0.97 && AiBudget.tryRay(level) && hasLos(level, eye, e)) {
                    Contact lc = contacts.computeIfAbsent(e.getUUID(), k -> new Contact(e));
                    lc.lastKnownPos = e.position();
                    lc.awareness = Math.min(2f, lc.awareness + 0.6f);
                    investigate(e.position(), smart);
                }
            }
        }
        // grenades
        for (GrenadeEntity g : UnitIndex.of(level).grenades()) {
            if (g.isRemoved() || g.distanceToSqr(s) > 64) continue;
            // a friendly grenade only matters once it has landed next to us; one still in flight (our own, just
            // thrown, passes within 4 blocks of us) used to make the thrower run from it every time
            boolean friendlyLanded = g.getDeltaMovement().lengthSqr() < 0.0225 && g.distanceTo(s) < 4;
            if (g.getOwnerTeam() != s.getTeamId() || friendlyLanded) {
                if (s.getRandom().nextFloat() < 0.35f + smart * 0.65f) {
                    evadeTicks = 25;
                    evadeFrom = g.position();
                    leaveCover();
                }
            }
        }
        // forget
        long memory = (long) (160 + 440 * smart);
        Iterator<Contact> it = contacts.values().iterator();
        while (it.hasNext()) {
            Contact c = it.next();
            if (!c.entity.isAlive() || c.entity.isRemoved() || !Teams.isHostile(s, c.entity)
                    || (now - Math.max(c.lastSeenTick, c.lastHeardTick) > memory && c != forcedTarget())) {
                if (c == primary) primary = null;
                it.remove();
                continue;
            }
            // out of range, or no longer among the nearest enemies: not in view any more
            if (c.visible && c.perceivedTick != now) c.visible = false;
            if (!c.visible && c.awareness < 1f) {
                c.awareness = Math.max(0, c.awareness - 0.02f);
            }
        }
        choosePrimary(smart);
    }

    private void hear(ServerLevel level, float smart) {
        long now = level.getGameTime();
        double scale = s.loadout().hearingRange / 64.0;
        if (scale <= 0) {
            lastHeardCheck = now;
            return;
        }
        for (Stimulus st : StimulusManager.query(level, s.position(), lastHeardCheck, scale)) {
            Entity src = st.source();
            if (src == s) continue;
            double dist = st.pos().distanceTo(s.position());
            switch (st.kind()) {
                case GUNSHOT, SUPPRESSED_GUNSHOT -> {
                    if (src != null && Teams.isHostile(s, src)) {
                        Contact c = contacts.computeIfAbsent(src.getUUID(), k -> new Contact(src));
                        c.lastHeardTick = now;
                        if (!c.visible) c.lastKnownPos = estimate(st.pos(), dist * 0.06 * (1.2 - smart));
                        c.awareness = Math.min(2f, c.awareness + (dist < 40 ? 1f : 0.5f));
                        // near miss -> suppression
                        if (st.direction() != null) {
                            double miss = distanceToRay(s.getEyePosition(), st.pos(), st.direction());
                            if (miss < 3.5 && dist > 2) {
                                c.lastShotAtUsTick = now;
                                ticksSinceShotAt = 0;
                                suppression = Math.min(1f, suppression + 0.08f * (1f - s.loadout().courage / 200f));
                            }
                        }
                        if (primary == null) investigate(c.lastKnownPos, smart);
                    } else if (src instanceof SoldierEntity ally && ally.getTeamId() == s.getTeamId()) {
                        // an ally is shooting: smart soldiers look where the ally is aiming
                        Contact ac = ally.brain().primary();
                        if (ac != null && smart > 0.25f) shareContact(ac.entity, ac.lastKnownPos);
                        else if (primary == null) investigate(st.pos(), smart);
                    } else if (primary == null) {
                        investigate(st.pos(), smart);
                    }
                }
                case EXPLOSION -> {
                    if (dist < 12) suppression = Math.min(1f, suppression + 0.35f * (float) (1 - dist / 12));
                    if (primary == null) investigate(st.pos(), smart);
                }
                case IMPACT -> {
                    if (dist < 4 && src != null && Teams.isHostile(s, src)) {
                        suppression = Math.min(1f, suppression + 0.1f);
                        ticksSinceShotAt = 0;
                        Contact c = contacts.computeIfAbsent(src.getUUID(), k -> new Contact(src));
                        c.lastShotAtUsTick = now;
                        c.awareness = Math.max(c.awareness, 0.9f);
                        if (!c.visible) c.lastKnownPos = estimate(src.position(), 3);
                    }
                }
                case LIGHT, NOISE -> {
                    if (primary == null && (src == null || src instanceof Player || Teams.isHostile(s, src))) investigate(st.pos(), smart);
                }
                case CALLOUT -> { }
            }
        }
        lastHeardCheck = now;
    }

    private void onDetected(Contact c, float smart) {
        lastThreatPos = c.lastKnownPos;
        // reaction time: 30 ticks for dumb soldiers, ~3 for elite ones
        int base = (int) Mth.lerp(smart, 30, 3);
        reactionDelay = Math.max(reactionDelay, base + s.getRandom().nextInt(2 + (int) (8 * (1 - smart))));
        callout(c);
        investigatePos = null;
    }

    private void callout(Contact c) {
        float smart = s.smart();
        if (smart < 0.2f) return;
        double radius = 16 + 40 * smart;
        if (!(s.level() instanceof ServerLevel level)) return;
        // the nearest few allies hear the call; in a big army it used to reach hundreds of soldiers per sighting
        for (UnitIndex.Hit h : UnitIndex.of(level).nearest(s.getX(), s.getY(), s.getZ(), radius, radius, CALLOUT_LISTENERS, true,
                UnitIndex.side(s.getTeamId()), o -> o != s && o instanceof SoldierEntity)) {
            ((SoldierEntity) h.entity()).brain().shareContact(c.entity, c.lastKnownPos);
        }
    }

    /** Nearest enemies one look considers, and allies one call-out reaches. */
    private static final int MAX_CANDIDATES = 24;
    private static final int CALLOUT_LISTENERS = 12;

    private void choosePrimary(float smart) {
        Contact forced = forcedTarget();
        if (forced != null) {
            primary = forced;
            return;
        }
        WeaponHandler w = s.weapon();
        Contact best = null;
        double bestScore = Double.MAX_VALUE;
        long now = s.level().getGameTime();
        for (Contact c : contacts.values()) {
            if (c.awareness < 0.5f) continue;
            boolean vehicle = isVehicleEntity(c.entity);
            double score = c.distance;
            if (isArmour(c.entity) && !w.antiVehicle() && smart > 0.3f) score += 70; // smart riflemen prefer infantry; an armoured threat alone makes them hide
            if (!c.visible) score += 40 + (now - c.lastSeenTick) * 0.05;
            if (now - c.lastShotAtUsTick < 60) score -= 25 * smart; // whoever is shooting at me first
            if (vehicle && w.antiVehicle()) score -= 60;
            if (c.entity instanceof LivingEntity le && le.getHealth() < le.getMaxHealth() * 0.35) score -= 8 * smart; // finish wounded
            if (c == primary) score -= 10; // hysteresis
            if (score < bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best != primary) {
            settleTicks = 0;
            if (best != null && best.detected() && primary != null) reactionDelay = Math.max(reactionDelay, (int) Mth.lerp(smart, 10, 2));
        }
        primary = best;
    }

    @Nullable
    private Contact forcedTarget() {
        Order o = s.getOrder();
        if (o == null || o.type != Order.Type.ATTACK_TARGET || o.target == null) return null;
        Entity e = ((ServerLevel) s.level()).getEntity(o.target);
        if (e == null || !e.isAlive()) {
            s.setOrder(null);
            return null;
        }
        Contact c = contacts.computeIfAbsent(e.getUUID(), k -> new Contact(e));
        c.awareness = Math.max(c.awareness, 1f);
        if (!c.visible) c.lastKnownPos = e.position();
        return c;
    }

    // ================================================================== combat

    private void combatTick(WeaponHandler w, float smart) {
        Contact c = primary;
        if (c == null) return;
        Mode mode = s.getMode();
        double dist = s.distanceTo(c.entity);
        boolean canSee = c.visible;
        double eff = w.effectiveRange();

        if (!w.isRanged()) {
            meleeTick(c, w);
            return;
        }
        if (isArmour(c.entity) && !w.antiVehicle() && smart > 0.3f && dist > 8) {
            armourThreatTick(c, w, smart);
            return;
        }
        FireDiscipline fd = s.getFireDiscipline();
        boolean mayFire = fd == FireDiscipline.FIRE_AT_WILL
                || (fd == FireDiscipline.RETURN_FIRE && (s.level().getGameTime() - c.lastShotAtUsTick < 200 || ticksSinceHit < 200));
        if (mode == Mode.AMBUSH && dist > 18 && ticksSinceHit > 100 && ticksSinceShotAt > 100) mayFire = false;

        // grenade at enemies hiding behind cover
        if (!canSee && smart > 0.3f && s.grenades() > 0 && grenadeCooldown == 0 && dist > 7 && dist < 28 && mayFire
                && s.level().getGameTime() - c.lastSeenTick < 200) {
            throwGrenade(c.lastKnownPos);
        }

        // ----- movement
        switch (mode) {
            case HOLD, AMBUSH, SUPPRESS -> {
                s.getNavigation().stop();
                set(canSee ? State.ENGAGE : State.ALERT);
            }
            case DEFEND -> {
                Vec3 anchor = s.getAnchor();
                if (s.position().distanceTo(anchor) > 10) moveTo(anchor, 1.2);
                else if (!canSee && smart > 0.4f && stateTicks % 40 == 0) {
                    Vec3 p = findLosSpot(c, anchor, 8);
                    if (p != null) moveTo(p, 1.0);
                } else if (canSee) s.getNavigation().stop();
                set(canSee ? State.ENGAGE : State.ALERT);
            }
            case FLANK -> {
                if (flankPos == null && !canSee || (flankPos == null && dist > 20)) flankPos = computeFlank(c, eff);
                if (flankPos != null) {
                    set(State.FLANK);
                    if (s.position().distanceToSqr(flankPos) < 9 || stateTicks > 400) {
                        flankPos = null;
                        s.setMode(Mode.ATTACK); // flank complete, now push
                    } else {
                        moveTo(flankPos, 1.35);
                        if (!canSee || dist > 25) return; // stay quiet while moving around
                    }
                }
                approach(c, eff, smart, canSee);
            }
            case RETREAT -> retreatTick(w, smart);
            case FOLLOW -> {
                Entity leader = leader();
                if (leader != null && s.distanceTo(leader) > 8) moveTo(leader.position(), 1.3);
                else s.getNavigation().stop();
                set(canSee ? State.ENGAGE : State.ALERT);
            }
            default -> approach(c, eff, smart, canSee); // ATTACK, PATROL
        }

        // ----- shooting
        lookAt(c.aimPoint());
        if (!mayFire) {
            w.releaseTrigger(s);
            w.setAiming(s, canSee);
            s.setAimingSynced(canSee);
            return;
        }
        if (reactionDelay > 0) {
            reactionDelay--;
            w.setAiming(s, true);
            s.setAimingSynced(true);
            return;
        }
        boolean suppressive = !canSee && (mode == Mode.SUPPRESS || (smart > 0.35f && w.isAutomatic() && w.category() == WeaponHandler.Category.MG))
                && s.level().getGameTime() - c.lastSeenTick < 100 + 200 * smart;
        if (!canSee && !suppressive) {
            w.releaseTrigger(s);
            w.setAiming(s, false);   // was left aiming (slow walk, ADS pose) after losing sight of the target
            s.setAimingSynced(false);
            return;
        }
        if (dist > w.maxRange()) {
            w.releaseTrigger(s);
            return;
        }
        w.setAiming(s, true);
        s.setAimingSynced(true);
        if (suppressive) set(State.SUPPRESS);
        else if (state != State.FLANK && state != State.MOVING) set(State.ENGAGE);
        fireControl(w, c, smart, dist, suppressive);
    }

    private void approach(Contact c, double eff, float smart, boolean canSee) {
        double dist = s.distanceTo(c.entity);
        double want = eff * (0.55 + 0.25 * smart);
        if (!canSee || dist > want) {
            // move up: smart soldiers bound from cover to cover when under fire
            if (smart > 0.6f && ticksSinceShotAt < 60 && s.loadout().useCover && coverSearchCooldown == 0) {
                coverSearchCooldown = 60;
                CoverFinder.Cover fwd = CoverFinder.find(s, c.entity.getEyePosition(), 10, true);
                if (fwd != null) {
                    enterCover(fwd);
                    return;
                }
            }
            Vec3 goal = canSee ? s.position().add(c.lastKnownPos.subtract(s.position()).normalize().scale(Math.min(8, dist - want + 2))) : c.lastKnownPos;
            moveTo(goal, canSee ? 1.0 : 1.25);
            set(State.MOVING);
            if (!canSee && s.position().distanceToSqr(c.lastKnownPos) < 4) {
                // reached last known position, nobody here
                c.awareness = Math.min(c.awareness, 0.9f);
                investigatePos = null;
            }
        } else {
            // the navigation used to be stopped here every tick, which cancelled every strafe one tick after it began
            if (sidestepTicks > 0) sidestepTicks--;
            else s.getNavigation().stop();
            boolean crouch = smart > 0.4f && dist > 20 && !s.weapon().isReloading(s) && sidestepTicks == 0;
            s.setCrouching(crouch);
            // smart riflemen strafe a little so they aren't a static target
            if (smart > 0.55f && strafeCooldown == 0 && dist < 40 && !crouch) {
                strafeCooldown = 40 + s.getRandom().nextInt(60);
                Vec3 to = c.entity.position().subtract(s.position()).normalize();
                Vec3 side = new Vec3(-to.z, 0, to.x).scale(s.getRandom().nextBoolean() ? 2.5 : -2.5);
                sidestep(s.position().add(side), 0.9);
            }
        }
    }

    private void fireControl(WeaponHandler w, Contact c, float smart, double dist, boolean suppressive) {
        if (w.isReloading(s)) return;
        if (w.ammoInMagazine(s) <= 0) return;
        if (burstPause > 0) {
            burstPause--;
            w.releaseTrigger(s);
            return;
        }
        if (burstLeft <= 0) {
            burstLeft = burstLength(w, smart, dist, suppressive);
        }
        Vec3 aim = suppressive ? c.lastKnownPos.add(randomSpread(2.5)) : leadAim(c, smart, dist, w);
        if (smart > 0.2f && friendlyInLine(aim)) {
            w.releaseTrigger(s);
            if (strafeCooldown == 0) {
                strafeCooldown = 30;
                Vec3 to = aim.subtract(s.position()).normalize();
                sidestep(s.position().add(new Vec3(-to.z, 0, to.x).scale(2)), 1.0);
            }
            return;
        }
        float err = aimError(w, smart, dist, c);
        if (w.fire(s, aim, err)) {
            s.markFired();
            emitShot(w);
            burstLeft--;
            if (burstLeft <= 0) burstPause = burstPauseTicks(w, smart, dist);
        }
    }

    private int burstLength(WeaponHandler w, float smart, double dist, boolean suppressive) {
        if (!w.isAutomatic()) return 1;
        if (w.category() == WeaponHandler.Category.MG || suppressive) return 6 + s.getRandom().nextInt(10);
        if (smart < 0.3f) return 8 + s.getRandom().nextInt(12); // spray and pray
        if (dist < 12) return 5 + s.getRandom().nextInt(6);
        if (dist < 45) return 3 + s.getRandom().nextInt(3);
        return 1 + s.getRandom().nextInt(3);
    }

    private int burstPauseTicks(WeaponHandler w, float smart, double dist) {
        if (!w.isAutomatic()) {
            // aimed semi-auto: snipers take their time
            int base = w.category() == WeaponHandler.Category.SNIPER ? 25 : 5;
            return base + (int) (dist / 10) + s.getRandom().nextInt(6);
        }
        return 4 + (int) (dist / 8 * smart) + s.getRandom().nextInt(8);
    }

    private float aimError(WeaponHandler w, float smart, double dist, Contact c) {
        float acc = s.loadout().accuracy / 100f;
        float base = Mth.lerp(acc * 0.6f + smart * 0.4f, 6.0f, 0.35f);
        if (c.entity != settleTarget) {
            settleTarget = c.entity;
            settleTicks = 0;
        }
        settleTicks++;
        float settle = Math.max(0f, 1.6f - settleTicks / 25f); // first shots after acquiring are worse
        float moving = s.getDeltaMovement().horizontalDistanceSqr() > 0.004 ? 1.6f : 0f;
        float crouch = s.isCrouching() ? -0.4f : 0f;
        float suppressed = suppression * 4f * (1.2f - s.loadout().courage / 100f);
        float targetMoving = c.entity.getDeltaMovement().horizontalDistanceSqr() > 0.01 ? 0.6f * (1 - smart) : 0f;
        float rangePenalty = (float) Math.max(0, (dist - w.effectiveRange()) / w.effectiveRange()) * 2f;
        return Math.max(0.15f, base + settle + moving + crouch + suppressed + targetMoving + rangePenalty);
    }

    private Vec3 leadAim(Contact c, float smart, double dist, WeaponHandler w) {
        Entity e = c.entity;
        Vec3 aim = e.getBoundingBox().getCenter();
        if (e instanceof LivingEntity le && !isVehicleEntity(e)) {
            boolean head = (w.category() == WeaponHandler.Category.SNIPER && smart > 0.5f) || (smart > 0.8f && dist < 25);
            if (head) aim = new Vec3(e.getX(), le.getEyeY() - 0.1, e.getZ());
            else if (e.isCrouching()) aim = aim.add(0, 0.1, 0);
        }
        if (smart > 0.4f) {
            double flightTicks = dist / 18.0; // ~360 m/s
            aim = aim.add(e.getDeltaMovement().multiply(1, 0, 1).scale(flightTicks * smart));
        }
        return aim;
    }

    private void emitShot(WeaponHandler w) {
        boolean quiet = w.isSuppressed(s);
        Vec3 dir = s.getLookAngle();
        StimulusManager.emit(s.level(), quiet ? Stimulus.Kind.SUPPRESSED_GUNSHOT : Stimulus.Kind.GUNSHOT,
                s.getEyePosition(), quiet ? 14 : (w.category() == WeaponHandler.Category.SNIPER ? 160 : 110), s, dir);
    }

    private void meleeTick(Contact c, WeaponHandler w) {
        set(State.ENGAGE);
        lookAt(c.entity.getEyePosition());
        if (s.distanceTo(c.entity) > 2.2) moveTo(c.entity.position(), 1.4);
        else s.getNavigation().stop();
        s.setTarget(c.entity instanceof LivingEntity le ? le : null);
        w.fire(s, c.entity.getEyePosition(), 0);
    }

    // ================================================================== reload / heal / cover

    private void handleReload(WeaponHandler w, float smart) {
        if (!w.isRanged() || w.isReloading(s)) {
            if (w.isReloading(s)) set(State.RELOAD);
            return;
        }
        int ammo = w.ammoInMagazine(s);
        int mag = w.magazineSize(s);
        if (ammo == Integer.MAX_VALUE || !s.hasSpareMagazine()) return;
        boolean empty = ammo <= 0;
        boolean noThreatVisible = primary == null || !primary.visible;
        boolean tactical = smart > 0.55f && noThreatVisible && ammo < mag * 0.35 && burstLeft <= 0;
        if (empty || tactical) {
            w.startReload(s);
            s.consumeMagazine();
            burstLeft = 0;
            set(State.RELOAD);
        }
    }

    private boolean handleHealing(float smart) {
        if (healTicks > 0) {
            if (primary != null && primary.visible && primary.distance < 15) {
                healTicks = 0; // interrupted
                return false;
            }
            healTicks--;
            s.getNavigation().stop();
            s.setCrouching(true);
            set(State.HEALING);
            if (healTicks == 0) {
                s.heal(s.getMaxHealth() * 0.35f);
                s.useBandage();
            }
            return true;
        }
        boolean low = s.getHealth() < s.getMaxHealth() * 0.45f;
        boolean safe = (primary == null || !primary.visible) && ticksSinceHit > 80;
        if (low && safe && s.bandages() > 0 && (state == State.COVER || smart < 0.5f || primary == null)) {
            healTicks = 60;
            return true;
        }
        return false;
    }

    private boolean needsCover(WeaponHandler w, float smart) {
        if (!s.loadout().useCover || s.getMode() == Mode.HOLD || coverSearchCooldown > 0) return false;
        if (s.getRandom().nextFloat() > 0.25f + 0.75f * smart) {
            coverSearchCooldown = 20;
            return false;
        }
        boolean underFire = ticksSinceShotAt < 40 || ticksSinceHit < 40;
        boolean low = s.getHealth() < s.getMaxHealth() * 0.5f;
        boolean pinned = suppression > 0.35f + 0.4f * (s.loadout().courage / 100f);
        boolean reloadingExposed = w.isReloading(s) && primary != null && primary.visible && smart > 0.45f;
        boolean armour = primary != null && primary.visible && isArmour(primary.entity) && !w.antiVehicle() && smart > 0.3f;
        return primary != null && primary.detected() && ((low && underFire) || pinned || reloadingExposed || (low && primary.visible) || armour);
    }

    /** @return true if cover logic consumed this tick */
    private boolean coverTick(WeaponHandler w, float smart) {
        Contact threat = primary;
        if (cover == null) {
            if (threat == null) return false;
            coverSearchCooldown = 40;
            CoverFinder.Cover found = CoverFinder.find(s, threat.entity.getEyePosition(), 5 + 11 * smart, false);
            if (found == null) {
                // nowhere to hide: at least get low
                s.setCrouching(true);
                return false;
            }
            enterCover(found);
        }
        Vec3 spot = Vec3.atBottomCenterOf(cover.pos());
        coverTicks++;
        boolean sidePeek = peekTicks > 0 && peekSpot != null;
        if (!sidePeek && s.position().distanceToSqr(spot) > 1.2) {
            set(State.COVER);
            moveTo(spot, 1.45); // sprint to cover
            if (threat != null && threat.visible && w.isAutomatic() && smart > 0.5f && s.getRandom().nextFloat() < 0.3f) {
                lookAt(threat.aimPoint());
                if (w.fire(s, threat.aimPoint(), aimError(w, smart, threat.distance, threat) + 3f)) {
                    s.markFired();
                    emitShot(w);
                }
            }
            if (coverTicks > 140) leaveCover();
            return true;
        }
        if (sidePeek) {
            // stepping out beside a wall that is too high to shoot over
            Vec3 ps = Vec3.atBottomCenterOf(peekSpot);
            if (s.position().distanceToSqr(ps) > 0.2) s.getNavigation().moveTo(ps.x, ps.y, ps.z, 1.0);
            else s.getNavigation().stop();
            s.setRunning(false);
        } else {
            s.getNavigation().stop();
        }
        set(State.COVER);
        // is the cover still good?  (enemy moved around us; not while deliberately stepped out)
        if (!sidePeek && threat != null && threat.visible && coverTicks % 10 == 0
                && !CoverFinder.blocked(s.level(), threat.entity.getEyePosition(), s.position().add(0, 1.15, 0), s)) {
            leaveCover();
            coverSearchCooldown = 0;
            return false;
        }
        boolean stillDangerous = threat != null && threat.detected()
                && (ticksSinceShotAt < 100 || suppression > 0.2f || s.getHealth() < s.getMaxHealth() * 0.5f || w.isReloading(s)
                    || (isArmour(threat.entity) && !w.antiVehicle() && threat.distance < 90));
        if (coverTicks > coverMinHold && !stillDangerous) {
            leaveCover();
            return false;
        }
        if (coverTicks > 600) {
            leaveCover();
            return false;
        }
        // peek and shoot: stand up over half cover, or sidestep out from full cover
        if (peeksLeft == 0 && coverTicks % 80 == 0) peeksLeft = 1;   // keep fighting from cover in a long firefight
        boolean canPeek = threat != null && peeksLeft > 0 && !w.isReloading(s) && suppression < 0.75f
                && s.getFireDiscipline() != FireDiscipline.HOLD_FIRE;
        if (!canPeek) {
            peekTicks = 0;
            peekSpot = null;
        } else {
            if (peekTicks > 0) {
                peekTicks--;
                s.setCrouching(false);
                lookAt(threat.aimPoint());
                if (threat.visible && reactionDelay <= 0) {
                    w.setAiming(s, true);
                    s.setAimingSynced(true);
                    fireControl(w, threat, smart, threat.distance, false);
                } else if (reactionDelay > 0) reactionDelay--;
                if (peekTicks == 0) {
                    peeksLeft--;
                    peekSpot = null;
                }
                return true;
            }
            if (coverTicks > 30 && s.getRandom().nextInt(Math.max(1, (int) (40 - 25 * smart))) == 0) {
                if (cover.peekable()) {
                    peekSpot = null;
                    peekTicks = 20 + s.getRandom().nextInt(25);
                } else {
                    peekSpot = CoverFinder.peekSpot(s, cover.pos(), threat.entity.getEyePosition());
                    if (peekSpot != null) peekTicks = 35 + s.getRandom().nextInt(25);   // includes the sidestep
                    else noPeekSpot = true;
                }
                if (peekTicks > 0) reactionDelay = (int) Mth.lerp(smart, 12, 2);
            }
        }
        // a wall too high to shoot over and no spot beside it to shoot from: don't sit out the fight there
        if (noPeekSpot && coverTicks > coverMinHold && threat != null && !w.isReloading(s)) {
            leaveCover();
            coverSearchCooldown = 100;
            return false;
        }
        s.setCrouching(true);
        w.releaseTrigger(s);
        s.setAimingSynced(false);
        if (threat != null) lookAt(threat.lastKnownPos.add(0, 1.4, 0));
        return true;
    }

    private void enterCover(CoverFinder.Cover c) {
        cover = c;
        coverTicks = 0;
        peekTicks = 0;
        peekSpot = null;
        noPeekSpot = false;
        float smart = s.smart();
        peeksLeft = smart < 0.3f ? 0 : 1 + (int) (smart * 3);
        coverMinHold = 60 + s.getRandom().nextInt(60);
        set(State.COVER);
    }

    private void leaveCover() {
        if (cover != null) CoverFinder.release(s.getUUID());
        cover = null;
        coverTicks = 0;
        peekTicks = 0;
        peekSpot = null;
        noPeekSpot = false;
        s.setCrouching(false);
        if (state == State.COVER) set(State.ALERT);
    }

    private boolean shouldBreak(float smart) {
        // morale: very hurt, pinned and not brave -> fall back
        float courage = s.loadout().courage / 100f;
        return s.getHealth() < s.getMaxHealth() * (0.25f - 0.15f * courage) && suppression > 0.5f && courage < 0.7f;
    }

    /**
     * A tank or armed vehicle and nothing that can hurt it: don't give away our position with rifle fire, get low and
     * break line of sight (move away from it, unless ordered to hold). Dumb soldiers just shoot at it.
     */
    private void armourThreatTick(Contact c, WeaponHandler w, float smart) {
        w.releaseTrigger(s);
        w.setAiming(s, false);
        s.setAimingSynced(false);
        lastThreatPos = c.lastKnownPos;
        if (!c.visible) {
            // hidden from it: stay put and low until it leaves
            set(State.COVER);
            s.getNavigation().stop();
            s.setCrouching(true);
            return;
        }
        boolean jet = SuperbCompat.kind(c.entity) == SuperbCompat.Kind.JET;
        if (s.getMode() == Mode.HOLD || (jet && !s.getNavigation().isDone())) {
            s.setCrouching(true);
            return;
        }
        if (jet) {
            // can't outrun a jet: get down, use cover only if it's right here
            set(State.COVER);
            s.setCrouching(true);
            if (stateTicks % 20 == 0) {
                CoverFinder.Cover near = CoverFinder.find(s, c.entity.getEyePosition(), 6, false);
                if (near != null) moveTo(Vec3.atBottomCenterOf(near.pos()), 1.45);
            }
            return;
        }
        set(State.RETREAT);
        s.setCrouching(false);
        if (s.getNavigation().isDone() || stateTicks % 20 == 0) {
            Vec3 away = s.position().subtract(c.entity.position()).multiply(1, 0, 1);
            if (away.lengthSqr() < 1e-4) away = new Vec3(1, 0, 0);
            away = away.normalize();
            // sideways component so a squad spreads instead of running in a column
            Vec3 side = new Vec3(-away.z, 0, away.x).scale((s.getId() % 2 == 0 ? 1 : -1) * 0.6);
            Vec3 dest = s.position().add(away.add(side).normalize().scale(10 + 8 * smart));
            CoverFinder.Cover found = CoverFinder.find(s, c.entity.getEyePosition().add(0, 1.5, 0), 6 + 12 * smart, false);
            if (found != null) dest = Vec3.atBottomCenterOf(found.pos());
            moveTo(dest, 1.45);
        }
    }

    private void retreatTick(WeaponHandler w, float smart) {
        set(State.RETREAT);
        leaveCover();
        Vec3 anchor = s.getAnchor();
        if (s.position().distanceToSqr(anchor) > 9) moveTo(anchor, 1.45);
        else {
            s.getNavigation().stop();
            if (s.getMode() == Mode.RETREAT) s.setMode(Mode.DEFEND); // arrived: dig in
        }
        Contact c = primary;
        if (c != null && c.visible && w.isRanged() && s.getFireDiscipline() != FireDiscipline.HOLD_FIRE) {
            lookAt(c.aimPoint());
            w.setAiming(s, false);
            if (w.fire(s, c.aimPoint(), aimError(w, smart, c.distance, c) + 2.5f)) {
                s.markFired();
                emitShot(w);
            }
        }
    }

    // ================================================================== orders

    /** @return true when the order took over movement this tick */
    private boolean handleOrder(Order o, WeaponHandler w, float smart) {
        switch (o.type) {
            case MOVE, ATTACK_MOVE -> {
                if (o.pos == null) {
                    s.setOrder(null);
                    return false;
                }
                if (o.type == Order.Type.ATTACK_MOVE && primary != null && primary.visible && primary.detected()) {
                    return false; // fight, then resume
                }
                leaveCover();
                double d2 = s.position().distanceToSqr(o.pos);
                if (d2 < 2.25) {
                    s.setAnchor(o.pos);
                    if (!Float.isNaN(o.facing)) {
                        s.setYRot(o.facing);
                        s.setYHeadRot(o.facing);
                        s.yBodyRot = o.facing;
                    }
                    s.setOrder(null);
                    s.getNavigation().stop();
                    return true;
                }
                set(State.MOVING);
                moveTo(o.pos, o.sprint ? 1.5 : 1.15);
                // return fire while moving
                Contact c = primary;
                if (c != null && c.visible && w.isRanged() && s.getFireDiscipline() != FireDiscipline.HOLD_FIRE && reactionDelay <= 0) {
                    lookAt(c.aimPoint());
                    if (w.fire(s, leadAim(c, smart, c.distance, w), aimError(w, smart, c.distance, c) + 1.5f)) {
                        s.markFired();
                        emitShot(w);
                    }
                } else if (reactionDelay > 0) reactionDelay--;
                return true;
            }
            case ATTACK_TARGET -> {
                return false; // handled through forcedTarget()
            }
            case BOARD -> {
                Entity v = o.target == null ? null : ((ServerLevel) s.level()).getEntity(o.target);
                if (v == null || !v.isAlive() || !Mods.SUPERB_WARFARE || !SuperbCompat.isVehicle(v)) {
                    s.setOrder(null);
                    return false;
                }
                set(State.BOARDING);
                if (s.distanceTo(v) < 3.5 + v.getBbWidth() / 2) {
                    if (!SuperbCompat.board(s, v)) s.setOrder(null);
                    else s.setOrder(null);
                    return true;
                }
                moveTo(v.position(), 1.4);
                return true;
            }
            case DISMOUNT -> {
                s.stopRiding();
                s.setOrder(null);
                return false;
            }
            case STOP -> {
                s.setOrder(null);
                return false;
            }
            default -> {
                return false;
            }
        }
    }

    // ================================================================== idle / investigate

    private void investigate(Vec3 pos, float smart) {
        lastThreatPos = pos;
        if (s.getMode() == Mode.HOLD) {
            lookAt(pos.add(0, 1.4, 0));
            return;
        }
        investigatePos = pos;
        investigateTicks = 0;
    }

    private void investigateTick(float smart) {
        set(State.INVESTIGATE);
        investigateTicks++;
        Vec3 p = investigatePos;
        if (p == null) return;
        lookAt(p.add(0, 1.4, 0));
        boolean defensive = s.getMode() == Mode.DEFEND;
        if (!defensive || s.getAnchor().distanceTo(p) < 12) {
            if (s.position().distanceToSqr(p) > 9) moveTo(p, smart > 0.5f ? 1.0 : 1.2);
            else s.getNavigation().stop();
            s.setCrouching(smart > 0.5f);
        }
        if (investigateTicks > 200 || (s.position().distanceToSqr(p) < 9 && investigateTicks > 60)) {
            investigatePos = null;
            s.setCrouching(false);
        }
    }

    private void idleTick(float smart) {
        s.setCrouching(false);
        Mode mode = s.getMode();
        Vec3 anchor = s.getAnchor();
        switch (mode) {
            case PATROL -> {
                set(State.PATROL);
                if (patrolTarget == null || s.position().distanceToSqr(patrolTarget) < 4) {
                    if (patrolWait-- > 0) {
                        s.getNavigation().stop();
                        return;
                    }
                    patrolWait = 40 + s.getRandom().nextInt(60);
                    double a = s.getRandom().nextDouble() * Math.PI * 2;
                    double r = 4 + s.getRandom().nextDouble() * 12;
                    patrolTarget = anchor.add(Math.cos(a) * r, 0, Math.sin(a) * r);
                }
                moveTo(patrolTarget, 0.75);
            }
            case FOLLOW -> {
                Entity leader = leader();
                set(State.IDLE);
                if (leader != null) {
                    if (s.distanceTo(leader) > 5) moveTo(leader.position(), s.distanceTo(leader) > 12 ? 1.4 : 1.0);
                    else s.getNavigation().stop();
                }
            }
            case RETREAT -> retreatTick(s.weapon(), smart);
            default -> {
                set(State.IDLE);
                if (s.position().distanceToSqr(anchor) > 6.25 && mode != Mode.HOLD) moveTo(anchor, 1.0);
                else {
                    s.getNavigation().stop();
                    if (mode == Mode.AMBUSH || mode == Mode.DEFEND) s.setCrouching(smart > 0.3f);
                    scanTick(smart);
                }
            }
        }
    }

    @Nullable private Vec3 lastThreatPos;
    private float scanYaw = Float.NaN;
    private int scanTicks;

    /**
     * Sentry behaviour while idle: turn (body and head) to look in a direction for a couple of seconds, then pick
     * another one, covering the whole circle. Smarter soldiers prefer the direction of the last known threat and
     * turn more briskly.
     */
    private void scanTick(float smart) {
        if (Float.isNaN(scanYaw) || --scanTicks <= 0) {
            float base = s.getYRot();
            if (lastThreatPos != null && s.getRandom().nextFloat() < 0.3f + 0.4f * smart) {
                base = (float) (Mth.atan2(lastThreatPos.z - s.getZ(), lastThreatPos.x - s.getX()) * Mth.RAD_TO_DEG) - 90f;
                scanYaw = base + (s.getRandom().nextFloat() - 0.5f) * 60f;
            } else {
                scanYaw = base + 60f + s.getRandom().nextFloat() * 240f; // somewhere not straight ahead
            }
            scanTicks = 35 + s.getRandom().nextInt(50) - (int) (15 * smart);
        }
        float turn = 4f + 6f * smart;
        float yaw = Mth.approachDegrees(s.getYRot(), scanYaw, turn);
        s.setYRot(yaw);
        s.setYBodyRot(yaw);
        Vec3 d = Vec3.directionFromRotation(0, scanYaw);
        lookAt(s.getEyePosition().add(d.scale(12)));
    }

    // ================================================================== vehicle crew

    private void crewTick(ServerLevel level, float smart) {
        set(State.CREW);
        Entity vehicle = s.getVehicle();
        if (!Mods.SUPERB_WARFARE || vehicle == null || !SuperbCompat.isVehicle(vehicle)) return;
        if (SuperbCompat.isWreck(vehicle)) {
            s.stopRiding();
            return;
        }
        Order o = s.getOrder();
        if (o != null && o.type == Order.Type.DISMOUNT) {
            s.stopRiding();
            s.setOrder(null);
            return;
        }
        Contact c = primary;
        boolean fire = c != null && c.detected() && c.visible && s.getFireDiscipline() != FireDiscipline.HOLD_FIRE;
        if (fire && reactionDelay > 0) {
            reactionDelay--;
            fire = false;
        }
        SuperbCompat.crewEngage(s, vehicle, fire ? c.entity : null, smart);
    }

    // ================================================================== helpers

    private void set(State st) {
        if (state != st) {
            state = st;
            stateTicks = 0;
        }
        s.setStateSynced(st);
    }

    public String debugString() {
        StringBuilder b = new StringBuilder(String.format("state=%s yaw=%.0f head=%.0f supp=%.2f primary=%s contacts:",
                state, s.getYRot(), s.getYHeadRot(), suppression, primary == null ? "-" : primary.entity.getName().getString()));
        if (cover != null) b.insert(0, "cover=" + cover.pos().toShortString() + (cover.full() ? " full" : " half") + " peeks=" + peeksLeft
                + (peekTicks > 0 ? (peekSpot != null ? " sidestep=" + peekSpot.toShortString() : " standing") : "") + (noPeekSpot ? " noPeekSpot" : "") + " ");
        for (Contact c : contacts.values())
            b.append(String.format(" [%s aw=%.2f vis=%s d=%.0f]", c.entity.getType().toShortString(), c.awareness, c.visible, c.distance));
        return b.toString();
    }

    /** Stepped out beside full cover to shoot (tests / debug). */
    public boolean isSidePeeking() {
        return cover != null && peekTicks > 0 && peekSpot != null;
    }

    public State state() {
        return state;
    }

    /**
     * Path to {@code pos}. Repaths at most every 10 ticks for the same goal, but at once when the goal moves by more
     * than 2 blocks (it used to keep walking the old path for up to half a second after a new decision). When the
     * spot itself can't be reached (on a roof, inside a block, mid-air) it goes to the ground below it instead of
     * hopping on the spot forever, which is what a failed path used to cause.
     */
    private void moveTo(Vec3 pos, double speed) {
        var nav = s.getNavigation();
        boolean newGoal = moveGoal == null || moveGoal.distanceToSqr(pos) > 4;
        if (!newGoal && repath-- > 0 && !nav.isDone()) return;
        // path budget spent this tick: keep walking the current path, try again next tick
        if (!AiBudget.tryPath(s.level())) {
            repath = 0;
            return;
        }
        repath = 10;
        moveGoal = pos;
        net.minecraft.world.level.pathfinder.Path path = nav.createPath(BlockPos.containing(pos), 1);
        // a far goal always gives a partial path (canReach false): that's fine, only look for the ground under a near
        // goal that can't be stood on (this second search used to run for every long move)
        boolean nearGoal = s.position().distanceToSqr(pos) < 32 * 32;
        if (path == null || (!path.canReach() && nearGoal)) {
            int x = Mth.floor(pos.x), z = Mth.floor(pos.z);
            int y = s.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            net.minecraft.world.level.pathfinder.Path ground = nav.createPath(new BlockPos(x, y, z), 2);
            if (ground != null && (path == null || ground.canReach())) path = ground;
        }
        boolean ok = path != null && nav.moveTo(path, speed);
        s.setRunning(ok && speed >= 1.3);
        // stuck on the path (fence corner, half slab, door): hop, but only while actually trying to get somewhere
        boolean far = s.position().distanceToSqr(pos) > 4;
        if (ok && far && s.position().distanceToSqr(lastPos) < 0.01) stuckTicks += 10;
        else stuckTicks = 0;
        lastPos = s.position();
        if (stuckTicks > 40 && s.onGround()) {
            stuckTicks = 0;
            s.getJumpControl().jump();
        }
    }

    /** A short move that the per-tick combat logic must not cancel (strafe, clearing a friendly's line of fire). */
    private void sidestep(Vec3 pos, double speed) {
        moveGoal = null;
        repath = 0;
        moveTo(pos, speed);
        sidestepTicks = 20;
    }

    private void lookAt(Vec3 p) {
        s.getLookControl().setLookAt(p.x, p.y, p.z, 40f, 40f);
    }

    private Vec3 estimate(Vec3 p, double error) {
        if (error <= 0) return p;
        return p.add((s.getRandom().nextDouble() - 0.5) * 2 * error, 0, (s.getRandom().nextDouble() - 0.5) * 2 * error);
    }

    private Vec3 randomSpread(double r) {
        return new Vec3((s.getRandom().nextDouble() - 0.5) * r, s.getRandom().nextDouble() * 1.5, (s.getRandom().nextDouble() - 0.5) * r);
    }

    private static double distanceToRay(Vec3 point, Vec3 origin, Vec3 dir) {
        Vec3 d = dir.normalize();
        Vec3 op = point.subtract(origin);
        double t = op.dot(d);
        if (t < 0) return op.length();
        return op.subtract(d.scale(t)).length();
    }

    private boolean hasLos(ServerLevel level, Vec3 eye, Entity e) {
        Vec3[] points = {e.getEyePosition(), e.getBoundingBox().getCenter()};
        for (Vec3 p : points) {
            if (!CoverFinder.blocked(level, eye, p, s)) return true;
        }
        return false;
    }

    private long friendlyCheckTick = Long.MIN_VALUE;
    private boolean friendlyCheck;

    /** An ally between us and the aim point? Re-checked every 3 ticks (it was every shot). */
    private boolean friendlyInLine(Vec3 aim) {
        if (!(s.level() instanceof ServerLevel level)) return false;
        long now = level.getGameTime();
        if (now - friendlyCheckTick < 3) return friendlyCheck;
        friendlyCheckTick = now;
        friendlyCheck = false;
        Vec3 eye = s.getEyePosition();
        Vec3 dir = aim.subtract(eye);
        double len = dir.length();
        if (len < 1) return false;
        Vec3 mid = eye.add(aim).scale(0.5);
        Entity ride = s.getVehicle();
        for (UnitIndex.Hit h : UnitIndex.of(level).nearest(mid.x, mid.y, mid.z, len / 2 + 2, len / 2 + 4, 64, false,
                UnitIndex.side(s.getTeamId()), e -> e != s && e != ride)) {
            Entity e = h.entity();
            if (distanceToRay(e.getBoundingBox().getCenter(), eye, dir) < 0.75 && e.distanceTo(s) < len) {
                friendlyCheck = true;
                break;
            }
        }
        return friendlyCheck;
    }

    /** Vehicles small arms can't hurt: tanks/tracked APCs, and jets (too fast to bother). Helicopters and trucks are fair game. */
    private static boolean isArmour(Entity e) {
        if (!isVehicleEntity(e)) return false;
        SuperbCompat.Kind k = SuperbCompat.kind(e);
        return k == SuperbCompat.Kind.TRACKED || k == SuperbCompat.Kind.JET;
    }

    private static boolean isVehicleEntity(Entity e) {
        return Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e);
    }

    private static boolean firedRecently(Entity e) {
        if (e instanceof SoldierEntity o) return o.firedRecently();
        if (e instanceof Player p) return GunEventHooks.firedRecently(p);
        return false;
    }

    static boolean emitsLight(Entity e) {
        if (e instanceof SoldierEntity o) return o.emitsLightCached();
        if (e instanceof LivingEntity le) {
            ItemStack main = le.getMainHandItem();
            if (isLightItem(main) || isLightItem(le.getOffhandItem())) return true;
            return GunEventHooks.gunHasLight(main);
        }
        return false;
    }

    public static boolean isLightItem(ItemStack stack) {
        if (stack.getItem() instanceof BlockItem bi) {
            Block b = bi.getBlock();
            return b.defaultBlockState().getLightEmission() >= 10;
        }
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return id.contains("flashlight") || id.contains("torch") || id.contains("lantern");
    }

    /** 0.2 (pitch dark) .. 1.0 (daylight); light sources and muzzle flashes make the target visible anyway. */
    private float lightFactor(ServerLevel level, Entity e) {
        if (emitsLight(e) || firedRecently(e) || e.isOnFire() || e.isCurrentlyGlowing()) return 1.25f;
        int light = LightProbe.brightness(level, BlockPos.containing(e.getEyePosition()));
        float f = 0.2f + 0.8f * (light / 15f);
        if (s.hasEffect(net.minecraft.world.effect.MobEffects.NIGHT_VISION)) f = Math.max(f, 0.9f);
        return f;
    }

    @Nullable
    private Entity leader() {
        if (s.getCommander() != null) {
            Player p = s.level().getPlayerByUUID(s.getCommander());
            if (p != null && !Teams.isCommanding(p)) return p;
        }
        if (!(s.level() instanceof ServerLevel level)) return null;
        List<UnitIndex.Hit> near = UnitIndex.of(level).nearest(s.getX(), s.getY(), s.getZ(), 48, 48, 1, false, UnitIndex.side(s.getTeamId()),
                o -> o != s && o instanceof SoldierEntity so && so.getMode() != Mode.FOLLOW);
        return near.isEmpty() ? null : near.get(0).entity();
    }

    @Nullable
    private Vec3 computeFlank(Contact c, double eff) {
        Vec3 target = c.lastKnownPos;
        Vec3 from = s.position().subtract(target);
        double dist = Math.max(10, Math.min(eff * 0.6, from.horizontalDistance()));
        double base = Math.atan2(from.z, from.x);
        double side = s.getRandom().nextBoolean() ? Math.PI / 2 : -Math.PI / 2;
        for (int attempt = 0; attempt < 4; attempt++) {
            double a = base + side * (1.0 - attempt * 0.15);
            Vec3 p = target.add(Math.cos(a) * dist, 0, Math.sin(a) * dist);
            BlockPos bp = BlockPos.containing(p);
            int y = s.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bp.getX(), bp.getZ());
            Vec3 ground = new Vec3(p.x, y, p.z);
            if (Math.abs(y - target.y) < 12 && AiBudget.tryPath(s.level()) && s.getNavigation().createPath(BlockPos.containing(ground), 1) != null) return ground;
            side = -side;
        }
        return null;
    }

    @Nullable
    private Vec3 findLosSpot(Contact c, Vec3 around, double radius) {
        Vec3 threatEye = c.lastKnownPos.add(0, 1.5, 0);
        for (int i = 0; i < 10; i++) {
            double a = s.getRandom().nextDouble() * Math.PI * 2;
            double r = 2 + s.getRandom().nextDouble() * radius;
            Vec3 p = around.add(Math.cos(a) * r, 0, Math.sin(a) * r);
            BlockPos bp = BlockPos.containing(p);
            int y = s.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bp.getX(), bp.getZ());
            Vec3 g = new Vec3(p.x, y, p.z);
            if (Math.abs(y - around.y) > 4) continue;
            if (!CoverFinder.blocked(s.level(), g.add(0, 1.6, 0), threatEye, s)) return g;
        }
        return null;
    }

    private void throwGrenade(Vec3 target) {
        grenadeCooldown = 200 + s.getRandom().nextInt(200);
        s.useGrenade();
        GrenadeEntity g = new GrenadeEntity(s.level(), s);
        Vec3 from = s.getEyePosition();
        Vec3 to = target.add(randomSpread(2.0 * (1.2 - s.smart())));
        Vec3 d = to.subtract(from);
        double horiz = d.horizontalDistance();
        double v = Math.sqrt(Math.max(1, horiz) * 0.05) * 1.18;
        Vec3 dirH = new Vec3(d.x, 0, d.z).normalize();
        g.setDeltaMovement(dirH.scale(v * 0.75).add(0, v * 0.66 + d.y * 0.02, 0));
        g.setPos(from);
        s.level().addFreshEntity(g);
        s.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        s.level().playSound(null, s.getX(), s.getY(), s.getZ(), net.minecraft.sounds.SoundEvents.WITCH_THROW,
                net.minecraft.sounds.SoundSource.HOSTILE, 0.8f, 0.9f);
    }
}
