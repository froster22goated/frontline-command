package com.frontline.client.gui;

import com.frontline.compat.Mods;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.AxeItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Lists of items for the loadout pickers (guns, armor per slot, curios per slot, gun attachments). */
public final class ItemCatalog {
    private static final Map<String, List<ItemStack>> CURIOS = new HashMap<>();

    private ItemCatalog() {}

    static HolderLookup.Provider provider() {
        return Minecraft.getInstance().level.registryAccess();
    }

    public static List<ItemStack> guns() {
        List<ItemStack> out = new ArrayList<>();
        if (Mods.TACZ) out.addAll(Tacz.guns());
        if (Mods.POINTBLANK) {
            for (Item i : BuiltInRegistries.ITEM) if (i instanceof com.vicmatskiv.pointblank.item.GunItem) out.add(new ItemStack(i));
        }
        out.add(new ItemStack(Items.BOW));
        out.add(new ItemStack(Items.CROSSBOW));
        for (Item i : BuiltInRegistries.ITEM) {
            if (i instanceof SwordItem || i instanceof AxeItem || (i instanceof BowItem && i != Items.BOW) || (i instanceof CrossbowItem && i != Items.CROSSBOW)) {
                out.add(new ItemStack(i));
            }
        }
        return out;
    }

    /** First gun of a TACZ type ("rifle", "mg", "sniper", "smg", "shotgun", "pistol", "rpg"), or a VPB gun, or a crossbow. */
    public static ItemStack defaultGun(String type) {
        if (Mods.TACZ) {
            ItemStack s = Tacz.firstOfType(type);
            if (!s.isEmpty()) return s;
        }
        if (Mods.POINTBLANK) {
            for (Item i : BuiltInRegistries.ITEM) {
                if (i instanceof com.vicmatskiv.pointblank.item.GunItem) {
                    String path = BuiltInRegistries.ITEM.getKey(i).getPath();
                    if (matchesVpb(type, path)) return new ItemStack(i);
                }
            }
            for (Item i : BuiltInRegistries.ITEM) if (i instanceof com.vicmatskiv.pointblank.item.GunItem) return new ItemStack(i);
        }
        return new ItemStack(type.equals("pistol") ? Items.IRON_SWORD : Items.CROSSBOW);
    }

    private static boolean matchesVpb(String type, String path) {
        return switch (type) {
            case "rifle" -> path.contains("m4") || path.contains("ak") || path.contains("rifle") || path.contains("hk416");
            case "mg" -> path.contains("m249") || path.contains("mg") || path.contains("lmg");
            case "sniper" -> path.contains("sniper") || path.contains("awp") || path.contains("m110") || path.contains("l96");
            case "smg" -> path.contains("mp5") || path.contains("mp7") || path.contains("uzi") || path.contains("smg");
            case "shotgun" -> path.contains("m870") || path.contains("shotgun") || path.contains("spas");
            case "pistol" -> path.contains("glock") || path.contains("m9") || path.contains("pistol") || path.contains("deagle");
            case "rpg" -> path.contains("rpg") || path.contains("at4") || path.contains("javelin");
            default -> false;
        };
    }

    public static List<ItemStack> armor(EquipmentSlot slot) {
        List<ItemStack> out = new ArrayList<>();
        for (Item i : BuiltInRegistries.ITEM) {
            if (i instanceof ArmorItem a && a.getEquipmentSlot() == slot) {
                if (Mods.FRACTURE_POINT && Fp.curioOnly(i)) continue;
                out.add(new ItemStack(i));
            }
        }
        if (slot == EquipmentSlot.HEAD) {
            out.add(new ItemStack(Items.CARVED_PUMPKIN));
            out.add(new ItemStack(Items.PLAYER_HEAD));
        }
        return out;
    }

    public static List<ItemStack> curios(String slot) {
        if (!Mods.CURIOS) return List.of();
        return CURIOS.computeIfAbsent(slot, s -> {
            List<ItemStack> out = new ArrayList<>();
            for (Item i : BuiltInRegistries.ITEM) {
                ItemStack st = new ItemStack(i);
                try {
                    if (top.theillusivec4.curios.api.CuriosApi.getItemStackSlots(st, true).containsKey(s)) out.add(st);
                } catch (Throwable ignored) {
                }
            }
            return out;
        });
    }

    public static List<String> curioSlots() {
        if (!Mods.CURIOS) return List.of();
        List<String> out = new ArrayList<>();
        try {
            out.addAll(top.theillusivec4.curios.api.CuriosApi.getEntitySlots(com.frontline.registry.ModEntities.SOLDIER.get(), true).keySet());
        } catch (Throwable ignored) {
        }
        if (out.isEmpty()) {
            try {
                out.addAll(top.theillusivec4.curios.api.CuriosApi.getPlayerSlots(true).keySet());
            } catch (Throwable ignored) {
            }
        }
        out.sort(String::compareTo);
        return out;
    }

    public static List<ItemStack> all() {
        List<ItemStack> out = new ArrayList<>();
        for (Item i : BuiltInRegistries.ITEM) if (i != Items.AIR) out.add(new ItemStack(i));
        return out;
    }

    public static boolean matches(ItemStack s, String q) {
        if (q.isEmpty()) return true;
        String l = q.toLowerCase(Locale.ROOT);
        return s.getHoverName().getString().toLowerCase(Locale.ROOT).contains(l)
                || BuiltInRegistries.ITEM.getKey(s.getItem()).toString().contains(l);
    }

