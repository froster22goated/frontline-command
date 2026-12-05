package com.frontline.client.gui;

import com.frontline.compat.Mods;
import com.frontline.entity.UnitEnums;
import com.frontline.entity.UnitLoadout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Consumer;

/**
 * Edit a unit before it is spawned (or edit selected units): gun + attachments, armor, Curios (Fracture Point
 * uniforms, balaclavas, backpacks...), and the AI / stat settings.
 */
public class LoadoutScreen extends FrontlineSubScreen {
    enum Tab { GEAR, CURIOS, AI }

    static Tab tab = Tab.GEAR;
    private final UnitLoadout l;
    private final Consumer<UnitLoadout> onDone;
    private EditBox name, skin;

    public LoadoutScreen(Screen parent, String title, UnitLoadout loadout, Consumer<UnitLoadout> onDone) {
        super(Component.literal(title), parent);
        this.l = loadout;
        this.onDone = onDone;
    }

    private int aiBottom;

    @Override
    protected void init() {
        name = new EditBox(font, 10, 20, 120, 16, Component.literal("name"));
        name.setMaxLength(40);
        name.setValue(l.name);
        name.setResponder(s -> l.name = s);
        addRenderableWidget(name);
        skin = new EditBox(font, 136, 20, 110, 16, Component.literal("skin"));
        skin.setMaxLength(120);
        skin.setValue(l.skin == null ? "steve" : l.skin);
        skin.setHint(Component.literal("steve / alex / player name"));
        skin.setResponder(s -> l.skin = s.isBlank() ? "steve" : s.trim());
        addRenderableWidget(skin);
        int tx = Math.max(252, width - 186);
        for (Tab t : Tab.values()) {
            String label = switch (t) {
                case GEAR -> "Gear";
                case CURIOS -> "Curios";
                case AI -> "AI & Stats";
            };
            var b = Widgets.button(tx, 19, 58, 18, (tab == t ? "> " : "") + label, () -> {
                tab = t;
                rebuildWidgets();
            });
            b.active = !(t == Tab.CURIOS && !Mods.CURIOS);
            addRenderableWidget(b);
            tx += 60;
        }
        switch (tab) {
            case GEAR -> gear();
            case CURIOS -> curios();
            case AI -> ai();
        }
        int by = height - 24;
        addRenderableWidget(Widgets.button(10, by, 90, 18, "Copy my gear", () -> {
            copyFromPlayer();
            rebuildWidgets();
        }));
        // naming and overwrite confirmation happen in the preset screen; picking a preset there loads it into this editor
        addRenderableWidget(Widgets.button(104, by, 90, 18, "Presets...", () ->
                minecraft.setScreen(new PresetScreen(this, "Saved units", () -> l, l::setFrom))));
        addRenderableWidget(Widgets.button(width - 70, by, 60, 18, "Done", this::onClose));
    }

    @Override
    public void onClose() {
        onDone.accept(l);
        super.onClose();
    }

    // ------------------------------------------------------------------ gear tab

