package com.frontline;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Long-range battles: soldiers and Superb Warfare vehicles stay tracked, simulated and drawn up to
 * {@link FrontlineConfig#battleViewRange()} blocks away.
 * <ul>
 *   <li>server tracking: {@code mixin.TrackedEntityMixin} (vanilla caps it at the view distance and the player's loaded chunks),</li>
 *   <li>server simulation: {@link #keepBattlesLoaded} puts a ticket on every unit's chunk, so it stays entity-ticking,</li>
 *   <li>client: {@code client.FarSightClient} ticks units whose chunk the client has not loaded and draws them past the
 *       vanilla entity distance and the chunk render distance.</li>
 * </ul>
 */
public final class FarSight {
    /** Expires unless refreshed: a unit's chunk is released 3 s after the unit leaves it or the last player gets out of range. */
    private static final TicketType<ChunkPos> BATTLE = TicketType.create("frontline_battle", Comparator.comparingLong(ChunkPos::toLong), 60);
    /** Region ticket distance 3: the chunk and its 8 neighbours are entity-ticking, so a unit crossing a border keeps going. */
    private static final int TICKET_DISTANCE = 3;

    private FarSight() {}

    public static int range() {
        return FrontlineConfig.battleViewRange();
    }

    /** Entities that get the long range. */
    public static boolean isBattle(Entity e) {
        return e instanceof SoldierEntity || (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e));
    }

    /** Called every 20 ticks per server level. */
    public static void keepBattlesLoaded(ServerLevel level) {
        int range = range();
        if (range <= 0 || !FrontlineConfig.keepBattlesLoaded()) return;
        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) return;
        double r2 = (double) range * range;
        List<Entity> units = new ArrayList<>();
        for (Entity e : level.getAllEntities()) if (!e.isRemoved() && isBattle(e)) units.add(e);
        LongSet done = new LongOpenHashSet();
        for (Entity e : units) {
            ChunkPos cp = e.chunkPosition();
            if (done.contains(cp.toLong())) continue;
            for (ServerPlayer p : players) {
                double dx = p.getX() - e.getX(), dz = p.getZ() - e.getZ();
                if (dx * dx + dz * dz <= r2) {
                    done.add(cp.toLong());
                    level.getChunkSource().addRegionTicket(BATTLE, cp, TICKET_DISTANCE, cp);
                    break;
                }
            }
        }
    }
}
