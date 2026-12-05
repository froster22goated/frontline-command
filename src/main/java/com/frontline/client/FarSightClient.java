package com.frontline.client;

import com.frontline.FarSight;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityTickList;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/** Client half of {@link FarSight}: see the client mixins ClientLevelFarMixin, EntityRenderDispatcherFarMixin, LevelRendererFarMixin, GameRendererFarMixin. */
public final class FarSightClient {
    /** The entity that {@link #shouldRender} just let through past the chunk render distance (see {@link #passedSectionCheck}). */
    private static Entity passed;

    private FarSightClient() {}

    /**
     * The client only ticks entities in chunks it has loaded, so units beyond the render distance would freeze where
     * they were first seen (their position packets only set the interpolation target, which tick() applies).
     */
    public static void tickFar(ClientLevel level, EntityTickList ticking) {
        if (FarSight.range() <= 0) return;
        List<Entity> far = null;
        for (Entity e : level.entitiesForRendering()) {
            if (e.isRemoved() || e.isPassenger() || !FarSight.isBattle(e)) continue;
            if (ticking.contains(e)) {
                pinIfUnloaded(level, e);   // Superb Warfare vehicles stay in the ticking list
                continue;
            }
            if (far == null) far = new ArrayList<>();
            far.add(e);
        }
        if (far == null) return;
        for (Entity e : far) {
            if (e.isRemoved() || e.isPassenger()) continue;
            level.guardEntityTick(root -> {
                level.tickNonPassenger(root);
                pinIfUnloaded(level, root);
                tickRiders(root, ticking);   // tickNonPassenger skips riders that aren't in the ticking list
            }, e);
        }
    }

    /**
     * Superb Warfare runs vehicle physics on the client too. With no blocks loaded under it, a vehicle beyond the render
     * distance falls and is deleted below the world, so keep it at the last position the server sent.
     */
    private static void pinIfUnloaded(ClientLevel level, Entity e) {
        if (e instanceof net.minecraft.world.entity.LivingEntity) return;   // mobs only interpolate on the client
        if (level.getChunkSource().hasChunk(e.chunkPosition().x, e.chunkPosition().z)) return;
        e.setPos(e.getPositionCodec().getBase());
        e.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
    }

    private static void tickRiders(Entity mount, EntityTickList ticking) {
        for (Entity rider : mount.getPassengers()) {
            if (rider.isRemoved() || rider.getVehicle() != mount) continue;
            if (!(rider instanceof Player) && !ticking.contains(rider)) {
                rider.setOldPosAndRot();
                rider.tickCount++;
                rider.rideTick();
            }
            tickRiders(rider, ticking);
        }
    }

    /**
     * Replaces EntityRenderDispatcher#shouldRender for units out of the normal range: vanilla hides entities past
     * 64 blocks x their size, and Sodium hides everything outside the rendered chunk sections. Returns null to keep
     * the normal check (near units, so Sodium's occlusion culling still works for them).
     */
    public static Boolean shouldRender(Entity e, Frustum frustum, double camX, double camY, double camZ) {
        passed = null;
        if (!FarSight.isBattle(e)) return null;
        int range = FarSight.range();
        double dx = e.getX() - camX, dy = e.getY() - camY, dz = e.getZ() - camZ;
        double h2 = dx * dx + dz * dz;
        if (range > 0 && h2 + dy * dy > (double) range * range) return false;
        // far units: a shape instead of the model (BattleLodRenderer)
        if (BattleLodRenderer.replace(e, frustum, camX, camY, camZ)) return false;
        if (range <= 0) return null;
        double near = Math.max(0, (Minecraft.getInstance().options.getEffectiveRenderDistance() - 1) * 16);
        if (h2 < near * near && e.shouldRender(camX, camY, camZ)) return null;
        if (h2 + dy * dy > (double) range * range) return false;
        // crew inside a tank hull / cockpit stay hidden (SoldierRenderer#shouldRender)
        if (e instanceof SoldierEntity && e.getVehicle() != null && Mods.SUPERB_WARFARE && SuperbCompat.isEnclosed(e.getVehicle(), e)) return false;
        if (!e.noCulling) {
            AABB box = e.getBoundingBoxForCulling().inflate(2.0);
            if (box.hasNaN() || box.getSize() == 0.0) box = new AABB(e.getX() - 3, e.getY() - 3, e.getZ() - 3, e.getX() + 3, e.getY() + 3, e.getZ() + 3);
            if (!frustum.isVisible(box)) return false;
        }
        passed = e;
        return true;
    }

    /** LevelRenderer also skips entities whose chunk section isn't built, which is every section past the render distance. */
    public static boolean passedSectionCheck(BlockPos pos) {
        Entity e = passed;
        passed = null;
        return e != null && e.blockPosition().equals(pos);
    }

    /** The far clip plane is 4x the render distance (768 blocks at 12 chunks); units further out would be clipped. */
    public static float depthFar(float vanilla) {
        int range = FarSight.range();
        return range <= 0 ? vanilla : Math.max(vanilla, range + 128f);
    }
}
