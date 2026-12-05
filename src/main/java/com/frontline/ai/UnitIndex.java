package com.frontline.ai;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.GrenadeEntity;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.Teams;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Per-dimension spatial hash of everything that takes part in a battle: soldiers, Superb Warfare vehicles, players and
 * hostile monsters, bucketed by side and 32-block column. Rebuilt once per server tick, on first use.
 *
 * <p>This replaces {@code level.getEntities(box)} for the AI's searches. A soldier used to scan a 192x128x192 box (up to
 * 512 blocks wide for aircrew) and test every entity in it, allies included, every 4 ticks: with N soldiers that is
 * N x N work. Here a search walks the cells of the other sides only, nearest ring first, and stops once it has the
 * nearest few.
 */
public final class UnitIndex {
    public static final int MONSTER_TEAM = -2;
    private static final int SHIFT = 5;
    private static final int CELL = 1 << SHIFT;
    private static final Map<ResourceKey<Level>, UnitIndex> BY_LEVEL = new HashMap<>();

    private final ReferenceOpenHashSet<Entity> members = new ReferenceOpenHashSet<>();
    private final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<Cell>> teams = new Int2ObjectOpenHashMap<>();
    private final List<GrenadeEntity> grenades = new ArrayList<>();
    private long builtTick = Long.MIN_VALUE;

    private static final class Cell {
        Entity[] ents = new Entity[8];
        double[] xyz = new double[24];
        boolean[] crew = new boolean[8];
        int size;

        void add(Entity e, boolean inVehicle) {
            if (size == ents.length) {
                ents = java.util.Arrays.copyOf(ents, size * 2);
                xyz = java.util.Arrays.copyOf(xyz, size * 6);
                crew = java.util.Arrays.copyOf(crew, size * 2);
            }
            ents[size] = e;
            xyz[size * 3] = e.getX();
            xyz[size * 3 + 1] = e.getY();
            xyz[size * 3 + 2] = e.getZ();
            crew[size] = inVehicle;
            size++;
        }
    }

    /** A search result: the entity and its squared distance at the time of the last rebuild. */
    public record Hit(Entity entity, double dist2) {}

    private UnitIndex() {}

    public static UnitIndex of(ServerLevel level) {
        UnitIndex idx = BY_LEVEL.computeIfAbsent(level.dimension(), k -> new UnitIndex());
        idx.ensure(level);
        return idx;
    }

