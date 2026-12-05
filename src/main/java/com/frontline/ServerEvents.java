package com.frontline;

import com.frontline.command.BattleState;
import com.frontline.command.CommandService;
import com.frontline.command.FrontlineCommands;
import com.frontline.command.Possession;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.Teams;
import com.frontline.registry.ModAttachments;
import com.frontline.vehicle.VehicleAiData;
import com.frontline.vehicle.VehicleController;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Game-bus hooks: vehicle AI ticking, possession death swap, logout cleanup, commands. */
public final class ServerEvents {
    private ServerEvents() {}

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post e) {
        Entity ent = e.getEntity();
        if (ent.level().isClientSide || !Mods.SUPERB_WARFARE) return;
        if (!ent.hasData(ModAttachments.VEHICLE_AI)) return;
        if (!SuperbCompat.isVehicle(ent)) return;
        VehicleAiData d = ent.getData(ModAttachments.VEHICLE_AI);
        if (d.enabled) {
            try {
                VehicleController.tick(ent, d);
            } catch (Throwable t) {
                Frontline.LOG.error("Vehicle AI error on {}, disabling its AI", ent, t);
                d.enabled = false;
            }
        }
    }

    @SubscribeEvent
    public static void onJoin(net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) {
        if (e.getLevel() instanceof net.minecraft.server.level.ServerLevel sl) com.frontline.ai.UnitIndex.onJoin(sl, e.getEntity());
    }

    @SubscribeEvent
    public static void onLeave(net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent e) {
        if (e.getLevel() instanceof net.minecraft.server.level.ServerLevel sl) com.frontline.ai.UnitIndex.onLeave(sl, e.getEntity());
    }

    @SubscribeEvent
    public static void onServerStopped(net.neoforged.neoforge.event.server.ServerStoppedEvent e) {
        com.frontline.ai.UnitIndex.clear();
        com.frontline.sim.BattleSim.clearCache();
    }

    /** Mass battle records: fought out, moved, swapped with real units (see BattleSim). */
    @SubscribeEvent
    public static void onLevelTick(net.neoforged.neoforge.event.tick.LevelTickEvent.Post e) {
        if (e.getLevel() instanceof net.minecraft.server.level.ServerLevel sl && sl.tickRateManager().runsNormally())
            com.frontline.sim.BattleSim.get(sl).tick(sl);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && Possession.isPossessing(p)) {
            if (Possession.onPlayerDeath(p, e.getSource())) e.setCanceled(true);
        }
    }

    /**
     * A dead soldier keeps its whole kit on the body: nothing is dropped as loot (armour, gun, curios, or items other
     * mods add to the drops). The gear stays on the entity, so the Ragdollified corpse is drawn wearing it.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDrops(LivingDropsEvent e) {
        if (e.getEntity() instanceof com.frontline.entity.SoldierEntity) {
            e.getDrops().clear();
            e.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post e) {
        Possession.tick(e.getServer());
        if (e.getServer().getTickCount() % 20 == 0)
            for (net.minecraft.server.level.ServerLevel level : e.getServer().getAllLevels()) FarSight.keepBattlesLoaded(level);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) {
            if (Possession.isPossessing(p)) Possession.release(p, false);
            if (Teams.isCommanding(p)) CommandService.leave(p, true);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        // safety net in case the server stopped while someone was commanding / possessing
        if (e.getEntity() instanceof ServerPlayer p) {
            if (Possession.isPossessing(p)) Possession.release(p, false);
            if (Teams.isCommanding(p)) CommandService.leave(p, true);
            CommandService.sync(p, "");
        }
    }

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent e) {
        FrontlineCommands.register(e.getDispatcher());
    }

    @SuppressWarnings("unused")
    private static final Class<?> KEEP = BattleState.class;
}
