package com.frontline.entity;

import com.frontline.Frontline;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Saved unit configurations ("presets"): config/frontline/presets/&lt;name&gt;.dat, one UnitLoadout each (gear,
 * curios, AI stats, team, skin). Shared by the commander screen (client) and the /frontline preset commands (server);
 * in single player both see the same folder.
 */
public final class PresetStore {
    private PresetStore() {}

    public static Path dir() {
        return FMLPaths.CONFIGDIR.get().resolve("frontline").resolve("presets");
    }

    /** File name for a preset name: letters, digits, space, - and _ are kept. */
    public static String fileName(String name) {
        String f = name == null ? "" : name.replaceAll("[^A-Za-z0-9_\\- ]", "_").trim();
        return f.isEmpty() ? "unit" : f;
    }

    public static List<UnitLoadout> load(HolderLookup.Provider provider) {
        List<UnitLoadout> out = new ArrayList<>();
        if (!Files.isDirectory(dir())) return out;
        try (Stream<Path> files = Files.list(dir())) {
            for (Path p : files.filter(f -> f.toString().endsWith(".dat")).sorted().toList()) {
                try {
                    CompoundTag t = NbtIo.readCompressed(p, NbtAccounter.unlimitedHeap());
                    UnitLoadout l = UnitLoadout.fromTag(t, provider);
                    if (l.name == null || l.name.isBlank()) l.name = p.getFileName().toString().replace(".dat", "");
                    out.add(l);
                } catch (Exception e) {
                    Frontline.LOG.warn("Could not read preset {}", p, e);
                }
            }
        } catch (Exception e) {
            Frontline.LOG.warn("Could not list presets", e);
        }
        return out;
    }

    public static List<String> names(HolderLookup.Provider provider) {
        return load(provider).stream().map(l -> l.name).toList();
    }

    /** Case-insensitive lookup by preset name (or file name). */
    public static Optional<UnitLoadout> find(String name, HolderLookup.Provider provider) {
        String want = name.trim().toLowerCase(Locale.ROOT);
        for (UnitLoadout l : load(provider)) {
            if (l.name.toLowerCase(Locale.ROOT).equals(want) || fileName(l.name).toLowerCase(Locale.ROOT).equals(want)) {
                return Optional.of(l);
            }
        }
        return Optional.empty();
    }

    public static boolean exists(String name) {
        return Files.exists(dir().resolve(fileName(name) + ".dat"));
    }

    /** Saves (or overwrites) the preset under {@code l.name}. Returns false on an IO error. */
    public static boolean save(UnitLoadout l, HolderLookup.Provider provider) {
        try {
            Files.createDirectories(dir());
            NbtIo.writeCompressed(l.toTag(provider), dir().resolve(fileName(l.name) + ".dat"));
            return true;
        } catch (Exception e) {
            Frontline.LOG.warn("Could not save preset '{}'", l.name, e);
            return false;
        }
    }

    public static boolean delete(String name) {
        try {
            return Files.deleteIfExists(dir().resolve(fileName(name) + ".dat"));
        } catch (Exception e) {
            Frontline.LOG.warn("Could not delete preset '{}'", name, e);
            return false;
        }
    }

    /** "Name", or "Name (2)", "Name (3)"... : the first name no saved preset uses yet. */
    public static String freeName(String name) {
        String base = name == null || name.isBlank() ? "Unit" : name.replaceAll(" \\(\\d+\\)$", "");
        if (!exists(base)) return base;
        for (int i = 2; i < 1000; i++) {
            String n = base + " (" + i + ")";
            if (!exists(n)) return n;
        }
        return base + " " + System.currentTimeMillis();
    }
}