    /** Is this entity indexed (registered on joining the level)? */
    public static boolean tracks(Entity e) {
        return e instanceof SoldierEntity || e instanceof GrenadeEntity || (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e))
                || (e instanceof Enemy && e instanceof LivingEntity);
    }

    public static void onJoin(ServerLevel level, Entity e) {
        if (tracks(e)) BY_LEVEL.computeIfAbsent(level.dimension(), k -> new UnitIndex()).members.add(e);
    }

    public static void onLeave(ServerLevel level, Entity e) {
        UnitIndex idx = BY_LEVEL.get(level.dimension());
        if (idx != null) idx.members.remove(e);
    }

    public static void clear() {
        BY_LEVEL.clear();
    }

    private void ensure(ServerLevel level) {
        long now = level.getGameTime();
        if (now == builtTick) return;
        builtTick = now;
        for (Long2ObjectOpenHashMap<Cell> m : teams.values()) {
            if (m.size() > 4096) m.clear();
            else for (Cell c : m.values()) {
                java.util.Arrays.fill(c.ents, 0, c.size, null);
                c.size = 0;
            }
        }
        grenades.clear();
        for (var it = members.iterator(); it.hasNext(); ) {
            Entity e = it.next();
            if (e.isRemoved()) {
                it.remove();
                continue;
            }
            if (e instanceof GrenadeEntity g) {
                grenades.add(g);
                continue;
            }
            if (!e.isAlive()) continue;
            int team;
            if (e instanceof SoldierEntity || (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e))) team = Teams.teamOf(e);
            else team = MONSTER_TEAM;
            if (team == -1) continue;
            boolean crew = e.getVehicle() != null && Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e.getVehicle());
            put(team, e, crew);
        }
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator() || !p.isAlive()) continue;
            put(Teams.playerTeam(p), p, p.getVehicle() != null && Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(p.getVehicle()));
        }
    }

    private void put(int team, Entity e, boolean crew) {
        long key = key(((int) Math.floor(e.getX())) >> SHIFT, ((int) Math.floor(e.getZ())) >> SHIFT);
        teams.computeIfAbsent(team, k -> new Long2ObjectOpenHashMap<>()).computeIfAbsent(key, k -> new Cell()).add(e, crew);
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    public List<GrenadeEntity> grenades() {
        return grenades;
    }

    /**
     * The nearest (at most {@code max}) entities around (x, y, z) within {@code range} horizontally and {@code vRange}
     * vertically, from the sides {@code teamFilter} accepts, that pass {@code test}; nearest first. Vehicle crew are left
     * out unless {@code withCrew}.
     */
    public List<Hit> nearest(double x, double y, double z, double range, double vRange, int max, boolean withCrew,
                             java.util.function.IntPredicate teamFilter, Predicate<Entity> test) {
        ArrayList<Hit> out = new ArrayList<>(Math.min(max, 16));
        double r2 = range * range;
        int cx = ((int) Math.floor(x)) >> SHIFT, cz = ((int) Math.floor(z)) >> SHIFT;
        int rings = (int) Math.ceil(range / CELL) + 1;
        List<Long2ObjectOpenHashMap<Cell>> maps = new ArrayList<>(2);
        for (var en : teams.int2ObjectEntrySet()) if (teamFilter.test(en.getIntKey()) && !en.getValue().isEmpty()) maps.add(en.getValue());
        if (maps.isEmpty()) return out;
        Search q = new Search(out, x, y, z, r2, vRange, max, withCrew, test, maps);
        for (int ring = 0; ring <= rings; ring++) {
            // every cell of this ring is at least (ring - 1) * CELL blocks away horizontally
            if (out.size() >= max) {
                double minD = Math.max(0, (ring - 1) * (double) CELL);
                if (minD * minD > q.worst) break;
            }
            if (ring == 0) {
                q.cell(key(cx, cz));
                continue;
            }
            for (int d = -ring; d <= ring; d++) {
                q.cell(key(cx + d, cz - ring));
                q.cell(key(cx + d, cz + ring));
            }
            for (int d = -ring + 1; d <= ring - 1; d++) {
                q.cell(key(cx - ring, cz + d));
                q.cell(key(cx + ring, cz + d));
            }
        }
        return out;
    }

    private static final class Search {
        final ArrayList<Hit> out;
        final double x, y, z, r2, vRange;
        final int max;
        final boolean withCrew;
        final Predicate<Entity> test;
        final List<Long2ObjectOpenHashMap<Cell>> maps;
        double worst = Double.MAX_VALUE;   // squared distance of the max-th hit once the list is full

        Search(ArrayList<Hit> out, double x, double y, double z, double r2, double vRange, int max, boolean withCrew,
               Predicate<Entity> test, List<Long2ObjectOpenHashMap<Cell>> maps) {
            this.out = out;
            this.x = x;
            this.y = y;
            this.z = z;
            this.r2 = r2;
            this.vRange = vRange;
            this.max = max;
            this.withCrew = withCrew;
            this.test = test;
            this.maps = maps;
        }

        void cell(long k) {
            for (Long2ObjectOpenHashMap<Cell> m : maps) {
                Cell c = m.get(k);
                if (c == null) continue;
                for (int i = 0; i < c.size; i++) {
                    if (c.crew[i] && !withCrew) continue;
                    double ex = c.xyz[i * 3] - x, ey = c.xyz[i * 3 + 1] - y, ez = c.xyz[i * 3 + 2] - z;
                    if (Math.abs(ey) > vRange) continue;
                    double d2 = ex * ex + ez * ez;
                    if (d2 > r2 || (out.size() >= max && d2 >= worst)) continue;
                    Entity e = c.ents[i];
                    if (!test.test(e)) continue;
                    insert(out, new Hit(e, d2), max);
                    if (out.size() >= max) worst = out.get(out.size() - 1).dist2();
                }
            }
        }
    }

    private static void insert(ArrayList<Hit> out, Hit h, int max) {
        int i = out.size();
        while (i > 0 && out.get(i - 1).dist2() > h.dist2()) i--;
        if (i >= max) return;
        out.add(i, h);
        if (out.size() > max) out.remove(out.size() - 1);
    }

    /** Hostile to a soldier of {@code team}: the other sides, and monsters when {@code monsters}. */
    public static java.util.function.IntPredicate enemiesOf(int team, boolean monsters) {
        return t -> t != team && (t != MONSTER_TEAM || monsters);
    }

    public static java.util.function.IntPredicate side(int team) {
        return t -> t == team;
    }
}
