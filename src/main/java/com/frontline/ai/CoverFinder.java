package com.frontline.ai;

import com.frontline.entity.SoldierEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Samples standing spots around a soldier and keeps the ones a block or wall hides from the threat.
 * "Full" cover hides a standing soldier; "half" cover hides a crouching soldier but lets it stand to shoot.
 */
public final class CoverFinder {
    /** Claimed cover spots so two soldiers don't pile into the same hole. */
    private static final Map<BlockPos, UUID> CLAIMS = new HashMap<>();
    private static final Map<UUID, BlockPos> CLAIMED_BY = new HashMap<>();

    public record Cover(BlockPos pos, boolean full, boolean peekable) {}

    private CoverFinder() {}

    @Nullable
    public static Cover find(SoldierEntity s, Vec3 threatEye, double radius, boolean allowAdvance) {
        Level level = s.level();
        Vec3 origin = s.position();
        double threatDist = origin.distanceTo(threatEye);
        Cover best = null;
        double bestScore = Double.MAX_VALUE;
        int budget = 70; // clip checks
        int rings = (int) Math.ceil(radius / 2.0);
        for (int ring = 1; ring <= rings && budget > 0; ring++) {
            double r = ring * 2.0;
            int samples = 8 + ring * 3;
            double offset = s.getRandom().nextDouble() * Math.PI * 2;
            for (int i = 0; i < samples && budget > 0; i++) {
                double a = offset + i * (Math.PI * 2 / samples);
                int x = (int) Math.floor(origin.x + Math.cos(a) * r);
                int z = (int) Math.floor(origin.z + Math.sin(a) * r);
                BlockPos stand = groundAt(level, x, (int) Math.floor(origin.y), z);
                if (stand == null) continue;
                Vec3 feet = Vec3.atBottomCenterOf(stand);
                double newThreatDist = feet.distanceTo(threatEye);
                if (!allowAdvance && newThreatDist < threatDist - 3) continue; // don't run toward the enemy
                if (newThreatDist < 5) continue;
                if (claimedByOther(stand, s.getUUID())) continue;
                budget -= 2;
                boolean crouchHidden = blocked(level, threatEye, feet.add(0, 1.15, 0), s);
                if (!crouchHidden) continue;
                boolean standHidden = blocked(level, threatEye, feet.add(0, 1.62, 0), s);
                boolean peekable = !standHidden;
                double score = feet.distanceTo(origin) + (standHidden ? 0 : 1.5);
                if (allowAdvance) score -= Math.max(0, threatDist - newThreatDist) * 0.6; // bounding forward
                if (peekable) score -= 1.0; // half cover lets us fight
                if (score < bestScore) {
                    bestScore = score;
                    best = new Cover(stand, standHidden, peekable);
                }
            }
        }
        if (best != null) {
            if (!AiBudget.tryPath(level)) return null;   // try again on a later tick
            Path p = s.getNavigation().createPath(best.pos(), 0);
            if (p == null || !p.canReach()) return null;
            claim(best.pos(), s.getUUID());
        }
        return best;
    }

    /**
     * For full cover (a wall too high to shoot over): a spot 1-3 blocks to the side of it from which a standing soldier
     * sees the threat, reachable in a straight sidestep. Null if there is none.
     */
    @Nullable
    public static BlockPos peekSpot(SoldierEntity s, BlockPos cover, Vec3 threatEye) {
        Level level = s.level();
        Vec3 c = Vec3.atBottomCenterOf(cover);
        Vec3 to = threatEye.subtract(c);
        Vec3 side = new Vec3(-to.z, 0, to.x);
        if (side.lengthSqr() < 1.0E-4) return null;
        side = side.normalize();
        for (int d : new int[] {1, -1, 2, -2, 3, -3}) {
            int x = (int) Math.floor(c.x + side.x * d);
            int z = (int) Math.floor(c.z + side.z * d);
            BlockPos p = groundAt(level, x, cover.getY(), z);
            if (p == null || p.equals(cover) || Math.abs(p.getY() - cover.getY()) > 1) continue;
            Vec3 feet = Vec3.atBottomCenterOf(p);
            if (blocked(level, threatEye, feet.add(0, 1.62, 0), s)) continue;   // can't see the threat from there either
            if (blocked(level, c.add(0, 0.6, 0), feet.add(0, 0.6, 0), s) || blocked(level, c.add(0, 1.5, 0), feet.add(0, 1.5, 0), s))
                continue;   // not a straight sidestep
            return p;
        }
        return null;
    }

    /** Is the line between the threat's eyes and a point blocked by terrain? */
    public static boolean blocked(Level level, Vec3 from, Vec3 to, SoldierEntity s) {
        return FastRay.blocked(level, from, to);
    }

    @Nullable
    private static BlockPos groundAt(Level level, int x, int y, int z) {
        for (int dy = 3; dy >= -4; dy--) {
            BlockPos p = new BlockPos(x, y + dy, z);
            if (level.getBlockState(p.below()).isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)
                    && level.getBlockState(p).getCollisionShape(level, p).isEmpty()
                    && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()
                    && level.getFluidState(p).isEmpty()) {
                return p;
            }
        }
        return null;
    }

    private static boolean claimedByOther(BlockPos p, UUID self) {
        UUID owner = CLAIMS.get(p);
        return owner != null && !owner.equals(self);
    }

    public static void claim(BlockPos p, UUID owner) {
        release(owner);
        UUID prev = CLAIMS.put(p, owner);
        if (prev != null && !prev.equals(owner)) CLAIMED_BY.remove(prev);
        CLAIMED_BY.put(owner, p);
    }

    public static void release(UUID owner) {
        BlockPos old = CLAIMED_BY.remove(owner);
        if (old != null && owner.equals(CLAIMS.get(old))) CLAIMS.remove(old);
    }
}
