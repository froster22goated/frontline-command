package com.frontline.client.gui;

import com.frontline.entity.UnitEnums;
import com.frontline.entity.UnitLoadout;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Built-in unit templates plus the player's saved ones (config/frontline/presets/*.dat). */
public final class Presets {
    private Presets() {}

    static Path dir() {
        return FMLPaths.CONFIGDIR.get().resolve("frontline").resolve("presets");
    }

    public static List<UnitLoadout> all() {
        List<UnitLoadout> out = new ArrayList<>(builtIn());
        out.addAll(saved());
        return out;
    }

    public static List<UnitLoadout> builtIn() {
        List<UnitLoadout> l = new ArrayList<>();
        l.add(make("Rifleman", "rifle", 60, 60, 60, 1.0f, 2, 6));
        l.add(make("Machine Gunner", "mg", 55, 45, 70, 0.9f, 1, 4));
        l.add(make("Marksman", "sniper", 75, 88, 60, 1.0f, 0, 5));
        l.add(make("Assault", "smg", 65, 55, 70, 1.15f, 3, 5));
        l.add(make("Breacher", "shotgun", 60, 50, 75, 1.1f, 2, 5));
        l.add(make("AT Soldier", "rpg", 60, 60, 60, 0.95f, 0, 3));
        l.add(make("Officer", "pistol", 92, 70, 85, 1.0f, 1, 4));
        UnitLoadout militia = make("Militia", "rifle", 20, 30, 30, 1.0f, 1, 3);
        militia.useCover = false;
        militia.canBandage = false;
        l.add(militia);
        UnitLoadout spec = make("Special Forces", "rifle", 100, 85, 95, 1.1f, 3, 8);
        spec.maxHealth = 30;
        l.add(spec);
        return l;
    }

    private static UnitLoadout make(String name, String gunType, int smart, int acc, int courage, float speed, int grenades, int mags) {
        UnitLoadout u = new UnitLoadout();
        u.name = name;
        u.smartness = smart;
        u.accuracy = acc;
        u.courage = courage;
        u.speed = speed;
        u.grenades = grenades;
        u.spareMagazines = mags;
        u.mode = UnitEnums.Mode.ATTACK.ordinal();
        try {
            u.mainHand = ItemCatalog.defaultGun(gunType);
        } catch (Throwable ignored) {
        }
        if (gunType.equals("sniper")) u.viewRange = 160;
        return u;
    }

    public static List<UnitLoadout> saved() {
        List<UnitLoadout> out = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !Files.isDirectory(dir())) return out;
        try (Stream<Path> files = Files.list(dir())) {
            for (Path p : files.filter(f -> f.toString().endsWith(".dat")).sorted().toList()) {
                try {
                    CompoundTag t = NbtIo.readCompressed(p, NbtAccounter.unlimitedHeap());
                    out.add(UnitLoadout.fromTag(t, mc.level.registryAccess()));
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void save(UnitLoadout l) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        try {
            Files.createDirectories(dir());
            String file = l.name.replaceAll("[^A-Za-z0-9_\\- ]", "_").trim();
            if (file.isEmpty()) file = "unit";
            NbtIo.writeCompressed(l.toTag(mc.level.registryAccess()), dir().resolve(file + ".dat"));
        } catch (Exception e) {
            com.frontline.Frontline.LOG.warn("Could not save preset", e);
        }
    }
}
