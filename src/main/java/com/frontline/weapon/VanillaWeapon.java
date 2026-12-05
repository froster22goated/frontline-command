package com.frontline.weapon;

import com.frontline.entity.SoldierEntity;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Bows, crossbows, melee weapons and empty hands. */
public final class VanillaWeapon implements WeaponHandler {
    private final Category category;
    private int cooldown;

    public VanillaWeapon(ItemStack stack) {
        if (stack.getItem() instanceof BowItem || stack.getItem() instanceof CrossbowItem) category = Category.BOW;
        else category = Category.MELEE;
    }

    @Override
    public Category category() {
        return category;
    }

    @Override
    public void onEquip(SoldierEntity s) {
        cooldown = 10;
    }

    @Override
    public void tick(SoldierEntity s) {
        if (cooldown > 0) cooldown--;
    }

    @Override
    public boolean fire(SoldierEntity s, Vec3 aim, float errorDeg) {
        if (cooldown > 0) return false;
        if (category == Category.BOW) {
            cooldown = s.getMainHandItem().getItem() instanceof CrossbowItem ? 30 : 22;
            ItemStack ammo = new ItemStack(Items.ARROW);
            AbstractArrow arrow = ProjectileUtil.getMobArrow(s, ammo, 1.0f, s.getMainHandItem());
            Vec3 d = aim.subtract(s.getEyePosition());
            double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
            arrow.shoot(d.x, d.y + horiz * 0.2, d.z, 2.4f, errorDeg * 1.5f);
            arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
            s.level().addFreshEntity(arrow);
            s.level().playSound(null, s.getX(), s.getY(), s.getZ(), SoundEvents.ARROW_SHOOT, SoundSource.HOSTILE, 1f, 1f);
            float yaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f;
            s.setYRot(yaw);
            s.yBodyRot = yaw;
            return true;
        }
        // Melee: only "fires" when the target is in reach; the brain handles closing the distance.
        if (s.getTarget() != null && s.distanceToSqr(s.getTarget()) < 3.2 * 3.2) {
            cooldown = 12;
            s.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            s.doHurtTarget(s.getTarget());
            return true;
        }
        return false;
    }

    @Override
    public int ammoInMagazine(SoldierEntity s) {
        return Integer.MAX_VALUE;
    }

    @Override
    public int magazineSize(SoldierEntity s) {
        return Integer.MAX_VALUE;
    }

    @Override
    public boolean isReloading(SoldierEntity s) {
        return false;
    }

    @Override
    public void startReload(SoldierEntity s) {}

    @Override
    public double effectiveRange() {
        return category == Category.BOW ? 30 : 2.5;
    }

    @Override
    public double maxRange() {
        return category == Category.BOW ? 50 : 3;
    }

    @Override
    public int rpm() {
        return 60;
    }

    @Override
    public boolean isAutomatic() {
        return false;
    }
}
