package com.frontline.compat;

import com.frontline.entity.SoldierEntity;
import net.neoforged.bus.api.SubscribeEvent;
import top.theillusivec4.curios.api.event.DropRulesEvent;
import top.theillusivec4.curios.api.type.capability.ICurio;

/**
 * Soldiers keep everything they wear in Curios slots (Fracture Point uniforms, vests, helmets, backpacks...) when
 * they die. Without this, Curios empties the slots and drops the items, so the death ragdoll (Ragdollified draws the
 * worn curios it finds on the entity) was naked and the gear lay on the ground. Registered only when Curios is loaded.
 */
public final class CuriosDeathRules {
    private CuriosDeathRules() {}

    @SubscribeEvent
    public static void onDropRules(DropRulesEvent e) {
        if (e.getEntity() instanceof SoldierEntity) e.addOverride(stack -> true, ICurio.DropRule.ALWAYS_KEEP);
    }
}
