package com.frontline.sim;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.registry.ModAttachments;
import com.frontline.weapon.WeaponHandler;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

/**
 * What a unit is made of (the saved entity, crew included, so it comes back exactly as it was) and its combat numbers
 * for the abstract fight, measured from the real entity. Units of a mass-spawned army share one template.
 */
final class SimTemplate {
    final int id;
    final CompoundTag tag;
    int refs;

    byte kind;
    float maxHp;
    float dmg;
    int reload;
    float range;
    float sense;
    float accuracy;
    float speed;
    boolean antiArmor;
    boolean armed;
    int weight;

    SimTemplate(int id, CompoundTag tag) {
        this.id = id;
        this.tag = tag;
    }

    /** The unit kinds the simulation can stand in for: soldiers on foot, and AI-driven ground vehicles with an all-soldier crew. */
    static boolean supports(Entity e) {
        if (e instanceof SoldierEntity s) return s.getVehicle() == null;
        if (!Mods.SUPERB_WARFARE || !SuperbCompat.isVehicle(e)) return false;
        SuperbCompat.Kind k = SuperbCompat.kind(e);
        if (k != SuperbCompat.Kind.TRACKED && k != SuperbCompat.Kind.GROUND) return false;
        var d = e.getExistingDataOrNull(ModAttachments.VEHICLE_AI);
        if (d == null || !d.enabled) return false;
        for (Entity p : e.getPassengers()) if (!(p instanceof SoldierEntity)) return false;
        return true;
    }

    void measure(Entity e) {
        if (e instanceof SoldierEntity s) {
            kind = SimKinds.INFANTRY;
            maxHp = s.getMaxHealth();
            WeaponHandler w = s.weapon();
            float acc = s.loadout().accuracy / 100f, smart = s.smart();
            accuracy = 0.3f + 0.4f * acc + 0.25f * smart;
            speed = (float) (0.2 * Mth.clamp(s.loadout().speed, 0.3, 3));
            sense = Mth.clamp(s.loadout().viewRange, 16, 256);
            range = (float) Mth.clamp(w.effectiveRange() * 1.2, 8, sense);
            antiArmor = w.antiVehicle();
            armed = w.isRanged();
            switch (w.category()) {
                case PISTOL -> { dmg = 4; reload = 8; }
                case SMG -> { dmg = 3.5f; reload = 3; }
                case MG -> { dmg = 5; reload = 2; }
                case SHOTGUN -> { dmg = 12; reload = 16; }
                case SNIPER -> { dmg = 16; reload = 30; }
                case LAUNCHER -> { dmg = 60; reload = 120; antiArmor = true; }
                default -> { dmg = 5; reload = 4; }
            }
            if (!armed) dmg = 0;
            weight = 1;
            return;
        }
        SuperbCompat.Kind k = SuperbCompat.kind(e);
        var d = e.getExistingDataOrNull(ModAttachments.VEHICLE_AI);
        float smart = d == null ? 0.6f : d.smartness / 100f;
        maxHp = Math.max(1, SuperbCompat.maxHealth(e));
        armed = false;
        int seats = SuperbCompat.seats(e);
        for (int i = 0; i < seats; i++) if (SuperbCompat.hasWeaponAt(e, i)) armed = true;
        accuracy = 0.55f + 0.35f * smart;
        if (k == SuperbCompat.Kind.TRACKED) {
            kind = SimKinds.TANK;
            dmg = 75;
            reload = 70;
            range = 110;
            sense = 160;
            speed = 0.3f;
            antiArmor = armed;
        } else {
            kind = SimKinds.CAR;
            dmg = 8;
            reload = 4;
            range = 80;
            sense = 130;
            speed = 0.45f;
            antiArmor = false;
        }
        if (!armed) dmg = 0;
        int crew = 0;
        for (Entity p : e.getPassengers()) if (p instanceof SoldierEntity) crew++;
        weight = 1 + crew;
    }

    /** Damage multiplier of this unit's weapon against a target class. */
    float effect(byte targetKind) {
        return switch (targetKind) {
            case SimKinds.TANK -> antiArmor ? 1f : kind == SimKinds.CAR ? 0.1f : 0.01f;
            case SimKinds.CAR -> antiArmor || kind == SimKinds.TANK ? 1f : kind == SimKinds.CAR ? 0.6f : 0.15f;
            default -> 1f;
        };
    }

    CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("id", id);
        t.put("entity", tag);
        t.putByte("kind", kind);
        t.putFloat("maxHp", maxHp);
        t.putFloat("dmg", dmg);
        t.putInt("reload", reload);
        t.putFloat("range", range);
        t.putFloat("sense", sense);
        t.putFloat("acc", accuracy);
        t.putFloat("speed", speed);
        t.putBoolean("at", antiArmor);
        t.putBoolean("armed", armed);
        t.putInt("weight", weight);
        return t;
    }

    static SimTemplate load(CompoundTag t) {
        SimTemplate s = new SimTemplate(t.getInt("id"), t.getCompound("entity"));
        s.kind = t.getByte("kind");
        s.maxHp = t.getFloat("maxHp");
        s.dmg = t.getFloat("dmg");
        s.reload = Math.max(1, t.getInt("reload"));
        s.range = t.getFloat("range");
        s.sense = t.getFloat("sense");
        s.accuracy = t.getFloat("acc");
        s.speed = t.getFloat("speed");
        s.antiArmor = t.getBoolean("at");
        s.armed = t.getBoolean("armed");
        s.weight = Math.max(1, t.getInt("weight"));
        return s;
    }
}
