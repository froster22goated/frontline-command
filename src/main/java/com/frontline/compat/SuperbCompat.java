package com.frontline.compat;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.frontline.entity.SoldierEntity;
import com.frontline.registry.ModAttachments;
import com.frontline.vehicle.VehicleAiData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Thin, defensive wrapper around Superb Warfare 0.8.9.x. Only class-loaded when Superb Warfare is present.
 *
 * <p>Superb Warfare already lets a {@code Mob} sitting in a gunner seat aim and fire that seat's weapon at
 * {@code mob.getTarget()} (VehicleEntity#baseTick). So crew combat = pick a target and hand it over; driving and
 * flying are done through {@link VehicleEntity#processInput(short)} (the same key mask a player sends) and
 * {@link VehicleEntity#mouseInput(double, double)}.
 */
public final class SuperbCompat {
    public static final short LEFT = 1, RIGHT = 2, FORWARD = 4, BACK = 8, UP = 16, DOWN = 32, DECOY = 64, FIRE = 128, SPRINT = 256;

    public enum Kind { GROUND, TRACKED, BOAT, HELICOPTER, JET, OTHER }

    private SuperbCompat() {}

    public static boolean isVehicle(Entity e) {
        return e instanceof VehicleEntity;
    }

    public static boolean isWreck(Entity e) {
        try {
            return e instanceof VehicleEntity v && v.isWreck();
        } catch (Throwable t) {
            return false;
        }
    }

    public static Kind kind(Entity e) {
        if (!(e instanceof VehicleEntity v)) return Kind.OTHER;
        EngineInfo info;
        try {
            info = v.getEngineInfo();
        } catch (Throwable t) {
            info = null;
        }
        if (info == null) {
            // engine info is parsed lazily on the first tick; the vehicle's data file already says what it is
            try {
                return switch (v.computed().getEngineType()) {
                    case HELICOPTER -> Kind.HELICOPTER;
                    case AIRCRAFT -> Kind.JET;
                    case TRACK -> Kind.TRACKED;
                    case SHIP -> Kind.BOAT;
                    case WHEEL -> Kind.GROUND;
                    default -> Kind.OTHER;
                };
            } catch (Throwable t) {
                return Kind.OTHER;
            }
        }
        // order matters: Aircraft extends Helicopter, Track extends Wheel
        if (info instanceof EngineInfo.Aircraft) return Kind.JET;
        if (info instanceof EngineInfo.Helicopter) return Kind.HELICOPTER;
        if (info instanceof EngineInfo.Track) return Kind.TRACKED;
        if (info instanceof EngineInfo.Ship) return Kind.BOAT;
        if (info instanceof EngineInfo.Wheel) return Kind.GROUND;
        return Kind.OTHER;
    }

    public static int vehicleTeam(Entity e) {
        VehicleAiData d = e.getExistingDataOrNull(ModAttachments.VEHICLE_AI);
        return d == null ? -1 : d.team;
    }

    public static int seats(Entity e) {
        return e instanceof VehicleEntity v ? Math.max(1, v.getMaxPassengers()) : 1;
    }

    public static int seatOf(Entity vehicle, Entity passenger) {
        return vehicle instanceof VehicleEntity v ? v.getSeatIndex(passenger) : -1;
    }

    @Nullable
    public static Entity driver(Entity vehicle) {
        if (!(vehicle instanceof VehicleEntity v)) return null;
        try {
            return v.getNthEntity(0);
        } catch (Throwable t) {
            return vehicle.getFirstPassenger();
        }
    }

    public static boolean hasWeaponAt(Entity vehicle, int seat) {
        try {
            return vehicle instanceof VehicleEntity v && v.getGunData(seat) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Put a soldier into the next free seat. */
    public static boolean board(SoldierEntity s, Entity vehicle) {
        if (!(vehicle instanceof VehicleEntity v) || v.isWreck()) return false;
        if (vehicle.getPassengers().size() >= seats(vehicle)) return false;
        boolean ok = s.startRiding(vehicle, true);
        if (ok) {
            VehicleAiData d = vehicle.getData(ModAttachments.VEHICLE_AI);
            if (d.team < 0) d.team = s.getTeamId();
            if (!d.enabled) {
                d.enabled = true;
                d.smartness = s.getSmartness();
                if (d.home == null) d.home = vehicle.position();
            }
        }
        return ok;
    }

    /**
     * Crew combat. A soldier in a weapon seat gets the target as its Mob target, and the vehicle's AI turret
     * fields point at it, Superb Warfare then traverses the turret and fires when the barrel is on target.
     */
    public static void crewEngage(SoldierEntity s, Entity vehicleEntity, @Nullable Entity target, float smart) {
        if (!(vehicleEntity instanceof VehicleEntity v)) return;
        int seat = v.getSeatIndex(s);
        LivingEntity living = target == null ? null : asLiving(target);
        boolean armed = seat >= 0 && v.getGunData(seat) != null;
        if (!armed || target == null || living == null) {
            if (s.getTarget() != null) s.setTarget(null);
            if (seat == v.getTurretControllerIndex()) v.setAiTurretTargetUUID("");
            if (seat == v.getPassengerWeaponStationControllerIndex()) v.setAiPassengerWeaponTargetUUID("");
            return;
        }
        // Fixed-wing pilots only get a target during an attack run (the controller decides that)
        if (seat == 0 && kind(v) == Kind.JET && !com.frontline.vehicle.VehicleController.pilotMayFire(v)) {
            s.setTarget(null);
            return;
        }
        s.setTarget(living);
        String uuid = target.getUUID().toString();
        if (seat == v.getTurretControllerIndex()) v.setAiTurretTargetUUID(uuid);
        if (seat == v.getPassengerWeaponStationControllerIndex()) v.setAiPassengerWeaponTargetUUID(uuid);
    }

    /** Mob targets must be living: for a vehicle target use one of its crew (the aim point is inside the hull). */
    @Nullable
    private static LivingEntity asLiving(Entity target) {
        if (target instanceof LivingEntity le) return le;
        for (Entity p : target.getPassengers()) if (p instanceof LivingEntity le) return le;
        return null;
    }

    public static void drive(Entity vehicle, short keys) {
        if (vehicle instanceof VehicleEntity v) v.processInput(keys);
    }

    public static void mouse(Entity vehicle, double x, double y) {
        if (vehicle instanceof VehicleEntity v) v.mouseInput(x, y);
    }

    public static void startEngine(Entity vehicle) {
        // Frontline Combat Pack vehicles have their own hold-to-start engine that blocks input until running
        if (FcpCompat.manages(vehicle)) {
            FcpCompat.holdStart(vehicle);
            return;
        }
        if (vehicle instanceof VehicleEntity v && !v.getEngineStart()) v.setEngineStart(true);
    }

    public static boolean engineReady(Entity vehicle) {
        if (FcpCompat.manages(vehicle)) return FcpCompat.running(vehicle);
        try {
            return !(vehicle instanceof VehicleEntity v) || v.getEngineStartOver() || v.getEngineStart();
        } catch (Throwable t) {
            return true;
        }
    }

    public static void setHover(Entity vehicle, boolean hover) {
        try {
            if (vehicle instanceof VehicleEntity v && v.getHoverMode() != hover) v.setHoverMode(hover);
        } catch (Throwable ignored) {
        }
    }

    /** Fill the vehicle's battery / fuel. */
    public static void refuel(Entity vehicle, boolean onlyWhenLow) {
        try {
            if (vehicle instanceof VehicleEntity v && v.hasEnergyStorage()) {
                int max = v.getMaxEnergy();
                if (max > 0 && (!onlyWhenLow || v.getEnergy() < max / 2)) v.setEnergy(max);
            }
        } catch (Throwable ignored) {
        }
    }

    public static float energy(Entity vehicle) {
        try {
            if (vehicle instanceof VehicleEntity v && v.getMaxEnergy() > 0) return v.getEnergy() / (float) v.getMaxEnergy();
        } catch (Throwable ignored) {
        }
        return 1f;
    }

    /** Where the weapon of {@code shooter}'s seat fires from and points to, or null. */
    @Nullable
    public static Vec3[] gunAim(Entity vehicle, Entity shooter) {
        try {
            if (vehicle instanceof VehicleEntity v && v.getGunData(v.getSeatIndex(shooter)) != null)
                return new Vec3[]{v.getShootPos(shooter, 1f), v.getShootDirectionForHud(shooter, 1f).normalize()};
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Fire the weapon of {@code shooter}'s seat, if it can shoot, at most at the weapon's rate. */
    /** @return 1 fired, 0 waiting for the rate, -1 the weapon can't shoot (no ammo, overheated...), -2 error */
    public static int fireSeat(Entity vehicle, LivingEntity shooter, Entity target) {
        try {
            if (!(vehicle instanceof VehicleEntity v)) return -2;
            if (!v.canShoot(shooter)) return -1;
            int rpm = Math.max(1, v.vehicleWeaponRpm(shooter));
            int interval = (int) Math.ceil(20.0 / (rpm / 60.0));
            if (v.tickCount % Math.max(1, interval) != 0) return 0;
            v.vehicleShoot(shooter, target.getUUID(), null);
            return 1;
        } catch (Throwable t) {
            com.frontline.Frontline.LOG.debug("fireSeat failed", t);
            return -2;
        }
    }

    /** Engine throttle (Superb's "power"); aircraft keep rolling on it even with the keys released. */
    public static void cutThrottle(Entity vehicle) {
        try {
            if (vehicle instanceof VehicleEntity v) v.setPower(0f);
        } catch (Throwable ignored) {
        }
    }

    /** Wheel brakes for a landed aircraft: bleed off ground speed. */
    public static void brake(Entity vehicle, double factor) {
        vehicle.setDeltaMovement(vehicle.getDeltaMovement().multiply(factor, 1, factor));
        cutThrottle(vehicle);
    }

    /** Passenger sits inside the hull (tank crew, cockpit): not drawn. */
    public static boolean isEnclosed(Entity vehicle, Entity passenger) {
        try {
            return vehicle instanceof VehicleEntity v && v.isEnclosed(passenger);
        } catch (Throwable t) {
            return false;
        }
    }

    public static float roll(Entity vehicle) {
        return vehicle instanceof VehicleEntity v ? v.getRoll() : 0f;
    }

    public static float health(Entity vehicle) {
        return vehicle instanceof VehicleEntity v ? v.getHealth() / Math.max(1f, v.getMaxHealth()) : 1f;
    }

    /** Hit points (not the 0..1 fraction). */
    public static float healthPoints(Entity vehicle) {
        return vehicle instanceof VehicleEntity v ? v.getHealth() : 0f;
    }

    public static float maxHealth(Entity vehicle) {
        return vehicle instanceof VehicleEntity v ? v.getMaxHealth() : 1f;
    }

    public static void setHealth(Entity vehicle, float hp) {
        try {
            if (vehicle instanceof VehicleEntity v) v.setHealth(Math.min(hp, v.getMaxHealth()));
        } catch (Throwable ignored) {
        }
    }
}
