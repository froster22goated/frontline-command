package com.frontline.command;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.UnitEnums;
import com.frontline.entity.UnitLoadout;
import com.frontline.registry.ModAttachments;
import com.frontline.registry.ModEntities;
import com.frontline.vehicle.VehicleAiData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Spawning from the commander sidebar.
 *
 * <pre>
 * kind      "soldier" | "vehicle"
 * loadout   UnitLoadout tag (soldier, or crew for vehicles)
 * points    list of {x,y,z}  (soldiers: one per unit; vehicles: first point)
 * yaw       facing
 * count     soldiers to spawn around the first point when only one point is given
 * vehicle   entity id (e.g. superbwarfare:...)
 * crew      spawn with crew?
 * fullCrew  fill every seat instead of driver + weapon seats
 * mode, smartness, cruise, team
 * runway    [x1,y1,z1,x2,y2,z2]  (jets)
 * </pre>
 */
public final class SpawnService {
    public static final int MAX_PER_REQUEST = 48;

    private SpawnService() {}

    public static void handle(ServerPlayer p, CompoundTag data) {
        if (!CommandService.canCommand(p)) return;
        ServerLevel level = p.serverLevel();
        UnitLoadout loadout = UnitLoadout.fromTag(data.getCompound("loadout"), level.registryAccess());
        List<Vec3> points = new ArrayList<>();
        ListTag list = data.getList("points", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(list.size(), MAX_PER_REQUEST); i++) {
            CompoundTag t = list.getCompound(i);
            points.add(new Vec3(t.getDouble("x"), t.getDouble("y"), t.getDouble("z")));
        }
        if (points.isEmpty()) return;
        float yaw = data.getFloat("yaw");
        int army = data.getInt("army");
        if (army > 1) {
            // mass battle army: one real prototype, copied into lightweight records (BattleSim)
            Entity proto = data.getString("kind").equals("vehicle")
                    ? spawnVehicle(p, level, data, loadout, points.get(0), yaw)
                    : soldier(level, loadout, points.get(0), yaw, p);
            if (proto == null) return;
            if (!com.frontline.sim.BattleSim.supports(proto)) {
                CommandService.sync(p, "Armies work for soldiers and ground vehicles: placed one " + proto.getName().getString());
                return;
            }
            String name = proto.getName().getString();
            int n = com.frontline.sim.BattleSim.get(level).spawnArmy(level, proto, army, points.get(0), yaw);
            CommandService.sync(p, "Army of " + n + "x " + name + " deployed");
            return;
        }
        if (data.getString("kind").equals("vehicle")) {
            spawnVehicle(p, level, data, loadout, points.get(0), yaw);
            return;
        }
        int count = Mth.clamp(data.contains("count") ? data.getInt("count") : 1, 1, MAX_PER_REQUEST);
        if (points.size() == 1 && count > 1) {
            points = Formation.slots(data.contains("formation") ? data.getString("formation") : "line", points.get(0), yaw, count, level);
        }
        int n = 0;
        for (Vec3 pt : points) if (soldier(level, loadout.copy(level.registryAccess()), pt, yaw, p) != null) n++;
        CommandService.sync(p, n + "x " + loadout.name + " deployed");
    }

    public static SoldierEntity soldier(ServerLevel level, UnitLoadout l, Vec3 pos, float yaw, @org.jetbrains.annotations.Nullable ServerPlayer commander) {
        SoldierEntity s = ModEntities.SOLDIER.get().create(level);
        if (s == null) return null;
        s.moveTo(pos.x, pos.y + 0.05, pos.z, yaw, 0);
        s.setYHeadRot(yaw);
        s.setYBodyRot(yaw);
        s.finalizeSpawn(level, level.getCurrentDifficultyAt(s.blockPosition()), MobSpawnType.COMMAND, null);
        s.applyLoadout(l);
        s.setAnchor(pos);
        if (commander != null) s.setCommander(commander.getUUID());
        level.addFreshEntity(s);
        return s;
    }

