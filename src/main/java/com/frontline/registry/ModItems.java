package com.frontline.registry;

import com.frontline.Frontline;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.common.DeferredSpawnEggItem;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Frontline.MODID);

    public static final DeferredItem<Item> FRAG_GRENADE = ITEMS.register("frag_grenade", () -> new com.frontline.item.GrenadeItem(new Item.Properties().stacksTo(16)));
    public static final DeferredItem<DeferredSpawnEggItem> SOLDIER_SPAWN_EGG = ITEMS.register("soldier_spawn_egg",
            () -> new DeferredSpawnEggItem(ModEntities.SOLDIER, 0x3B4A2F, 0xC9B98A, new Item.Properties()));

    private ModItems() {}
}
