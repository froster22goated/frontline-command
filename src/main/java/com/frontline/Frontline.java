package com.frontline;

import com.frontline.ai.GunEventHooks;
import com.frontline.compat.Mods;
import com.frontline.entity.SoldierEntity;
import com.frontline.net.Net;
import com.frontline.registry.ModAttachments;
import com.frontline.registry.ModEntities;
import com.frontline.registry.ModItems;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(Frontline.MODID)
public class Frontline {
    public static final String MODID = "frontline";
    public static final Logger LOG = LoggerFactory.getLogger("Frontline");

    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.frontline"))
            .icon(() -> new ItemStack(ModItems.SOLDIER_SPAWN_EGG.get()))
            .displayItems((params, out) -> {
                out.accept(ModItems.SOLDIER_SPAWN_EGG.get());
                out.accept(ModItems.FRAG_GRENADE.get());
            })
            .build());

    public Frontline(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        container.registerConfig(net.neoforged.fml.config.ModConfig.Type.COMMON, FrontlineConfig.SPEC);
        ModEntities.ENTITY_TYPES.register(modBus);
        ModItems.ITEMS.register(modBus);
        ModAttachments.ATTACHMENTS.register(modBus);
        TABS.register(modBus);
        modBus.addListener(EntityAttributeCreationEvent.class, e -> e.put(ModEntities.SOLDIER.get(), SoldierEntity.createAttributes().build()));
        modBus.addListener(Net::register);
        modBus.addListener(net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent.class,
                e -> com.frontline.compat.VehicleSupply.register(e, ModEntities.SOLDIER.get()));

        NeoForge.EVENT_BUS.register(GunEventHooks.class);
        NeoForge.EVENT_BUS.register(ServerEvents.class);
        if (Mods.TACZ) NeoForge.EVENT_BUS.register(com.frontline.ai.TaczHooks.class);
        if (Mods.CURIOS) NeoForge.EVENT_BUS.register(com.frontline.compat.CuriosDeathRules.class);
        LOG.info("Frontline Command loaded (TACZ={}, PointBlank={}, SuperbWarfare={}, Curios={}, FracturePoint={}, Ragdollified={})",
                Mods.TACZ, Mods.POINTBLANK, Mods.SUPERB_WARFARE, Mods.CURIOS, Mods.FRACTURE_POINT, Mods.RAGDOLLIFIED);
    }
}
