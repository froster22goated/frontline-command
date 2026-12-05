package com.frontline.command;

import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.registry.ModAttachments;
import com.frontline.vehicle.VehicleAiData;
import com.frontline.vehicle.VehicleController;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

/**
 * /frontline pause | play | speed <x> | aipause | clear | vehicle <entity> ... (debug) | calibrate <sign> <v>
 */
public final class FrontlineCommands {
    private FrontlineCommands() {}

    private static int squad(CommandSourceStack src, int team, int count, net.minecraft.world.phys.Vec3 pos, int smart) {
        var level = src.getLevel();
        com.frontline.entity.UnitLoadout l = new com.frontline.entity.UnitLoadout();
        l.team = team;
        l.smartness = smart;
        l.name = com.frontline.entity.UnitEnums.Team.byId(team).name() + " rifleman";
        l.mainHand = com.frontline.weapon.DefaultGear.rifle(level);
        float yaw = src.getRotation().y;
        var slots = Formation.slots("line", pos, yaw, count, level);
        int n = 0;
        for (var p : slots) if (SpawnService.soldier(level, l.copy(level.registryAccess()), p, yaw, src.getPlayer()) != null) n++;
        int fn = n;
        src.sendSuccess(() -> Component.literal("Spawned " + fn + " soldiers for team " + team), true);
        return n;
    }

    // ------------------------------------------------------------------ presets (saved unit configurations)

    private static final com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> PRESET_NAMES = (c, b) ->
            net.minecraft.commands.SharedSuggestionProvider.suggest(
                    com.frontline.entity.PresetStore.names(c.getSource().registryAccess()).stream()
                            .map(n -> n.matches("[A-Za-z0-9_\\-.+]+") ? n : "\"" + n.replace("\"", "") + "\""), b);

    private static int presetSpawn(CommandSourceStack src, String name, int count, net.minecraft.world.phys.Vec3 pos) {
        var level = src.getLevel();
        var found = com.frontline.entity.PresetStore.find(name, level.registryAccess());
        if (found.isEmpty()) {
            src.sendFailure(Component.literal("No preset called '" + name + "'. /frontline preset list shows them."));
            return 0;
        }
        com.frontline.entity.UnitLoadout l = found.get();
        float yaw = src.getRotation().y;
        var slots = count == 1 ? java.util.List.of(pos) : Formation.slots("line", pos, yaw, count, level);
        int n = 0;
        for (var p : slots) if (SpawnService.soldier(level, l.copy(level.registryAccess()), p, yaw, src.getPlayer()) != null) n++;
        int fn = n;
        src.sendSuccess(() -> Component.literal("Spawned " + fn + "x " + l.name), true);
        return n;
    }

    private static int presetSave(CommandSourceStack src, String name, Entity unit) {
        if (!(unit instanceof SoldierEntity s)) {
            src.sendFailure(Component.literal("That is not a Frontline soldier"));
            return 0;
        }
        com.frontline.entity.UnitLoadout l = CommandService.configOf(s);
        l.name = name;
        boolean existed = com.frontline.entity.PresetStore.exists(name);
        if (!com.frontline.entity.PresetStore.save(l, src.registryAccess())) {
            src.sendFailure(Component.literal("Could not save preset '" + name + "' (see log)"));
            return 0;
        }
        src.sendSuccess(() -> Component.literal((existed ? "Overwrote" : "Saved") + " preset '" + name + "'"), true);
        return 1;
    }