    public static Entity spawnVehicle(@org.jetbrains.annotations.Nullable ServerPlayer p, ServerLevel level, CompoundTag data, UnitLoadout crewLoadout, Vec3 pos, float yaw) {
        if (!Mods.SUPERB_WARFARE) return null;
        ResourceLocation id = ResourceLocation.tryParse(data.getString("vehicle"));
        if (id == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(id)) return null;
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(id);
        Entity v = type.create(level);
        if (v == null) return null;
        if (!SuperbCompat.isVehicle(v)) {
            v.discard();
            msg(p, Component.literal("Not a Superb Warfare vehicle: " + id));
            return null;
        }
        SuperbCompat.Kind kind = SuperbCompat.kind(v);
        Vec3 spawn = pos;
        Vec3 rwS = null, rwE = null;
        if (kind == SuperbCompat.Kind.JET) {
            int[] rw = data.getIntArray("runway");
            if (rw.length == 6) {
                rwS = new Vec3(rw[0] + 0.5, rw[1] + 1, rw[2] + 0.5);
                rwE = new Vec3(rw[3] + 0.5, rw[4] + 1, rw[5] + 0.5);
                if (rwS.distanceTo(rwE) < 40) {
                    v.discard();
                    msg(p, Component.translatable("frontline.msg.runway_short"));
                    return null;
                }
                spawn = rwS;
                yaw = (float) (Mth.atan2(rwE.z - rwS.z, rwE.x - rwS.x) * Mth.RAD_TO_DEG) - 90f;
            } else if (!data.getBoolean("airborne")) {
                v.discard();
                msg(p, Component.translatable("frontline.msg.need_runway"));
                return null;
            }
        }
        boolean airborne = data.getBoolean("airborne") && (kind == SuperbCompat.Kind.JET || kind == SuperbCompat.Kind.HELICOPTER);
        if (airborne) spawn = spawn.add(0, kind == SuperbCompat.Kind.JET ? 80 : 30, 0);
        v.moveTo(spawn.x, spawn.y + 0.2, spawn.z, yaw, 0);
        level.addFreshEntity(v);
        SuperbCompat.refuel(v, false);

        int team = data.contains("team") ? data.getInt("team") : crewLoadout.team;
        VehicleAiData d = v.getData(ModAttachments.VEHICLE_AI);
        d.team = team;
        d.mode = data.contains("mode") ? data.getInt("mode") : UnitEnums.Mode.ATTACK.ordinal();
        d.smartness = data.contains("smartness") ? data.getInt("smartness") : crewLoadout.smartness;
        d.cruiseAltitude = data.contains("cruise") ? Mth.clamp(data.getDouble("cruise"), 8, 120) : 30;
        d.home = spawn;
        d.runwayStart = rwS;
        d.runwayEnd = rwE;
        d.enabled = data.getBoolean("crew");
        if (airborne && kind == SuperbCompat.Kind.JET) {
            d.flightPhase = 3; // cruise
            d.gearUp = true;
            v.setDeltaMovement(Vec3.directionFromRotation(0, yaw).scale(1.6));
        }
        if (airborne) SuperbCompat.startEngine(v);

        int crew = 0;
        if (data.getBoolean("crew")) {
            int seats = SuperbCompat.seats(v);
            int last = 0;
            for (int s = 0; s < seats; s++) if (SuperbCompat.hasWeaponAt(v, s)) last = s;
            int fill = data.getBoolean("fullCrew") ? seats : last + 1;
            for (int s = 0; s < fill; s++) {
                UnitLoadout l = crewLoadout.copy(level.registryAccess());
                l.team = team;
                l.mode = d.mode;
                l.smartness = d.smartness;
                SoldierEntity c = soldier(level, l, spawn, yaw, p);
                if (c == null) break;
                if (!c.startRiding(v, true)) {
                    c.discard();
                    break;
                }
                crew++;
            }
        }
        if (p != null) CommandService.sync(p, id.getPath() + (crew > 0 ? " deployed with " + crew + " crew" : " deployed (no crew)"));
        return v;
    }

    private static void msg(@org.jetbrains.annotations.Nullable ServerPlayer p, Component c) {
        if (p != null) p.displayClientMessage(c, true);
    }
}
