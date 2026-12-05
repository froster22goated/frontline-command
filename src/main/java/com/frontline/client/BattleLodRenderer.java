package com.frontline.client;

import com.frontline.FarSight;
import com.frontline.Frontline;
import com.frontline.FrontlineConfig;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.entity.UnitEnums;
import com.frontline.sim.SimKinds;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws far battle units as simple shapes in one batch: the mass battle records ({@link SimClient}), and real soldiers
 * and vehicles beyond the detail distances (instead of their full models, which with Superb Warfare's tank models
 * and soldiers' gear cost a millisecond per handful of units). Also the records' tracers and explosion flashes.
 */
public final class BattleLodRenderer {
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath(Frontline.MODID, "textures/misc/white.png");
    /** Real units {@link FarSightClient} passed over this frame because they are far: drawn as shapes here. */
    static final java.util.Set<Entity> FAR_REAL = new it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet<>();
    private static final int LIGHT = LightTexture.pack(0, 15);

    private BattleLodRenderer() {}

    /**
     * Should a real battle unit be drawn as a shape instead of its model? Called from the entity render check; true
     * means "skip the model" (the unit was queued for the shape pass if it is in view).
     */
    public static boolean replace(Entity e, Frustum frustum, double camX, double camY, double camZ) {
        Entity root = e.getRootVehicle();
        boolean vehicle = Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(root);
        int lod = vehicle ? FrontlineConfig.vehicleDetailDistance() : FrontlineConfig.soldierDetailDistance();
        if (lod <= 0) return false;
        double dx = root.getX() - camX, dy = root.getY() - camY, dz = root.getZ() - camZ;
        if (dx * dx + dy * dy + dz * dz < (double) lod * lod) return false;
        if (e != root) return true;   // crew: the vehicle's shape stands for them
        if (Minecraft.getInstance().player != null && root.hasIndirectPassenger(Minecraft.getInstance().player)) return false;
        AABB box = root.getBoundingBoxForCulling().inflate(1.0);
        if (frustum.isVisible(box) && FAR_REAL.size() < 20000) FAR_REAL.add(root);
        return true;
    }

    public static void render(RenderLevelStageEvent e) {
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            FAR_REAL.clear();
            return;
        }
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            FAR_REAL.clear();
            return;
        }
        Camera cam = e.getCamera();
        double cx = cam.getPosition().x, cy = cam.getPosition().y, cz = cam.getPosition().z;
        Frustum frustum = e.getFrustum();
        float partial = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        long now = mc.level.getGameTime();
        int range = FarSight.range() <= 0 ? 512 : FarSight.range();
        double r2 = (double) range * range;
        MultiBufferSource.BufferSource bs = mc.renderBuffers().bufferSource();

        boolean any = !SimClient.PROXIES.isEmpty() || !FAR_REAL.isEmpty();
        if (any) {
            RenderType type = RenderType.entityCutoutNoCull(WHITE);
            VertexConsumer vc = bs.getBuffer(type);
            Shapes s = new Shapes(vc, cx, cy, cz);
            for (SimClient.Proxy p : SimClient.PROXIES.values()) {
                float t = SimClient.progress(p, now, partial);
                double x = SimClient.ix(p, t), y = SimClient.iy(p, t), z = SimClient.iz(p, t);
                double dx = x - cx, dz = z - cz, dy = y - cy;
                double d2 = dx * dx + dz * dz + dy * dy;
                if (d2 > r2) continue;
                double half = p.kind == SimKinds.INFANTRY ? 1.2 : 5;
                if (!frustum.isVisible(new AABB(x - half, y, z - half, x + half, y + half * 0.8 + 1, z + half))) continue;
                int color = teamColor(p.team);
                if (SimClient.SELECTED.contains(p.id)) color = mix(color, 0xFFFFFF, 0.55f);
                s.unit(p.kind, x, y, z, SimClient.iyaw(p, t), color, d2);
            }
            for (Entity en : FAR_REAL) {
                if (en.isRemoved()) continue;
                double x = Mth.lerp(partial, en.xo, en.getX()), y = Mth.lerp(partial, en.yo, en.getY()), z = Mth.lerp(partial, en.zo, en.getZ());
                double dx = x - cx, dz = z - cz, dy = y - cy;
                byte kind = kindOf(en);
                int team = CommanderClient.clientTeam(en);
                int color = team < 0 ? 0x808070 : teamColor(team);
                if (CommanderClient.selected.contains(en.getId())) color = mix(color, 0xFFFFFF, 0.55f);
                s.unit(kind, x, y, z, Mth.rotLerp(partial, en.yRotO, en.getYRot()), color, dx * dx + dy * dy + dz * dz);
            }
            endBatchThinFog(bs, type, range);
        }
        FAR_REAL.clear();
        effects(bs, cam, now, partial, cx, cy, cz, r2, range);
    }

    /**
     * The world fog ends at the render distance, which would hide everything past it: the shapes get a thinner fog
     * that starts where the terrain's ends and closes at the battle range.
     */
    private static void endBatchThinFog(MultiBufferSource.BufferSource bs, RenderType type, int range) {
        float fs = com.mojang.blaze3d.systems.RenderSystem.getShaderFogStart(), fe = com.mojang.blaze3d.systems.RenderSystem.getShaderFogEnd();
        if (fe < range && fs < fe) {
            com.mojang.blaze3d.systems.RenderSystem.setShaderFogStart(fe);
            com.mojang.blaze3d.systems.RenderSystem.setShaderFogEnd(Math.max(fe + 64, range + 64));
        }
        bs.endBatch(type);
        com.mojang.blaze3d.systems.RenderSystem.setShaderFogStart(fs);
        com.mojang.blaze3d.systems.RenderSystem.setShaderFogEnd(fe);
    }

    private static void effects(MultiBufferSource.BufferSource bs, Camera cam, long now, float partial, double cx, double cy, double cz, double r2, int range) {
        SimClient.TRACERS.removeIf(f -> now - f.start() > 12);
        SimClient.BLASTS.removeIf(f -> now - f.start() > 24);
        if (SimClient.TRACERS.isEmpty() && SimClient.BLASTS.isEmpty()) return;
        RenderType glow = RenderType.lightning();
        VertexConsumer vc = bs.getBuffer(glow);
        Vector3f left = cam.getLeftVector(), up = cam.getUpVector();
        for (SimClient.Fx f : SimClient.TRACERS) {
            float age = now - f.start() + partial;
            if (age < 0) continue;
            float[] p = f.p();
            double dx = p[3] - p[0], dy = p[4] - p[1], dz = p[5] - p[2];
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1) continue;
            boolean shell = f.kind() == SimKinds.SHOT_SHELL;
            double flight = Math.max(1.5, len / (shell ? 45 : 70));
            double head = Math.min(1, age / flight), tail = Math.max(0, head - Math.min(0.5, (shell ? 9 : 5) / len));
            if (age > flight + 1) continue;
            double x0 = p[0] + dx * tail, y0 = p[1] + dy * tail, z0 = p[2] + dz * tail;
            double x1 = p[0] + dx * head, y1 = p[1] + dy * head, z1 = p[2] + dz * head;
            if ((x1 - cx) * (x1 - cx) + (z1 - cz) * (z1 - cz) > r2) continue;
            int color = shell ? 0xFFFFC060 : 0xFFFFE08A;
            beam(vc, x0 - cx, y0 - cy, z0 - cz, x1 - cx, y1 - cy, z1 - cz, shell ? 0.35f : 0.12f, color);
            if (age < 2) flash(vc, left, up, p[0] - cx, p[1] - cy, p[2] - cz, shell ? 1.6f : 0.6f, 0xFFFFD070);
        }
        for (SimClient.Fx f : SimClient.BLASTS) {
            float age = now - f.start() + partial;
            if (age < 0) continue;
            float[] p = f.p();
            boolean big = f.kind() != SimKinds.INFANTRY;
            float life = big ? 24 : 8;
            if (age > life) continue;
            float k = age / life;
            float size = (big ? 7 : 1.2f) * (0.4f + k);
            int a = (int) (255 * (1 - k));
            int color = (a << 24) | (big ? 0xFF8A30 : 0xFFC080);
            flash(vc, left, up, p[0] - cx, p[1] + (big ? 2 : 1) - cy, p[2] - cz, size, color);
        }
        endBatchThinFog(bs, glow, range);
    }

    /** A thin quad along a segment, turned to face the camera. */
    private static void beam(VertexConsumer vc, double x0, double y0, double z0, double x1, double y1, double z1, float w, int argb) {
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        // side = dir x (point - camera), camera at the origin here
        double sx = dy * z0 - dz * y0, sy = dz * x0 - dx * z0, sz = dx * y0 - dy * x0;
        double sl = Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sl < 1e-6) return;
        sx *= w / sl;
        sy *= w / sl;
        sz *= w / sl;
        vc.addVertex((float) (x0 + sx), (float) (y0 + sy), (float) (z0 + sz)).setColor(argb);
        vc.addVertex((float) (x0 - sx), (float) (y0 - sy), (float) (z0 - sz)).setColor(argb);
        vc.addVertex((float) (x1 - sx), (float) (y1 - sy), (float) (z1 - sz)).setColor(argb);
        vc.addVertex((float) (x1 + sx), (float) (y1 + sy), (float) (z1 + sz)).setColor(argb);
    }

    /** A camera-facing square. */
    private static void flash(VertexConsumer vc, Vector3f left, Vector3f up, double x, double y, double z, float size, int argb) {
        float lx = left.x() * size, ly = left.y() * size, lz = left.z() * size;
        float ux = up.x() * size, uy = up.y() * size, uz = up.z() * size;
        vc.addVertex((float) (x - lx - ux), (float) (y - ly - uy), (float) (z - lz - uz)).setColor(argb);
        vc.addVertex((float) (x + lx - ux), (float) (y + ly - uy), (float) (z + lz - uz)).setColor(argb);
        vc.addVertex((float) (x + lx + ux), (float) (y + ly + uy), (float) (z + lz + uz)).setColor(argb);
        vc.addVertex((float) (x - lx + ux), (float) (y - ly + uy), (float) (z - lz + uz)).setColor(argb);
    }

    private static byte kindOf(Entity e) {
        if (e instanceof SoldierEntity) return SimKinds.INFANTRY;
        if (!Mods.SUPERB_WARFARE) return SimKinds.CAR;
        return switch (SuperbCompat.kind(e)) {
            case TRACKED -> SimKinds.TANK;
            case HELICOPTER -> SimKinds.HELICOPTER;
            case JET -> SimKinds.JET;
            default -> SimKinds.CAR;
        };
    }

    static int teamColor(int team) {
        if (team < 0 || team >= UnitEnums.Team.values().length) return 0x909090;
        return UnitEnums.Team.byId(team).color;
    }

    private static int mix(int a, int b, float k) {
        int r = (int) Mth.lerp(k, (a >> 16) & 255, (b >> 16) & 255);
        int g = (int) Mth.lerp(k, (a >> 8) & 255, (b >> 8) & 255);
        int bl = (int) Mth.lerp(k, a & 255, b & 255);
        return (r << 16) | (g << 8) | bl;
    }

    /** Box shapes in camera-relative coordinates. */
    private static final class Shapes {
        final VertexConsumer vc;
        final double cx, cy, cz;
        // current unit frame
        double ox, oy, oz;
        float sx, sz, fx, fz;
        int argb;

        Shapes(VertexConsumer vc, double cx, double cy, double cz) {
            this.vc = vc;
            this.cx = cx;
            this.cy = cy;
            this.cz = cz;
        }

        void unit(byte kind, double x, double y, double z, float yaw, int rgb, double dist2) {
            ox = x - cx;
            oy = y - cy;
            oz = z - cz;
            float rad = yaw * Mth.DEG_TO_RAD;
            fx = -Mth.sin(rad);
            fz = Mth.cos(rad);
            sx = fz;
            sz = -fx;
            boolean far = dist2 > 300 * 300;
            switch (kind) {
                case SimKinds.INFANTRY -> {
                    argb = 0xFF000000 | rgb;
                    box(0.3f, 0.2f, 0, 0, 1.45f);
                    if (!far) {
                        argb = 0xFF000000 | darken(rgb, 0.75f);
                        box(0.22f, 0.22f, 0, 1.45f, 1.85f);
                    }
                }
                case SimKinds.TANK -> {
                    int hull = mix(rgb, 0x4A5530, 0.55f);
                    argb = 0xFF000000 | hull;
                    box(1.7f, 3.3f, 0, 0.3f, 1.55f);
                    if (!far) {
                        argb = 0xFF000000 | darken(hull, 0.8f);
                        box(1.1f, 1.3f, -0.4f, 1.55f, 2.35f);
                        box(0.14f, 2.0f, 2.9f, 1.85f, 2.1f);
                    }
                }
                case SimKinds.CAR -> {
                    int hull = mix(rgb, 0x5A5A48, 0.5f);
                    argb = 0xFF000000 | hull;
                    box(1.2f, 2.5f, 0, 0.4f, 1.7f);
                    if (!far) {
                        argb = 0xFF000000 | darken(hull, 0.8f);
                        box(1.0f, 1.0f, -0.6f, 1.7f, 2.5f);
                    }
                }
                case SimKinds.HELICOPTER -> {
                    argb = 0xFF000000 | mix(rgb, 0x3C4430, 0.6f);
                    box(0.9f, 3.0f, 0, 0.5f, 2.3f);
                    box(0.25f, 2.6f, -5.2f, 1.3f, 1.8f);
                    if (!far) {
                        argb = 0xFF202020;
                        box(6f, 0.25f, 0, 2.5f, 2.6f);
                        box(0.25f, 6f, 0, 2.5f, 2.6f);
                    }
                }
                default -> {
                    argb = 0xFF000000 | mix(rgb, 0x707880, 0.6f);
                    box(0.8f, 6f, 0, 0.6f, 1.9f);
                    box(5.5f, 1.6f, -0.5f, 1.0f, 1.25f);
                    box(2.2f, 0.9f, -5.2f, 1.0f, 1.2f);
                }
            }
        }

        /** Box of half width hs (sideways), half length hf (forward), centred hf0 ahead, from y0 to y1. */
        void box(float hs, float hf, float f0, float y0, float y1) {
            float[] c = new float[8];   // 4 base corners x,z
            corner(c, 0, -hs, f0 - hf);
            corner(c, 1, hs, f0 - hf);
            corner(c, 2, hs, f0 + hf);
            corner(c, 3, -hs, f0 + hf);
            float yb = (float) oy + y0, yt = (float) oy + y1;
            // top
            quad(c[0], yt, c[1], c[2], yt, c[3], c[4], yt, c[5], c[6], yt, c[7], 0, 1, 0);
            // sides: back, right, front, left
            side(c, 0, 1, yb, yt, -fx, -fz);
            side(c, 1, 2, yb, yt, sx, sz);
            side(c, 2, 3, yb, yt, fx, fz);
            side(c, 3, 0, yb, yt, -sx, -sz);
        }

        private void corner(float[] c, int i, float s, float f) {
            c[i * 2] = (float) ox + sx * s + fx * f;
            c[i * 2 + 1] = (float) oz + sz * s + fz * f;
        }

        private void side(float[] c, int a, int b, float yb, float yt, float nx, float nz) {
            quad(c[a * 2], yb, c[a * 2 + 1], c[b * 2], yb, c[b * 2 + 1], c[b * 2], yt, c[b * 2 + 1], c[a * 2], yt, c[a * 2 + 1], nx, 0, nz);
        }

        private void quad(float x0, float y0, float z0, float x1, float y1, float z1, float x2, float y2, float z2, float x3, float y3, float z3,
                          float nx, float ny, float nz) {
            vc.addVertex(x0, y0, z0, argb, 0, 0, OverlayTexture.NO_OVERLAY, LIGHT, nx, ny, nz);
            vc.addVertex(x1, y1, z1, argb, 1, 0, OverlayTexture.NO_OVERLAY, LIGHT, nx, ny, nz);
            vc.addVertex(x2, y2, z2, argb, 1, 1, OverlayTexture.NO_OVERLAY, LIGHT, nx, ny, nz);
            vc.addVertex(x3, y3, z3, argb, 0, 1, OverlayTexture.NO_OVERLAY, LIGHT, nx, ny, nz);
        }

        private static int darken(int rgb, float k) {
            return ((int) (((rgb >> 16) & 255) * k) << 16) | ((int) (((rgb >> 8) & 255) * k) << 8) | (int) ((rgb & 255) * k);
        }
    }
}
