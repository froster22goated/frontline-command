package com.frontline.ai;

import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;

/** TACZ-only event listeners. Registered to the game bus only when TACZ is loaded. */
public final class TaczHooks {
    private TaczHooks() {}

    @SubscribeEvent
    public static void onGunFire(GunFireEvent e) {
        if (e.getLogicalSide() != LogicalSide.SERVER) return;
        GunEventHooks.onGunFired(e.getShooter(), isSuppressed(e.getGunItemStack()));
    }

    public static boolean isSuppressed(ItemStack stack) {
        ResourceLocation id = attachment(stack, AttachmentType.MUZZLE);
        if (id == null) return false;
        String p = id.getPath();
        return p.contains("silenc") || p.contains("suppress");
    }

    public static boolean hasLightAttachment(ItemStack stack) {
        if (IGun.getIGunOrNull(stack) == null) return false;
        if (attachment(stack, AttachmentType.LASER) != null) return true;
        for (AttachmentType t : AttachmentType.values()) {
            if (t == AttachmentType.NONE) continue;
            ResourceLocation id = attachment(stack, t);
            if (id != null && (id.getPath().contains("light") || id.getPath().contains("flash") || id.getPath().contains("torch"))) return true;
        }
        return false;
    }

    private static ResourceLocation attachment(ItemStack stack, AttachmentType type) {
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
