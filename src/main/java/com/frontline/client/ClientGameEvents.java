package com.frontline.client;

import com.frontline.Frontline;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderArmEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = Frontline.MODID, bus = EventBusSubscriber.Bus.GAME, value = Dist.CLIENT)
public final class ClientGameEvents {
    private ClientGameEvents() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Pre e) {
        CommanderClient.tick();
    }

    @SubscribeEvent
    public static void loggingOut(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) {
        SimClient.clear();
    }

    @SubscribeEvent
    public static void tickPost(ClientTickEvent.Post e) {
        SoldierAnimations.tick();
    }

    /** RTS camera: WASD / Space / Shift fly the spectator while the commander screen is open. */
    @SubscribeEvent
    public static void movement(MovementInputUpdateEvent e) {
        com.frontline.client.gui.CommanderScreen.applyCameraInput(e.getInput());
    }

    @SubscribeEvent
    public static void stage(RenderLevelStageEvent e) {
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            CommanderClient.captureMatrices(e.getModelViewMatrix(), e.getProjectionMatrix(), e.getCamera().getPosition());
        }
        BattleLodRenderer.render(e);
    }

    /** Draw the chest armor / uniform sleeves over first-person arms (vanilla and TACZ viewmodels). */
    @SubscribeEvent
    public static void arm(RenderArmEvent e) {
        SleeveRenderer.render(e);
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post e) {
        Minecraft mc = Minecraft.getInstance();
        if (CommanderClient.possessing && mc.screen == null) {
            String key = CommanderClient.KEY_COMMANDER.getTranslatedKeyMessage().getString();
            String rel = CommanderClient.KEY_RELEASE.getTranslatedKeyMessage().getString();
            e.getGuiGraphics().drawString(mc.font, Component.translatable("frontline.hud.possessing", key, rel), 6, 6, 0xFFE0A040, true);
        }
    }
}
