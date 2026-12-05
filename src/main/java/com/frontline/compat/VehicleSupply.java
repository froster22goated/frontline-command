package com.frontline.compat;

import com.frontline.entity.SoldierEntity;
import com.frontline.registry.ModAttachments;
import com.frontline.vehicle.VehicleAiData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * Superb Warfare lets a vehicle shoot without ammo when a passenger carries a Creative Ammo Box. Crew soldiers in a
 * vehicle with "infinite supplies" enabled expose a virtual (read-only) box through the entity item handler.
 */
public final class VehicleSupply {
    private static final ResourceLocation BOX = ResourceLocation.fromNamespaceAndPath("superbwarfare", "creative_ammo_box");
    @Nullable private static Item box;

    private VehicleSupply() {}

    public static void register(RegisterCapabilitiesEvent e, net.minecraft.world.entity.EntityType<? extends SoldierEntity> type) {
        e.registerEntity(Capabilities.ItemHandler.ENTITY, type, (soldier, ctx) -> supplied(soldier) ? HANDLER : null);
    }

    private static boolean supplied(SoldierEntity s) {
        Entity v = s.getVehicle();
        if (v == null) return false;
        VehicleAiData d = v.getExistingDataOrNull(ModAttachments.VEHICLE_AI);
        return d != null && d.infiniteFuel;
    }

    private static ItemStack boxStack() {
        if (box == null) box = BuiltInRegistries.ITEM.getOptional(BOX).orElse(Items.AIR);
        return box == Items.AIR ? ItemStack.EMPTY : new ItemStack(box);
    }

    private static final IItemHandler HANDLER = new IItemHandler() {
        @Override public int getSlots() { return 1; }
        @Override public ItemStack getStackInSlot(int slot) { return boxStack(); }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return stack; }
        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
        @Override public int getSlotLimit(int slot) { return 1; }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return false; }
    };
}
