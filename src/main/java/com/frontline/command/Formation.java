package com.frontline.command;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Destination slots for a group move: line, wedge, column, spread (loose skirmish line) or circle. */
public final class Formation {
    private Formation() {}

    public static List<Vec3> slots(String kind, Vec3 center, float facingDeg, int n, ServerLevel level) {
        List<Vec3> out = new ArrayList<>(n);
        Vec3 fwd = Vec3.directionFromRotation(0, facingDeg);
        Vec3 right = new Vec3(-fwd.z, 0, fwd.x);
        double gap = kind.equals("spread") ? 4.5 : 2.2;
        for (int i = 0; i < n; i++) {
            Vec3 off;
            switch (kind) {
                case "column" -> off = fwd.scale(-i * gap);
                case "wedge" -> {
                    int row = (i + 1) / 2;
                    int side = i % 2 == 0 ? 1 : -1;
                    off = right.scale(side * row * gap).add(fwd.scale(-row * gap));
                    if (i == 0) off = Vec3.ZERO;
                }
                case "circle" -> {
                    double a = 2 * Math.PI * i / Math.max(1, n);
                    double r = Math.max(2.5, n * gap / (2 * Math.PI));
                    off = new Vec3(Math.cos(a) * r, 0, Math.sin(a) * r);
                }
                default -> { // line / spread: two ranks when large
                    int perRank = n > 8 ? (int) Math.ceil(n / 2.0) : n;
                    int rank = i / perRank;
                    int idx = i % perRank;
                    double x = (idx - (perRank - 1) / 2.0) * gap;
                    off = right.scale(x).add(fwd.scale(-rank * gap));
                }
            }
            Vec3 p = center.add(off);
            BlockPos bp = BlockPos.containing(p);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bp.getX(), bp.getZ());
            // only snap to the surface when the clicked point is outdoors at about the same height
            double py = Math.abs(y - center.y) < 4 ? y : center.y;
            out.add(new Vec3(p.x, py, p.z));
        }
        return out;
    }

    /** Greedy nearest assignment so units don't cross through each other. */
    public static List<Entity> assign(List<Entity> units, List<Vec3> slots) {
        List<Entity> left = new ArrayList<>(units);
        List<Entity> out = new ArrayList<>();
        for (Vec3 s : slots) {
            Entity best = null;
            double bd = Double.MAX_VALUE;
            for (Entity e : left) {
                double d = e.position().distanceToSqr(s);
                if (d < bd) {
                    bd = d;
                    best = e;
                }
            }
            out.add(best);
            left.remove(best);
        }
        return out;
    }

    @SuppressWarnings("unused")
    private static double clamp(double v) {
        return Mth.clamp(v, -1, 1);
    }
}
