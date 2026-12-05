package com.frontline.weapon;

import com.frontline.entity.SoldierEntity;
import com.vicmatskiv.pointblank.item.FireModeInstance;
import com.vicmatskiv.pointblank.item.GunItem;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * Vic's Point Blank guns are driven entirely from the player's client, so NPCs can't use the mod's own
 * fire path. We read the gun's real stats (RPM, damage, pellets, range, magazine, fire sound) and fire a
 * server-side hitscan with them, keeping the item's own ammo counter in sync. The item still renders with
 * VPB's GeckoLib model in the soldier's hand.
 */
public final class VpbWeapon implements WeaponHandler {
    private final Category category;
    private double cooldown;
    private int reloadTicks;
    private int shotCount;
    private int lastRpm = 600;

    public VpbWeapon(ItemStack stack) {
        String path = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().toLowerCase(Locale.ROOT);
        FireModeInstance fm = mode(stack);
        int pellets = fm == null ? 1 : fm.getPelletCount();
        int range = fm == null ? 150 : fm.getMaxShootingDistance();
        if (pellets > 1) category = Category.SHOTGUN;
        else if (path.contains("rpg") || path.contains("launcher") || path.contains("at4") || path.contains("javelin") || path.contains("smaw")) category = Category.LAUNCHER;
        else if (range >= 250 || path.contains("sniper") || path.contains("awp") || path.contains("m24") || path.contains("barrett") || path.contains("l96")) category = Category.SNIPER;
        else if (path.contains("m249") || path.contains("mg") || path.contains("pkm") || path.contains("lmg") || path.contains("minigun")) category = Category.MG;
        else if (path.contains("glock") || path.contains("pistol") || path.contains("m1911") || path.contains("deagle") || path.contains("p30") || path.contains("m9")) category = Category.PISTOL;
        else if (path.contains("mp5") || path.contains("mp7") || path.contains("ump") || path.contains("vector") || path.contains("p90") || path.contains("smg")) category = Category.SMG;
        else category = Category.RIFLE;
    }

    private static FireModeInstance mode(ItemStack stack) {
        try {
            return GunItem.getFireModeInstance(stack);
        } catch (Throwable t) {
            return null;
        }
    }

    private static GunItem gun(ItemStack stack) {
        return stack.getItem() instanceof GunItem g ? g : null;
    }

    @Override
    public Category category() {
        return category;
    }

    @Override
    public void onEquip(SoldierEntity s) {
        reloadTicks = 0;
        cooldown = 10;
        lastRpm = liveRpm(s.getMainHandItem());
    }

    @Override
    public void tick(SoldierEntity s) {
        if (cooldown > 0) cooldown -= 1;
        if (reloadTicks > 0 && --reloadTicks == 0) {
            ItemStack stack = s.getMainHandItem();
            FireModeInstance fm = mode(stack);
            if (fm != null) GunItem.setAmmo(stack, fm, magazineSize(s));
        }
    }

    @Override
    public boolean fire(SoldierEntity s, Vec3 aim, float errorDeg) {
        if (cooldown > 0 || reloadTicks > 0) return false;
        ItemStack stack = s.getMainHandItem();
        GunItem g = gun(stack);
        FireModeInstance fm = mode(stack);
        if (g == null || fm == null) return false;
        int ammo = GunItem.getAmmo(stack, fm);
        if (ammo <= 0 && ammo != Integer.MAX_VALUE && ammo != -1) return false;
        int rpm = liveRpm(stack);
        lastRpm = rpm;
        cooldown += 1200.0 / Math.max(1, rpm);
        if (!isAutomatic()) cooldown = Math.max(cooldown, 4);

        Vec3 eye = s.getEyePosition();
        Vec3 dir = aim.subtract(eye).normalize();
        float yaw = (float) (Mth.atan2(dir.z, dir.x) * Mth.RAD_TO_DEG) - 90f;
        s.setYRot(yaw);
        s.setYHeadRot(yaw);
        s.yBodyRot = yaw;
        s.setXRot((float) (-(Math.asin(dir.y) * Mth.RAD_TO_DEG)));

        int pellets = Math.max(1, fm.getPelletCount());
        float spread = (float) Math.max(0, fm.getPelletSpread());
        float damage = Math.max(1f, fm.getDamage());
        double range = Math.max(16, fm.getMaxShootingDistance());
        Vec3 base = HitscanUtil.jitter(s, dir, errorDeg);
        shotCount++;
        for (int i = 0; i < pellets; i++) {
            Vec3 d = pellets > 1 ? HitscanUtil.jitter(s, base, spread) : base;
            HitscanUtil.shoot(s, eye, d, range, damage, i == 0 && shotCount % 4 == 0);
        }
        HitscanUtil.muzzleFlash(s, dir);
        if (ammo != Integer.MAX_VALUE && ammo != -1) GunItem.setAmmo(stack, fm, ammo - 1);
        try {
            SoundEvent sound = g.getFireSound();
            if (sound != null) {
                s.level().playSound(null, s.getX(), s.getEyeY(), s.getZ(), sound, SoundSource.HOSTILE,
                        Math.max(1f, g.getFireSoundVolume()), 0.95f + s.getRandom().nextFloat() * 0.1f);
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    @Override
    public int ammoInMagazine(SoldierEntity s) {
        ItemStack stack = s.getMainHandItem();
        FireModeInstance fm = mode(stack);
        if (fm == null) return 0;
        int a = GunItem.getAmmo(stack, fm);
        return a < 0 ? Integer.MAX_VALUE : a;
    }

    @Override
    public int magazineSize(SoldierEntity s) {
        ItemStack stack = s.getMainHandItem();
        GunItem g = gun(stack);
        FireModeInstance fm = mode(stack);
        if (g == null || fm == null) return 30;
        try {
            return Math.max(1, g.getMaxAmmoCapacity(stack, fm));
        } catch (Throwable t) {
            return Math.max(1, fm.getMaxAmmoCapacity());
        }
    }

    @Override
    public boolean isReloading(SoldierEntity s) {
        return reloadTicks > 0;
    }

    @Override
    public void startReload(SoldierEntity s) {
        reloadTicks = switch (category) {
            case PISTOL -> 30;
            case SMG -> 40;
            case SHOTGUN -> 70;
            case MG -> 110;
            case SNIPER -> 60;
            case LAUNCHER -> 80;
            default -> 50;
        };
        s.level().playSound(null, s.getX(), s.getY(), s.getZ(), net.minecraft.sounds.SoundEvents.ARMOR_EQUIP_IRON.value(),
                SoundSource.HOSTILE, 0.6f, 1.4f);
    }

    @Override
    public double effectiveRange() {
        double max = maxRange();
        return switch (category) {
            case PISTOL -> 25;
            case SMG -> 35;
            case SHOTGUN -> 16;
            case SNIPER -> Math.min(max, 180);
            case MG -> Math.min(max, 90);
            default -> Math.min(max, 70);
        };
    }

    @Override
    public double maxRange() {
        return 200;
    }

    @Override
    public int rpm() {
        return lastRpm;
    }

    @Override
    public boolean isAutomatic() {
        return category == Category.SMG || category == Category.MG || category == Category.RIFLE;
    }

    /** Refreshed from the live stack each call so attachment changes apply. */
    public int liveRpm(ItemStack stack) {
        FireModeInstance fm = mode(stack);
        return fm == null ? 600 : Math.max(30, fm.getRpm());
    }
}
