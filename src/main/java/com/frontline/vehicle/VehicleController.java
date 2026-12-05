package com.frontline.vehicle;

import com.frontline.ai.Contact;
import com.frontline.command.BattleState;
import com.frontline.command.Order;
import com.frontline.compat.SuperbCompat;
import com.frontline.compat.SuperbCompat.Kind;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.UnitEnums.Mode;
import com.frontline.registry.ModAttachments;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import static com.frontline.compat.SuperbCompat.BACK;
import static com.frontline.compat.SuperbCompat.DOWN;
import static com.frontline.compat.SuperbCompat.FORWARD;
import static com.frontline.compat.SuperbCompat.LEFT;
import static com.frontline.compat.SuperbCompat.RIGHT;
import static com.frontline.compat.SuperbCompat.SPRINT;
import static com.frontline.compat.SuperbCompat.UP;

/**
 * Drives / flies a Superb Warfare vehicle whose driver seat holds a Frontline soldier. Called every server tick
 * for vehicles carrying a {@link VehicleAiData} attachment.
 *
 * <ul>
 *   <li>Ground: follows a path computed by the driver's own pathfinder, aligns, throttles, reverses out when stuck,
 *       stops to let the gunner fire, and keeps a stand-off distance according to its mode.</li>
 *   <li>Helicopter: holds an altitude above terrain with the collective, yaws toward its goal, pitches the nose
 *       down to fly forward, hovers (hover mode) to attack.</li>
 *   <li>Jet: takes off from the runway it was spawned on, climbs, flies patrol orbits, makes diving attack runs
 *       (Superb Warfare fires the pilot's weapon when the nose is on target), pulls out and re-attacks.</li>
 * </ul>
 */
public final class VehicleController {
    /** Sign conventions, verified against Superb Warfare 0.8.9.2 in a headless test; see VehicleSelfTest. */
    public static int TURN_SIGN = 1;      // +1: RIGHT key increases yaw
    public static int HELI_YAW_SIGN = 1;  // +1: positive mouse X increases yaw
    public static int PITCH_SIGN = 1;     // +1: positive mouse Y increases xRot (nose down)
    public static int ROLL_SIGN = 1;      // +1: positive mouse X increases roll

    // jet phases
    static final int J_PARKED = 0, J_ROLL = 1, J_CLIMB = 2, J_CRUISE = 3, J_ATTACK = 4, J_EGRESS = 5, J_APPROACH = 6, J_LANDED = 7;

    /** Fill {@link VehicleAiData#debug} (formatting it every tick for every aircraft costs real time); set by "vehicle info". */
    public static boolean debug;

    private VehicleController() {}

    public static void tick(Entity v, VehicleAiData d) {
        if (!(v.level() instanceof ServerLevel level) || !d.enabled || BattleState.isAiPaused()) return;
        if (SuperbCompat.isWreck(v)) {
            d.enabled = false;
            return;
        }
        Entity driver = SuperbCompat.driver(v);
        if (!(driver instanceof SoldierEntity pilot)) {
            // nobody (or a player) at the controls: don't touch inputs
            return;
        }
        if (d.home == null) d.home = v.position();
        if (d.team < 0) d.team = pilot.getTeamId();
        if (d.infiniteFuel && v.tickCount % 20 == 0) SuperbCompat.refuel(v, true);
        d.phaseTicks++;
        Contact target = bestTarget(v);
        switch (SuperbCompat.kind(v)) {
            case HELICOPTER -> heli(level, v, d, pilot, target);
            case JET -> jet(level, v, d, pilot, target);
            default -> ground(level, v, d, pilot, target);
        }
    }

    /** Is the jet in an attack run with the nose roughly on target (lets the pilot's guns fire)? */
    public static boolean pilotMayFire(Entity v) {
        VehicleAiData d = v.getExistingDataOrNull(ModAttachments.VEHICLE_AI);
        return d == null || d.flightPhase == J_ATTACK;
    }

    // ===================================================================== targets

    @Nullable
    private static Contact bestTarget(Entity v) {
        Contact best = null;
        for (Entity p : v.getPassengers()) {
            if (p instanceof SoldierEntity s) {
                Contact c = s.brain().primary();
                if (c != null && c.detected() && (best == null || c.distance < best.distance)) best = c;
            }
        }
        return best;
    }

    private static Mode mode(VehicleAiData d) {
        return Mode.byId(d.mode);
    }

