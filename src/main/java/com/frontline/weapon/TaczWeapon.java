package com.frontline.weapon;

import com.frontline.entity.SoldierEntity;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ReloadState;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import com.tacz.guns.util.AttachmentDataUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;

/**
 * Drives a TACZ gun through TACZ's own {@link IGunOperator} which TACZ mixes into every LivingEntity.
 * This means TACZ itself spawns the bullet, plays the gun sounds, runs the reload state machine and,
 * on the client, plays the TACZ third-person animations for this soldier's HumanoidModel.
 * Ammo comes from TACZ's "dummy ammo" store so the soldier never needs physical ammo items.
 */
public final class TaczWeapon implements WeaponHandler {
    private final Category category;
    private final int rpm;
    private final int baseMag;
    private final double maxRange;
    private final boolean automatic;
    private final boolean boltAction;
    private int semiCooldown;

    public TaczWeapon(ItemStack stack) {
        IGun gun = IGun.getIGunOrNull(stack);
        ResourceLocation id = gun == null ? null : gun.getGunId(stack);
        CommonGunIndex index = id == null ? null : TimelessAPI.getCommonGunIndex(id).orElse(null);
        String type = index == null ? "rifle" : index.getType().toLowerCase(Locale.ROOT);
        GunData data = index == null ? null : index.getGunData();
        this.category = classify(type, id);
        int r = data == null ? 600 : data.getRoundsPerMinute();
        this.rpm = r <= 0 ? 300 : r;
        this.baseMag = data == null ? 30 : Math.max(1, data.getAmmoAmount());
        double range = 200;
        if (data != null && data.getBulletData() != null) {
            range = data.getBulletData().getSpeed() * Math.max(0.5f, data.getBulletData().getLifeSecond());
        }
        this.maxRange = Mth.clamp(range, 20, 400);
        List<FireMode> modes = data == null ? List.of() : data.getFireModeSet();
        this.automatic = modes.contains(FireMode.AUTO);
        this.boltAction = data != null && data.getBolt() == com.tacz.guns.resource.pojo.data.gun.Bolt.MANUAL_ACTION;
    }

    /** For a possessing player: the soldier's spare magazines become TACZ dummy reserve ammo on the gun. */
    public static void giveReserve(ItemStack stack, int magazines) {
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return;
        int mag = 30;
        CommonGunIndex index = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
        if (index != null) mag = Math.max(1, AttachmentDataUtils.getAmmoCountWithAttachment(stack, index.getGunData()));
        gun.setDummyAmmoAmount(stack, Math.min(9999, mag * Math.max(0, magazines)));
    }

    private static Category classify(String type, ResourceLocation id) {
        String path = id == null ? "" : id.getPath();
        if (type.contains("rpg") || type.contains("launcher") || path.contains("rpg") || path.contains("launcher")) return Category.LAUNCHER;
        if (type.contains("sniper")) return Category.SNIPER;
        if (type.contains("shotgun")) return Category.SHOTGUN;
        if (type.contains("smg")) return Category.SMG;
        if (type.contains("pistol")) return Category.PISTOL;
        if (type.equals("mg") || type.contains("machine") || type.contains("lmg")) return Category.MG;
        return Category.RIFLE;
    }

    private static IGunOperator op(SoldierEntity s) {
        return IGunOperator.fromLivingEntity(s);
    }

    @Override
    public Category category() {
        return category;
    }