    private void gear() {
        // compact enough for 1280x720 at GUI scale 3 (about 426x240 scaled pixels)
        int x = 10, y = 44, step = 22;
        int sy = height - 24 - 4 - 16 - 12;   // ammo row sits above the help line and the bottom buttons
        sy = Math.max(sy, y + 6 * step);
        addRenderableWidget(new Widgets.ItemButton(x, y, "Weapon", () -> l.mainHand,
                () -> pick("Weapon", ItemCatalog::guns, s -> l.mainHand = s), () -> l.mainHand = ItemStack.EMPTY));
        addRenderableWidget(new Widgets.ItemButton(x, y + step, "Off hand", () -> l.offHand,
                () -> pick("Off hand", ItemCatalog::all, s -> l.offHand = s), () -> l.offHand = ItemStack.EMPTY));
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        String[] names = {"Helmet", "Chest", "Legs", "Boots"};
        for (int i = 0; i < 4; i++) {
            EquipmentSlot s = slots[i];
            String n = names[i];
            addRenderableWidget(new Widgets.ItemButton(x, y + (2 + i) * step, n, () -> l.armor(s),
                    () -> pick(n, () -> ItemCatalog.armor(s), st -> l.setArmor(s, st)), () -> l.setArmor(s, ItemStack.EMPTY)));
        }
        // attachments (wrap into a second column when the gun has many slots)
        int ax = Math.max(150, width / 2 - 40);
        if (Mods.TACZ && ItemCatalog.Tacz.isGun(l.mainHand)) {
            int ay = y, col = ax;
            for (var type : ItemCatalog.Tacz.TYPES) {
                if (!com.tacz.guns.api.item.IGun.getIGunOrNull(l.mainHand).allowAttachmentType(l.mainHand, type)) continue;
                if (ay + 20 > sy - 2) {
                    ay = y;
                    col += 120;
                }
                String n = ItemCatalog.Tacz.typeName(type);
                addRenderableWidget(new Widgets.ItemButton(col, ay, n, () -> ItemCatalog.Tacz.attachment(l.mainHand, type),
                        () -> pick(n, () -> ItemCatalog.Tacz.attachments(l.mainHand, type), a -> ItemCatalog.Tacz.install(l.mainHand, a)),
                        () -> ItemCatalog.Tacz.remove(l.mainHand, type)));
                ay += step;
            }
        } else if (Mods.POINTBLANK && ItemCatalog.Vpb.isGun(l.mainHand)) {
            addRenderableWidget(Widgets.button(ax, y, 110, 18, "Add attachment", () ->
                    pick("Attachment", () -> ItemCatalog.Vpb.attachments(l.mainHand), a -> ItemCatalog.Vpb.install(l.mainHand, a))));
            addRenderableWidget(Widgets.button(ax + 114, y, 60, 18, "Clear", () -> ItemCatalog.Vpb.clear(l.mainHand)));
        }
        // ammo / grenades: one row of three
        int w = Math.min(150, (width - 20 - 8) / 3);
        addRenderableWidget(new Widgets.Slider(x, sy, w, 16, "Spare mags", 0, 30, 1, l.spareMagazines, Widgets::i, false, v -> l.spareMagazines = (int) v));
        addRenderableWidget(new Widgets.Slider(x + w + 4, sy, w, 16, "Grenades", 0, 10, 1, l.grenades, Widgets::i, false, v -> l.grenades = (int) v));
        addRenderableWidget(Widgets.dynamic(x + 2 * (w + 4), sy, w, 16, () -> "Inf. ammo: " + onOff(l.unlimitedAmmo), () -> l.unlimitedAmmo = !l.unlimitedAmmo));
    }

    private void pick(String what, java.util.function.Supplier<List<ItemStack>> src, Consumer<ItemStack> set) {
        minecraft.setScreen(new ItemPickerScreen(this, "Choose " + what, src, set));
    }

    // ------------------------------------------------------------------ curios tab

    private void curios() {
        List<String> slots = ItemCatalog.curioSlots();
        int colW = 170, x0 = 10, y0 = 46;
        int perCol = Math.max(1, (height - 80) / 22);
        for (int i = 0; i < slots.size(); i++) {
            String slot = slots.get(i);
            int x = x0 + (i / perCol) * colW, y = y0 + (i % perCol) * 22;
            if (x + colW > width) break;
            String label = Character.toUpperCase(slot.charAt(0)) + slot.substring(1);
            addRenderableWidget(new Widgets.ItemButton(x, y, label, () -> l.curios.getOrDefault(slot, ItemStack.EMPTY),
                    () -> pick(label, () -> ItemCatalog.curios(slot), s -> l.curios.put(slot, s)), () -> l.curios.remove(slot)));
        }
    }

    // ------------------------------------------------------------------ AI tab