    // ------------------------------------------------------------------ TACZ

    static final class Tacz {
        static List<ItemStack> guns() {
            List<ItemStack> out = new ArrayList<>();
            for (var e : com.tacz.guns.api.TimelessAPI.getAllClientGunIndex()) {
                ItemStack s = gun(e.getKey());
                if (!s.isEmpty()) out.add(s);
            }
            return out;
        }

        static ItemStack gun(net.minecraft.resources.ResourceLocation id) {
            try {
                int ammo = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(id).map(i -> i.getGunData().getAmmoAmount()).orElse(0);
                var b = com.tacz.guns.api.item.builder.GunItemBuilder.create().setId(id).setAmmoCount(ammo).setAmmoInBarrel(true);
                return b.build(provider());
            } catch (Throwable t) {
                return ItemStack.EMPTY;
            }
        }

        static ItemStack firstOfType(String type) {
            for (var e : com.tacz.guns.api.TimelessAPI.getAllClientGunIndex()) {
                String t = e.getValue().getType().toLowerCase(Locale.ROOT);
                if (t.contains(type)) return gun(e.getKey());
            }
            return ItemStack.EMPTY;
        }

        static boolean isGun(ItemStack s) {
            return com.tacz.guns.api.item.IGun.getIGunOrNull(s) != null;
        }

        static final com.tacz.guns.api.item.attachment.AttachmentType[] TYPES = {
                com.tacz.guns.api.item.attachment.AttachmentType.SCOPE, com.tacz.guns.api.item.attachment.AttachmentType.MUZZLE,
                com.tacz.guns.api.item.attachment.AttachmentType.GRIP, com.tacz.guns.api.item.attachment.AttachmentType.STOCK,
                com.tacz.guns.api.item.attachment.AttachmentType.LASER, com.tacz.guns.api.item.attachment.AttachmentType.EXTENDED_MAG};

        static List<ItemStack> attachments(ItemStack gun, com.tacz.guns.api.item.attachment.AttachmentType type) {
            List<ItemStack> out = new ArrayList<>();
            var ig = com.tacz.guns.api.item.IGun.getIGunOrNull(gun);
            if (ig == null) return out;
            for (var e : com.tacz.guns.api.TimelessAPI.getAllClientAttachmentIndex()) {
                ItemStack a = com.tacz.guns.api.item.builder.AttachmentItemBuilder.create().setId(e.getKey()).build();
                var ia = com.tacz.guns.api.item.IAttachment.getIAttachmentOrNull(a);
                if (ia == null || ia.getType(a) != type) continue;
                try {
                    if (ig.allowAttachment(gun, a)) out.add(a);
                } catch (Throwable ignored) {
                }
            }
            return out;
        }

        static ItemStack attachment(ItemStack gun, com.tacz.guns.api.item.attachment.AttachmentType type) {
            var ig = com.tacz.guns.api.item.IGun.getIGunOrNull(gun);
            return ig == null ? ItemStack.EMPTY : ig.getAttachment(provider(), gun, type);
        }

        static void install(ItemStack gun, ItemStack att) {
            var ig = com.tacz.guns.api.item.IGun.getIGunOrNull(gun);
            if (ig != null) ig.installAttachment(provider(), gun, att.copy());
        }

        static void remove(ItemStack gun, com.tacz.guns.api.item.attachment.AttachmentType type) {
            var ig = com.tacz.guns.api.item.IGun.getIGunOrNull(gun);
            if (ig != null) ig.unloadAttachment(provider(), gun, type);
        }

        static String typeName(com.tacz.guns.api.item.attachment.AttachmentType t) {
            return switch (t) {
                case SCOPE -> "Optic";
                case MUZZLE -> "Muzzle";
                case GRIP -> "Grip";
                case STOCK -> "Stock";
                case LASER -> "Laser/Light";
                case EXTENDED_MAG -> "Magazine";
                default -> t.name();
            };
        }
    }

    // ------------------------------------------------------------------ Point Blank

    static final class Vpb {
        static boolean isGun(ItemStack s) {
            return s.getItem() instanceof com.vicmatskiv.pointblank.item.GunItem;
        }

        static List<ItemStack> attachments(ItemStack gun) {
            List<ItemStack> out = new ArrayList<>();
            if (!(gun.getItem() instanceof com.vicmatskiv.pointblank.item.GunItem g)) return out;
            for (Object a : g.getCompatibleAttachments()) {
                if (a instanceof net.minecraft.world.level.ItemLike il) out.add(new ItemStack(il));
            }
            return out;
        }

        static List<ItemStack> installed(ItemStack gun) {
            try {
                return new ArrayList<>(com.vicmatskiv.pointblank.attachment.Attachments.getAttachments(gun));
            } catch (Throwable t) {
                return List.of();
            }
        }

        static void install(ItemStack gun, ItemStack att) {
            com.vicmatskiv.pointblank.attachment.Attachments.addAttachment(gun, att.copy(), true);
        }

        static void clear(ItemStack gun) {
            com.vicmatskiv.pointblank.attachment.Attachments.removeAllAttachments(gun);
        }
    }

    static final class Fp {
        static boolean curioOnly(Item i) {
            return i instanceof com.raiiiden.warborn.common.item.WBArmorItem w && (w.isUniform() || w.isShoulderpads());
        }
    }
}
