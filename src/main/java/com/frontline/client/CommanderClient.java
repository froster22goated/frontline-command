package com.frontline.client;

import com.frontline.client.gui.CommanderScreen;
import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import com.frontline.entity.SoldierEntity;
import com.frontline.net.Net;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Client state of the RTS commander: server-synced flags, selection, camera matrices, picking. */
public final class CommanderClient {
    public static final String CATEGORY = "key.categories.frontline";
    public static final KeyMapping KEY_COMMANDER = new KeyMapping("key.frontline.commander", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F, CATEGORY);
    public static final KeyMapping KEY_RELEASE = new KeyMapping("key.frontline.release", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_BACKSLASH, CATEGORY);

    public static boolean active, possessing, paused, aiPaused;
    public static float tickRate = 20f;
    public static int team;
    public static String message = "";
    public static long messageTime;

    public static final Set<Integer> selected = new LinkedHashSet<>();

    // camera matrices captured during world rendering
    private static final Matrix4f PROJ = new Matrix4f();
    private static final Matrix4f VIEW = new Matrix4f();
    private static final Matrix4f VIEW_PROJ = new Matrix4f();
    private static final Matrix4f INV = new Matrix4f();
    private static Vec3 camPos = Vec3.ZERO;
    private static boolean haveMatrices;

    private CommanderClient() {}

    public static void onState(Net.State s) {
        boolean was = active;
        active = s.commanding();
        possessing = s.possessing();
        paused = s.paused();
        aiPaused = s.aiPaused();
        tickRate = s.tickRate();
        team = s.team();
        if (!s.message().isEmpty()) {
            message = s.message();
            messageTime = System.currentTimeMillis();
        }
        Minecraft mc = Minecraft.getInstance();
        if (active && !(mc.screen instanceof CommanderScreen) && !(mc.screen instanceof com.frontline.client.gui.FrontlineSubScreen)) {
            mc.setScreen(new CommanderScreen());
        } else if (!active && was && mc.screen instanceof CommanderScreen) {
            mc.setScreen(null);
        }
        if (!active) clearSelection();
    }

    /** Selected entities or mass battle records ({@link SimClient#SELECTED}). */
    public static boolean hasSelection() {
        return !selected.isEmpty() || !SimClient.SELECTED.isEmpty();
    }

    public static int selectionCount() {
        return selected.size() + SimClient.SELECTED.size();
    }

    public static void clearSelection() {
        selected.clear();
        SimClient.SELECTED.clear();
    }

    /** Client tick: hotkeys outside of the commander screen. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        boolean f = false;
        while (KEY_COMMANDER.consumeClick()) f = true;
        if (f) {
            // F is also vanilla's swap-hands key by default: swallow that click
            while (mc.options.keySwapOffhand.consumeClick()) { }
            if (possessing) send(new Net.Battle("release", 1));
            else toggleCommander();
        }
        while (KEY_RELEASE.consumeClick()) if (possessing) send(new Net.Battle("release", 0));
        RagdollClient.tick();
    }

    public static void toggleCommander() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        send(new Net.CommanderMode(!active, mc.player.getX(), mc.player.getY(), mc.player.getZ()));
    }

    public static void send(net.minecraft.network.protocol.common.custom.CustomPacketPayload p) {
        PacketDistributor.sendToServer(p);
    }

    public static void command(String action, CompoundTag extra) {
        CompoundTag t = extra == null ? new CompoundTag() : extra.copy();
        t.putString("action", action);
        int[] ids = selected.stream().mapToInt(Integer::intValue).toArray();
        if (!SimClient.SELECTED.isEmpty()) t.putIntArray("vids", SimClient.SELECTED.toIntArray());
        send(new Net.Command(ids, t));
    }

    public static void flash(String msg) {
        message = msg;
        messageTime = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ matrices / picking

    public static void captureMatrices(Matrix4f modelView, Matrix4f projection, Vec3 cam) {
        PROJ.set(projection);
        VIEW.set(modelView);
        VIEW_PROJ.set(projection).mul(modelView);
        VIEW_PROJ.invert(INV);
        camPos = cam;
        haveMatrices = true;
    }

    public static Vec3 cameraPos() {
        return camPos;
    }

    /** World-space ray direction through a GUI-space mouse position. */
    @Nullable
    public static Vec3 rayDir(double guiX, double guiY) {
        if (!haveMatrices) return null;
        Minecraft mc = Minecraft.getInstance();
        double w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
        float nx = (float) (guiX / w * 2 - 1);
        float ny = (float) (1 - guiY / h * 2);
        Vector4f near = new Vector4f(nx, ny, -1, 1).mul(INV);
        Vector4f far = new Vector4f(nx, ny, 1, 1).mul(INV);
        near.div(near.w);
        far.div(far.w);
        Vec3 d = new Vec3(far.x - near.x, far.y - near.y, far.z - near.z);
        return d.lengthSqr() < 1e-9 ? null : d.normalize();
    }

