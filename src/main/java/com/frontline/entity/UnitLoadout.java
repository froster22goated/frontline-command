package com.frontline.entity;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Everything the commander can edit before a soldier spawns: equipment, curios and AI stats.
 * Serialised as NBT so it can travel in packets, be saved to client presets and stored on the entity.
 */
public class UnitLoadout {
    public String name = "Rifleman";
    public int team = 0;
    /** "steve", "alex" or a player name whose skin should be used. */
    public String skin = "steve";

    public float maxHealth = 20f;
    public float speed = 1.0f;          // multiplier on base walk speed
    public int smartness = 60;          // 0..100
    public int accuracy = 60;           // 0..100
    public int courage = 60;            // 0..100, resistance to suppression / retreat threshold
    public int viewRange = 96;          // blocks
    public int hearingRange = 64;       // blocks for gunshots, scaled by loudness
    public int mode = UnitEnums.Mode.ATTACK.ordinal();
    public int fireDiscipline = UnitEnums.FireDiscipline.FIRE_AT_WILL.ordinal();
    public boolean unlimitedAmmo = true;
    public int spareMagazines = 6;
    public int grenades = 2;
    public boolean engageMonsters = true;
    public boolean engagePlayers = true;
    public boolean useCover = true;
    public boolean canBandage = true;

    public ItemStack mainHand = ItemStack.EMPTY;
    public ItemStack offHand = ItemStack.EMPTY;
    public ItemStack head = ItemStack.EMPTY;
    public ItemStack chest = ItemStack.EMPTY;
    public ItemStack legs = ItemStack.EMPTY;
    public ItemStack feet = ItemStack.EMPTY;
    /** curios slot id -> stack (first index of that slot). */
    public final Map<String, ItemStack> curios = new LinkedHashMap<>();

    public UnitLoadout copy(HolderLookup.Provider provider) {
        return fromTag(toTag(provider), provider);
    }

    /** Makes this loadout the same as {@code o} (fields are shared, so pass a copy). */
    public void setFrom(UnitLoadout o) {
        name = o.name;
        team = o.team;
        skin = o.skin;
        maxHealth = o.maxHealth;
        speed = o.speed;
        smartness = o.smartness;
        accuracy = o.accuracy;
        courage = o.courage;
        viewRange = o.viewRange;
        hearingRange = o.hearingRange;
        mode = o.mode;
        fireDiscipline = o.fireDiscipline;
        unlimitedAmmo = o.unlimitedAmmo;
        spareMagazines = o.spareMagazines;
        grenades = o.grenades;
        engageMonsters = o.engageMonsters;
        engagePlayers = o.engagePlayers;
        useCover = o.useCover;
        canBandage = o.canBandage;
        mainHand = o.mainHand;
        offHand = o.offHand;
        head = o.head;
        chest = o.chest;
        legs = o.legs;
        feet = o.feet;
        curios.clear();
        curios.putAll(o.curios);
    }

