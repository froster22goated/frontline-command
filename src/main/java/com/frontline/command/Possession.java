package com.frontline.command;

import com.frontline.compat.CuriosCompat;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.Teams;
import com.frontline.entity.UnitLoadout;
import com.frontline.registry.ModItems;
import com.frontline.weapon.Weapons;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * "Possess" a unit: the player takes the soldier's place (position, seat, health, gun, armor, curios, team) and
 * plays it directly. Releasing puts a soldier with the player's current kit back in that spot and returns the
 * player to where they were (and to the commander camera when they came from there). Dying while possessing
 * kills the soldier (ragdoll and all), not the player.
 */
public final class Possession {
    public static final String KEY = "frontline_possess";

    private record PendingKill(ServerLevel level, int id, int at) {}

    private static final List<PendingKill> KILLS = new ArrayList<>();

    private Possession() {}

    public static boolean isPossessing(ServerPlayer p) {
        return p.getPersistentData().contains(KEY);
    }

    public static void possess(ServerPlayer p, Entity target) {
        if (isPossessing(p)) release(p, false);
        SoldierEntity unit = null;
        if (target instanceof SoldierEntity s) unit = s;
        else if (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(target)) {
            Entity d = SuperbCompat.driver(target);
            if (d instanceof SoldierEntity s) unit = s;
            else for (Entity c : target.getPassengers()) if (c instanceof SoldierEntity s) { unit = s; break; }
        }
        if (unit == null || !unit.isAlive()) {
            p.displayClientMessage(Component.translatable("frontline.msg.cannot_possess"), true);
            return;
        }
        ServerLevel level = p.serverLevel();
        CompoundTag save = new CompoundTag();
        // where the player's real body is
        boolean wasCommanding = Teams.isCommanding(p);
        CompoundTag body = wasCommanding ? p.getPersistentData().getCompound(CommandService.SAVE_KEY).copy() : bodyHere(p);
        save.put("body", body);
        save.putBoolean("commanding", wasCommanding);
        if (wasCommanding) {
            p.getPersistentData().remove(Teams.COMMANDER_KEY);
            p.getPersistentData().remove(CommandService.SAVE_KEY);
        }
        // the player's own things
        ListTag inv = new ListTag();
        p.getInventory().save(inv);
        save.put("inv", inv);
        if (Mods.CURIOS) {
            CompoundTag cur = new CompoundTag();
            CuriosCompat.read(p).forEach((slot, st) -> cur.put(slot, st.save(level.registryAccess())));
            save.put("curios", cur);
        }
        save.putFloat("health", p.getHealth());
        save.putInt("food", p.getFoodData().getFoodLevel());
        save.putInt("team", Teams.playerTeam(p));
        // the unit
        UnitLoadout l = unit.snapshotLoadout();
        save.put("unit", l.toTag(level.registryAccess()));
        save.putFloat("unitHealth", unit.getHealth());
        Entity vehicle = unit.getVehicle();
        Vec3 pos = unit.position();
        float yaw = unit.getYRot(), pitch = unit.getXRot();

        // swap in
        p.getPersistentData().put(KEY, save);
        unit.stopRiding();
        unit.discard();
        p.getInventory().clearContent();
        if (Mods.CURIOS) CuriosCompat.equip(p, Map.of());
        p.setGameMode(GameType.SURVIVAL);
        p.teleportTo(level, pos.x, pos.y, pos.z, yaw, pitch);
        ItemStack gun = l.mainHand.copy();
        if (Mods.TACZ) com.frontline.weapon.TaczWeapon.giveReserve(gun, l.unlimitedAmmo ? 999 : l.spareMagazines);
        p.getInventory().setItem(0, gun);
        p.getInventory().selected = 0;
        p.setItemSlot(EquipmentSlot.OFFHAND, l.offHand.copy());
        p.setItemSlot(EquipmentSlot.HEAD, l.head.copy());
        p.setItemSlot(EquipmentSlot.CHEST, l.chest.copy());
        p.setItemSlot(EquipmentSlot.LEGS, l.legs.copy());
        p.setItemSlot(EquipmentSlot.FEET, l.feet.copy());
        if (Mods.CURIOS) CuriosCompat.equip(p, l.curios);
        if (l.grenades > 0) p.getInventory().setItem(1, new ItemStack(ModItems.FRAG_GRENADE.get(), l.grenades));
        p.setHealth(Math.min(p.getMaxHealth(), unit.getHealth() / Math.max(1f, unit.getMaxHealth()) * p.getMaxHealth()));
        p.getFoodData().setFoodLevel(20);
        Teams.setPlayerTeam(p, l.team);
        if (vehicle != null) p.startRiding(vehicle, true);
        p.displayClientMessage(Component.translatable("frontline.msg.possessing", l.name), true);
        CommandService.sync(p, "");
    }

    private static CompoundTag bodyHere(ServerPlayer p) {
        CompoundTag b = new CompoundTag();
        b.putDouble("x", p.getX());
        b.putDouble("y", p.getY());
        b.putDouble("z", p.getZ());
        b.putFloat("yaw", p.getYRot());
        b.putFloat("pitch", p.getXRot());
        b.putString("dim", p.level().dimension().location().toString());
        b.putInt("mode", p.gameMode.getGameModeForPlayer().getId());
        return b;
    }

