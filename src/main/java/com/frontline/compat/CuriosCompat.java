package com.frontline.compat;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.type.capability.ICuriosItemHandler;
import top.theillusivec4.curios.api.type.inventory.ICurioStacksHandler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Curios access. Only class-loaded when Curios is installed. */
public final class CuriosCompat {
    private CuriosCompat() {}

    public static void equip(LivingEntity e, Map<String, ItemStack> curios) {
        Optional<ICuriosItemHandler> inv = CuriosApi.getCuriosInventory(e);
        if (inv.isEmpty()) return;
        // clear first so re-applying a loadout doesn't leave old pieces
        for (Map.Entry<String, ICurioStacksHandler> entry : inv.get().getCurios().entrySet()) {
            var stacks = entry.getValue().getStacks();
            for (int i = 0; i < stacks.getSlots(); i++) stacks.setStackInSlot(i, ItemStack.EMPTY);
        }
        curios.forEach((slot, stack) -> {
            if (!stack.isEmpty()) inv.get().setEquippedCurio(slot, 0, stack.copy());
        });
    }

    public static Map<String, ItemStack> read(LivingEntity e) {
        Map<String, ItemStack> out = new LinkedHashMap<>();
        CuriosApi.getCuriosInventory(e).ifPresent(inv -> inv.getCurios().forEach((slot, handler) -> {
            ItemStack s = handler.getStacks().getStackInSlot(0);
            if (!s.isEmpty()) out.put(slot, s.copy());
        }));
        return out;
    }

    /** Slot ids available on an entity (e.g. "uniform", "mask", "backpack" from Fracture Point). */
    public static java.util.List<String> slots(LivingEntity e) {
        return CuriosApi.getCuriosInventory(e).map(inv -> java.util.List.copyOf(inv.getCurios().keySet())).orElse(java.util.List.of());
    }

    /** Like {@link #canEquip} but false when Curios can't tell (tests). */
    public static boolean canEquipStrict(String slot, ItemStack stack) {
        try {
            return CuriosApi.getItemStackSlots(stack, true).containsKey(slot);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Can this item go in that curio slot? Uses Curios' own validation (tags, predicates). */
    public static boolean canEquip(String slot, ItemStack stack) {
        try {
            return CuriosApi.getItemStackSlots(stack, true).containsKey(slot);
        } catch (Throwable t) {
            return true;
        }
    }
}