    @Override
    public void onEquip(SoldierEntity s) {
        ItemStack stack = s.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            // Prefer full auto when the gun has it; the brain shapes bursts itself.
            try {
                CommonGunIndex index = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
                if (index != null && index.getGunData().getFireModeSet().contains(FireMode.AUTO)) gun.setFireMode(stack, FireMode.AUTO);
            } catch (Throwable ignored) {
            }
        }
        op(s).initialData();
        op(s).draw(s::getMainHandItem);
    }

    @Override
    public void tick(SoldierEntity s) {
        if (semiCooldown > 0) semiCooldown--;
    }

    @Override
    public boolean fire(SoldierEntity s, Vec3 aim, float errorDeg) {
        if (!automatic && semiCooldown > 0) return false;
        Vec3 eye = s.getEyePosition();
        Vec3 d = aim.subtract(eye);
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (Mth.atan2(d.z, d.x) * Mth.RAD_TO_DEG) - 90f;
        float pitch = (float) (-(Mth.atan2(d.y, horiz) * Mth.RAD_TO_DEG));
        float ey = (float) (s.getRandom().nextGaussian() * errorDeg);
        float ep = (float) (s.getRandom().nextGaussian() * errorDeg * 0.7f);
        final float fy = yaw + ey;
        final float fp = pitch + ep;
        s.setYRot(yaw);
        s.setYHeadRot(yaw);
        s.yBodyRot = yaw;
        s.setXRot(pitch);
        ShootResult result = op(s).shoot(() -> fp, () -> fy);
        if (result == ShootResult.NEED_BOLT) {
            op(s).bolt();
            return false;
        }
        if (result == ShootResult.SUCCESS) {
            if (!automatic) semiCooldown = Math.max(2, 1200 / Math.max(1, rpm));
            return true;
        }
        return false;
    }

    @Override
    public int ammoInMagazine(SoldierEntity s) {
        ItemStack stack = s.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return 0;
        return gun.getCurrentAmmoCount(stack) + (gun.hasBulletInBarrel(stack) ? 1 : 0);
    }

    @Override
    public int magazineSize(SoldierEntity s) {
        ItemStack stack = s.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return baseMag;
        try {
            CommonGunIndex index = TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
            if (index != null) return Math.max(1, AttachmentDataUtils.getAmmoCountWithAttachment(stack, index.getGunData()));
        } catch (Throwable ignored) {
        }
        return baseMag;
    }

    @Override
    public boolean isReloading(SoldierEntity s) {
        ReloadState state = op(s).getSynReloadState();
        return state != null && state.getStateType().isReloading();
    }

    @Override
    public void startReload(SoldierEntity s) {
        ItemStack stack = s.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return;
        // One magazine worth of "dummy" reserve ammo; TACZ's reload pulls from it.
        gun.setDummyAmmoAmount(stack, magazineSize(s));
        op(s).aim(false);
        op(s).reload();
    }

    @Override
    public void setAiming(SoldierEntity s, boolean aiming) {
        if (op(s).getSynIsAiming() != aiming) op(s).aim(aiming);
    }

    @Override
    public double effectiveRange() {
        return switch (category) {
            case PISTOL -> 25;
            case SMG -> 35;
            case SHOTGUN -> 16;
            case MG -> Math.min(maxRange, 90);
            case SNIPER -> Math.min(maxRange, 180);
            case LAUNCHER -> Math.min(maxRange, 90);
            default -> Math.min(maxRange, 70);
        };
    }

    @Override
    public double maxRange() {
        return maxRange;
    }

    @Override
    public int rpm() {
        return rpm;
    }

    @Override
    public boolean isAutomatic() {
        return automatic && !boltAction;
    }

    @Override
    public boolean isSuppressed(SoldierEntity s) {
        ResourceLocation muzzle = attachment(s, AttachmentType.MUZZLE);
        if (muzzle == null) return false;
        String p = muzzle.getPath();
        return p.contains("silenc") || p.contains("suppress") || p.contains("can");
    }

    @Override
    public boolean emitsLight(SoldierEntity s) {
        if (attachment(s, AttachmentType.LASER) != null) return true;
        for (AttachmentType t : AttachmentType.values()) {
            if (t == AttachmentType.NONE) continue;
            ResourceLocation id = attachment(s, t);
            if (id != null && (id.getPath().contains("light") || id.getPath().contains("torch") || id.getPath().contains("flash"))) return true;
        }
        return false;
    }

    private static ResourceLocation attachment(SoldierEntity s, AttachmentType type) {
        ItemStack stack = s.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null) return null;
        try {
            ResourceLocation id = gun.getAttachmentId(stack, type);
            if (id == null || id.getPath().isEmpty() || id.getPath().equals("empty")) id = gun.getBuiltInAttachmentId(stack, type);
            if (id == null || id.getPath().isEmpty() || id.getPath().equals("empty")) return null;
            return id;
        } catch (Throwable t) {
            return null;
        }
    }
}
