package com.frontline.mixin;

import com.frontline.entity.SoldierEntity;
import com.raiiiden.ragdollified.MobModelHelper;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Ragdollified decides the rig from the entity class or the id path; "frontline:soldier" would be UNSUPPORTED.
 * Tell it our soldier is a standard humanoid, on the server (death detection) and on the client (spawn packet
 * resolves the type from the id string).
 */
@Pseudo
@Mixin(value = MobModelHelper.class, remap = false)
public abstract class RagdollModelTypeMixin {
    @Inject(method = "getModelTypeFromEntity", at = @At("HEAD"), cancellable = true, require = 0)
    private static void frontline$soldierEntity(LivingEntity entity, CallbackInfoReturnable<MobModelHelper.ModelType> cir) {
        if (entity instanceof SoldierEntity) cir.setReturnValue(MobModelHelper.ModelType.HUMANOID_STANDARD);
    }

    @Inject(method = "getModelTypeFromMobType", at = @At("HEAD"), cancellable = true, require = 0)
    private static void frontline$soldierId(String mobType, CallbackInfoReturnable<MobModelHelper.ModelType> cir) {
        if (mobType != null && mobType.startsWith("frontline:soldier")) cir.setReturnValue(MobModelHelper.ModelType.HUMANOID_STANDARD);
    }
}
