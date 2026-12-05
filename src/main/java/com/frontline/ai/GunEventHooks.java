package com.frontline.ai;

import com.frontline.compat.Mods;
import com.frontline.entity.SoldierEntity;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Feeds the hearing system. TACZ shots arrive through its GunFireEvent (registered in {@link TaczHooks}),
 * every other gun mod (Point Blank, Superb Warfare) is caught from its server-side sound playback.
 */
public final class GunEventHooks {
    private static final Map<UUID, Long> LAST_FIRED = new HashMap<>();

    @SubscribeEvent
    public static void onLevelTick(LevelTickEvent.Post e) {
        if (e.getLevel() instanceof ServerLevel sl) StimulusManager.tick(sl);
    }

    @SubscribeEvent
    public static void onExplosion(ExplosionEvent.Detonate e) {
        Vec3 c = e.getExplosion().center();
        float r = e.getExplosion().radius();
        StimulusManager.emit(e.getLevel(), Stimulus.Kind.EXPLOSION, c, 60 + r * 25, e.getExplosion().getIndirectSourceEntity(), null);
    }

    @SubscribeEvent
    public static void onSoundAtEntity(PlayLevelSoundEvent.AtEntity e) {
        if (e.getLevel().isClientSide()) return;
        classify(e.getLevel(), e.getSound(), e.getEntity().position(), e.getEntity());
    }

    @SubscribeEvent
    public static void onSoundAtPos(PlayLevelSoundEvent.AtPosition e) {
        if (e.getLevel().isClientSide()) return;
        classify(e.getLevel(), e.getSound(), e.getPosition(), null);
    }

    private static void classify(net.minecraft.world.level.Level level, Holder<SoundEvent> sound, Vec3 pos, Entity source) {
        if (sound == null || source instanceof SoldierEntity) return;
        ResourceLocation id = sound.value().getLocation();
        String ns = id.getNamespace();
        String path = id.getPath();
        boolean gunMod = ns.equals("pointblank") || ns.equals("superbwarfare") || ns.equals("tacz");
        if (gunMod && (path.contains("fire") || path.contains("shoot") || path.contains("shot") || path.contains("_3p"))
                && !path.contains("reload") && !path.contains("dry")) {
            Entity src = source != null ? source : nearestShooter(level, pos);
            boolean quiet = path.contains("silenc") || path.contains("suppress");
            StimulusManager.emit(level, quiet ? Stimulus.Kind.SUPPRESSED_GUNSHOT : Stimulus.Kind.GUNSHOT, pos, quiet ? 14 : 110,
                    src, src instanceof LivingEntity le ? le.getLookAngle() : null);
            if (src instanceof Player p) LAST_FIRED.put(p.getUUID(), level.getGameTime());
        } else if (path.contains("explode") || path.contains("explosion")) {
            StimulusManager.emit(level, Stimulus.Kind.EXPLOSION, pos, 140, source, null);
        } else if (path.contains("door") || path.contains("glass") && path.contains("break")) {
            StimulusManager.emit(level, Stimulus.Kind.NOISE, pos, 16, source, null);
        }
    }

    private static Entity nearestShooter(net.minecraft.world.level.Level level, Vec3 pos) {
        Player p = level.getNearestPlayer(pos.x, pos.y, pos.z, 3, false);
        return p;
    }

    /** Called by the TACZ hook for player and non-soldier shooters. */
    public static void onGunFired(LivingEntity shooter, boolean suppressed) {
        if (shooter instanceof SoldierEntity || !(shooter.level() instanceof ServerLevel level)) return;
        StimulusManager.emit(level, suppressed ? Stimulus.Kind.SUPPRESSED_GUNSHOT : Stimulus.Kind.GUNSHOT,
                shooter.getEyePosition(), suppressed ? 14 : 110, shooter, shooter.getLookAngle());
        LAST_FIRED.put(shooter.getUUID(), level.getGameTime());
    }

    public static boolean firedRecently(Player p) {
        Long t = LAST_FIRED.get(p.getUUID());
        return t != null && p.level().getGameTime() - t < 12;
    }

    public static boolean gunHasLight(ItemStack stack) {
        if (!Mods.TACZ) return false;
        return TaczHooks.hasLightAttachment(stack);
    }
}
