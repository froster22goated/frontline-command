package com.frontline.ai;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-dimension short-lived list of sounds and light events. Producers (gun events, explosions, sound hooks)
 * push stimuli; soldiers poll the ones newer than their last check. Old entries are trimmed after 3 seconds.
 */
public final class StimulusManager {
    private static final Map<ResourceKey<Level>, Deque<Stimulus>> BY_LEVEL = new HashMap<>();
    private static final int MAX_AGE = 60;
    private static final int MAX_ENTRIES = 512;

    private StimulusManager() {}

    public static void emit(Level level, Stimulus.Kind kind, Vec3 pos, double radius, @Nullable Entity source, @Nullable Vec3 dir) {
        if (!(level instanceof ServerLevel sl)) return;
        Deque<Stimulus> q = BY_LEVEL.computeIfAbsent(sl.dimension(), k -> new ArrayDeque<>());
        long now = sl.getGameTime();
        // Collapse rapid automatic fire from the same shooter into one entry per tick.
        Stimulus last = q.peekLast();
        if (last != null && last.gameTime() == now && last.kind() == kind && last.source() == source && source != null) return;
        q.addLast(new Stimulus(kind, pos, radius, source, now, dir));
        while (q.size() > MAX_ENTRIES) q.pollFirst();
    }

    /** Stimuli newer than {@code since} within {@code maxRadius} of pos (before per-stimulus radius check). */
    public static List<Stimulus> query(ServerLevel level, Vec3 pos, long since, double hearingScale) {
        Deque<Stimulus> q = BY_LEVEL.get(level.dimension());
        if (q == null || q.isEmpty()) return List.of();
        List<Stimulus> out = new ArrayList<>(4);
        for (var it = q.descendingIterator(); it.hasNext(); ) {
            Stimulus s = it.next();
            if (s.gameTime() <= since) break;
            double r = s.radius() * hearingScale;
            if (s.pos().distanceToSqr(pos) <= r * r) out.add(s);
        }
        return out;
    }

    public static void tick(ServerLevel level) {
        Deque<Stimulus> q = BY_LEVEL.get(level.dimension());
        if (q == null) return;
        long now = level.getGameTime();
        while (!q.isEmpty() && now - q.peekFirst().gameTime() > MAX_AGE) q.pollFirst();
    }

    public static void clear() {
        BY_LEVEL.clear();
    }
}
