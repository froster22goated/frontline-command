package com.frontline.weapon;

import com.frontline.entity.SoldierEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Adapter over a held weapon. One instance per soldier, recreated when the main hand item changes.
 * Every method runs on the server thread.
 */
public interface WeaponHandler {

    /** Weapon class used for doctrine (preferred range, burst length, target choice). */
    enum Category { PISTOL, SMG, RIFLE, SHOTGUN, MG, SNIPER, LAUNCHER, MELEE, BOW, NONE }

    Category category();

    default boolean isRanged() {
        return category() != Category.MELEE && category() != Category.NONE;
    }

    /** Called once when the item is equipped (draw animation etc). */
    void onEquip(SoldierEntity s);

    /** Per-tick upkeep (cooldowns, simulated reload timers). */
    default void tick(SoldierEntity s) {}

    /**
     * Pull the trigger once this tick, aiming at {@code aim} with {@code errorDeg} degrees of random error.
     * Implementations respect their own fire-rate cooldown and return true only when a shot really left the barrel.
     */
    boolean fire(SoldierEntity s, Vec3 aim, float errorDeg);

    /** Called every tick the soldier is NOT holding the trigger, lets semi-auto implementations reset. */
    default void releaseTrigger(SoldierEntity s) {}

    int ammoInMagazine(SoldierEntity s);

    int magazineSize(SoldierEntity s);

    boolean isReloading(SoldierEntity s);

    /** Begin a reload. The soldier has already checked it has a spare magazine. */
    void startReload(SoldierEntity s);

    default void setAiming(SoldierEntity s, boolean aiming) {}

    /** Blocks at which the weapon is accurate enough for aimed fire. */
    double effectiveRange();

    /** Blocks beyond which the soldier won't even try. */
    double maxRange();

    int rpm();

    boolean isAutomatic();

    /** Silenced weapons produce a much smaller sound stimulus. */
    default boolean isSuppressed(SoldierEntity s) {
        return false;
    }

    /** Can meaningfully damage vehicles (rocket launchers etc). */
    default boolean antiVehicle() {
        return category() == Category.LAUNCHER;
    }

    /** Does the item carry a light (flashlight / laser) that makes the holder visible in the dark? */
    default boolean emitsLight(SoldierEntity s) {
        return false;
    }
}
