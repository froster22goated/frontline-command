package com.frontline.mixin;

import com.frontline.FarSight;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/**
 * Vanilla only sends an entity to a player within min(tracking range, view distance) and only if the player has its
 * chunk loaded. Soldiers and Superb Warfare vehicles are sent up to the Frontline battle range instead.
 */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class TrackedEntityMixin {
    @Shadow @Final Entity entity;
    @Shadow @Final ServerEntity serverEntity;
    @Shadow @Final private Set<ServerPlayerConnection> seenBy;

    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void frontline$battleRange(ServerPlayer player, CallbackInfo ci) {
        if (player == entity || !FarSight.isBattle(entity)) return;
        int range = FarSight.range();
        if (range <= 0) return;
        double dx = player.getX() - entity.getX(), dz = player.getZ() - entity.getZ();
        if (dx * dx + dz * dz > (double) range * range) return;   // out of the battle range: vanilla decides (and drops it)
        ci.cancel();
        if (entity.broadcastToPlayer(player)) {
            if (seenBy.add(player.connection)) serverEntity.addPairing(player);
        } else if (seenBy.remove(player.connection)) {
            serverEntity.removePairing(player);
        }
    }
}
