package com.frontline.client;

import com.frontline.net.Net;
import com.frontline.sim.SimKinds;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;

/**
 * Client copy of the mass battle records near the player (see {@code BattleSim}): positions arrive every 10 ticks and
 * are interpolated in between; shots and deaths become tracers and flashes. Drawn by {@link BattleLodRenderer}.
 */
public final class SimClient {
    public static final class Proxy {
        public final int id;
        public byte team, kind;
        public float hp;
        double px, py, pz, x, y, z;
        float pyaw, yaw;
        long stamp;

        Proxy(int id) {
            this.id = id;
        }
    }

    /** A tracer or blast: start tick (game time), kind, coordinates. */
    record Fx(long start, byte kind, float[] p) {}

    static final Int2ObjectOpenHashMap<Proxy> PROXIES = new Int2ObjectOpenHashMap<>();
    static final List<Fx> TRACERS = new ArrayList<>();
    static final List<Fx> BLASTS = new ArrayList<>();
    /** Records the commander has box-selected. */
    public static final IntOpenHashSet SELECTED = new IntOpenHashSet();
    private static final int INTERVAL = 10;

    private SimClient() {}

    public static void accept(Net.SimSnapshot s) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        long now = mc.level.getGameTime();
        IntOpenHashSet seen = new IntOpenHashSet(s.ids().length);
        for (int i = 0; i < s.ids().length; i++) {
            int id = s.ids()[i];
            seen.add(id);
            double x = s.pos()[i * 3], y = s.pos()[i * 3 + 1], z = s.pos()[i * 3 + 2];
            // the server may not have the chunk loaded (its height is then a guess); the client's terrain is better
            int bx = Mth.floor(x), bz = Mth.floor(z);
            if (mc.level.getChunkSource().hasChunk(bx >> 4, bz >> 4)) {
                int top = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
                if (top > mc.level.getMinBuildHeight()) y = top;
            }
            float yaw = s.yaws()[i] * (360f / 256f);
            Proxy p = PROXIES.get(id);
            if (p == null) {
                p = new Proxy(id);
                p.px = p.x = x;
                p.py = p.y = y;
                p.pz = p.z = z;
                p.pyaw = p.yaw = yaw;
                PROXIES.put(id, p);
            } else {
                float t = progress(p, now, 0);
                p.px = Mth.lerp(t, p.px, p.x);
                p.py = Mth.lerp(t, p.py, p.y);
                p.pz = Mth.lerp(t, p.pz, p.z);
                p.pyaw = Mth.rotLerp(t, p.pyaw, p.yaw);
                p.x = x;
                p.y = y;
                p.z = z;
                p.yaw = yaw;
            }
            p.team = s.teams()[i];
            p.kind = s.kinds()[i];
            p.hp = (s.hps()[i] & 0xFF) / 255f;
            p.stamp = now;
        }
        PROXIES.int2ObjectEntrySet().removeIf(en -> !seen.contains(en.getIntKey()));
        SELECTED.removeIf(id -> !seen.contains(id));
        // spread the effects over the interval they happened in
        var rnd = mc.level.random;
        for (int i = 0; i < s.shotKinds().length && TRACERS.size() < 3000; i++) {
            float[] p = new float[6];
            System.arraycopy(s.shots(), i * 6, p, 0, 6);
            TRACERS.add(new Fx(now + rnd.nextInt(INTERVAL), s.shotKinds()[i], p));
        }
        int sounds = 0;
        for (int i = 0; i < s.deathKinds().length && BLASTS.size() < 1000; i++) {
            float[] p = new float[3];
            System.arraycopy(s.deaths(), i * 3, p, 0, 3);
            BLASTS.add(new Fx(now + rnd.nextInt(INTERVAL), s.deathKinds()[i], p));
            if (s.deathKinds()[i] != SimKinds.INFANTRY && sounds < 3 && mc.player != null) {
                double d = Math.sqrt(mc.player.distanceToSqr(p[0], p[1], p[2]));
                if (d < 400) {
                    sounds++;
                    float vol = (float) Mth.clamp(4.0 - d / 100.0, 0.3, 4.0);
                    mc.level.playLocalSound(p[0], p[1], p[2], SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, vol, 0.6f, true);
                }
            }
        }
    }

    /** 0..1 progress from the previous snapshot position to the current one. */
    static float progress(Proxy p, long now, float partial) {
        return Mth.clamp((now - p.stamp + partial) / INTERVAL, 0f, 1f);
    }

    static double ix(Proxy p, float t) {
        return Mth.lerp(t, p.px, p.x);
    }

    static double iy(Proxy p, float t) {
        return Mth.lerp(t, p.py, p.y);
    }

    static double iz(Proxy p, float t) {
        return Mth.lerp(t, p.pz, p.z);
    }

    static float iyaw(Proxy p, float t) {
        return Mth.rotLerp(t, p.pyaw, p.yaw);
    }

    /** Current (interpolated) positions of the records, for picking and box selection. */
    public static Iterable<Proxy> proxies() {
        return PROXIES.values();
    }

    public static double[] position(Proxy p) {
        Minecraft mc = Minecraft.getInstance();
        long now = mc.level == null ? p.stamp : mc.level.getGameTime();
        float t = progress(p, now, mc.getTimer().getGameTimeDeltaPartialTick(false));
        return new double[]{ix(p, t), iy(p, t), iz(p, t)};
    }

    public static int count() {
        return PROXIES.size();
    }

    public static void clear() {
        PROXIES.clear();
        TRACERS.clear();
        BLASTS.clear();
        SELECTED.clear();
    }
}
