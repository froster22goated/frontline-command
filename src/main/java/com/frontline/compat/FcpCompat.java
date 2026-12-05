package com.frontline.compat;

import com.frontline.Frontline;
import net.minecraft.world.entity.Entity;

import java.lang.reflect.Method;

/**
 * Frontline Combat Pack engines. FCP's wheeled, tracked and helicopter vehicles ignore driving input until the
 * engine is started by holding the "Engine Start/Stop" key, which calls {@code EngineControl.holdStart} every tick
 * (letting go for 3 ticks aborts the start). AI drivers do the same through reflection, so there is no compile
 * dependency on FCP. Every call is a no-op when FCP is missing or its API changed.
 */
public final class FcpCompat {
    private static final String CLS = "frontline.combat.fcp.entity.vehicle.engine.EngineControl";
    private static final byte RUNNING = 2;
    private static Method appliesTo, state, holdStart;
    private static boolean resolved, broken;

    private FcpCompat() {}

    private static boolean ready() {
        if (!Mods.FCP || broken) return false;
        if (resolved) return true;
        try {
            Class<?> ec = Class.forName(CLS);
            Class<?> ve = Class.forName("com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity");
            appliesTo = ec.getMethod("appliesTo", ve);
            state = ec.getMethod("state", ve);
            holdStart = ec.getMethod("holdStart", ve);
            resolved = true;
            return true;
        } catch (Throwable t) {
            broken = true;
            Frontline.LOG.warn("Frontline Combat Pack engine API not found; AI crews can't start FCP engines", t);
            return false;
        }
    }

    /** True if FCP manages this vehicle's engine. */
    public static boolean manages(Entity vehicle) {
        if (!ready()) return false;
        try {
            return (boolean) appliesTo.invoke(null, vehicle);
        } catch (Throwable t) {
            return false;
        }
    }

    /** False while an FCP engine is off or still starting (FCP then blocks all driving input). */
    public static boolean running(Entity vehicle) {
        if (!manages(vehicle)) return true;
        try {
            return (byte) state.invoke(null, vehicle) == RUNNING;
        } catch (Throwable t) {
            return true;
        }
    }

    /** "Hold the start key" for one tick; call every tick until {@link #running} (no-op once running). */
    public static void holdStart(Entity vehicle) {
        if (!manages(vehicle)) return;
        try {
            if ((byte) state.invoke(null, vehicle) != RUNNING) holdStart.invoke(null, vehicle);
        } catch (Throwable t) {
            Frontline.LOG.debug("FCP holdStart failed", t);
        }
    }
}
