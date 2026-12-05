package com.frontline.command;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.Teams;
import com.frontline.entity.UnitEnums;
import com.frontline.entity.UnitLoadout;
import com.frontline.net.Net;
import com.frontline.registry.ModAttachments;
import com.frontline.vehicle.VehicleAiData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server side of the RTS commander: mode switching, orders, battle controls. */
public final class CommandService {
    public static final String SAVE_KEY = "frontline_commander_save";

    private CommandService() {}

    /** Ops, the single-player owner (cheats or not) and creative players may command. */
    public static boolean canCommand(ServerPlayer p) {
        return p.hasPermissions(2) || p.isCreative() || p.server.isSingleplayerOwner(p.getGameProfile());
    }

    // ------------------------------------------------------------------ commander mode

    public static void commanderMode(ServerPlayer p, Net.CommanderMode msg) {
        if (msg.enable()) enter(p);
        else leave(p, true);
    }

    public static void enter(ServerPlayer p) {
        if (!canCommand(p)) {
            p.displayClientMessage(Component.translatable("frontline.msg.no_permission"), true);
            sync(p, "");
            return;
        }
        if (Possession.isPossessing(p)) Possession.release(p, false);
        if (!Teams.isCommanding(p)) {
            CompoundTag save = new CompoundTag();
            save.putDouble("x", p.getX());
            save.putDouble("y", p.getY());
            save.putDouble("z", p.getZ());
            save.putFloat("yaw", p.getYRot());
            save.putFloat("pitch", p.getXRot());
            save.putString("dim", p.level().dimension().location().toString());
            save.putInt("mode", p.gameMode.getGameModeForPlayer().getId());
            p.getPersistentData().put(SAVE_KEY, save);
            p.getPersistentData().putBoolean(Teams.COMMANDER_KEY, true);
            // The camera is the player in spectator: chunks load wherever the commander looks,
            // and nothing can see or shoot the commander's body.
            p.setGameMode(GameType.SPECTATOR);
            // step back and up, looking down at where the player stood: the battlefield is in view straight away
            net.minecraft.world.phys.Vec3 back = net.minecraft.world.phys.Vec3.directionFromRotation(0, p.getYRot()).scale(-12);
            p.teleportTo(p.serverLevel(), p.getX() + back.x, p.getY() + 16, p.getZ() + back.z, p.getYRot(), 50f); // syncs rotation too
        }
        sync(p, "");
    }

    public static void leave(ServerPlayer p, boolean restorePosition) {
        if (!Teams.isCommanding(p)) {
            sync(p, "");
            return;
        }
        CompoundTag save = p.getPersistentData().getCompound(SAVE_KEY);
        p.getPersistentData().remove(Teams.COMMANDER_KEY);
        p.getPersistentData().remove(SAVE_KEY);
        if (restorePosition && save.contains("x")) {
            ServerLevel lvl = p.serverLevel();
            for (ServerLevel l : p.server.getAllLevels()) if (l.dimension().location().toString().equals(save.getString("dim"))) lvl = l;
            p.teleportTo(lvl, save.getDouble("x"), save.getDouble("y"), save.getDouble("z"), save.getFloat("yaw"), save.getFloat("pitch"));
        }
        GameType mode = GameType.byId(save.contains("mode") ? save.getInt("mode") : GameType.SURVIVAL.getId());
        p.setGameMode(mode == GameType.SPECTATOR ? GameType.SURVIVAL : mode);
        sync(p, "");
    }

    public static void sync(ServerPlayer p, String message) {
        PacketDistributor.sendToPlayer(p, new Net.State(Teams.isCommanding(p), Possession.isPossessing(p),
                BattleState.isPaused(p.server), BattleState.isAiPaused(), p.server.tickRateManager().tickrate(), Teams.playerTeam(p), message));
    }

