package com.frontline.command;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** A direct command from the RTS commander. Lives on the unit until completed or replaced. */
public final class Order {
    public enum Type {
        /** Walk to pos, only return fire on the way. */
        MOVE,
        /** Walk to pos but stop to fight anything seen. */
        ATTACK_MOVE,
        /** Kill a specific entity. */
        ATTACK_TARGET,
        /** Walk to a Superb Warfare vehicle and climb in. */
        BOARD,
        /** Leave the current vehicle. */
        DISMOUNT,
        /** Fixed-wing / helicopter: fly over pos, land there (helicopter) or land on runway (jet). */
        LAND,
        /** Stop and hold the current position. */
        STOP
    }

    public final Type type;
    @Nullable public final Vec3 pos;
    @Nullable public final UUID target;
    /** Facing to adopt on arrival, degrees; NaN = keep. */
    public final float facing;
    public final boolean sprint;

    public Order(Type type, @Nullable Vec3 pos, @Nullable UUID target, float facing, boolean sprint) {
        this.type = type;
        this.pos = pos;
        this.target = target;
        this.facing = facing;
        this.sprint = sprint;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("type", type.ordinal());
        if (pos != null) {
            t.putDouble("x", pos.x);
            t.putDouble("y", pos.y);
            t.putDouble("z", pos.z);
        }
        if (target != null) t.putUUID("target", target);
        t.putFloat("facing", facing);
        t.putBoolean("sprint", sprint);
        return t;
    }

    public static Order load(CompoundTag t) {
        Type type = Type.values()[Math.floorMod(t.getInt("type"), Type.values().length)];
        Vec3 pos = t.contains("x") ? new Vec3(t.getDouble("x"), t.getDouble("y"), t.getDouble("z")) : null;
        UUID target = t.hasUUID("target") ? t.getUUID("target") : null;
        return new Order(type, pos, target, t.getFloat("facing"), t.getBoolean("sprint"));
    }
}