    /** Where should the vehicle go right now? */
    @Nullable
    private static Vec3 goal(Entity v, VehicleAiData d, @Nullable Contact target, double standoff) {
        Order o = d.order;
        if (o != null && o.pos != null && (o.type == Order.Type.MOVE || o.type == Order.Type.ATTACK_MOVE || o.type == Order.Type.LAND)) {
            if (o.type == Order.Type.ATTACK_MOVE && target != null && target.visible) return engageGoal(v, target, standoff, mode(d));
            // helicopters stop in hover mode, which bleeds speed slowly: call it arrived a little further out
            boolean heli = SuperbCompat.kind(v) == SuperbCompat.Kind.HELICOPTER;
            if (horiz(v.position(), o.pos) < (heli ? 14 : 7) && o.type != Order.Type.LAND) {
                d.home = o.pos;
                d.order = null;
                return null;
            }
            return o.pos;
        }
        Mode m = mode(d);
        Vec3 home = d.home == null ? v.position() : d.home;
        boolean engages = m != Mode.HOLD && m != Mode.DEFEND && m != Mode.RETREAT && m != Mode.AMBUSH;
        if (target != null && !target.visible && !aircraft(v) && (engages || m == Mode.DEFEND)) {
            // known enemy out of sight (infantry hide from tanks): drive to a spot that has a line of fire on it
            Vec3 spot = losSpot(v, d, target, standoff, m == Mode.DEFEND ? home : null);
            if (spot != null) return horiz(v.position(), spot) < 3 ? null : spot;
        } else if (d.losSpot != null) {
            d.losSpot = null;
            d.losFor = null;
        }
        if (target != null && engages) {
            return engageGoal(v, target, standoff, m);
        }
        // DEFEND (the default for vehicles placed from the commander UI): hold the area, but manoeuvre inside it to get
        // a line of fire. Without this a defending tank sat still while infantry hid from it, and never fired.
        if (target != null && m == Mode.DEFEND && !aircraft(v)) {
            Vec3 g = engageGoal(v, target, standoff, m);
            if (g == null) return horiz(v.position(), home) > DEFEND_LEASH + 5 ? home : null;
            Vec3 off = g.subtract(home);
            double h = off.horizontalDistance();
            if (h > DEFEND_LEASH) g = home.add(off.x / h * DEFEND_LEASH, 0, off.z / h * DEFEND_LEASH);
            return horiz(v.position(), g) < 4 ? null : g;
        }
        if (m == Mode.PATROL && target == null) {
            if (d.patrolPoint == null || v.position().distanceToSqr(d.patrolPoint) < 64) {
                double a = v.level().random.nextDouble() * Math.PI * 2;
                double r = 20 + v.level().random.nextDouble() * 40;
                d.patrolPoint = home.add(Math.cos(a) * r, 0, Math.sin(a) * r);
            }
            return d.patrolPoint;
        }
        double slack = SuperbCompat.kind(v) == SuperbCompat.Kind.HELICOPTER ? 10 : 0;
        if (horiz(v.position(), home) > (m == Mode.DEFEND ? 15 : 10) + slack) return home;
        return null;
    }

    private static Vec3 engageGoal(Entity v, Contact t, double standoff, Mode m) {
        Vec3 tp = t.lastKnownPos;
        Vec3 from = v.position().subtract(tp);
        double dist = from.horizontalDistance();
        if (dist < standoff * 1.1 && t.visible) return null; // in range: hold and shoot
        Vec3 dir = dist < 1 ? new Vec3(1, 0, 0) : new Vec3(from.x / dist, 0, from.z / dist);
        if (m == Mode.FLANK) dir = new Vec3(-dir.z, 0, dir.x).add(dir).normalize();
        // known but hidden (infantry take cover from tanks): close in to regain sight instead of waiting at stand-off
        double want = t.visible || aircraft(v) ? standoff : Math.min(standoff, Math.max(12, dist * 0.5));
        return tp.add(dir.scale(want));
    }

