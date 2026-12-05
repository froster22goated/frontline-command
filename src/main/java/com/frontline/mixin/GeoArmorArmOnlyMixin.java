package com.frontline.mixin;

import com.frontline.client.SleeveRenderer;
import net.minecraft.world.entity.HumanoidArm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoArmorRenderer;

/**
 * While the first-person sleeve is drawn, show only the arm bone of a GeckoLib armor / uniform model
 * (uniform renderers normally force every bone visible).
 */
@Mixin(value = GeoArmorRenderer.class, remap = false)
public abstract class GeoArmorArmOnlyMixin {
    @Shadow protected GeoBone head;
    @Shadow protected GeoBone body;
    @Shadow protected GeoBone rightArm;
    @Shadow protected GeoBone leftArm;
    @Shadow protected GeoBone rightLeg;
    @Shadow protected GeoBone leftLeg;
    @Shadow protected GeoBone rightBoot;
    @Shadow protected GeoBone leftBoot;

    @Inject(method = "preRender", at = @At("TAIL"), require = 0)
    private void frontline$armOnly(CallbackInfo ci) {
        HumanoidArm only = SleeveRenderer.onlyArm;
        if (only == null) return;
        boolean right = only == HumanoidArm.RIGHT;
        GeoBone keep = right ? rightArm : leftArm;
        for (GeoBone b : new GeoBone[]{head, body, rightArm, leftArm, rightLeg, leftLeg, rightBoot, leftBoot}) {
            if (b != null && b != keep) b.setHidden(true);
        }
        if (keep != null) keep.setHidden(false);
    }
}
