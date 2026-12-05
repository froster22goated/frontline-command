package com.frontline.client.gui;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

import java.util.ArrayList;
import java.util.List;

/** Superb Warfare vehicles grouped by kind (built once from the entity registry). */
public final class VehicleCatalog {
    public record Entry(ResourceLocation id, String name, SuperbCompat.Kind kind, int seats) {}

    private static List<Entry> all;

    private VehicleCatalog() {}

    public static List<Entry> all() {
        if (all != null) return all;
        List<Entry> out = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (Mods.SUPERB_WARFARE && mc.level != null) {
            for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
                ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(t);
                if (!id.getNamespace().equals("superbwarfare")) continue;
                try {
                    Entity e = t.create(mc.level);
                    if (e == null) continue;
                    if (SuperbCompat.isVehicle(e)) {
                        out.add(new Entry(id, t.getDescription().getString(), SuperbCompat.kind(e), SuperbCompat.seats(e)));
                    }
                    e.discard();
                } catch (Throwable ignored) {
                }
            }
        }
        out.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        all = out;
        return out;
    }

    public static List<Entry> ground() {
        return all().stream().filter(e -> e.kind() != SuperbCompat.Kind.HELICOPTER && e.kind() != SuperbCompat.Kind.JET).toList();
    }

    public static List<Entry> air() {
        return all().stream().filter(e -> e.kind() == SuperbCompat.Kind.HELICOPTER || e.kind() == SuperbCompat.Kind.JET).toList();
    }
}