    /**
     * Nearest reachable-looking ground spot with a clear line from turret height to where the contact was last known,
     * sampled on rings around the contact; with {@code leashCentre} only spots within {@link #DEFEND_LEASH} of it.
     * Cached for a couple of seconds per contact. Null when there is none.
     */
    @Nullable
    private static Vec3 losSpot(Entity v, VehicleAiData d, Contact t, double standoff, @Nullable Vec3 leashCentre) {
        if (d.losFor != null && d.losFor.equals(t.entity.getUUID()) && d.losTicks-- > 0) return d.losSpot;
        d.losFor = t.entity.getUUID();
        d.losTicks = 40;
        d.losSpot = null;
        net.minecraft.world.level.Level level = v.level();
        // the crew saw where the enemy went to ground: if it ducked behind something nearby, look for that spot
        Vec3 known = t.entity.position().distanceTo(t.lastKnownPos) < 8 ? t.entity.position() : t.lastKnownPos;
        Vec3 aim = known.add(0, 1.0, 0);
        double best = Double.MAX_VALUE;
        for (double r : new double[]{12, 20, 28, 36, standoff}) {
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8;
                double x = known.x + Math.cos(a) * r, z = known.z + Math.sin(a) * r;
                if (leashCentre != null && horiz(leashCentre, new Vec3(x, 0, z)) > DEFEND_LEASH) continue;
                BlockPos bp = BlockPos.containing(x, 0, z);
                if (!level.hasChunkAt(bp)) continue;
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bp.getX(), bp.getZ());
                if (Math.abs(y - v.getY()) > 6) continue;
                Vec3 ground = new Vec3(x, y, z);
                if (!level.getFluidState(BlockPos.containing(ground).below()).isEmpty()) continue;
                double cost = horiz(v.position(), ground);
                if (cost >= best) continue;
                if (com.frontline.ai.FastRay.blocked(level, ground.add(0, 2.5, 0), aim)) continue;
                best = cost;
                d.losSpot = ground;
            }
        }
        return d.losSpot;
    }

    /** How far a DEFEND-mode vehicle may leave its anchor to get a shot. */
    private static final double DEFEND_LEASH = 24;

    private static boolean aircraft(Entity v) {
        Kind k = SuperbCompat.kind(v);
        return k == Kind.HELICOPTER || k == Kind.JET;
    }

    /** Key that brakes: reverse while rolling forward, forward while rolling backward, none when (nearly) stopped. */
    private static short brakeKey(Entity v, double threshold) {
        Vec3 fwd = Vec3.directionFromRotation(0, v.getYRot());
        Vec3 vel = v.getDeltaMovement();
        double along = vel.x * fwd.x + vel.z * fwd.z;
        return along > threshold ? BACK : along < -threshold ? FORWARD : 0;
    }

    // ===================================================================== ground

    private static void ground(ServerLevel level, Entity v, VehicleAiData d, SoldierEntity driver, @Nullable Contact target) {
        SuperbCompat.startEngine(v);
        if (!SuperbCompat.engineReady(v)) {
            // engine still starting (Frontline Combat Pack: a few seconds); input is ignored until it runs
            SuperbCompat.drive(v, (short) 0);
            return;
        }
        boolean tracked = SuperbCompat.kind(v) == Kind.TRACKED;
        double standoff = tracked ? 45 : 30;
        Vec3 goal = goal(v, d, target, standoff);
        Vec3 vel = v.getDeltaMovement();
        double speed = vel.horizontalDistance();

        // recovering from being stuck: reverse while turning
        if (d.recoverTicks > 0) {
            d.recoverTicks--;
            SuperbCompat.drive(v, (short) (BACK | d.recoverTurn));
            return;
        }
        if (goal == null) {
            SuperbCompat.drive(v, brakeKey(v, 0.05));
            d.path = null;
            return;
        }
        // path planning with the driver's pathfinder (gives routes around buildings and water)
        if (d.path == null || d.path.isDone() || --d.repathTicks <= 0) {
            if (com.frontline.ai.AiBudget.tryPath(level)) {
                d.repathTicks = 60;
                d.path = driver.getNavigation().createPath(BlockPos.containing(goal), 3);
            } else {
                d.repathTicks = 1;   // path budget spent this tick: keep the old path (or head straight for the goal)
            }
        }
        Vec3 waypoint = goal;
        if (d.path != null) {
            double myGoalDist = horiz(v.position(), goal);
            while (!d.path.isDone()) {
                Node n = d.path.getNextNode();
                Vec3 np = new Vec3(n.x + 0.5, n.y, n.z + 0.5);
                boolean reached = np.distanceToSqr(v.position()) < 25;
                boolean passed = horiz(np, goal) > myGoalDist + 1.5; // node is behind us relative to the goal
                if ((reached || passed) && d.path.getNextNodeIndex() < d.path.getNodeCount() - 1) d.path.advance();
                else {
                    waypoint = lookAhead(d.path, v.position(), 8);
                    break;
                }
            }
        }
        double dist = horiz(v.position(), goal);
        float desiredYaw = yawTo(v.position(), waypoint);
        float yawErr = Mth.wrapDegrees(desiredYaw - v.getYRot());
        boolean behind = Math.abs(yawErr) > 120 && dist < 18;
        short keys = 0;
        if (behind) {
            // short reverse instead of a three-point turn
            keys |= BACK;
            float revErr = Mth.wrapDegrees(yawErr + 180);
            keys |= turnBits(-revErr);
        } else {
            keys |= turnBits(yawErr);
            boolean pivot = tracked && Math.abs(yawErr) > 50;
            if (!pivot) keys |= FORWARD;
            // slow down for sharp turns and when arriving
            if (Math.abs(yawErr) > 35 && speed > 0.25 && !tracked) keys &= ~FORWARD;
            double brakeDist = 5 + speed * 28;
            if (dist < brakeDist && speed > 0.12) keys = (short) ((keys & ~FORWARD) | BACK);
            else if (dist < brakeDist * 1.5 && speed > 0.3) keys &= ~FORWARD;
        }
        // let the gunner shoot from a stable platform when the enemy is visible and in range
        if (target != null && target.visible && target.distance < standoff * 1.2 && mode(d) != Mode.FLANK
                && (d.order == null || d.order.type != Order.Type.MOVE)) {
            keys = (short) (keys & ~(FORWARD | BACK));
            keys |= brakeKey(v, 0.08);
        }
        SuperbCompat.drive(v, keys);
        // stuck detection
        if ((keys & FORWARD) != 0) {
            if (d.phaseTicks % 40 == 0) {
                if (v.position().distanceTo(d.lastPos) < 1.2) d.stuckTicks++;
                else d.stuckTicks = 0;
                d.lastPos = v.position();
                if (d.stuckTicks >= 2) {
                    d.stuckTicks = 0;
                    d.recoverTicks = 30;
                    d.recoverTurn = yawErr > 0 ? LEFT : RIGHT;
                    d.path = null;
                }
            }
        }
    }

    private static Vec3 lookAhead(Path path, Vec3 from, double minDist) {
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            Node n = path.getNode(i);
            Vec3 p = new Vec3(n.x + 0.5, n.y, n.z + 0.5);
            if (p.distanceTo(from) >= minDist) return p;
        }
        Node last = path.getEndNode();
        return last == null ? from : new Vec3(last.x + 0.5, last.y, last.z + 0.5);
    }

    private static short turnBits(float yawErr) {
        if (Math.abs(yawErr) < 5) return 0;
        boolean right = (yawErr > 0) == (TURN_SIGN > 0);
        return right ? RIGHT : LEFT;
    }

    // ===================================================================== helicopter

    private static void heli(ServerLevel level, Entity v, VehicleAiData d, SoldierEntity pilot, @Nullable Contact target) {
        SuperbCompat.startEngine(v);
        boolean landing = d.order != null && d.order.type == Order.Type.LAND;
        double attackStandoff = 55;
        Vec3 goal = goal(v, d, target, attackStandoff);
        Vec3 pos = v.position();
        Vec3 vel = v.getDeltaMovement();
        double ground = terrainUnder(level, pos, vel, 3);
        double cruise = d.cruiseAltitude;
        double desiredY;
        boolean attacking = target != null && target.visible && (goal == null || horiz(pos, target.lastKnownPos) < attackStandoff * 1.3);
        // Pilot-aimed (fixed, forward) guns: Superb only fires when the barrel is within a few degrees of the target, so
        // fly gun runs: nose down onto the target while closing, break away when close, come around again.
        Vec3 strafeAim = null;
        if (attacking && !landing && SuperbCompat.hasWeaponAt(v, 0)) {
            double hd = horiz(pos, target.lastKnownPos);
            if (d.strafeBreak > 0) {
                d.strafeBreak--;
                attacking = false;
                Vec3 away = new Vec3(pos.x - target.lastKnownPos.x, 0, pos.z - target.lastKnownPos.z);
                away = away.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : away.normalize();
                goal = target.lastKnownPos.add(away.scale(45));
            } else if (hd < 20) {
                d.strafeBreak = 60;
            } else {
                strafeAim = target.entity.getBoundingBox().getCenter();
            }
        } else if (d.strafeBreak > 0) {
            d.strafeBreak--;
        }
        if (landing && goal != null && horiz(pos, goal) < 12) {
            desiredY = terrainUnder(level, goal, Vec3.ZERO, 0) + 0.5;
        } else if (attacking) {
            desiredY = Math.max(ground + 10, target.lastKnownPos.y + 12);
        } else {
            desiredY = ground + cruise;
        }
        if (!SuperbCompat.engineReady(v)) {
            SuperbCompat.drive(v, (short) 0);
            return;
        }
        // ----- vertical: collective
        double altErr = desiredY - pos.y;
        double wantVy = Mth.clamp(altErr * 0.06, -0.28, 0.35);
        short keys = 0;
        if (vel.y < wantVy - 0.02) keys |= FORWARD;      // W = more collective on Superb helicopters
        else if (vel.y > wantVy + 0.03) keys |= BACK;    // S = less
        // ----- heading
        Vec3 face = attacking ? target.lastKnownPos : goal;
        float yawErr = face == null ? 0 : Mth.wrapDegrees(yawTo(pos, face) - v.getYRot());
        double dist = goal == null ? 0 : horiz(pos, goal);
        double hSpeed = vel.horizontalDistance();
        // Moving fast the wrong way: point the nose along the motion and flare (pitch up) until slow, THEN turn.
        // Turning first turns forward speed into sideways drift the pitch can't brake, and the helicopter orbits.
        float velYaw = (float) (Mth.atan2(-vel.x, vel.z) * Mth.RAD_TO_DEG);
        // yaw input also banks the airframe, which makes it slide sideways: judge by where it is actually going
        float driftErr = face == null ? 180 : Mth.wrapDegrees(yawTo(pos, face) - velYaw);
        boolean flare = hSpeed > 0.3 && Math.abs(driftErr) > 35;
        float headingErr = flare ? Mth.wrapDegrees(velYaw - v.getYRot()) : yawErr;
        // Superb helicopters turn ~0.2 deg/tick per unit of mouse X (re-sent every tick): P-control on heading
        float yawRate = Mth.wrapDegrees(v.getYRot() - v.yRotO);
        double mouseX = Mth.clamp(headingErr * 0.4 - yawRate * 1.5, -8, 8) * HELI_YAW_SIGN;
        // ----- forward speed: nose down to move, nose up to brake
        Vec3 fwd = Vec3.directionFromRotation(0, v.getYRot());
        double fwdSpeed = vel.x * fwd.x + vel.z * fwd.z;
        // speed the helicopter can still stop from (flare deceleration is only ~0.006 blocks/tick^2)
        double wantSpeed = goal == null || attacking || dist < 3 ? 0 : Mth.clamp(Math.sqrt(0.012 * Math.max(0, dist - 2)), 0.12, 1.2);
        wantSpeed *= Math.max(0, 1 - Math.abs(yawErr) / 35.0);
        if (flare) wantSpeed = 0;
        if (pos.y - ground < 6 && !landing) wantSpeed *= 0.3; // climb before cruising
        double desiredPitch = Mth.clamp((wantSpeed - fwdSpeed) * 35, -18, 22);
        if (strafeAim != null) {
            // steer by where the guns actually point (they're not exactly on the airframe's axis)
            Vec3[] gun = SuperbCompat.gunAim(v, pilot);
            Vec3 from = gun != null ? gun[0] : pos.add(0, 1, 0);
            Vec3 need = strafeAim.subtract(from);
            double needPitch = -Math.toDegrees(Math.atan2(need.y, need.horizontalDistance()));   // + = below us
            float needYaw = (float) (Mth.atan2(-need.x, need.z) * Mth.RAD_TO_DEG);
            double gunPitch = v.getXRot();
            float gunYaw = v.getYRot();
            if (gun != null) {
                gunPitch = -Math.toDegrees(Math.atan2(gun[1].y, gun[1].horizontalDistance()));
                gunYaw = (float) (Mth.atan2(-gun[1].x, gun[1].z) * Mth.RAD_TO_DEG);
                double aimErr = Math.toDegrees(Math.acos(Mth.clamp(gun[1].dot(need.normalize()), -1, 1)));
                if (debug) d.debug = String.format("aimErr=%.1f needP=%.1f gunP=%.1f yawE=%.1f ", aimErr, needPitch, gunPitch, Mth.wrapDegrees(needYaw - gunYaw));
                // Superb's own trigger wants < 4 deg; a pilot on a gun run walks the rounds in a little earlier
                if (aimErr >= 4 && aimErr < 7 && need.length() < 90 && pilot.getFireDiscipline() != com.frontline.entity.UnitEnums.FireDiscipline.HOLD_FIRE)
                    SuperbCompat.fireSeat(v, pilot, target.entity);
            }
            // too fast -> a little shallower so we don't overrun the target
            desiredPitch = Mth.clamp(v.getXRot() + (needPitch - gunPitch) - Math.max(0, fwdSpeed - 0.8) * 15, -5, 45);
            float aimYawErr = Mth.wrapDegrees(needYaw - gunYaw);
            mouseX = Mth.clamp(aimYawErr * 0.6 - yawRate * 1.5, -8, 8) * HELI_YAW_SIGN;
        }
        double mouseY = strafeAim != null
                ? Mth.clamp((desiredPitch - v.getXRot()) / 2.5, -8, 8) * PITCH_SIGN
                : Mth.clamp((desiredPitch - v.getXRot()) / 4.0, -4, 4) * PITCH_SIGN;
        SuperbCompat.setHover(v, strafeAim == null && (goal == null || attacking || dist < 20));
        if (strafeAim == null && debug) d.debug = String.format("yawErr=%.0f flare=%s want=%.2f fwd=%.2f h=%.2f dPitch=%.1f mx=%.2f my=%.2f dist=%.0f", yawErr, flare, wantSpeed, fwdSpeed, hSpeed, desiredPitch, mouseX, mouseY, dist);
        SuperbCompat.mouse(v, mouseX, mouseY);
        SuperbCompat.drive(v, keys);
        if (landing && goal != null && horiz(pos, goal) < 6 && pos.y - ground < 1.5) {
            d.order = null;
            d.home = pos;
        }
    }

    // ===================================================================== jet

    private static void jet(ServerLevel level, Entity v, VehicleAiData d, SoldierEntity pilot, @Nullable Contact target) {
        SuperbCompat.startEngine(v);
        Vec3 pos = v.position();
        Vec3 vel = v.getDeltaMovement();
        // on the ground Superb moves aircraft by position, not delta movement: use what actually happened
        double speed = Math.max(vel.length(), new Vec3(v.getX() - v.xo, v.getY() - v.yo, v.getZ() - v.zo).length());
        double ground = terrainUnder(level, pos, vel, 6);
        double agl = pos.y - ground;
        double cruiseAgl = Math.max(50, d.cruiseAltitude * 3);
        Vec3 rwS = d.runwayStart == null ? (d.home == null ? pos : d.home) : d.runwayStart;
        Vec3 rwE = d.runwayEnd == null ? rwS.add(Vec3.directionFromRotation(0, v.getYRot()).scale(120)) : d.runwayEnd;
        float runwayYaw = yawTo(rwS, rwE);

        short keys = 0;
        double desiredPitch = 0;   // negative = nose up
        double desiredRoll = 0;
        Vec3 aim = null;

        if (!SuperbCompat.engineReady(v)) {
            SuperbCompat.drive(v, (short) 0);
            return;
        }
        if (d.order != null && d.order.type == Order.Type.LAND && d.flightPhase != J_APPROACH && d.flightPhase != J_LANDED) {
            setPhase(d, J_APPROACH);
            d.approachLeg = 0;
        }
        switch (d.flightPhase) {
            case J_PARKED -> {
                if (target != null || d.order != null || mode(d) != Mode.HOLD) setPhase(d, J_ROLL);
            }
            case J_ROLL -> {
                keys |= FORWARD | SPRINT;
                float yawErr = Mth.wrapDegrees(runwayYaw - v.getYRot());
                keys |= turnBits(yawErr); // rudder / nose-wheel steering on the ground
                double runLen = rwS.distanceTo(rwE);
                double along = pos.subtract(rwS).dot(rwE.subtract(rwS).normalize());
                if (speed > 1.3 || along > runLen * 0.75) desiredPitch = -14; // rotate
                if (agl > 6) setPhase(d, J_CLIMB);
            }
            case J_CLIMB -> {
                keys |= FORWARD | SPRINT;
                desiredPitch = -18;
                if (agl > 12 && !d.gearUp) {
                    keys |= UP; // gear up
                    d.gearUp = true;
                }
                aim = pos.add(Vec3.directionFromRotation(0, runwayYaw).scale(200));
                if (agl > cruiseAgl * 0.7) setPhase(d, J_CRUISE);
            }
            case J_CRUISE -> {
                keys |= FORWARD;
                Vec3 g = goal(v, d, null, 0);
                Vec3 center = g != null ? g : (d.home == null ? rwE : d.home);
                if (target != null && target.detected()) {
                    double td = horiz(pos, target.lastKnownPos);
                    float toTarget = Mth.wrapDegrees(yawTo(pos, target.lastKnownPos) - v.getYRot());
                    if (td > 140 && Math.abs(toTarget) < 25) setPhase(d, J_ATTACK);
                    else if (td < 140) aim = pos.add(pos.subtract(target.lastKnownPos).multiply(1, 0, 1).normalize().scale(300)); // extend away
                    else aim = target.lastKnownPos;
                } else {
                    // orbit around the objective
                    Vec3 r = pos.subtract(center).multiply(1, 0, 1);
                    double rad = r.length();
                    Vec3 tangent = rad < 1 ? Vec3.directionFromRotation(0, v.getYRot()) : new Vec3(-r.z / rad, 0, r.x / rad);
                    Vec3 inward = rad < 1 ? Vec3.ZERO : r.normalize().scale(-(rad - 150) / 150.0);
                    aim = pos.add(tangent.add(inward).normalize().scale(100));
                }
                desiredPitch = Mth.clamp(-(ground + cruiseAgl - pos.y) * 0.25, -15, 12);
            }
            case J_ATTACK -> {
                if (target == null) {
                    setPhase(d, J_EGRESS);
                    break;
                }
                Vec3 tp = target.aimPoint();
                aim = tp;
                double td = pos.distanceTo(tp);
                Vec3 to = tp.subtract(pos);
                double divePitch = Math.toDegrees(-Math.atan2(to.y, to.horizontalDistance())); // positive when target below
                desiredPitch = Mth.clamp(divePitch, -10, 45);
                // correct for the gun's boresight and help the trigger (Superb's own fires only inside 4 deg)
                Vec3[] gun = SuperbCompat.gunAim(v, pilot);
                if (gun != null) {
                    Vec3 need = tp.subtract(gun[0]);
                    double needPitch = -Math.toDegrees(Math.atan2(need.y, need.horizontalDistance()));
                    double gunPitch = -Math.toDegrees(Math.atan2(gun[1].y, gun[1].horizontalDistance()));
                    desiredPitch = Mth.clamp(v.getXRot() + (needPitch - gunPitch), -10, 45);
                    double aimErr = Math.toDegrees(Math.acos(Mth.clamp(gun[1].dot(need.normalize()), -1, 1)));
                    d.lastAimErr = aimErr;
                    if (aimErr >= 4 && aimErr < 8 && need.length() < 160
                            && pilot.getFireDiscipline() != com.frontline.entity.UnitEnums.FireDiscipline.HOLD_FIRE)
                        d.lastFire = SuperbCompat.fireSeat(v, pilot, target.entity);
                }
                // slow the dive down for more time on target (throttle back / airbrake)
                keys |= speed > 2.2 ? BACK : speed < 1.6 ? FORWARD : 0;
                if (td < 45 || agl < 22 || d.phaseTicks > 300) setPhase(d, J_EGRESS);
            }
            case J_EGRESS -> {
                keys |= FORWARD | SPRINT;
                desiredPitch = -20;
                aim = pos.add(Vec3.directionFromRotation(0, v.getYRot()).scale(200));
                if (d.phaseTicks > 70 && agl > cruiseAgl * 0.6) setPhase(d, J_CRUISE);
            }
            case J_APPROACH -> {
                // legs: 0 fly to an entry point 300 blocks before the runway, 1 intercept the extended centreline,
                // 2 final: glide, flare, brake. Altitude is only given up on final.
                Vec3 dir = rwE.subtract(rwS).multiply(1, 0, 1).normalize();
                double runLen = rwS.distanceTo(rwE);
                Vec3 entry = rwS.subtract(dir.scale(700)).add(0, 50, 0);
                Vec3 rel = pos.subtract(rwS);
                double alongS = rel.x * dir.x + rel.z * dir.z;
                double lateral = Math.abs(rel.x * dir.z - rel.z * dir.x);
                float headingOff = Math.abs(Mth.wrapDegrees(runwayYaw - v.getYRot()));
                if (d.approachLeg == 2 && !v.onGround() && d.phaseTicks > 40
                        && (lateral > 90 || headingOff > 60 || alongS > runLen * 0.6 || (alongS > -60 && lateral > 20))) {
                    d.approachLeg = 0; // go around
                    d.phaseTicks = 0;
                }
                if (d.approachLeg < 2) {
                    double patternY = entry.y;
                    if (d.approachLeg == 0) {
                        aim = entry;
                        if (horiz(pos, entry) < 160) {
                            d.approachLeg = 1;
                            d.phaseTicks = 0;
                        }
                    } else {
                        // a point on the centreline ahead of our projection onto it: converges smoothly
                        // look-ahead proportional to the offset: a steady ~35 deg intercept that flattens out near the line
                        aim = rwS.add(dir.scale(Mth.clamp(alongS + Mth.clamp(lateral * 1.5, 150, 420), -1200, 0)));
                        if (headingOff < 35 && lateral < 70 && alongS < -120) {
                            d.approachLeg = 2;
                            d.phaseTicks = 0;
                        }
                        if (alongS > -120 || d.phaseTicks > 1200) { // overshot the runway start: start over
                            d.approachLeg = 0;
                            d.phaseTicks = 0;
                        }
                    }
                    desiredPitch = Mth.clamp(-(patternY - pos.y) * 0.2, -10, 10);
                    // Superb's throttle decays without input and a slow jet has no lift: keep pressing it
                    keys |= speed > (d.approachLeg == 1 ? 2.0 : 2.4) ? BACK : FORWARD;
                    if (agl < 30) {
                        desiredPitch = -15;
                        keys |= FORWARD | SPRINT;
                    }
                } else {
                    Vec3 onLine = rwS.add(dir.scale(alongS + Mth.clamp(-alongS * 0.6, 60, 220)));
                    aim = v.onGround() ? rwE : onLine;
                    double glideY = rwS.y + Math.max(0, -alongS) * 0.1;
                    desiredPitch = Mth.clamp(-(glideY - pos.y) * 0.3, -8, 8);
                    if (agl > 6) {
                        if (speed > 2.1) keys |= BACK;
                        else if (speed < 1.8) keys |= FORWARD;
                        if (pos.y < glideY - 6) keys |= FORWARD | SPRINT; // low on the glide path: power up
                    } else if (speed > 1.2) keys |= BACK;
                    if (agl < 25 && d.gearUp) {
                        keys |= UP; // gear down
                        d.gearUp = false;
                    }
                    if (agl < 3) desiredPitch = -4; // flare
                    if (v.onGround()) {
                        keys = BACK;
                        SuperbCompat.brake(v, 0.93);
                        if (speed < 0.05) {
                            setPhase(d, J_LANDED);
                            d.order = null;
                            d.approachLeg = 0;
                        }
                    }
                }
            }
            case J_LANDED -> {
                SuperbCompat.brake(v, 0.8);
                SuperbCompat.drive(v, speed > 0.02 ? BACK : 0);
                if (d.order != null || target != null) setPhase(d, J_ROLL);
                return;
            }
            default -> setPhase(d, J_ROLL);
        }
        // terrain safety
        double ahead = terrainUnder(level, pos, vel, 40);
        if (d.flightPhase >= J_CLIMB && d.flightPhase != J_APPROACH && pos.y - ahead < 30) {
            desiredPitch = Math.min(desiredPitch, -25);
            keys |= FORWARD | SPRINT;
            if (d.flightPhase == J_ATTACK) setPhase(d, J_EGRESS);
        }
        // bank-to-turn toward aim point
        if (aim != null && !v.onGround()) {
            float yawErr = Mth.wrapDegrees(yawTo(pos, aim) - v.getYRot());
            desiredRoll = Mth.clamp(yawErr * 1.6, -65, 65);
            if (d.flightPhase == J_ATTACK && Math.abs(yawErr) < 8) desiredRoll = yawErr * 3;
            desiredPitch -= Math.abs(SuperbCompat.roll(v)) / 65.0 * 6; // pull through turns
        }
        // mouse values are re-sent every tick and act as rates: P on angle with rate damping
        float roll = SuperbCompat.roll(v);
        float rollRate = roll - d.lastRoll;
        d.lastRoll = roll;
        double mouseX = Mth.clamp((desiredRoll - roll) / 6.0 - rollRate * 0.8, -8, 8) * ROLL_SIGN;
        double mouseY = d.flightPhase == J_ATTACK
                ? Mth.clamp((desiredPitch - v.getXRot()) / 2.5, -10, 10) * PITCH_SIGN
                : Mth.clamp((desiredPitch - v.getXRot()) / 4.0, -6, 6) * PITCH_SIGN;
        if (debug) d.debug = String.format("dRoll=%.0f roll=%.0f dPitch=%.0f pitch=%.0f spd=%.2f agl=%.0f aimErr=%.1f fire=%d", desiredRoll, roll, desiredPitch, v.getXRot(), speed, agl, d.lastAimErr, d.lastFire);
        SuperbCompat.mouse(v, mouseX, mouseY);
        SuperbCompat.drive(v, keys);
    }

    private static void setPhase(VehicleAiData d, int phase) {
        d.flightPhase = phase;
        d.phaseTicks = 0;
    }

    // ===================================================================== math

    static float yawTo(Vec3 from, Vec3 to) {
        return (float) (Mth.atan2(to.z - from.z, to.x - from.x) * Mth.RAD_TO_DEG) - 90f;
    }

    static double horiz(Vec3 a, Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Highest terrain under the vehicle and along its velocity for {@code lookAheadTicks}. */
    static double terrainUnder(ServerLevel level, Vec3 pos, Vec3 vel, int lookAheadTicks) {
        double max = level.getMinBuildHeight();
        int steps = Math.max(1, lookAheadTicks / 5);
        for (int i = 0; i <= steps; i++) {
            Vec3 p = pos.add(vel.multiply(1, 0, 1).scale(i * 5.0));
            BlockPos bp = BlockPos.containing(p);
            if (!level.hasChunkAt(bp)) continue;
            max = Math.max(max, level.getHeight(Heightmap.Types.MOTION_BLOCKING, bp.getX(), bp.getZ()));
        }
        return max;
    }
}
