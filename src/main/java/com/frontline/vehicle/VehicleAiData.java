package com.frontline.vehicle;

import com.frontline.command.Order;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import org.jetbrains.annotations.Nullable;

/** AI settings stored on a Superb Warfare vehicle as a NeoForge data attachment. */
public final class VehicleAiData {
    public boolean enabled;
    public int team = -1;
    public int mode;          // UnitEnums.Mode ordinal
    public int smartness = 60;
    public double cruiseAltitude = 30;
    public boolean infiniteFuel = true;   // helicopters: above ground, jets: x3
    @Nullable public Vec3 home;
    @Nullable public Order order;
    @Nullable public Vec3 runwayStart;
    @Nullable public Vec3 runwayEnd;

    // runtime (not saved)
    public int flightPhase;
    public int phaseTicks;
    public int stuckTicks;
    public int recoverTicks;
    public int recoverTurn;
    public Vec3 lastPos = Vec3.ZERO;
    public int gearPulse;
    public boolean gearUp;
    @Nullable public Vec3 patrolPoint;
    @Nullable public net.minecraft.world.level.pathfinder.Path path;
    public int repathTicks;
    public String debug = "";
    public int strafeBreak;
    public float lastRoll;
    public double lastAimErr = -1;
    public int lastFire = 9;
    public int approachLeg;   // 0 to entry point, 1 intercept centreline, 2 final
    @Nullable public Vec3 losSpot;       // ground: firing position with a line of sight to a hidden contact
    @Nullable public java.util.UUID losFor;
    public int losTicks;

    public static final IAttachmentSerializer<CompoundTag, VehicleAiData> SERIALIZER = new IAttachmentSerializer<>() {
        @Override
        public VehicleAiData read(IAttachmentHolder holder, CompoundTag t, HolderLookup.Provider provider) {
            VehicleAiData d = new VehicleAiData();
            d.enabled = t.getBoolean("enabled");
            d.team = t.contains("team") ? t.getInt("team") : -1;
            d.mode = t.getInt("mode");
            d.smartness = t.contains("smartness") ? t.getInt("smartness") : 60;
            d.cruiseAltitude = t.contains("cruise") ? t.getDouble("cruise") : 30;
            d.infiniteFuel = !t.contains("fuel") || t.getBoolean("fuel");
            d.home = readVec(t, "home");
            d.runwayStart = readVec(t, "rwS");
            d.runwayEnd = readVec(t, "rwE");
            if (t.contains("order")) d.order = Order.load(t.getCompound("order"));
            return d;
        }

        @Override
        public CompoundTag write(VehicleAiData d, HolderLookup.Provider provider) {
            CompoundTag t = new CompoundTag();
            t.putBoolean("enabled", d.enabled);
            t.putInt("team", d.team);
            t.putInt("mode", d.mode);
            t.putInt("smartness", d.smartness);
            t.putDouble("cruise", d.cruiseAltitude);
            t.putBoolean("fuel", d.infiniteFuel);
            writeVec(t, "home", d.home);
            writeVec(t, "rwS", d.runwayStart);
            writeVec(t, "rwE", d.runwayEnd);
            if (d.order != null) t.put("order", d.order.save());
            return t;
        }
    };

    private static void writeVec(CompoundTag t, String k, @Nullable Vec3 v) {
        if (v == null) return;
        CompoundTag c = new CompoundTag();
        c.putDouble("x", v.x);
        c.putDouble("y", v.y);
        c.putDouble("z", v.z);
        t.put(k, c);
    }

    @Nullable
    private static Vec3 readVec(CompoundTag t, String k) {
        if (!t.contains(k)) return null;
        CompoundTag c = t.getCompound(k);
        return new Vec3(c.getDouble("x"), c.getDouble("y"), c.getDouble("z"));
    }
}
