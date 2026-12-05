package com.frontline.sim;

import com.frontline.FarSight;
import com.frontline.Frontline;
import com.frontline.FrontlineConfig;
import com.frontline.ai.CoverFinder;
import com.frontline.ai.UnitIndex;
import com.frontline.command.BattleState;
import com.frontline.command.Order;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.Teams;
import com.frontline.entity.UnitEnums.Mode;
import com.frontline.net.Net;
import com.frontline.registry.ModAttachments;
import com.frontline.vehicle.VehicleAiData;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Mass battle simulation, one per dimension (saved with the world).
 *
 * <p>Units far from every player are stored as {@link SimUnit} records instead of entities: position, side, health,
 * orders, and a template holding the saved entity (crew included). They move and fight with a fast abstract model
 * (spatial grid, a few arithmetic operations per unit, every 4 ticks), so tens of thousands of them cost a few
 * milliseconds per tick. When a player (or the commander camera) comes within {@link FrontlineConfig#detailRange()},
 * or an enemy that is near a player gets into range of them, they are turned back into real entities with the full AI,
 * nearest first and a few per tick; real units that end up far from every player become records again. Clients draw
 * the records as simple shapes, with tracers for their fire.
 */
public final class BattleSim extends SavedData {
    private static final String NAME = "frontline_battle";
    private static final int STEP = 4;
    private static final int SHIFT = 5;
    /** An enemy real unit this close (that is itself near a player) brings a record back as entities to fight it. */
    private static final double ENGAGE = 112;
    private static final int SYNC_EVERY = 10;
    private static final int MAX_SHOTS = 800;
    public static final int MAX_UNITS = 100_000;
    private static final Map<ResourceKey<Level>, BattleSim> CACHE = new HashMap<>();

    final Int2ObjectOpenHashMap<SimTemplate> templates = new Int2ObjectOpenHashMap<>();
    final Int2ObjectLinkedOpenHashMap<SimUnit> units = new Int2ObjectLinkedOpenHashMap<>();
    private int nextTpl = 1, nextUnit = 1;

    // runtime
    private final Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<ObjectArrayList<SimUnit>>> grid = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<List<double[]>> clusters = new Int2ObjectOpenHashMap<>();
    private final ArrayDeque<Integer> toMaterialize = new ArrayDeque<>();
    private final ArrayDeque<Entity> toVirtualize = new ArrayDeque<>();
    private final IntArrayList dead = new IntArrayList();
    private final FloatArrayList shots = new FloatArrayList();
    private final ByteArrayList shotKinds = new ByteArrayList();
    private final FloatArrayList deaths = new FloatArrayList();
    private final ByteArrayList deathKinds = new ByteArrayList();
    private final Int2IntOpenHashMap losses = new Int2IntOpenHashMap();
    private final Set<UUID> syncedTo = new HashSet<>();
    private final RandomSource random = RandomSource.create();
    private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
    private int realWeight;
    private long ticks;
    /** Player x, z pairs this tick, and how far from one records look for real enemies (squared). */
    private final it.unimi.dsi.fastutil.doubles.DoubleArrayList viewers = new it.unimi.dsi.fastutil.doubles.DoubleArrayList();
    private double realZone2;
    /** Fair share of the detail cap: real weight per side, and the sides waiting under their share. */
    private final Int2IntOpenHashMap teamReal = new Int2IntOpenHashMap();
    private final it.unimi.dsi.fastutil.ints.IntOpenHashSet hungry = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    private int share = Integer.MAX_VALUE;

    public BattleSim() {}

    public static BattleSim get(ServerLevel level) {
        return CACHE.computeIfAbsent(level.dimension(), k -> level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(BattleSim::new, BattleSim::load, null), NAME));
    }

    public static void clearCache() {
        CACHE.clear();
    }

    public static int virtualCount(ServerLevel level) {
        return get(level).units.size();
    }

    // ================================================================== persistence

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag tl = new ListTag();
        for (SimTemplate t : templates.values()) if (t.refs > 0) tl.add(t.save());
        ListTag ul = new ListTag();
        for (SimUnit u : units.values()) ul.add(u.save());
        tag.put("templates", tl);
        tag.put("units", ul);
        tag.putInt("nextTpl", nextTpl);
        tag.putInt("nextUnit", nextUnit);
        return tag;
    }

    static BattleSim load(CompoundTag tag, HolderLookup.Provider registries) {
        BattleSim s = new BattleSim();
        for (Tag t : tag.getList("templates", Tag.TAG_COMPOUND)) {
            SimTemplate st = SimTemplate.load((CompoundTag) t);
            s.templates.put(st.id, st);
        }
        for (Tag t : tag.getList("units", Tag.TAG_COMPOUND)) {
            SimUnit u = SimUnit.load((CompoundTag) t);
            SimTemplate st = s.templates.get(u.tpl);
            if (st == null) continue;
            st.refs++;
            s.units.put(u.id, u);
        }
        s.nextTpl = Math.max(tag.getInt("nextTpl"), 1);
        s.nextUnit = Math.max(tag.getInt("nextUnit"), 1);
        return s;
    }

    // ================================================================== tick

    public void tick(ServerLevel level) {
        ticks++;
        boolean enabled = FrontlineConfig.simEnabled();
        if (units.isEmpty() && ticks % 10 != 0 && toVirtualize.isEmpty()) return;
        rebuildGrid();
        if (ticks % 40 == 1) rebuildClusters(level);
        viewers.clear();
        for (ServerPlayer p : level.players()) {
            viewers.add(p.getX());
            viewers.add(p.getZ());
        }
        double zone = FrontlineConfig.detailRange() + 200;
        realZone2 = zone * zone;
        boolean run = enabled && !BattleState.isAiPaused() && level.tickRateManager().runsNormally();
        if (run) {
            for (SimUnit u : units.values()) if ((u.id + ticks) % STEP == 0 && u.hp > 0) step(level, u);
            for (int i = 0; i < dead.size(); i++) remove(dead.getInt(i));
            dead.clear();
        }
        if (ticks % 10 == 0) planSwaps(level, enabled);
        doSwaps(level, enabled);
        if (ticks % SYNC_EVERY == 0) sync(level);
        if (ticks % 200 == 0 && !units.isEmpty()) setDirty();
    }

    private void rebuildGrid() {
        for (Long2ObjectOpenHashMap<ObjectArrayList<SimUnit>> m : grid.values()) {
            if (m.size() > 8192) m.clear();
            else for (ObjectArrayList<SimUnit> l : m.values()) l.clear();
        }
        for (SimUnit u : units.values()) {
            if (u.hp <= 0) continue;
            grid.computeIfAbsent(u.team, k -> new Long2ObjectOpenHashMap<>())
                    .computeIfAbsent(key(cell(u.x), cell(u.z)), k -> new ObjectArrayList<>()).add(u);
        }
    }

    /** Per side, the centres of its forces on a 128-block grid: where an attacking army with nothing in sight marches to. */
    private void rebuildClusters(ServerLevel level) {
        clusters.clear();
        Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<double[]>> acc = new Int2ObjectOpenHashMap<>();
        for (SimUnit u : units.values()) addCluster(acc, u.team, u.x, u.z);
        for (Entity e : level.getAllEntities()) {
            if (e.isRemoved() || e.isPassenger() || !(e instanceof SoldierEntity || isVehicle(e))) continue;
            int team = Teams.teamOf(e);
            if (team >= 0) addCluster(acc, team, e.getX(), e.getZ());
        }
        for (var en : acc.int2ObjectEntrySet()) {
            List<double[]> l = new ArrayList<>();
            for (double[] c : en.getValue().values()) l.add(new double[]{c[0] / c[2], c[1] / c[2], c[2]});
            clusters.put(en.getIntKey(), l);
        }
    }

    private static void addCluster(Int2ObjectOpenHashMap<Long2ObjectOpenHashMap<double[]>> acc, int team, double x, double z) {
        double[] c = acc.computeIfAbsent(team, k -> new Long2ObjectOpenHashMap<>())
                .computeIfAbsent(key(Mth.floor(x) >> 7, Mth.floor(z) >> 7), k -> new double[3]);
        c[0] += x;
        c[1] += z;
        c[2]++;
    }

    // ================================================================== unit logic

    private void step(ServerLevel level, SimUnit u) {
        SimTemplate t = templates.get(u.tpl);
        if (t == null) {
            dead.add(u.id);
            return;
        }
        u.cooldown -= STEP;
        u.retarget -= STEP;
        SimUnit tgt = u.target >= 0 ? units.get(u.target) : null;
        if (tgt != null && (tgt.hp <= 0 || tgt.team == u.team || u.dist2(tgt) > t.sense * t.sense)) tgt = null;
        if (tgt == null ? u.retarget <= 0 : u.retarget <= -40) {
            tgt = acquire(u, t);
            u.retarget = 16 + random.nextInt(16);
        }
        u.target = tgt == null ? -1 : tgt.id;
        double d2 = tgt == null ? Double.MAX_VALUE : u.dist2(tgt);
        boolean inRange = tgt != null && t.dmg > 0 && d2 <= t.range * t.range;
        if (inRange) {
            u.yaw = yawTo(u.x, u.z, tgt.x, tgt.z);
            if (u.cooldown <= 0) fire(u, t, tgt, Math.sqrt(d2));
        } else if (stepReal(level, u, t, tgt)) {
            separate(u, t);
            return;
        }
        double[] goal = goal(u, t, tgt, inRange);
        if (goal != null) move(level, u, t, goal[0], goal[1], !inRange);
        separate(u, t);
    }

    /** Nearest enemy record in sight, preferring ones its weapon can hurt. */
    @Nullable
    private SimUnit acquire(SimUnit u, SimTemplate t) {
        // no enemy force anywhere near (a marching army): skip the search
        double[] c = nearestEnemyCluster(u);
        if (c == null) return null;
        double reach = t.sense + 160;
        if ((c[0] - u.x) * (c[0] - u.x) + (c[1] - u.z) * (c[1] - u.z) > reach * reach) return null;
        int cx = cell(u.x), cz = cell(u.z);
        int rings = (int) Math.ceil(t.sense / (1 << SHIFT)) + 1;
        Acquire a = new Acquire(u, t, t.sense * t.sense);
        for (int ring = 0; ring <= rings; ring++) {
            double minD = Math.max(0, (ring - 1) * (double) (1 << SHIFT));
            if (a.best != null && minD * minD > a.bestScore) break;
            for (var en : grid.int2ObjectEntrySet()) {
                if (en.getIntKey() == u.team) continue;
                Long2ObjectOpenHashMap<ObjectArrayList<SimUnit>> m = en.getValue();
                if (m.isEmpty()) continue;
                if (ring == 0) {
                    a.cell(m.get(key(cx, cz)));
                    continue;
                }
                for (int d = -ring; d <= ring; d++) {
                    a.cell(m.get(key(cx + d, cz - ring)));
                    a.cell(m.get(key(cx + d, cz + ring)));
                }
                for (int d = -ring + 1; d <= ring - 1; d++) {
                    a.cell(m.get(key(cx - ring, cz + d)));
                    a.cell(m.get(key(cx + ring, cz + d)));
                }
            }
        }
        return a.best;
    }

    private final class Acquire {
        final SimUnit u;
        final SimTemplate t;
        final double sense2;
        SimUnit best;
        double bestScore = Double.MAX_VALUE;

        Acquire(SimUnit u, SimTemplate t, double sense2) {
            this.u = u;
            this.t = t;
            this.sense2 = sense2;
        }

        void cell(@Nullable ObjectArrayList<SimUnit> l) {
            if (l == null) return;
            for (int i = 0, n = l.size(); i < n; i++) {
                SimUnit o = l.get(i);
                if (o.hp <= 0) continue;
                double d2 = u.dist2(o);
                if (d2 > sense2) continue;
                SimTemplate ot = templates.get(o.tpl);
                // a target it can hurt counts as three times closer
                double score = ot != null && t.effect(ot.kind) < 0.1f ? d2 * 9 : d2;
                if (score < bestScore) {
                    bestScore = score;
                    best = o;
                }
            }
        }
    }

    private void fire(SimUnit u, SimTemplate t, SimUnit tgt, double dist) {
        SimTemplate tt = templates.get(tgt.tpl);
        if (tt == null) return;
        float dmg = t.dmg;
        int reload = t.reload;
        byte shot = t.kind == SimKinds.TANK ? SimKinds.SHOT_SHELL : SimKinds.SHOT_BULLET;
        if (t.kind == SimKinds.TANK && tt.kind == SimKinds.INFANTRY) {
            // coaxial machine gun against infantry
            dmg = 5;
            reload = 3;
            shot = SimKinds.SHOT_BULLET;
        }
        float eff = t.effect(tt.kind);
        if (eff < 0.05f) {
            // can't hurt it (rifles against a tank): hold fire and look for something else
            u.cooldown = reload;
            u.retarget = 0;
            return;
        }
        u.cooldown = reload + random.nextInt(reload / 3 + 1);
        float p = t.accuracy * (float) Mth.clamp(1.15 - dist / t.range, 0.1, 1.0);
        if (tt.kind == SimKinds.INFANTRY && t.kind != SimKinds.INFANTRY) p *= 0.7f;
        boolean hit = random.nextFloat() < p;
        if (hit) {
            tgt.hp -= dmg * eff * (0.7f + random.nextFloat() * 0.6f);
            if (tgt.hp <= 0) kill(tgt, tt);
        }
        if (tgt.target < 0) tgt.target = u.id;   // return fire
        if ((shot == SimKinds.SHOT_SHELL || random.nextInt(4) == 0) && shots.size() < MAX_SHOTS * 6) {
            double eyeU = t.kind == SimKinds.INFANTRY ? 1.5 : 2.2, eyeT = tt.kind == SimKinds.INFANTRY ? 1.2 : 1.5;
            double mx = hit ? 0 : (random.nextDouble() - 0.5) * 6, mz = hit ? 0 : (random.nextDouble() - 0.5) * 6;
            shots.add((float) u.x);
            shots.add((float) (u.y + eyeU));
            shots.add((float) u.z);
            shots.add((float) (tgt.x + mx));
            shots.add((float) (tgt.y + eyeT));
            shots.add((float) (tgt.z + mz));
            shotKinds.add(shot);
        }
    }

    /**
     * Where records meet real units (near a player, when the detail cap keeps them from all becoming entities) they
     * fight those too: the nearest real enemy in sight is fired at with the same model. Returns true when that is what
     * the unit does this step.
     */
    private boolean stepReal(ServerLevel level, SimUnit u, SimTemplate t, @Nullable SimUnit recTgt) {
        if (t.dmg <= 0 || viewers.isEmpty() || nearestViewer2(u.x, u.z) > realZone2) {
            u.realTarget = null;
            return false;
        }
        Entity e = u.realTarget;
        double sense2 = (double) t.sense * t.sense;
        if (e != null && (!e.isAlive() || e.isRemoved() || e.isPassenger() || horiz2(u, e) > sense2)) e = null;
        if (e == null && (u.id + ticks) % 16 < STEP) {
            List<UnitIndex.Hit> hits = UnitIndex.of(level).nearest(u.x, u.y + 1, u.z, t.sense, 48, 1, false, UnitIndex.enemiesOf(u.team, false),
                    x -> !(x instanceof net.minecraft.world.entity.player.Player));
            e = hits.isEmpty() ? null : hits.get(0).entity();
        }
        u.realTarget = e;
        if (e == null) return false;
        double d2 = horiz2(u, e);
        if (recTgt != null && u.dist2(recTgt) < d2) return false;
        if (d2 <= (double) t.range * t.range) {
            u.yaw = yawTo(u.x, u.z, e.getX(), e.getZ());
            if (u.cooldown <= 0) fireReal(level, u, t, e, Math.sqrt(d2));
            return true;
        }
        Mode m = Mode.byId(u.mode);
        if (u.orderType == SimUnit.ORDER_MOVE || (m != Mode.ATTACK && m != Mode.FLANK && u.orderType != SimUnit.ORDER_ATTACK_MOVE)) return false;
        move(level, u, t, e.getX(), e.getZ(), true);
        return true;
    }

    private static double horiz2(SimUnit u, Entity e) {
        double dx = u.x - e.getX(), dz = u.z - e.getZ();
        return dx * dx + dz * dz;
    }

    private double nearestViewer2(double x, double z) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i < viewers.size(); i += 2) {
            double dx = viewers.getDouble(i) - x, dz = viewers.getDouble(i + 1) - z;
            best = Math.min(best, dx * dx + dz * dz);
        }
        return best;
    }

    private static byte kindOf(Entity e) {
        if (!(Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e))) return SimKinds.INFANTRY;
        return switch (SuperbCompat.kind(e)) {
            case TRACKED -> SimKinds.TANK;
            case HELICOPTER -> SimKinds.HELICOPTER;
            case JET -> SimKinds.JET;
            default -> SimKinds.CAR;
        };
    }

    private void fireReal(ServerLevel level, SimUnit u, SimTemplate t, Entity e, double dist) {
        byte kind = kindOf(e);
        float dmg = t.dmg;
        int reload = t.reload;
        byte shot = t.kind == SimKinds.TANK ? SimKinds.SHOT_SHELL : SimKinds.SHOT_BULLET;
        if (t.kind == SimKinds.TANK && kind == SimKinds.INFANTRY) {
            dmg = 5;
            reload = 3;
            shot = SimKinds.SHOT_BULLET;
        }
        float eff = t.effect(kind);
        if (eff < 0.05f) {
            u.cooldown = reload;
            u.realTarget = null;
            return;
        }
        u.cooldown = reload + random.nextInt(reload / 3 + 1);
        float p = t.accuracy * (float) Mth.clamp(1.15 - dist / t.range, 0.1, 1.0);
        if (kind == SimKinds.INFANTRY && t.kind != SimKinds.INFANTRY) p *= 0.7f;
        boolean hit = random.nextFloat() < p;
        if (hit) {
            float amount = dmg * eff * (0.7f + random.nextFloat() * 0.6f);
            e.hurt(shot == SimKinds.SHOT_SHELL ? level.damageSources().explosion(null, null) : level.damageSources().generic(), amount);
        }
        if ((shot == SimKinds.SHOT_SHELL || random.nextInt(3) == 0) && shots.size() < MAX_SHOTS * 6) {
            double eyeU = t.kind == SimKinds.INFANTRY ? 1.5 : 2.2;
            double mx = hit ? 0 : (random.nextDouble() - 0.5) * 4, mz = hit ? 0 : (random.nextDouble() - 0.5) * 4;
            shots.add((float) u.x);
            shots.add((float) (u.y + eyeU));
            shots.add((float) u.z);
            shots.add((float) (e.getX() + mx));
            shots.add((float) (e.getY() + e.getBbHeight() * 0.6));
            shots.add((float) (e.getZ() + mz));
            shotKinds.add(shot);
        }
    }

    private void kill(SimUnit u, SimTemplate t) {
        u.hp = 0;
        dead.add(u.id);
        losses.addTo(u.team, 1);
        deaths.add((float) u.x);
        deaths.add((float) u.y);
        deaths.add((float) u.z);
        deathKinds.add(t.kind);
    }

    @Nullable
    private double[] goal(SimUnit u, SimTemplate t, @Nullable SimUnit tgt, boolean inRange) {
        Mode m = Mode.byId(u.mode);
        if (m == Mode.RETREAT) return near(u, u.hx, u.hz, 4) ? null : new double[]{u.hx, u.hz};
        if (u.orderType == SimUnit.ORDER_MOVE || (u.orderType == SimUnit.ORDER_ATTACK_MOVE && tgt == null)) {
            if (near(u, u.ox, u.oz, 3)) {
                u.hx = u.ox;
                u.hy = u.oy;
                u.hz = u.oz;
                u.orderType = SimUnit.ORDER_NONE;
                return null;
            }
            return new double[]{u.ox, u.oz};
        }
        if (u.orderType == SimUnit.ORDER_ATTACK_MOVE) return inRange ? null : new double[]{tgt.x, tgt.z};
        switch (m) {
            case HOLD, AMBUSH, SUPPRESS, FOLLOW, PATROL -> {
                return near(u, u.hx, u.hz, 4) ? null : new double[]{u.hx, u.hz};
            }
            case DEFEND -> {
                if (tgt != null && !inRange) {
                    // close in on it, but stay within 24 blocks of the position
                    double dx = tgt.x - u.hx, dz = tgt.z - u.hz, d = Math.sqrt(dx * dx + dz * dz);
                    double k = d > 24 ? 24 / d : 1;
                    return new double[]{u.hx + dx * k, u.hz + dz * k};
                }
                return tgt != null || near(u, u.hx, u.hz, 4) ? null : new double[]{u.hx, u.hz};
            }
            default -> {
                // ATTACK / FLANK: engage what's in sight, otherwise march on the nearest enemy force
                if (tgt != null) return inRange ? null : new double[]{tgt.x, tgt.z};
                if (--u.seekTicks <= 0 || Double.isNaN(u.seekX)) {
                    u.seekTicks = 25 + random.nextInt(10);   // steps (x4 ticks)
                    double[] c = nearestEnemyCluster(u);
                    u.seekX = c == null ? Double.NaN : c[0];
                    u.seekZ = c == null ? 0 : c[1];
                }
                if (!Double.isNaN(u.seekX)) {
                    if (near(u, u.seekX, u.seekZ, 12)) {
                        u.seekTicks = 0;
                        return null;
                    }
                    return new double[]{u.seekX, u.seekZ};
                }
                return near(u, u.hx, u.hz, 4) ? null : new double[]{u.hx, u.hz};
            }
        }
    }

    @Nullable
    private double[] nearestEnemyCluster(SimUnit u) {
        double[] best = null;
        double bd = 3000 * 3000;
        for (var en : clusters.int2ObjectEntrySet()) {
            if (en.getIntKey() == u.team) continue;
            for (double[] c : en.getValue()) {
                double dx = c[0] - u.x, dz = c[1] - u.z, d = dx * dx + dz * dz;
                if (d < bd) {
                    bd = d;
                    best = c;
                }
            }
        }
        return best;
    }

    private void move(ServerLevel level, SimUnit u, SimTemplate t, double gx, double gz, boolean faceMove) {
        double dx = gx - u.x, dz = gz - u.z, d = Math.sqrt(dx * dx + dz * dz);
        if (d < 0.5) return;
        double step = Math.min(d, t.speed * STEP);
        double ux = dx / d, uz = dz / d;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) {
                // blocked (cliff, water): try 60 degrees to either side
                double a = (attempt == 1 ? 1 : -1) * Math.PI / 3;
                double rx = ux * Math.cos(a) - uz * Math.sin(a), rz = ux * Math.sin(a) + uz * Math.cos(a);
                ux = rx;
                uz = rz;
            }
            double nx = u.x + ux * step, nz = u.z + uz * step;
            double ny = groundY(level, nx, nz, u.y);
            if (Double.isNaN(ny)) continue;
            u.x = nx;
            u.z = nz;
            u.y = ny;
            if (faceMove) u.yaw = yawTo(0, 0, ux, uz);
            return;
        }
    }

    /** Standing height at (x, z), the current one where the chunk isn't loaded; NaN for water or a cliff. */
    private double groundY(ServerLevel level, double x, double z, double fromY) {
        int bx = Mth.floor(x), bz = Mth.floor(z);
        LevelChunk ch = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
        if (ch == null) return fromY;
        int top = ch.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx & 15, bz & 15) + 1;
        if (!ch.getFluidState(mpos.set(bx, top - 1, bz)).isEmpty()) return Double.NaN;
        if (Math.abs(top - fromY) > 3.5 && Math.abs(top - fromY) < 64) return Double.NaN;
        return top;
    }

    /** Units of a side don't stack: push away from neighbours in the same cell. */
    private void separate(SimUnit u, SimTemplate t) {
        Long2ObjectOpenHashMap<ObjectArrayList<SimUnit>> m = grid.get(u.team);
        if (m == null) return;
        ObjectArrayList<SimUnit> l = m.get(key(cell(u.x), cell(u.z)));
        if (l == null) return;
        double sep = t.kind == SimKinds.INFANTRY ? 1.6 : 7;
        int checked = 0;
        for (int i = 0, n = l.size(); i < n && checked < 12; i++) {
            SimUnit o = l.get(i);
            if (o == u) continue;
            checked++;
            double dx = u.x - o.x, dz = u.z - o.z, d2 = dx * dx + dz * dz;
            if (d2 >= sep * sep) continue;
            double d = Math.sqrt(d2);
            if (d < 1e-3) {
                dx = random.nextDouble() - 0.5;
                dz = random.nextDouble() - 0.5;
                d = Math.sqrt(dx * dx + dz * dz);
            }
            double push = Math.min(1.0, (sep - d) * 0.5);
            u.x += dx / d * push;
            u.z += dz / d * push;
        }
    }

    private static boolean near(SimUnit u, double x, double z, double r) {
        double dx = u.x - x, dz = u.z - z;
        return dx * dx + dz * dz < r * r;
    }

    private void remove(int id) {
        SimUnit u = units.remove(id);
        if (u == null) return;
        SimTemplate t = templates.get(u.tpl);
        if (t != null && --t.refs <= 0) templates.remove(t.id);
    }

    // ================================================================== entities <-> records

    private void planSwaps(ServerLevel level, boolean enabled) {
        toMaterialize.clear();
        toVirtualize.clear();
        List<ServerPlayer> viewers = level.players();
        int detail = FrontlineConfig.detailRange();
        int cap = FrontlineConfig.maxDetailed();
        UnitIndex index = UnitIndex.of(level);
        // real units: count them, and pick the ones to store
        realWeight = 0;
        teamReal.clear();
        List<Object[]> real = new ArrayList<>();
        for (Entity e : level.getAllEntities()) {
            if (e.isRemoved() || e.isPassenger() || !(e instanceof SoldierEntity || isVehicle(e))) continue;
            int w = weightOf(e);
            realWeight += w;
            teamReal.addTo(Teams.teamOf(e), w);
            if (enabled && !viewers.isEmpty() && canStore(e)) real.add(new Object[]{e, viewerDist(viewers, e.getX(), e.getZ()), w});
        }
        if (enabled && !viewers.isEmpty()) {
            real.sort((a, b) -> Double.compare((double) b[1], (double) a[1]));   // farthest first
            int over = realWeight - cap;
            Set<Entity> picked = new HashSet<>();
            for (Object[] r : real) {
                Entity e = (Entity) r[0];
                double dp = (double) r[1];
                if (dp > detail + 48 && !enemyNearViewers(index, viewers, detail, e.getX(), e.getY(), e.getZ(), Teams.teamOf(e))) {
                    toVirtualize.add(e);
                    picked.add(e);
                    over -= (int) r[2];
                }
            }
            for (Object[] r : real) {
                if (over <= 0) break;
                Entity e = (Entity) r[0];
                if ((double) r[1] > 64 && !picked.contains(e)) {
                    toVirtualize.add(e);
                    over -= (int) r[2];
                }
            }
        }
        // records to bring back: near a player, or in range of an enemy that is
        if (units.isEmpty()) return;
        List<double[]> cand = new ArrayList<>();
        for (SimUnit u : units.values()) {
            if (u.hp <= 0) continue;
            if (!enabled) {
                cand.add(new double[]{viewers.isEmpty() ? 0 : viewerDist(viewers, u.x, u.z), u.id});
                continue;
            }
            if (viewers.isEmpty()) continue;
            double dp = viewerDist(viewers, u.x, u.z);
            if (dp <= detail || (dp <= detail + ENGAGE + 48 && enemyNearViewers(index, viewers, detail, u.x, u.y, u.z, u.team)))
                cand.add(new double[]{dp, u.id});
        }
        cand.sort((a, b) -> Double.compare(a[0], b[0]));
        for (double[] c : cand) toMaterialize.add((int) c[1]);
        if (enabled) fairShare(viewers, cap, real, cand);
    }

    /**
     * With the cap reached, each side near the players gets an equal part of it: otherwise the first army to arrive
     * fills it and the enemy coming at it could never become real to fight back. Sides over their share give up their
     * units furthest from the players (but not ones right next to them) to a side waiting under its share.
     */
    private void fairShare(List<ServerPlayer> viewers, int cap, List<Object[]> real, List<double[]> cand) {
        hungry.clear();
        share = Integer.MAX_VALUE;
        if (cand.isEmpty() || viewers.isEmpty()) return;
        Int2IntOpenHashMap demand = new Int2IntOpenHashMap();
        for (double[] c : cand) {
            SimUnit u = units.get((int) c[1]);
            SimTemplate t = u == null ? null : templates.get(u.tpl);
            if (t != null) demand.addTo(u.team, t.weight);
        }
        it.unimi.dsi.fastutil.ints.IntOpenHashSet sides = new it.unimi.dsi.fastutil.ints.IntOpenHashSet(demand.keySet());
        for (var en : teamReal.int2IntEntrySet()) if (en.getIntValue() > 0 && en.getIntKey() >= 0) sides.add(en.getIntKey());
        share = cap / Math.max(1, sides.size());
        int need = 0;
        for (var en : demand.int2IntEntrySet()) {
            int under = share - teamReal.get(en.getIntKey());
            if (under > 0) {
                hungry.add(en.getIntKey());
                need += Math.min(under, en.getIntValue());
            }
        }
        int free = cap - realWeight;
        for (Entity e : toVirtualize) free += weightOf(e);
        if (need <= free) return;
        Int2IntOpenHashMap after = new Int2IntOpenHashMap(teamReal);
        Set<Entity> picked = new HashSet<>(toVirtualize);
        for (Object[] r : real) {   // farthest first
            if (need <= free) break;
            Entity e = (Entity) r[0];
            int team = Teams.teamOf(e), w = (int) r[2];
            if (picked.contains(e) || hungry.contains(team) || after.get(team) - w < share || (double) r[1] < 40) continue;
            toVirtualize.add(e);
            after.addTo(team, -w);
            free += w;
        }
    }

    private boolean otherSideWaiting(int team) {
        for (int h : hungry) if (h != team && teamReal.get(h) < share) return true;
        return false;
    }

    /** Is a real enemy of {@code team}, which is itself within the detail range of a player, close enough to fight? */
    private static boolean enemyNearViewers(UnitIndex index, List<ServerPlayer> viewers, int detail, double x, double y, double z, int team) {
        return !index.nearest(x, y, z, ENGAGE, 96, 1, true, UnitIndex.enemiesOf(team, false),
                e -> !(e instanceof ServerPlayer) && viewerDist(viewers, e.getX(), e.getZ()) <= detail).isEmpty();
    }

    private void doSwaps(ServerLevel level, boolean enabled) {
        int budget = FrontlineConfig.swapsPerTick();
        int cap = FrontlineConfig.maxDetailed();
        while (budget > 0 && !toVirtualize.isEmpty()) {
            Entity e = toVirtualize.poll();
            if (e.isRemoved() || e.isPassenger() || !canStore(e)) continue;
            int w = weightOf(e), team = Teams.teamOf(e);
            if (store(level, e) != null) {
                realWeight -= w;
                teamReal.addTo(team, -w);
                budget--;
            }
        }
        while (budget > 0 && !toMaterialize.isEmpty()) {
            SimUnit u = units.get((int) toMaterialize.poll());
            if (u == null || u.hp <= 0) continue;
            SimTemplate t = templates.get(u.tpl);
            if (t == null) {
                remove(u.id);
                continue;
            }
            if (enabled) {
                if (realWeight >= cap) {
                    toMaterialize.clear();
                    break;
                }
                if (realWeight + t.weight > cap) continue;
                if (teamReal.get(u.team) + t.weight > share && otherSideWaiting(u.team)) continue;
            }
            if (materialize(level, u, t)) {
                realWeight += t.weight;
                teamReal.addTo(u.team, t.weight);
                budget--;
            }
        }
    }

    /** Units that can be stored: see {@link SimTemplate#supports}; never one a player is in, possesses or rides with. */
    private static boolean canStore(Entity e) {
        if (!e.isAlive() || !SimTemplate.supports(e)) return false;
        if (e instanceof SoldierEntity s && (s.isPossessedHidden() || s.isKnockedDown())) return false;
        for (Entity p : e.getIndirectPassengers()) if (!(p instanceof SoldierEntity s) || s.isPossessedHidden()) return false;
        return true;
    }

    private static int weightOf(Entity e) {
        int w = 1;
        for (Entity p : e.getIndirectPassengers()) if (p instanceof SoldierEntity) w++;
        return w;
    }

    /** Turn a real unit (with its crew) into a record. */
    @Nullable
    public SimUnit store(ServerLevel level, Entity e) {
        CompoundTag tag = new CompoundTag();
        if (!e.saveAsPassenger(tag)) return null;
        if (units.size() >= MAX_UNITS) return null;
        SimTemplate t = new SimTemplate(nextTpl++, tag);
        t.measure(e);
        templates.put(t.id, t);
        SimUnit u = new SimUnit(nextUnit++);
        t.refs = 1;
        u.tpl = t.id;
        u.team = Teams.teamOf(e);
        u.x = e.getX();
        u.y = e.getY();
        u.z = e.getZ();
        u.yaw = e.getYRot();
        u.hp = e instanceof LivingEntity le ? le.getHealth() : SuperbCompat.healthPoints(e);
        Vec3 home;
        Order o;
        if (e instanceof SoldierEntity s) {
            u.mode = s.getMode().ordinal();
            o = s.getOrder();
            home = s.getAnchor();
        } else {
            VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
            u.mode = d.mode;
            o = d.order;
            home = d.home == null ? e.position() : d.home;
        }
        u.hx = home.x;
        u.hy = home.y;
        u.hz = home.z;
        if (o != null && o.pos != null && (o.type == Order.Type.MOVE || o.type == Order.Type.ATTACK_MOVE)) {
            u.orderType = o.type == Order.Type.MOVE ? SimUnit.ORDER_MOVE : SimUnit.ORDER_ATTACK_MOVE;
            u.ox = o.pos.x;
            u.oy = o.pos.y;
            u.oz = o.pos.z;
        }
        units.put(u.id, u);
        for (Entity p : e.getIndirectPassengers()) {
            CoverFinder.release(p.getUUID());
            p.discard();
        }
        CoverFinder.release(e.getUUID());
        e.discard();
        setDirty();
        return u;
    }

    /** Turn a record back into entities where it stands. */
    private boolean materialize(ServerLevel level, SimUnit u, SimTemplate t) {
        int bx = Mth.floor(u.x), bz = Mth.floor(u.z);
        LevelChunk ch = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
        if (ch == null) return false;   // chunk not loaded yet: the next plan tries again
        double gy = ch.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx & 15, bz & 15) + 1;
        CompoundTag tag = t.tag.copy();
        stripUuids(tag);
        Entity e;
        try {
            e = EntityType.loadEntityRecursive(tag, level, ent -> {
                ent.moveTo(u.x, gy + 0.05, u.z, u.yaw, 0);
                return ent;
            });
        } catch (Throwable ex) {
            Frontline.LOG.warn("Mass battle: could not restore unit {} ({})", u.id, ex.toString());
            e = null;
        }
        if (e == null) {
            remove(u.id);
            return false;
        }
        apply(level, e, u, gy);
        if (!level.tryAddFreshEntityWithPassengers(e)) {
            for (Entity p : e.getIndirectPassengers()) p.discard();
            e.discard();
            return false;
        }
        remove(u.id);
        setDirty();
        return true;
    }

    private void apply(ServerLevel level, Entity e, SimUnit u, double gy) {
        Vec3 home = new Vec3(u.hx, groundYOr(level, u.hx, u.hz, gy), u.hz);
        Order order = null;
        if (u.orderType != SimUnit.ORDER_NONE) {
            order = new Order(u.orderType == SimUnit.ORDER_MOVE ? Order.Type.MOVE : Order.Type.ATTACK_MOVE,
                    new Vec3(u.ox, groundYOr(level, u.ox, u.oz, u.oy), u.oz), null, Float.NaN, false);
        } else if ((u.mode == Mode.ATTACK.ordinal() || u.mode == Mode.FLANK.ordinal()) && !Double.isNaN(u.seekX)) {
            // was marching on an enemy force: keep going as an attack-move
            order = new Order(Order.Type.ATTACK_MOVE, new Vec3(u.seekX, groundYOr(level, u.seekX, u.seekZ, gy), u.seekZ), null, Float.NaN, false);
        }
        Mode mode = Mode.byId(u.mode);
        if (e instanceof SoldierEntity s) {
            if (s.getTeamId() != u.team) s.setTeamId(u.team);
            if (s.getMode() != mode) s.setMode(mode);
            s.setAnchor(home);
            s.setOrder(order);
            s.setHealth(Math.max(1f, Math.min(u.hp, s.getMaxHealth())));
            return;
        }
        VehicleAiData d = e.getData(ModAttachments.VEHICLE_AI);
        d.team = u.team;
        d.mode = u.mode;
        d.home = home;
        d.order = order;
        d.enabled = true;
        SuperbCompat.setHealth(e, Math.max(1f, u.hp));
        for (Entity p : e.getIndirectPassengers()) {
            if (p instanceof SoldierEntity s) {
                if (s.getTeamId() != u.team) s.setTeamId(u.team);
                if (s.getMode() != mode) s.setMode(mode);
            }
        }
    }

    private static double groundYOr(ServerLevel level, double x, double z, double fallback) {
        int bx = Mth.floor(x), bz = Mth.floor(z);
        LevelChunk ch = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
        return ch == null ? fallback : ch.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx & 15, bz & 15) + 1;
    }

    /** Copies must get fresh UUIDs (an army is many copies of one template). */
    private static void stripUuids(CompoundTag tag) {
        tag.remove("UUID");
        if (tag.contains("Passengers", Tag.TAG_LIST)) for (Tag p : tag.getList("Passengers", Tag.TAG_COMPOUND)) stripUuids((CompoundTag) p);
    }

    // ================================================================== armies and orders

    /**
     * Mass spawn: {@code proto} (a real unit just spawned with its crew and settings) becomes the template of
     * {@code count} records in a block formation around {@code center}, facing {@code yaw}. The prototype is removed.
     * The ones near a player turn into entities over the next seconds.
     */
    /** Can this unit be the prototype of an army (soldiers, ground vehicles crewed by soldiers)? */
    public static boolean supports(Entity proto) {
        return SimTemplate.supports(proto);
    }

    public int spawnArmy(ServerLevel level, Entity proto, int count, Vec3 center, float yaw) {
        CompoundTag tag = new CompoundTag();
        if (!proto.saveAsPassenger(tag) || !SimTemplate.supports(proto)) {
            return 0;
        }
        count = Math.max(0, Math.min(count, MAX_UNITS - units.size()));
        SimTemplate t = new SimTemplate(nextTpl++, tag);
        t.measure(proto);
        int team = Teams.teamOf(proto);
        float hp = proto instanceof LivingEntity le ? le.getHealth() : SuperbCompat.healthPoints(proto);
        int mode;
        if (proto instanceof SoldierEntity s) mode = s.getMode().ordinal();
        else mode = proto.getData(ModAttachments.VEHICLE_AI).mode;
        for (Entity p : proto.getIndirectPassengers()) p.discard();
        proto.discard();
        if (count == 0) return 0;
        templates.put(t.id, t);
        double spacing = t.kind == SimKinds.INFANTRY ? 2.5 : t.kind == SimKinds.TANK ? 11 : 9;
        int cols = Math.max(1, (int) Math.ceil(Math.sqrt(count * 2.0)));
        Vec3 fwd = Vec3.directionFromRotation(0, yaw);
        double rx = -fwd.z, rz = fwd.x;
        for (int i = 0; i < count; i++) {
            int col = i % cols, row = i / cols;
            double side = (col - (cols - 1) / 2.0) * spacing, back = row * spacing;
            SimUnit u = new SimUnit(nextUnit++);
            u.tpl = t.id;
            t.refs++;
            u.team = team;
            u.x = center.x + rx * side - fwd.x * back;
            u.z = center.z + rz * side - fwd.z * back;
            u.y = groundYOr(level, u.x, u.z, center.y);
            u.yaw = yaw;
            u.hp = hp;
            u.mode = mode;
            u.hx = u.x;
            u.hy = u.y;
            u.hz = u.z;
            units.put(u.id, u);
        }
        setDirty();
        return count;
    }

    /** Orders from the commander for records it has selected (ids from the client's snapshot). */
    public void command(ServerPlayer p, int[] ids, CompoundTag cmd) {
        List<SimUnit> sel = new ArrayList<>();
        for (int id : ids) {
            SimUnit u = units.get(id);
            if (u != null && u.hp > 0) sel.add(u);
        }
        if (sel.isEmpty()) return;
        String action = cmd.getString("action");
        switch (action) {
            case "move", "attack_move" -> {
                if (!cmd.contains("x")) return;
                double px = cmd.getDouble("x"), py = cmd.getDouble("y"), pz = cmd.getDouble("z");
                // keep the formation's shape around the destination, squeezed if it is spread out
                double cx = 0, cz = 0;
                for (SimUnit u : sel) {
                    cx += u.x;
                    cz += u.z;
                }
                cx /= sel.size();
                cz /= sel.size();
                double spread = 1;
                for (SimUnit u : sel) spread = Math.max(spread, Math.sqrt((u.x - cx) * (u.x - cx) + (u.z - cz) * (u.z - cz)));
                double k = Math.min(1, (10 + Math.sqrt(sel.size()) * 4) / spread);
                for (SimUnit u : sel) {
                    u.orderType = action.equals("move") ? SimUnit.ORDER_MOVE : SimUnit.ORDER_ATTACK_MOVE;
                    u.ox = px + (u.x - cx) * k;
                    u.oy = py;
                    u.oz = pz + (u.z - cz) * k;
                    u.seekX = Double.NaN;
                }
            }
            case "stop" -> sel.forEach(u -> {
                u.orderType = SimUnit.ORDER_NONE;
                u.hx = u.x;
                u.hy = u.y;
                u.hz = u.z;
                u.seekX = Double.NaN;
            });
            case "mode" -> {
                int m = Mth.clamp(cmd.getInt("value"), 0, Mode.values().length - 1);
                for (SimUnit u : sel) {
                    u.mode = m;
                    if (m == Mode.DEFEND.ordinal() || m == Mode.HOLD.ordinal() || m == Mode.AMBUSH.ordinal()) {
                        u.hx = u.x;
                        u.hy = u.y;
                        u.hz = u.z;
                    }
                }
            }
            case "team" -> sel.forEach(u -> u.team = cmd.getInt("value"));
            case "heal" -> sel.forEach(u -> {
                SimTemplate t = templates.get(u.tpl);
                if (t != null) u.hp = t.maxHp;
            });
            case "delete" -> sel.forEach(u -> remove(u.id));
            default -> {}
        }
        setDirty();
    }

    /** Remove records ({@code team} < 0: all of them). */
    public int clear(int team) {
        IntArrayList ids = new IntArrayList();
        for (SimUnit u : units.values()) if (team < 0 || u.team == team) ids.add(u.id);
        ids.forEach(this::remove);
        setDirty();
        return ids.size();
    }

    public String status() {
        Int2IntOpenHashMap per = new Int2IntOpenHashMap();
        Int2IntOpenHashMap tanks = new Int2IntOpenHashMap();
        for (SimUnit u : units.values()) {
            per.addTo(u.team, 1);
            SimTemplate t = templates.get(u.tpl);
            if (t != null && t.kind != SimKinds.INFANTRY) tanks.addTo(u.team, 1);
        }
        StringBuilder b = new StringBuilder("Mass battle: " + units.size() + " units as records (" + realWeight + " real, cap "
                + FrontlineConfig.maxDetailed() + ")");
        for (var en : per.int2IntEntrySet())
            b.append(" | team ").append(en.getIntKey()).append(": ").append(en.getIntValue()).append(" (").append(tanks.get(en.getIntKey()))
                    .append(" vehicles), lost ").append(losses.get(en.getIntKey()));
        return b.toString();
    }

    // ================================================================== client sync

    private void sync(ServerLevel level) {
        int range = FarSight.range() <= 0 ? 512 : FarSight.range();
        double r2 = (double) range * range;
        for (ServerPlayer p : level.players()) {
            boolean had = syncedTo.contains(p.getUUID());
            if (units.isEmpty() && deaths.isEmpty() && !had) continue;
            IntArrayList ids = new IntArrayList();
            ByteArrayList teams = new ByteArrayList(), kinds = new ByteArrayList(), yaws = new ByteArrayList(), hps = new ByteArrayList();
            FloatArrayList pos = new FloatArrayList();
            double px = p.getX(), pz = p.getZ();
            for (SimUnit u : units.values()) {
                double dx = u.x - px, dz = u.z - pz;
                if (dx * dx + dz * dz > r2 || u.hp <= 0) continue;
                SimTemplate t = templates.get(u.tpl);
                ids.add(u.id);
                teams.add((byte) u.team);
                kinds.add(t == null ? SimKinds.INFANTRY : t.kind);
                pos.add((float) u.x);
                pos.add((float) u.y);
                pos.add((float) u.z);
                yaws.add((byte) Math.round(Mth.wrapDegrees(u.yaw) / 360f * 256f));
                hps.add((byte) Math.round(Mth.clamp(t == null ? 1 : u.hp / t.maxHp, 0, 1) * 255));
            }
            FloatArrayList sh = new FloatArrayList();
            ByteArrayList shk = new ByteArrayList();
            for (int i = 0; i < shotKinds.size(); i++) {
                double dx = shots.getFloat(i * 6) - px, dz = shots.getFloat(i * 6 + 2) - pz;
                if (dx * dx + dz * dz > r2) continue;
                for (int j = 0; j < 6; j++) sh.add(shots.getFloat(i * 6 + j));
                shk.add(shotKinds.getByte(i));
            }
            FloatArrayList de = new FloatArrayList();
            ByteArrayList dek = new ByteArrayList();
            for (int i = 0; i < deathKinds.size(); i++) {
                double dx = deaths.getFloat(i * 3) - px, dz = deaths.getFloat(i * 3 + 2) - pz;
                if (dx * dx + dz * dz > r2) continue;
                for (int j = 0; j < 3; j++) de.add(deaths.getFloat(i * 3 + j));
                dek.add(deathKinds.getByte(i));
            }
            PacketDistributor.sendToPlayer(p, new Net.SimSnapshot(ids.toIntArray(), teams.toByteArray(), kinds.toByteArray(),
                    pos.toFloatArray(), yaws.toByteArray(), hps.toByteArray(), sh.toFloatArray(), shk.toByteArray(),
                    de.toFloatArray(), dek.toByteArray()));
            if (ids.isEmpty()) syncedTo.remove(p.getUUID());
            else syncedTo.add(p.getUUID());
        }
        shots.clear();
        shotKinds.clear();
        deaths.clear();
        deathKinds.clear();
    }

    // ================================================================== helpers

    private static double viewerDist(List<ServerPlayer> viewers, double x, double z) {
        double best = Double.MAX_VALUE;
        for (ServerPlayer p : viewers) {
            double dx = p.getX() - x, dz = p.getZ() - z;
            best = Math.min(best, dx * dx + dz * dz);
        }
        return Math.sqrt(best);
    }

    private static boolean isVehicle(Entity e) {
        return Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e);
    }

    private static int cell(double v) {
        return Mth.floor(v) >> SHIFT;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    private static float yawTo(double fx, double fz, double tx, double tz) {
        return (float) (Mth.atan2(tz - fz, tx - fx) * Mth.RAD_TO_DEG) - 90f;
    }
}