    private void ai() {
        int w = Math.min(200, (width - 30) / 2), x1 = 10, x2 = x1 + w + 10, y = 44, h = 16, dy = 18;
        addRenderableWidget(new Widgets.Slider(x1, y, w, h, "Smartness", 0, 100, 1, l.smartness, Widgets::pct, false, v -> l.smartness = (int) v));
        addRenderableWidget(new Widgets.Slider(x2, y, w, h, "Accuracy", 0, 100, 1, l.accuracy, Widgets::pct, false, v -> l.accuracy = (int) v));
        y += dy;
        addRenderableWidget(new Widgets.Slider(x1, y, w, h, "Courage", 0, 100, 1, l.courage, Widgets::pct, false, v -> l.courage = (int) v));
        addRenderableWidget(new Widgets.Slider(x2, y, w, h, "Health", 4, 100, 1, l.maxHealth, Widgets::i, false, v -> l.maxHealth = (float) v));
        y += dy;
        addRenderableWidget(new Widgets.Slider(x1, y, w, h, "Speed", 0.5, 1.6, 0.05, l.speed, d -> String.format("x%.2f", d), false, v -> l.speed = (float) v));
        addRenderableWidget(new Widgets.Slider(x2, y, w, h, "View range", 16, 256, 4, l.viewRange, Widgets::i, false, v -> l.viewRange = (int) v));
        y += dy;
        addRenderableWidget(new Widgets.Slider(x1, y, w, h, "Hearing", 8, 192, 4, l.hearingRange, Widgets::i, false, v -> l.hearingRange = (int) v));
        addRenderableWidget(Widgets.dynamic(x2, y, w, h, () -> "Team: " + UnitEnums.Team.byId(l.team).name(),
                () -> l.team = Widgets.cycle(UnitEnums.Team.values(), UnitEnums.Team.byId(l.team), hasShiftDown()).ordinal()));
        y += dy;
        addRenderableWidget(Widgets.dynamic(x1, y, w, h, () -> "Mode: " + UnitEnums.Mode.byId(l.mode).label,
                () -> l.mode = Widgets.cycle(UnitEnums.Mode.values(), UnitEnums.Mode.byId(l.mode), hasShiftDown()).ordinal()));
        addRenderableWidget(Widgets.dynamic(x2, y, w, h, () -> "Fire: " + fd(UnitEnums.FireDiscipline.byId(l.fireDiscipline)),
                () -> l.fireDiscipline = Widgets.cycle(UnitEnums.FireDiscipline.values(), UnitEnums.FireDiscipline.byId(l.fireDiscipline), hasShiftDown()).ordinal()));
        y += dy;
        addRenderableWidget(Widgets.dynamic(x1, y, w, h, () -> "Use cover: " + onOff(l.useCover), () -> l.useCover = !l.useCover));
        addRenderableWidget(Widgets.dynamic(x2, y, w, h, () -> "Bandage self: " + onOff(l.canBandage), () -> l.canBandage = !l.canBandage));
        y += dy;
        addRenderableWidget(Widgets.dynamic(x1, y, w, h, () -> "Engage monsters: " + onOff(l.engageMonsters), () -> l.engageMonsters = !l.engageMonsters));
        addRenderableWidget(Widgets.dynamic(x2, y, w, h, () -> "Engage players: " + onOff(l.engagePlayers), () -> l.engagePlayers = !l.engagePlayers));
        aiBottom = y + h;
    }

    static String fd(UnitEnums.FireDiscipline f) {
        return switch (f) {
            case FIRE_AT_WILL -> "At will";
            case RETURN_FIRE -> "Return fire only";
            case HOLD_FIRE -> "Hold fire";
        };
    }

    static String onOff(boolean b) {
        return b ? "ON" : "OFF";
    }

    private void copyFromPlayer() {
        var p = minecraft.player;
        if (p == null) return;
        l.mainHand = p.getMainHandItem().copy();
        l.offHand = p.getOffhandItem().copy();
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            l.setArmor(s, p.getItemBySlot(s).copy());
        }
        if (Mods.CURIOS) {
            l.curios.clear();
            l.curios.putAll(com.frontline.compat.CuriosCompat.read(p));
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawString(font, title, 10, 7, 0xFFFFFFFF);
        if (tab == Tab.AI) {
            // wrapped help between the last row and the bottom buttons; hidden if there is no room
            String help = "Smartness: reaction time, spotting, cover, flanking, grenades, target choice. "
                    + "Courage: resistance to suppression and retreat when wounded. Shift-click a cycle button to go back.";
            var lines = font.split(net.minecraft.network.chat.Component.literal(help), width - 20);
            int y = Math.max(aiBottom + 4, height - 28 - lines.size() * 10);
            if (y + lines.size() * 10 <= height - 26) {
                for (var line : lines) {
                    g.drawString(font, line, 10, y, 0xFF9AA4AE);
                    y += 10;
                }
            }
        } else if (tab == Tab.GEAR) {
            g.drawString(font, "Left-click a slot to choose, right-click to clear.", 10, height - 36, 0xFF9AA4AE);
        } else if (tab == Tab.CURIOS && ItemCatalog.curioSlots().isEmpty()) {
            g.drawString(font, "No Curios slots registered for soldiers.", 10, 50, 0xFFE07070);
        }
    }
}