    /** Leave the unit. {@code toCommander}: go to the RTS camera even if possession started outside it. */
    public static SoldierEntity release(ServerPlayer p, boolean toCommander) {
        if (!isPossessing(p)) return null;
        ServerLevel level = p.serverLevel();
        CompoundTag save = p.getPersistentData().getCompound(KEY);
        p.getPersistentData().remove(KEY);
        // put the unit back with whatever the player is carrying now
        UnitLoadout l = UnitLoadout.fromTag(save.getCompound("unit"), level.registryAccess());
        ItemStack main = p.getMainHandItem();
        if (!Weapons.isGun(main)) {
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                if (Weapons.isGun(p.getInventory().getItem(i))) {
                    main = p.getInventory().getItem(i);
                    break;
                }
            }
        }
        l.mainHand = main.copy();
        l.offHand = p.getOffhandItem().copy();
        l.head = p.getItemBySlot(EquipmentSlot.HEAD).copy();
        l.chest = p.getItemBySlot(EquipmentSlot.CHEST).copy();
        l.legs = p.getItemBySlot(EquipmentSlot.LEGS).copy();
        l.feet = p.getItemBySlot(EquipmentSlot.FEET).copy();
        if (Mods.CURIOS) {
            l.curios.clear();
            l.curios.putAll(CuriosCompat.read(p));
        }
        int grenades = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (st.is(ModItems.FRAG_GRENADE.get())) grenades += st.getCount();
        }
        l.grenades = grenades;
        Entity vehicle = p.getVehicle();
        float hpRatio = p.getHealth() / p.getMaxHealth();
        Vec3 pos = p.position();
        float yaw = p.getYRot();
        p.stopRiding();
        SoldierEntity s = null;
        if (p.isAlive() && hpRatio > 0) {
            s = SpawnService.soldier(level, l, pos, yaw, p);
            if (s != null) {
                s.setHealth(Math.max(1f, hpRatio * s.getMaxHealth()));
                if (vehicle != null) s.startRiding(vehicle, true);
            }
        }
        restorePlayer(p, save, toCommander, pos);
        return s;
    }

    private static void restorePlayer(ServerPlayer p, CompoundTag save, boolean toCommander, Vec3 unitPos) {
        ServerLevel level = p.serverLevel();
        p.getInventory().clearContent();
        p.getInventory().load(save.getList("inv", Tag.TAG_COMPOUND));
        if (Mods.CURIOS) {
            CompoundTag cur = save.getCompound("curios");
            Map<String, ItemStack> map = new java.util.LinkedHashMap<>();
            for (String k : cur.getAllKeys()) map.put(k, ItemStack.parseOptional(level.registryAccess(), cur.getCompound(k)));
            CuriosCompat.equip(p, map);
        }
        Teams.setPlayerTeam(p, save.getInt("team"));
        CompoundTag body = save.getCompound("body");
        ServerLevel bodyLevel = level;
        for (ServerLevel l : p.server.getAllLevels()) if (l.dimension().location().toString().equals(body.getString("dim"))) bodyLevel = l;
        p.teleportTo(bodyLevel, body.getDouble("x"), body.getDouble("y"), body.getDouble("z"), body.getFloat("yaw"), body.getFloat("pitch"));
        GameType mode = GameType.byId(body.getInt("mode"));
        p.setGameMode(mode == GameType.SPECTATOR ? GameType.SURVIVAL : mode);
        p.setHealth(Math.max(1f, save.getFloat("health")));
        p.getFoodData().setFoodLevel(save.getInt("food"));
        p.clearFire();
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance = 0;
        if (save.getBoolean("commanding") || toCommander) {
            CommandService.enter(p);
            p.teleportTo(level, unitPos.x, unitPos.y + 14, unitPos.z, p.getYRot(), 60);
        }
        CommandService.sync(p, "");
    }

    /** Called when a possessing player would die: the unit dies instead (and ragdolls), the player goes back. */
    public static boolean onPlayerDeath(ServerPlayer p, DamageSource source) {
        if (!isPossessing(p)) return false;
        ServerLevel level = p.serverLevel();
        p.setHealth(p.getMaxHealth()); // keep the player alive through the swap
        CompoundTag save = p.getPersistentData().getCompound(KEY);
        UnitLoadout l = UnitLoadout.fromTag(save.getCompound("unit"), level.registryAccess());
        l.mainHand = p.getMainHandItem().copy();
        l.chest = p.getItemBySlot(EquipmentSlot.CHEST).copy();
        l.head = p.getItemBySlot(EquipmentSlot.HEAD).copy();
        l.legs = p.getItemBySlot(EquipmentSlot.LEGS).copy();
        l.feet = p.getItemBySlot(EquipmentSlot.FEET).copy();
        if (Mods.CURIOS) {
            l.curios.clear();
            l.curios.putAll(CuriosCompat.read(p));
        }
        Vec3 pos = p.position();
        p.stopRiding();
        p.getPersistentData().remove(KEY);
        SoldierEntity corpse = SpawnService.soldier(level, l, pos, p.getYRot(), p);
        if (corpse != null) {
            corpse.setNoAi(true);
            corpse.setDeltaMovement(p.getDeltaMovement());
            KILLS.add(new PendingKill(level, corpse.getId(), p.server.getTickCount() + 3));
        }
        p.displayClientMessage(Component.translatable("frontline.msg.unit_killed", l.name), true);
        restorePlayer(p, save, true, pos);
        return true;
    }

    /** Server tick: finish the swapped-in corpses a few ticks later so clients have the entity for the ragdoll. */
    public static void tick(net.minecraft.server.MinecraftServer server) {
        Iterator<PendingKill> it = KILLS.iterator();
        while (it.hasNext()) {
            PendingKill k = it.next();
            if (server.getTickCount() < k.at) continue;
            it.remove();
            Entity e = k.level.getEntity(k.id);
            if (e instanceof SoldierEntity s && s.isAlive()) s.hurt(k.level.damageSources().genericKill(), Float.MAX_VALUE);
        }
    }
}
