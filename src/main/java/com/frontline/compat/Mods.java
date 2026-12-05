package com.frontline.compat;

import net.neoforged.fml.loading.LoadingModList;

/** Optional mod presence flags, resolved once at class load (safe during mixin plugin time too). */
public final class Mods {
    public static final boolean TACZ = loaded("tacz");
    public static final boolean POINTBLANK = loaded("pointblank");
    public static final boolean SUPERB_WARFARE = loaded("superbwarfare");
    public static final boolean CURIOS = loaded("curios");
    public static final boolean FRACTURE_POINT = loaded("fracturepoint");
    public static final boolean RAGDOLLIFIED = loaded("ragdollified");
    public static final boolean GECKOLIB = loaded("geckolib");
    public static final boolean PLAYER_ANIMATOR = loaded("playeranimator");
    /** Frontline Combat Pack (Superb Warfare addon), which adds its own hold-to-start engines. */
    public static final boolean FCP = loaded("fcp");

    private Mods() {}

    public static boolean loaded(String id) {
        LoadingModList list = LoadingModList.get();
        return list != null && list.getModFileById(id) != null;
    }
}
