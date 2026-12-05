package com.frontline.weapon;

import com.frontline.ai.Stimulus;
import com.frontline.ai.StimulusManager;
import com.frontline.entity.SoldierEntity;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shared hitscan used by weapons that have no NPC-capable firing API of their own (Point Blank, fallback). */
public final class HitscanUtil {
    private HitscanUtil() {}

    public static Vec3 jitter(SoldierEntity s, Vec3 dir, float errorDeg) {
        if (errorDeg <= 0) return dir.normalize();
        double yaw = Math.atan2(dir.z, dir.x);
        double pitch = Math.asin(Mth.clamp(dir.normalize().y, -1, 1));
        yaw += s.getRandom().nextGaussian() * Math.toRadians(errorDeg);
        pitch += s.getRandom().nextGaussian() * Math.toRadians(errorDeg) * 0.7;
        double c = Math.cos(pitch);
        return new Vec3(Math.cos(yaw) * c, Math.sin(pitch), Math.sin(yaw) * c);
    }

    /** Fires one ray. Returns the entity hit or null. Applies damage and FX. */
    public static Entity shoot(SoldierEntity s, Vec3 from, Vec3 dir, double range, float damage, boolean tracer) {
        ServerLevel level = (ServerLevel) s.level();
        Vec3 to = from.add(dir.scale(range));
        BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, s));
        Vec3 end = block.getType() == HitResult.Type.MISS ? to : block.getLocation();
        AABB box = s.getBoundingBox().expandTowards(end.subtract(from)).inflate(1.0);
        EntityHitResult ehr = ProjectileUtil.getEntityHitResult(level, s, from, end, box,
                e -> e.isPickable() && !e.isSpectator() && e != s.getVehicle() && !s.isAlliedTo(e), 0.0f);
        Entity hit = null;
        if (ehr != null) {
            hit = ehr.getEntity();
            end = ehr.getLocation();
            float dmg = damage;
            if (hit instanceof LivingEntity le && end.y > le.getEyeY() - 0.25) dmg *= 1.8f; // headshot
            boolean wasInvul = hit.invulnerableTime > 0;
            hit.invulnerableTime = 0; // automatic fire must not be eaten by i-frames
            hit.hurt(s.damageSources().mobAttack(s), dmg);
            if (!wasInvul && hit instanceof LivingEntity le) le.invulnerableTime = 0;
            level.sendParticles(ParticleTypes.DAMAGE_INDICATOR, end.x, end.y, end.z, 2, 0.1, 0.1, 0.1, 0.1);
        } else if (block.getType() != HitResult.Type.MISS) {
            level.sendParticles(ParticleTypes.SMOKE, end.x, end.y, end.z, 3, 0.05, 0.05, 0.05, 0.01);
            level.sendParticles(ParticleTypes.CRIT, end.x, end.y, end.z, 2, 0.05, 0.05, 0.05, 0.2);
            StimulusManager.emit(level, Stimulus.Kind.IMPACT, end, 10, s, dir);
        }
        if (tracer) {
            double len = end.distanceTo(from);
            for (double d = 2; d < len; d += 2.5) {
                Vec3 p = from.add(dir.scale(d));
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.x, p.y, p.z, 1, 0, 0, 0, 0);
            }
        }
        return hit;
    }

    public static void muzzleFlash(SoldierEntity s, Vec3 dir) {
        ServerLevel level = (ServerLevel) s.level();
        Vec3 m = s.getEyePosition().add(dir.scale(0.9)).add(0, -0.15, 0);
        level.sendParticles(ParticleTypes.FLAME, m.x, m.y, m.z, 1, 0.02, 0.02, 0.02, 0.0);
        level.sendParticles(ParticleTypes.SMOKE, m.x, m.y, m.z, 2, 0.03, 0.03, 0.03, 0.01);
    }
}
