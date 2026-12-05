package com.frontline.client;

import com.frontline.compat.Mods;
import com.frontline.net.KnockdownPayload;
import com.raiiiden.ragdollified.api.RagdollHandle;
import com.raiiiden.ragdollified.api.RagdollifiedApi;
import com.raiiiden.ragdollified.api.SpawnOptions;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Explosion knock-downs: the soldier is hidden and replaced by a Ragdollified ragdoll for a couple of seconds,
 * thrown by the blast. When the soldier gets back up the ragdoll is removed; if it dies meanwhile the ragdoll
 * stays as its corpse. Death ragdolls themselves are Ragdollified's normal mob ragdolls.
 */
public final class RagdollClient {
    private static final Map<Integer, Integer> ACTIVE = new HashMap<>();

    private RagdollClient() {}

    public static void knockdown(Entity e, KnockdownPayload p) {
        if (!Mods.RAGDOLLIFIED || !(e instanceof LivingEntity le)) return;
        Impl.knockdown(le, p);
    }

    public static void tick() {
        if (!Mods.RAGDOLLIFIED || ACTIVE.isEmpty()) return;
        Impl.tick();
    }

    private static final class Impl {
        static void knockdown(LivingEntity e, KnockdownPayload p) {
            try {
                e.setDeltaMovement(new Vec3(p.vx(), p.vy(), p.vz()));
                if (RagdollifiedApi.hasRagdoll(e)) RagdollifiedApi.remove(e);
                RagdollHandle h = RagdollifiedApi.spawn(e, SpawnOptions.builder().hideEntity(true).persistent(true).build());
                if (h != null) ACTIVE.put(e.getId(), p.ticks());
            } catch (Throwable t) {
                // Ragdollified API mismatch: no knock-down ragdoll, the server still handles the stun
            }
        }

        static void tick() {
            Minecraft mc = Minecraft.getInstance();
            Iterator<Map.Entry<Integer, Integer>> it = ACTIVE.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, Integer> en = it.next();
                int id = en.getKey();
                Entity e = mc.level == null ? null : mc.level.getEntity(id);
                if (e == null || !e.isAlive()) {
                    // died while down: leave the ragdoll as the corpse and let it expire normally
                    RagdollifiedApi.getHandle(id).ifPresent(h -> h.setPersistent(false).restartDeathLifetime());
                    it.remove();
                    continue;
                }
                int left = en.getValue() - 1;
                if (left <= 0) {
                    RagdollifiedApi.remove(id);
                    RagdollifiedApi.setEntityHidden(id, false);
                    it.remove();
                } else en.setValue(left);
            }
        }
    }
}
