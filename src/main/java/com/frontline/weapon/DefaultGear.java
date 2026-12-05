package com.frontline.weapon;

import com.frontline.compat.Mods;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;

/** Server-side default weapon for soldiers spawned without a loadout (spawn egg, /summon). */
public final class DefaultGear {
    private DefaultGear() {}

    public static ItemStack rifle(ServerLevel level) {
        if (Mods.TACZ) {
            try {
                ItemStack s = Tacz.first(level, "rifle");
                if (!s.isEmpty()) return s;
            } catch (Throwable ignored) {
            }
        }
        if (Mods.POINTBLANK) {
            for (Item i : BuiltInRegistries.ITEM) {
                if (i instanceof com.vicmatskiv.pointblank.item.GunItem) {
                    String p = BuiltInRegistries.ITEM.getKey(i).getPath();
                    if (p.contains("m4") || p.contains("ak") || p.contains("rifle")) return new ItemStack(i);
                }
            }
        }
        return new ItemStack(Items.CROSSBOW);
    }

    private static final class Tacz {
        static ItemStack first(ServerLevel level, String type) {
            for (var e : com.tacz.guns.api.TimelessAPI.getAllCommonGunIndex()) {
                if (e.getValue().getType().toLowerCase(Locale.ROOT).contains(type)) {
                    int ammo = e.getValue().getGunData().getAmmoAmount();
                    return com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(e.getKey()).setAmmoCount(ammo).setAmmoInBarrel(true)
                            .build(level.registryAccess());
                }
            }
            return ItemStack.EMPTY;
        }
    }
}