    private static int presetList(CommandSourceStack src) {
        var all = com.frontline.entity.PresetStore.load(src.registryAccess());
        if (all.isEmpty()) {
            src.sendSuccess(() -> Component.literal("No saved presets. Save one from the commander screen (Orders > Save unit as preset) "
                    + "or with /frontline preset save <name> <soldier>."), false);
            return 0;
        }
        for (var l : all) {
            String line = String.format("%s  [team %s, %s, smart %d, hp %.0f, %s]", l.name, com.frontline.entity.UnitEnums.Team.byId(l.team).name(),
                    com.frontline.entity.UnitEnums.Mode.byId(l.mode).label, l.smartness, l.maxHealth,
                    l.mainHand.isEmpty() ? "unarmed" : l.mainHand.getHoverName().getString());
            src.sendSuccess(() -> Component.literal(line), false);
        }
        return all.size();
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> presetCommand() {
        return Commands.literal("preset")
                .then(Commands.literal("list").executes(c -> presetList(c.getSource())))
                .then(Commands.literal("spawn").then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.string()).suggests(PRESET_NAMES)
                        .executes(c -> presetSpawn(c.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"), 1, c.getSource().getPosition()))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 32))
                                .executes(c -> presetSpawn(c.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"),
                                        IntegerArgumentType.getInteger(c, "count"), c.getSource().getPosition()))
                                .then(Commands.argument("pos", net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3())
                                        .executes(c -> presetSpawn(c.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"),
                                                IntegerArgumentType.getInteger(c, "count"), net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos")))))))
                .then(Commands.literal("save").then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.string())
                        .then(Commands.argument("soldier", EntityArgument.entity())
                                .executes(c -> presetSave(c.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"),
                                        EntityArgument.getEntity(c, "soldier"))))))
                .then(Commands.literal("delete").then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.string()).suggests(PRESET_NAMES)
                        .executes(c -> {
                            String name = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name");
                            var found = com.frontline.entity.PresetStore.find(name, c.getSource().registryAccess());
                            boolean ok = com.frontline.entity.PresetStore.delete(found.map(l -> l.name).orElse(name));
                            if (ok) c.getSource().sendSuccess(() -> Component.literal("Deleted preset '" + name + "'"), true);
                            else c.getSource().sendFailure(Component.literal("No preset called '" + name + "'"));
                            return ok ? 1 : 0;
                        })));
    }

    private static int deploy(CommandSourceStack src, net.minecraft.resources.ResourceLocation id, int team, net.minecraft.world.phys.Vec3 pos, boolean crew, boolean airborne) {
        var level = src.getLevel();
        net.minecraft.nbt.CompoundTag d = new net.minecraft.nbt.CompoundTag();
        d.putString("vehicle", id.toString());
        d.putInt("team", team);
        d.putBoolean("crew", crew);
        d.putBoolean("airborne", airborne);
        if (!airborne) {
            // jets parked on the ground: a 150-block runway straight ahead of the command source
            net.minecraft.world.phys.Vec3 dir = net.minecraft.world.phys.Vec3.directionFromRotation(0, src.getRotation().y);
            int y = net.minecraft.util.Mth.floor(pos.y) - 1;
            d.putIntArray("runway", new int[]{net.minecraft.util.Mth.floor(pos.x), y, net.minecraft.util.Mth.floor(pos.z),
                    net.minecraft.util.Mth.floor(pos.x + dir.x * 150), y, net.minecraft.util.Mth.floor(pos.z + dir.z * 150)});
        }
        d.putInt("mode", com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal());
        com.frontline.entity.UnitLoadout l = new com.frontline.entity.UnitLoadout();
        l.team = team;
        l.mainHand = com.frontline.weapon.DefaultGear.rifle(level);
        Entity v = SpawnService.spawnVehicle(src.getPlayer(), level, d, l, pos, src.getRotation().y);
        if (v == null) {
            src.sendFailure(Component.literal("Could not deploy " + id + " (unknown id, not a Superb Warfare vehicle, or a jet without runway: add 'true true' for airborne)"));
            return 0;
        }
        src.sendSuccess(() -> Component.literal("Deployed " + id + " kind=" + SuperbCompat.kind(v) + " crew=" + v.getPassengers().size()), true);
        return 1;
    }

    /**
     * Mass battle army: one unit is spawned as the prototype (a rifleman, or a crewed vehicle), then turned into
     * {@code count} lightweight records in a block formation; the ones near a player become real units.
     */
    private static int army(CommandSourceStack src, int team, int count, net.minecraft.resources.ResourceLocation vehicle, net.minecraft.world.phys.Vec3 pos) {
        var level = src.getLevel();
        float yaw = src.getRotation().y;
        com.frontline.entity.UnitLoadout l = new com.frontline.entity.UnitLoadout();
        l.team = team;
        l.mode = com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal();
        l.name = com.frontline.entity.UnitEnums.Team.byId(team).name() + " rifleman";
        l.mainHand = com.frontline.weapon.DefaultGear.rifle(level);
        Entity proto;
        if (vehicle == null) {
            proto = SpawnService.soldier(level, l, pos, yaw, src.getPlayer());
        } else {
            net.minecraft.nbt.CompoundTag d = new net.minecraft.nbt.CompoundTag();
            d.putString("vehicle", vehicle.toString());
            d.putInt("team", team);
            d.putBoolean("crew", true);
            d.putInt("mode", com.frontline.entity.UnitEnums.Mode.ATTACK.ordinal());
            proto = SpawnService.spawnVehicle(src.getPlayer(), level, d, l, pos, yaw);
        }
        if (proto == null) {
            src.sendFailure(Component.literal("Could not spawn the prototype unit"));
            return 0;
        }
        if (!com.frontline.sim.BattleSim.supports(proto)) {
            src.sendFailure(Component.literal("Mass armies support soldiers and ground vehicles (tanks, cars); " + proto.getType().toShortString() + " stays a single unit"));
            return 0;
        }
        int n = com.frontline.sim.BattleSim.get(level).spawnArmy(level, proto, count, pos, yaw);
        src.sendSuccess(() -> Component.literal("Army of " + n + (vehicle == null ? " soldiers" : "x " + vehicle) + " for team " + team), true);
        return n;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> armyCommand() {
        var team = Commands.argument("team", IntegerArgumentType.integer(0, 3));
        var count = Commands.argument("count", IntegerArgumentType.integer(1, 100000));
        var posArg = net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3();
        return Commands.literal("army").then(team.then(count
                .then(Commands.literal("soldiers")
                        .executes(c -> army(c.getSource(), IntegerArgumentType.getInteger(c, "team"), IntegerArgumentType.getInteger(c, "count"), null, c.getSource().getPosition()))
                        .then(Commands.argument("pos", posArg)
                                .executes(c -> army(c.getSource(), IntegerArgumentType.getInteger(c, "team"), IntegerArgumentType.getInteger(c, "count"), null,
                                        net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos")))))
                .then(Commands.literal("vehicle").then(Commands.argument("vehicle", net.minecraft.commands.arguments.ResourceLocationArgument.id())
                        .executes(c -> army(c.getSource(), IntegerArgumentType.getInteger(c, "team"), IntegerArgumentType.getInteger(c, "count"),
                                net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "vehicle"), c.getSource().getPosition()))
                        .then(Commands.argument("pos", posArg)
                                .executes(c -> army(c.getSource(), IntegerArgumentType.getInteger(c, "team"), IntegerArgumentType.getInteger(c, "count"),
                                        net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "vehicle"),
                                        net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos"))))))));
    }

    private static int status(CommandSourceStack src) {
        int n = 0;
        for (Entity e : src.getLevel().getAllEntities()) {
            if (e instanceof SoldierEntity s) {
                n++;
                if (n <= 40) {
                    String line = String.format("#%d %s team=%d state=%s mode=%s hp=%.0f/%.0f ammo=%d spare=%d pos=%.0f,%.0f,%.0f%s%s",
                            s.getId(), s.getName().getString(), s.getTeamId(), s.getState(), s.getMode(), s.getHealth(), s.getMaxHealth(),
                            s.getAmmoSynced(), s.getSpareSynced(), s.getX(), s.getY(), s.getZ(),
                            s.brain().primary() == null ? "" : " target=" + s.brain().primary().entity.getName().getString(),
                            s.getVehicle() == null ? "" : " in=" + s.getVehicle().getType().toShortString());
                    src.sendSuccess(() -> Component.literal(line), false);
                }
            } else if (SuperbCompat.isVehicle(e) && e.hasData(ModAttachments.VEHICLE_AI)) {
                VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
                String line = String.format("[V] #%d %s kind=%s ai=%s phase=%d hp=%.0f%% pos=%.0f,%.0f,%.0f vel=%.2f crew=%d",
                        e.getId(), e.getType().toShortString(), SuperbCompat.kind(e), d.enabled, d.flightPhase, SuperbCompat.health(e) * 100,
                        e.getX(), e.getY(), e.getZ(), e.getDeltaMovement().length(), e.getPassengers().size());
                src.sendSuccess(() -> Component.literal(line), false);
            }
        }
        int fn = n;
        src.sendSuccess(() -> Component.literal(fn + " soldiers"), false);
        String sim = com.frontline.sim.BattleSim.get(src.getLevel()).status();
        src.sendSuccess(() -> Component.literal(sim), false);
        return n;
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("frontline").requires(s -> s.hasPermission(2))
                .then(Commands.literal("pause").executes(c -> {
                    BattleState.setPaused(c.getSource().getServer(), true);
                    CommandService.syncAll(c.getSource().getServer());
                    return 1;
                }))
                .then(Commands.literal("play").executes(c -> {
                    BattleState.setPaused(c.getSource().getServer(), false);
                    BattleState.setAiOnlyPause(false);
                    CommandService.syncAll(c.getSource().getServer());
                    return 1;
                }))
                .then(Commands.literal("speed").then(Commands.argument("multiplier", FloatArgumentType.floatArg(0.1f, 5f)).executes(c -> {
                    BattleState.setSpeed(c.getSource().getServer(), 20f * FloatArgumentType.getFloat(c, "multiplier"));
                    CommandService.syncAll(c.getSource().getServer());
                    return 1;
                })))
                .then(Commands.literal("debug").then(Commands.argument("units", EntityArgument.entities()).executes(c -> {
                    for (Entity e : EntityArgument.getEntities(c, "units"))
                        if (e instanceof SoldierEntity s) c.getSource().sendSuccess(() -> Component.literal("#" + s.getId() + " " + s.brain().debugString()), false);
                    return 1;
                })))
                .then(Commands.literal("squad").then(Commands.argument("team", IntegerArgumentType.integer(0, 3))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 32)).then(Commands.argument("pos", net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3())
                                .executes(c -> squad(c.getSource(), IntegerArgumentType.getInteger(c, "team"), IntegerArgumentType.getInteger(c, "count"),
                                        net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos"), 60))
                                .then(Commands.argument("smartness", IntegerArgumentType.integer(0, 100))
                                        .executes(c -> squad(c.getSource(), IntegerArgumentType.getInteger(c, "team"), IntegerArgumentType.getInteger(c, "count"),
                                                net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos"), IntegerArgumentType.getInteger(c, "smartness"))))))))
                .then(Commands.literal("deploy").then(Commands.argument("vehicle", net.minecraft.commands.arguments.ResourceLocationArgument.id())
                        .then(Commands.argument("team", IntegerArgumentType.integer(0, 3)).then(Commands.argument("pos", net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3())
                                .executes(c -> deploy(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "vehicle"),
                                        IntegerArgumentType.getInteger(c, "team"), net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos"), true, false))
                                .then(Commands.argument("crew", com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                        .executes(c -> deploy(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "vehicle"),
                                                IntegerArgumentType.getInteger(c, "team"), net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos"),
                                                com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "crew"), false))
                                        .then(Commands.argument("airborne", com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                                .executes(c -> deploy(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "vehicle"),
                                                        IntegerArgumentType.getInteger(c, "team"), net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos"),
                                                        com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "crew"),
                                                        com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "airborne")))))))))
                .then(Commands.literal("land").then(Commands.argument("units", EntityArgument.entities())
                        .then(Commands.argument("pos", net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3()).executes(c -> {
                            var pos = net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos");
                            int n = 0;
                            for (Entity e : EntityArgument.getEntities(c, "units")) {
                                if (!SuperbCompat.isVehicle(e)) continue;
                                VehicleAiData vd = e.getData(ModAttachments.VEHICLE_AI);
                                vd.enabled = true;
                                vd.order = new Order(Order.Type.LAND, pos, null, Float.NaN, false);
                                n++;
                            }
                            int fn = n;
                            c.getSource().sendSuccess(() -> Component.literal("Ordered " + fn + " aircraft to land"), true);
                            return n;
                        }))))
                .then(Commands.literal("move").then(Commands.argument("units", EntityArgument.entities())
                        .then(Commands.argument("pos", net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3()).executes(c -> {
                            var pos = net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(c, "pos");
                            int n = 0;
                            for (Entity e : EntityArgument.getEntities(c, "units")) {
                                Order o = new Order(Order.Type.ATTACK_MOVE, pos, null, Float.NaN, false);
                                if (e instanceof SoldierEntity s) {
                                    s.setOrder(o);
                                    n++;
                                } else if (SuperbCompat.isVehicle(e)) {
                                    VehicleAiData vd = e.getData(ModAttachments.VEHICLE_AI);
                                    vd.enabled = true;
                                    vd.order = o;
                                    vd.path = null;
                                    n++;
                                }
                            }
                            int fn = n;
                            c.getSource().sendSuccess(() -> Component.literal("Ordered " + fn + " units to " + pos), true);
                            return n;
                        }))))
                .then(Commands.literal("status").executes(c -> status(c.getSource())))
                .then(presetCommand())
                .then(Commands.literal("aipause").executes(c -> {
                    BattleState.setAiOnlyPause(!BattleState.isAiPaused());
                    c.getSource().sendSuccess(() -> Component.literal("AI paused: " + BattleState.isAiPaused()), false);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(c -> {
                    int n = 0;
                    for (Entity e : c.getSource().getLevel().getAllEntities()) {
                        if (e instanceof SoldierEntity) {
                            e.discard();
                            n++;
                        }
                    }
                    int records = com.frontline.sim.BattleSim.get(c.getSource().getLevel()).clear(-1);
                    int fn = n;
                    c.getSource().sendSuccess(() -> Component.literal("Removed " + fn + " soldiers and " + records + " mass battle units"), true);
                    return n + records;
                }))
                .then(armyCommand())
                .then(Commands.literal("vehicle").then(Commands.argument("target", EntityArgument.entity())
                        .then(Commands.literal("info").executes(c -> {
                            Entity v = EntityArgument.getEntity(c, "target");
                            VehicleAiData data = v.getData(ModAttachments.VEHICLE_AI);
                            com.frontline.vehicle.VehicleController.debug = true;   // from now on the controllers fill dbg
                            c.getSource().sendSuccess(() -> Component.literal(String.format(
                                    "%s kind=%s ai=%s team=%d mode=%d phase=%d yaw=%.1f pitch=%.1f roll=%.1f vel=%s dbg=%s",
                                    v.getType().toShortString(), SuperbCompat.kind(v), data.enabled, data.team, data.mode, data.flightPhase,
                                    v.getYRot(), v.getXRot(), SuperbCompat.roll(v), v.getDeltaMovement(), data.debug)), false);
                            return 1;
                        }))
                        .then(Commands.literal("keys").then(Commands.argument("mask", IntegerArgumentType.integer(0, 511)).executes(c -> {
                            Entity v = EntityArgument.getEntity(c, "target");
                            SuperbCompat.startEngine(v);
                            SuperbCompat.drive(v, (short) IntegerArgumentType.getInteger(c, "mask"));
                            return 1;
                        })))
                        .then(Commands.literal("mouse").then(Commands.argument("x", FloatArgumentType.floatArg(-100, 100)).then(Commands.argument("y", FloatArgumentType.floatArg(-100, 100)).executes(c -> {
                            Entity v = EntityArgument.getEntity(c, "target");
                            SuperbCompat.mouse(v, FloatArgumentType.getFloat(c, "x"), FloatArgumentType.getFloat(c, "y"));
                            return 1;
                        }))))))
                .then(Commands.literal("calibrate")
                        .then(Commands.literal("turn").then(Commands.argument("sign", IntegerArgumentType.integer(-1, 1)).executes(c -> {
                            VehicleController.TURN_SIGN = IntegerArgumentType.getInteger(c, "sign");
                            return 1;
                        })))
                        .then(Commands.literal("heliyaw").then(Commands.argument("sign", IntegerArgumentType.integer(-1, 1)).executes(c -> {
                            VehicleController.HELI_YAW_SIGN = IntegerArgumentType.getInteger(c, "sign");
                            return 1;
                        })))
                        .then(Commands.literal("pitch").then(Commands.argument("sign", IntegerArgumentType.integer(-1, 1)).executes(c -> {
                            VehicleController.PITCH_SIGN = IntegerArgumentType.getInteger(c, "sign");
                            return 1;
                        })))
                        .then(Commands.literal("roll").then(Commands.argument("sign", IntegerArgumentType.integer(-1, 1)).executes(c -> {
                            VehicleController.ROLL_SIGN = IntegerArgumentType.getInteger(c, "sign");
                            return 1;
                        })))));
    }
}
