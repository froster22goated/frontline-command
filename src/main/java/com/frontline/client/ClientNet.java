package com.frontline.client;

import com.frontline.net.KnockdownPayload;
import com.frontline.net.Net;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

/** Client packet handlers. */
public final class ClientNet {
    private ClientNet() {}

    public static void knockdown(KnockdownPayload p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Entity e = mc.level.getEntity(p.entityId());
        if (e != null) RagdollClient.knockdown(e, p);
    }

    public static void state(Net.State s) {
        CommanderClient.onState(s);
    }

    public static void loadoutData(Net.LoadoutData d) {
        com.frontline.client.gui.CommanderScreen.onLoadoutData(d);
    }

    public static void simSnapshot(Net.SimSnapshot s) {
        SimClient.accept(s);
    }
}
