package com.frontline.ai;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** What a soldier knows about one enemy. */
public final class Contact {
    public final Entity entity;
    /** Best guess of the enemy position; exact while visible, a noisy estimate when only heard. */
    public Vec3 lastKnownPos;
    public long lastSeenTick = -10000;
    public long lastHeardTick = -10000;
    /** 0..1 how sure the soldier is that this is a real enemy. >= 1 means "detected". */
    public float awareness;
    public boolean visible;
    /** Enemy fired in our direction recently. */
    public long lastShotAtUsTick = -10000;
    public double distance;
    /** Game tick this contact was last looked at by perception (visible or not). */
    public long perceivedTick = -10000;

    public Contact(Entity entity) {
        this.entity = entity;
        this.lastKnownPos = entity.position();
    }

    public boolean detected() {
        return awareness >= 1f;
    }

    public Vec3 aimPoint() {
        return visible ? entity.getBoundingBox().getCenter() : lastKnownPos.add(0, 1.0, 0);
    }
}
