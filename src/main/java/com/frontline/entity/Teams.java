package com.frontline.entity;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Who is on which side. Players keep their side in persistent data (set from the commander UI). */
public final class Teams {
    public static final String PLAYER_TEAM_KEY = "frontline_team";
    public static final String COMMANDER_KEY = "frontline_commanding";

    private Teams() {}

    public static int playerTeam(Player p) {
        return p.getPersistentData().contains(PLAYER_TEAM_KEY) ? p.getPersistentData().getInt(PLAYER_TEAM_KEY) : 0;
    }

    public static void setPlayerTeam(Player p, int team) {
        p.getPersistentData().putInt(PLAYER_TEAM_KEY, team);
    }

    public static boolean isCommanding(Player p) {
        return p.getPersistentData().getBoolean(COMMANDER_KEY);
    }

    /** Team of any entity, or -1 when it has no side. Vehicles take the side of their crew. */
    public static int teamOf(Entity e) {
        if (e instanceof SoldierEntity s) return s.getTeamId();
        if (e instanceof Player p) return playerTeam(p);
        if (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e)) {
            for (Entity passenger : e.getPassengers()) {
                int t = teamOf(passenger);
                if (t >= 0) return t;
            }
            return SuperbCompat.vehicleTeam(e);
        }
        return -1;
    }

    /** Should {@code s} shoot at {@code e}? */
    public static boolean isHostile(SoldierEntity s, Entity e) {
        if (e == s || !e.isAlive() || e.isSpectator()) return false;
        if (e instanceof Player p) {
            if (p.isCreative() || isCommanding(p)) return false;
            boolean possessing = p.getPersistentData().contains("frontline_possess");
            if (!s.loadout().engagePlayers && !possessing) return false;
            return playerTeam(p) != s.getTeamId();
        }
        if (e instanceof SoldierEntity o) return o.getTeamId() != s.getTeamId() && !o.isPossessedHidden();
        if (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e)) {
            int t = teamOf(e);
            return t >= 0 && t != s.getTeamId() && !SuperbCompat.isWreck(e);
        }
        if (e instanceof Enemy && e instanceof LivingEntity) return s.loadout().engageMonsters;
        return false;
    }
}
