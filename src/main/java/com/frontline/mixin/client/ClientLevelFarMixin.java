package com.frontline.mixin.client;

import com.frontline.client.FarSightClient;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tick far soldiers / vehicles whose chunk the client hasn't loaded (see FarSightClient#tickFar). */
@Mixin(ClientLevel.class)
public abstract class ClientLevelFarMixin {
    @Shadow @Final EntityTickList tickingEntities;

    @Inject(method = "tickEntities", at = @At("TAIL"))
    private void frontline$tickFarUnits(CallbackInfo ci) {
        FarSightClient.tickFar((ClientLevel) (Object) this, tickingEntities);
    }
}