    /** GUI-space position of a world point, or null when behind the camera. */
    @Nullable
    public static double[] project(Vec3 world) {
        if (!haveMatrices) return null;
        Vector4f v = new Vector4f((float) (world.x - camPos.x), (float) (world.y - camPos.y), (float) (world.z - camPos.z), 1f).mul(VIEW_PROJ);
        if (v.w <= 0.05f) return null;
        Minecraft mc = Minecraft.getInstance();
        double w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
        double sx = (v.x / v.w + 1) / 2 * w;
        double sy = (1 - v.y / v.w) / 2 * h;
        return new double[]{sx, sy, v.w};
    }

    public record Pick(@Nullable Vec3 block, @Nullable net.minecraft.core.BlockPos blockPos, @Nullable Entity entity) {}

    public static Pick pick(double guiX, double guiY) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 dir = rayDir(guiX, guiY);
        if (dir == null || mc.level == null || mc.player == null) return new Pick(null, null, null);
        Vec3 from = camPos;
        Vec3 to = from.add(dir.scale(640));
        BlockHitResult bh = mc.level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.SOURCE_ONLY, mc.player));
        double blockDist = bh.getType() == HitResult.Type.MISS ? 640 : bh.getLocation().distanceTo(from);
        Entity best = null;
        double bestD = blockDist + 0.5;
        for (Entity e : units()) {
            AABB box = e.getBoundingBox().inflate(e instanceof SoldierEntity ? 0.35 : 0.2);
            Optional<Vec3> hit = box.clip(from, to);
            if (box.contains(from)) continue;
            if (hit.isPresent()) {
                double d = hit.get().distanceTo(from);
                if (d < bestD) {
                    bestD = d;
                    best = e;
                }
            }
        }
        Vec3 block = bh.getType() == HitResult.Type.MISS ? null : bh.getLocation();
        return new Pick(block, bh.getType() == HitResult.Type.MISS ? null : bh.getBlockPos(), best);
    }

    /** Every commandable thing near the camera: soldiers (not riding) and Superb Warfare vehicles. */
    public static List<Entity> units() {
        Minecraft mc = Minecraft.getInstance();
        List<Entity> out = new ArrayList<>();
        if (mc.level == null) return out;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof SoldierEntity s && s.isAlive()) {
                if (s.getVehicle() != null && Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(s.getVehicle())) continue;
                out.add(e);
            } else if (Mods.SUPERB_WARFARE && SuperbCompat.isVehicle(e) && !SuperbCompat.isWreck(e)) {
                out.add(e);
            }
        }
        return out;
    }

    /** Team of a unit as known on the client (vehicles: from their crew). */
    public static int clientTeam(Entity e) {
        if (e instanceof SoldierEntity s) return s.getTeamId();
        for (Entity p : e.getPassengers()) if (p instanceof SoldierEntity s) return s.getTeamId();
        return -1;
    }
}
