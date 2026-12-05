package com.frontline.sim;

import net.minecraft.nbt.CompoundTag;

/** One unit (a soldier, or a vehicle with its crew) while it is a lightweight record instead of entities. */
public final class SimUnit {
    public static final byte ORDER_NONE = 0, ORDER_MOVE = 1, ORDER_ATTACK_MOVE = 2;

    public final int id;
    public int tpl;
    public int team;
    public double x, y, z;
    public float yaw;
    public float hp;
    public int mode;
    public byte orderType;
    public double ox, oy, oz;
    public double hx, hy, hz;

    // runtime, not saved
    int target = -1;
    /** A real (entity) enemy it is fighting, near a player where the two kinds meet. */
    net.minecraft.world.entity.Entity realTarget;
    int cooldown;
    int retarget;
    double seekX = Double.NaN, seekZ;
    int seekTicks;
    boolean moved;

    SimUnit(int id) {
        this.id = id;
    }

    CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putInt("id", id);
        t.putInt("tpl", tpl);
        t.putInt("team", team);
        t.putDouble("x", x);
        t.putDouble("y", y);
        t.putDouble("z", z);
        t.putFloat("yaw", yaw);
        t.putFloat("hp", hp);
        t.putInt("mode", mode);
        t.putByte("ot", orderType);
        if (orderType != ORDER_NONE) {
            t.putDouble("ox", ox);
            t.putDouble("oy", oy);
            t.putDouble("oz", oz);
        }
        t.putDouble("hx", hx);
        t.putDouble("hy", hy);
        t.putDouble("hz", hz);
        return t;
    }

    static SimUnit load(CompoundTag t) {
        SimUnit u = new SimUnit(t.getInt("id"));
        u.tpl = t.getInt("tpl");
        u.team = t.getInt("team");
        u.x = t.getDouble("x");
        u.y = t.getDouble("y");
        u.z = t.getDouble("z");
        u.yaw = t.getFloat("yaw");
        u.hp = t.getFloat("hp");
        u.mode = t.getInt("mode");
        u.orderType = t.getByte("ot");
        u.ox = t.getDouble("ox");
        u.oy = t.getDouble("oy");
        u.oz = t.getDouble("oz");
        u.hx = t.getDouble("hx");
        u.hy = t.getDouble("hy");
        u.hz = t.getDouble("hz");
        return u;
    }

    double dist2(SimUnit o) {
        double dx = x - o.x, dz = z - o.z;
        return dx * dx + dz * dz;
    }
}
