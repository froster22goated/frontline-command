package com.frontline.mixin.client;

import com.frontline.client.FarSightClient;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Draw soldiers / vehicles up to the battle range (see FarSightClient#shouldRender). */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherFarMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void frontline$battleRange(E entity, Frustum frustum, double camX, double camY, double camZ,
                                                          CallbackInfoReturnable<Boolean> cir) {
        Boolean far = FarSightClient.shouldRender(entity, frustum, camX, camY, camZ);
        if (far != null) cir.setReturnValue(far);
    }
}