    public ItemStack armor(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> head;
            case CHEST -> chest;
            case LEGS -> legs;
            case FEET -> feet;
            case MAINHAND -> mainHand;
            case OFFHAND -> offHand;
            default -> ItemStack.EMPTY;
        };
    }

    public void setArmor(EquipmentSlot slot, ItemStack stack) {
        switch (slot) {
            case HEAD -> head = stack;
            case CHEST -> chest = stack;
            case LEGS -> legs = stack;
            case FEET -> feet = stack;
            case MAINHAND -> mainHand = stack;
            case OFFHAND -> offHand = stack;
            default -> { }
        }
    }

    public CompoundTag toTag(HolderLookup.Provider provider) {
        CompoundTag t = new CompoundTag();
        t.putString("name", name);
        t.putInt("team", team);
        t.putString("skin", skin);
        t.putFloat("maxHealth", maxHealth);
        t.putFloat("speed", speed);
        t.putInt("smartness", smartness);
        t.putInt("accuracy", accuracy);
        t.putInt("courage", courage);
        t.putInt("viewRange", viewRange);
        t.putInt("hearingRange", hearingRange);
        t.putInt("mode", mode);
        t.putInt("fireDiscipline", fireDiscipline);
        t.putBoolean("unlimitedAmmo", unlimitedAmmo);
        t.putInt("spareMagazines", spareMagazines);
        t.putInt("grenades", grenades);
        t.putBoolean("engageMonsters", engageMonsters);
        t.putBoolean("engagePlayers", engagePlayers);
        t.putBoolean("useCover", useCover);
        t.putBoolean("canBandage", canBandage);
        putStack(t, "mainHand", mainHand, provider);
        putStack(t, "offHand", offHand, provider);
        putStack(t, "head", head, provider);
        putStack(t, "chest", chest, provider);
        putStack(t, "legs", legs, provider);
        putStack(t, "feet", feet, provider);
        ListTag list = new ListTag();
        curios.forEach((slot, stack) -> {
            if (stack.isEmpty()) return;
            CompoundTag c = new CompoundTag();
            c.putString("slot", slot);
            c.put("stack", stack.save(provider));
            list.add(c);
        });
        t.put("curios", list);
        return t;
    }

    public static UnitLoadout fromTag(CompoundTag t, HolderLookup.Provider provider) {
        UnitLoadout l = new UnitLoadout();
        if (t.contains("name")) l.name = t.getString("name");
        l.team = t.getInt("team");
        if (t.contains("skin")) l.skin = t.getString("skin");
        if (t.contains("maxHealth")) l.maxHealth = clamp(t.getFloat("maxHealth"), 1f, 1000f);
        if (t.contains("speed")) l.speed = clamp(t.getFloat("speed"), 0.2f, 3f);
        if (t.contains("smartness")) l.smartness = clampI(t.getInt("smartness"), 0, 100);
        if (t.contains("accuracy")) l.accuracy = clampI(t.getInt("accuracy"), 0, 100);
        if (t.contains("courage")) l.courage = clampI(t.getInt("courage"), 0, 100);
        if (t.contains("viewRange")) l.viewRange = clampI(t.getInt("viewRange"), 8, 384);
        if (t.contains("hearingRange")) l.hearingRange = clampI(t.getInt("hearingRange"), 0, 256);
        l.mode = t.getInt("mode");
        l.fireDiscipline = t.getInt("fireDiscipline");
        if (t.contains("unlimitedAmmo")) l.unlimitedAmmo = t.getBoolean("unlimitedAmmo");
        if (t.contains("spareMagazines")) l.spareMagazines = clampI(t.getInt("spareMagazines"), 0, 99);
        if (t.contains("grenades")) l.grenades = clampI(t.getInt("grenades"), 0, 20);
        if (t.contains("engageMonsters")) l.engageMonsters = t.getBoolean("engageMonsters");
        if (t.contains("engagePlayers")) l.engagePlayers = t.getBoolean("engagePlayers");
        if (t.contains("useCover")) l.useCover = t.getBoolean("useCover");
        if (t.contains("canBandage")) l.canBandage = t.getBoolean("canBandage");
        l.mainHand = getStack(t, "mainHand", provider);
        l.offHand = getStack(t, "offHand", provider);
        l.head = getStack(t, "head", provider);
        l.chest = getStack(t, "chest", provider);
        l.legs = getStack(t, "legs", provider);
        l.feet = getStack(t, "feet", provider);
        ListTag list = t.getList("curios", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            ItemStack s = ItemStack.parseOptional(provider, c.getCompound("stack"));
            if (!s.isEmpty()) l.curios.put(c.getString("slot"), s);
        }
        return l;
    }

    private static void putStack(CompoundTag t, String key, ItemStack stack, HolderLookup.Provider provider) {
        if (!stack.isEmpty()) t.put(key, stack.save(provider));
    }

    private static ItemStack getStack(CompoundTag t, String key, HolderLookup.Provider provider) {
        return t.contains(key) ? ItemStack.parseOptional(provider, t.getCompound(key)) : ItemStack.EMPTY;
    }

    private static float clamp(float v, float lo, float hi) {
        return Float.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo;
    }

    private static int clampI(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
