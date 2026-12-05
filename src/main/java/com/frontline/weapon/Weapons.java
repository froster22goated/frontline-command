package com.frontline.weapon;

import com.frontline.compat.Mods;
import net.minecraft.world.item.ItemStack;

/** Chooses the right adapter for an item. Optional-mod classes are only touched when the mod is loaded. */
public final class Weapons {
    private Weapons() {}

    public static WeaponHandler create(ItemStack stack) {
        if (stack.isEmpty()) return new VanillaWeapon(stack);
        if (Mods.TACZ && isTacz(stack)) return new TaczWeapon(stack);
        if (Mods.POINTBLANK && isVpb(stack)) return new VpbWeapon(stack);
        return new VanillaWeapon(stack);
    }

    public static boolean isGun(ItemStack stack) {
        return (Mods.TACZ && isTacz(stack)) || (Mods.POINTBLANK && isVpb(stack));
    }

    private static boolean isTacz(ItemStack stack) {
        return com.tacz.guns.api.item.IGun.getIGunOrNull(stack) != null;
    }

    private static boolean isVpb(ItemStack stack) {
        return stack.getItem() instanceof com.vicmatskiv.pointblank.item.GunItem;
    }
}
