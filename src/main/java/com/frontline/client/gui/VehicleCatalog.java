package com.frontline.client.gui;

import com.frontline.compat.Mods;
import com.frontline.compat.SuperbCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Superb Warfare vehicles grouped by kind (built once from the entity registry). Includes vehicles from every mod,
 * so Superb Warfare addons (Frontline Combat Pack, AshVehicle, ...) show up too.
 */
public final class VehicleCatalog {
    public record Entry(ResourceLocation id, String name, SuperbCompat.Kind kind, int seats) {
        public String mod() {
            return id.getNamespace();
        }
    }

    private static List<Entry> all;
    /** namespace -> display name, in a stable order (Superb Warfare first). */
    private static Map<String, String> mods;

    private VehicleCatalog() {}

    public static List<Entry> all() {
        if (all != null) return all;
        List<Entry> out = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (Mods.SUPERB_WARFARE && mc.level != null) {
            for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
                ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(t);
                // cheap pre-filter: vehicles are never living entities or vanilla
                if (id.getNamespace().equals("minecraft")) continue;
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
        Map<String, String> m = new LinkedHashMap<>();
        if (out.stream().anyMatch(e -> e.mod().equals("superbwarfare"))) m.put("superbwarfare", modName("superbwarfare"));
        out.stream().map(Entry::mod).distinct().sorted().forEach(ns -> m.putIfAbsent(ns, modName(ns)));
        mods = m;
        return out;
    }

    /** Mods that add vehicles: namespace -> display name. */
    public static Map<String, String> mods() {
        all();
        return mods;
    }

    public static String modName(String ns) {
        return ModList.get().getModContainerById(ns).map(c -> c.getModInfo().getDisplayName()).orElse(ns);
    }

    /** Short tag drawn next to a vehicle's name. */
    public static String modTag(String ns) {
        return switch (ns) {
            case "superbwarfare" -> "SBW";
            case "fcp" -> "FCP";
            case "ashvehicle" -> "Ash";
            default -> ns.length() <= 4 ? ns : ns.substring(0, 4);
        };
    }

    public static List<Entry> ground() {
        return all().stream().filter(e -> e.kind() != SuperbCompat.Kind.HELICOPTER && e.kind() != SuperbCompat.Kind.JET).toList();
    }

    public static List<Entry> air() {
        return all().stream().filter(e -> e.kind() == SuperbCompat.Kind.HELICOPTER || e.kind() == SuperbCompat.Kind.JET).toList();
    }

    /** {@code mod} empty = every mod; {@code search} matches the name or id, case-insensitive. */
    public static List<Entry> filter(List<Entry> list, String mod, String search) {
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        return list.stream()
                .filter(e -> mod == null || mod.isEmpty() || e.mod().equals(mod))
                .filter(e -> q.isEmpty() || e.name().toLowerCase(Locale.ROOT).contains(q) || e.id().getPath().contains(q))
                .toList();
    }
}
