package com.frontline.mixin.client;

import com.frontline.client.FarSightClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Entities are skipped when their chunk section isn't built (beyond the render distance); not far units. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererFarMixin {
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiled(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean frontline$farUnits(LevelRenderer self, BlockPos pos, Operation<Boolean> original) {
        return FarSightClient.passedSectionCheck(pos) || original.call(self, pos);
    }
}
