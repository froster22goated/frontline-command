package com.frontline.client;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.SkullBlockEntity;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Soldier skins. Accepted values: "steve", "alex", any of the other default skins (ari, efe, kai, makena, noor,
 * sunny, zuri; add "_slim" for the slim arms), a Minecraft player name (downloaded like a player head), or a
 * resource location to a 64x64 skin png from a resource pack ("mypack:textures/skins/medic.png").
 */
public final class Skins {
    public record Skin(ResourceLocation texture, boolean slim) {}

    private static final Set<String> DEFAULTS = Set.of("steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");
    private static final Skin STEVE = new Skin(ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png"), false);
    private static final Map<String, Skin> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> LOADING = new ConcurrentHashMap<>();

    private Skins() {}

    public static Skin get(String raw) {
        if (raw == null || raw.isBlank()) return STEVE;
        String key = raw.trim();
        Skin cached = CACHE.get(key);
        if (cached != null) return cached;
        String lower = key.toLowerCase(Locale.ROOT);
        boolean slimSuffix = lower.endsWith("_slim");
        String base = slimSuffix ? lower.substring(0, lower.length() - 5) : lower;
        if (DEFAULTS.contains(base)) {
            boolean slim = slimSuffix || base.equals("alex");
            boolean wideSuffix = lower.endsWith("_wide");
            Skin s = new Skin(ResourceLocation.withDefaultNamespace("textures/entity/player/" + (slim && !wideSuffix ? "slim/" : "wide/") + base + ".png"), slim);
            CACHE.put(key, s);
            return s;
        }
        if (key.contains(":") && key.endsWith(".png")) {
            ResourceLocation rl = ResourceLocation.tryParse(key);
            Skin s = rl == null ? STEVE : new Skin(rl, key.contains("slim"));
            CACHE.put(key, s);
            return s;
        }
        if (key.matches("[A-Za-z0-9_]{2,16}") && LOADING.putIfAbsent(key, true) == null) {
            SkullBlockEntity.fetchGameProfile(key).thenCompose(opt -> {
                Optional<GameProfile> p = opt;
                return p.map(gp -> Minecraft.getInstance().getSkinManager().getOrLoad(gp))
                        .orElseGet(() -> java.util.concurrent.CompletableFuture.completedFuture(null));
            }).thenAccept(skin -> {
                if (skin != null) CACHE.put(key, new Skin(skin.texture(), skin.model() == PlayerSkin.Model.SLIM));
                else CACHE.put(key, STEVE);
            }).exceptionally(t -> {
                CACHE.put(key, STEVE);
                return null;
            });
        }
        return STEVE;
    }
}
