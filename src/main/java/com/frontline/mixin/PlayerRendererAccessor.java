package com.frontline.mixin;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** SleeveRenderer draws the first-person arm itself and needs the same model setup as PlayerRenderer#renderHand. */
@Mixin(PlayerRenderer.class)
public interface PlayerRendererAccessor {
    @Invoker("setModelProperties")
    void frontline$setModelProperties(AbstractClientPlayer player);
}