    public static void syncAll(net.minecraft.server.MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) if (Teams.isCommanding(p) || Possession.isPossessing(p)) sync(p, "");
    }

    // ------------------------------------------------------------------ battle controls

    public static void battle(ServerPlayer p, String action, float value) {
        if (action.equals("release")) {
            if (Possession.isPossessing(p)) Possession.release(p, value > 0);
            return;
        }
        if (!canCommand(p)) return;
        switch (action) {
            case "pause" -> BattleState.setPaused(p.server, true);
            case "play" -> {
                BattleState.setPaused(p.server, false);
                BattleState.setAiOnlyPause(false);
            }
            case "toggle_pause" -> BattleState.setPaused(p.server, !BattleState.isPaused(p.server));
            case "ai_pause" -> BattleState.setAiOnlyPause(value > 0);
            case "speed" -> BattleState.setSpeed(p.server, 20f * Mth.clamp(value, 0.1f, 5f));
            case "team" -> Teams.setPlayerTeam(p, Mth.clamp((int) value, 0, UnitEnums.Team.values().length - 1));
            case "clear_team" -> {
                int team = (int) value;
                for (ServerLevel l : p.server.getAllLevels())
                    for (Entity e : l.getAllEntities())
                        if (e instanceof SoldierEntity s && (team < 0 || s.getTeamId() == team)) s.discard();
                for (ServerLevel l : p.server.getAllLevels()) com.frontline.sim.BattleSim.get(l).clear(team);
            }
            default -> {}
        }
        syncAll(p.server);
    }

    // ------------------------------------------------------------------ orders

    public static void handle(ServerPlayer p, int[] ids, CompoundTag cmd) {
        if (!canCommand(p)) return;
        ServerLevel level = p.serverLevel();
        List<Entity> units = new ArrayList<>();
        for (int id : ids) {
            Entity e = level.getEntity(id);
            if (e == null) continue;
            if (e instanceof SoldierEntity || (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e))) units.add(e);
        }
        String action = cmd.getString("action");
        if (action.equals("possess")) {
            if (!units.isEmpty()) Possession.possess(p, units.get(0));
            return;
        }
        // mass battle records the commander selected (drawn as shapes, not entities)
        int[] vids = cmd.getIntArray("vids");
        if (vids.length > 0) com.frontline.sim.BattleSim.get(level).command(p, vids, cmd);
        if (units.isEmpty()) return;
        Vec3 pos = cmd.contains("x") ? new Vec3(cmd.getDouble("x"), cmd.getDouble("y"), cmd.getDouble("z")) : null;
        boolean sprint = cmd.getBoolean("sprint");
        switch (action) {
            case "move", "attack_move", "land" -> {
                if (pos == null) return;
                Order.Type type = action.equals("move") ? Order.Type.MOVE : action.equals("land") ? Order.Type.LAND : Order.Type.ATTACK_MOVE;
                List<Vec3> slots = Formation.slots(cmd.getString("formation"), pos, facing(units, pos, cmd), units.size(), level);
                List<Entity> ordered = Formation.assign(units, slots);
                for (int i = 0; i < ordered.size(); i++) {
                    Entity e = ordered.get(i);
                    Vec3 dest = e instanceof SoldierEntity ? slots.get(i) : (units.size() > 1 ? slots.get(i) : pos);
                    order(e, new Order(type, dest, null, facing(units, pos, cmd), sprint));
                }
            }
            case "attack" -> {
                if (!cmd.hasUUID("target")) return;
                UUID t = cmd.getUUID("target");
                for (Entity e : units) order(e, new Order(Order.Type.ATTACK_TARGET, null, t, Float.NaN, sprint));
            }
            case "board" -> {
                Entity vehicle = level.getEntity(cmd.getInt("vehicle"));
                if (vehicle == null) return;
                for (Entity e : units)
                    if (e instanceof SoldierEntity s && s.getVehicle() != vehicle)
                        s.setOrder(new Order(Order.Type.BOARD, vehicle.position(), vehicle.getUUID(), Float.NaN, true));
            }
            case "dismount" -> {
                for (Entity e : units) {
                    if (e instanceof SoldierEntity s && s.getVehicle() != null) s.setOrder(new Order(Order.Type.DISMOUNT, null, null, Float.NaN, false));
                    else if (SuperbCompat.isVehicle(e)) {
                        for (Entity c : List.copyOf(e.getPassengers()))
                            if (c instanceof SoldierEntity s) s.setOrder(new Order(Order.Type.DISMOUNT, null, null, Float.NaN, false));
                        VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
                        d.order = null;
                    }
                }
            }
            case "stop" -> {
                for (Entity e : units) {
                    if (e instanceof SoldierEntity s) {
                        s.setAnchor(s.position());
                        s.setOrder(null);
                    } else if (SuperbCompat.isVehicle(e)) {
                        VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
                        d.order = null;
                        d.home = e.position();
                    }
                }
            }
            case "mode" -> {
                UnitEnums.Mode m = UnitEnums.Mode.byId(cmd.getInt("value"));
                for (Entity e : units) {
                    if (e instanceof SoldierEntity s) {
                        s.setMode(m);
                        if (m == UnitEnums.Mode.FOLLOW) s.setCommander(p.getUUID());
                        if (m == UnitEnums.Mode.DEFEND || m == UnitEnums.Mode.HOLD || m == UnitEnums.Mode.AMBUSH) s.setAnchor(s.position());
                    } else if (SuperbCompat.isVehicle(e)) {
                        VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
                        d.mode = m.ordinal();
                        if (m == UnitEnums.Mode.DEFEND || m == UnitEnums.Mode.HOLD) d.home = e.position();
                        for (Entity c : e.getPassengers()) if (c instanceof SoldierEntity s) s.setMode(m);
                    }
                }
            }
            case "fire" -> {
                UnitEnums.FireDiscipline fd = UnitEnums.FireDiscipline.byId(cmd.getInt("value"));
                forSoldiers(units, s -> s.setFireDiscipline(fd));
            }
            case "smartness" -> {
                int v = Mth.clamp(cmd.getInt("value"), 0, 100);
                forSoldiers(units, s -> s.setSmartness(v));
                for (Entity e : units) if (SuperbCompat.isVehicle(e)) e.getData(ModAttachments.VEHICLE_AI).smartness = v;
            }
            case "team" -> {
                int t = Mth.clamp(cmd.getInt("value"), 0, UnitEnums.Team.values().length - 1);
                forSoldiers(units, s -> s.setTeamId(t));
                for (Entity e : units) if (SuperbCompat.isVehicle(e)) e.getData(ModAttachments.VEHICLE_AI).team = t;
            }
            case "resupply" -> forSoldiers(units, SoldierEntity::resupply);
            case "heal" -> forSoldiers(units, s -> s.setHealth(s.getMaxHealth()));
            case "delete" -> {
                for (Entity e : units) {
                    if (SuperbCompat.isVehicle(e) && cmd.getBoolean("withCrew"))
                        for (Entity c : List.copyOf(e.getPassengers())) if (c instanceof SoldierEntity) c.discard();
                    e.discard();
                }
            }
            case "get_loadout" -> {
                SoldierEntity first = null;
                for (Entity e : units) {
                    if (e instanceof SoldierEntity s) first = s;
                    else for (Entity c : e.getPassengers()) if (first == null && c instanceof SoldierEntity s) first = s;
                    if (first != null) break;
                }
                if (first == null) return;
                PacketDistributor.sendToPlayer(p, new Net.LoadoutData(first.getId(), cmd.getString("purpose"),
                        configOf(first).toTag(level.registryAccess())));
            }
            case "edit" -> {
                UnitLoadout l = UnitLoadout.fromTag(cmd.getCompound("loadout"), level.registryAccess());
                forSoldiers(units, s -> {
                    UnitLoadout copy = l.copy(level.registryAccess());
                    s.applyLoadout(copy);
                });
            }
            case "vehicle_ai" -> {
                for (Entity e : units) {
                    if (!SuperbCompat.isVehicle(e)) continue;
                    VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
                    d.enabled = cmd.getBoolean("enabled");
                    if (cmd.contains("cruise")) d.cruiseAltitude = Mth.clamp(cmd.getDouble("cruise"), 8, 120);
                }
            }
            default -> {}
        }
    }

    /**
     * A placed soldier's configuration, as a preset or edit would want it: what it wears and holds now, its AI
     * settings, and its configured (not its remaining) magazines and grenades.
     */
    public static UnitLoadout configOf(SoldierEntity s) {
        UnitLoadout l = s.snapshotLoadout();
        l.spareMagazines = s.loadout().spareMagazines;
        l.grenades = s.loadout().grenades;
        l.mode = s.getMode().ordinal();
        l.smartness = s.getSmartness();
        l.team = s.getTeamId();
        if (s.hasCustomName()) l.name = s.getCustomName().getString();
        return l;
    }

    private static float facing(List<Entity> units, Vec3 pos, CompoundTag cmd) {
        if (cmd.contains("facing")) return cmd.getFloat("facing");
        Vec3 c = Vec3.ZERO;
        for (Entity e : units) c = c.add(e.position());
        c = c.scale(1.0 / units.size());
        return (float) (Mth.atan2(pos.z - c.z, pos.x - c.x) * Mth.RAD_TO_DEG) - 90f;
    }

    private static void order(Entity e, Order o) {
        if (e instanceof SoldierEntity s) {
            if (s.getVehicle() != null && SuperbCompat.isVehicle(s.getVehicle()) && o.type != Order.Type.ATTACK_TARGET) {
                // crew member selected: the order goes to the vehicle
                order(s.getVehicle(), o);
                return;
            }
            s.setOrder(o);
        } else if (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e)) {
            VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
            d.enabled = true;
            d.order = o;
            d.path = null;
            if (o.type == Order.Type.ATTACK_TARGET) {
                for (Entity c : e.getPassengers()) if (c instanceof SoldierEntity s) s.setOrder(o);
            }
        }
    }

    private static void forSoldiers(List<Entity> units, java.util.function.Consumer<SoldierEntity> f) {
        for (Entity e : units) {
            if (e instanceof SoldierEntity s) f.accept(s);
            else for (Entity c : e.getPassengers()) if (c instanceof SoldierEntity s) f.accept(s);
        }
    }
}
