package com.frontline.ai;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Something a soldier can hear or notice without seeing the source directly.
 *
 * @param radius how far away (blocks) a soldier with hearingRange 64 notices it. Scaled per soldier.
 */
public record Stimulus(Kind kind, Vec3 pos, double radius, @Nullable Entity source, long gameTime, @Nullable Vec3 direction) {

    public enum Kind {
        /** A shot. direction = where it was aimed, used for near-miss suppression. */
        GUNSHOT,
        /** Suppressed shot: much shorter radius. */
        SUPPRESSED_GUNSHOT,
        EXPLOSION,
        /** Bullet impact / ricochet near the listener. */
        IMPACT,
        /** A light source suddenly seen (flashlight beam, flare, muzzle flash at night). */
        LIGHT,
        /** Generic loud noise (block break, door, vehicle engine). */
        NOISE,
        /** Ally shouting a contact report. */
        CALLOUT
    }
}
