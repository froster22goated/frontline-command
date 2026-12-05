package com.frontline.mixin.client;

import com.frontline.client.FarSightClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Push the far clip plane out to the battle range (see FarSightClient#depthFar). */
@Mixin(GameRenderer.class)
public abstract class GameRendererFarMixin {
    @Inject(method = "getDepthFar", at = @At("RETURN"), cancellable = true)
    private void frontline$battleRange(CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(FarSightClient.depthFar(cir.getReturnValueF()));
    }
}
