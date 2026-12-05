package com.frontline.client.gui;

import com.frontline.entity.PresetStore;
import com.frontline.entity.UnitEnums;
import com.frontline.entity.UnitLoadout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Saved unit configurations. Pick one to spawn with (it is copied, so editing the unit afterwards never changes the
 * saved preset), save the unit being edited under a name, or delete a saved one. Built-in templates are listed
 * first and can't be deleted.
 */
public class PresetScreen extends FrontlineSubScreen {
    private static final int ROW = 22;
    private final Supplier<UnitLoadout> current;
    private final Consumer<UnitLoadout> onPick;
    private List<UnitLoadout> list;
    private int selected = -1;
    private int scroll;
    private int listX, listY, listW, rows;
    private EditBox nameBox;
    private Button saveButton, deleteButton, useButton;
    /** Name waiting for a second click to overwrite an existing saved preset. */
    private String confirmOverwrite;
    private String status = "";
    private long lastClickTime;
    private int lastClickIndex = -1;

    public PresetScreen(Screen parent, String title, Supplier<UnitLoadout> current, Consumer<UnitLoadout> onPick) {
        super(Component.literal(title), parent);
        this.current = current;
        this.onPick = onPick;
    }

    @Override
    protected void init() {
        list = Presets.all();
        listX = 10;
        listY = 46;
        listW = Math.min(300, width - 20);
        rows = Math.max(1, (height - listY - 34) / ROW);
        int by = height - 26;
        nameBox = new EditBox(font, 10, 22, Math.min(170, width - 200), 16, Component.literal("preset name"));
        nameBox.setMaxLength(40);
        nameBox.setHint(Component.literal("Preset name"));
        UnitLoadout cur = current.get();
        nameBox.setValue(cur == null ? "" : cur.name);
        nameBox.setResponder(s -> confirmOverwrite = null);
        addRenderableWidget(nameBox);
        saveButton = addRenderableWidget(Widgets.button(nameBox.getX() + nameBox.getWidth() + 4, 21, 110, 18, "Save current unit", this::saveCurrent));
        saveButton.active = cur != null;
        useButton = addRenderableWidget(Widgets.button(10, by, 120, 18, "Use for spawning", this::useSelected));
        deleteButton = addRenderableWidget(Widgets.button(134, by, 70, 18, "§cDelete", this::deleteSelected));
        addRenderableWidget(Widgets.button(width - 54, by, 44, 18, "Back", this::onClose));
        updateButtons();
    }

    private void updateButtons() {
        boolean has = selected >= 0 && selected < list.size();
        useButton.active = has;
        deleteButton.active = has && !Presets.isBuiltIn(list.get(selected).name) && PresetStore.exists(list.get(selected).name);
        saveButton.setMessage(Component.literal(confirmOverwrite != null ? "§eOverwrite?" : "Save current unit"));
    }

    private void saveCurrent() {
        UnitLoadout cur = current.get();
        if (cur == null || minecraft.level == null) return;
        String name = nameBox.getValue().trim();
        if (name.isEmpty()) name = cur.name;
        if (Presets.isBuiltIn(name)) {
            // keep the built-in templates intact: save edits of them under a new name
            name = PresetStore.freeName(name + " (custom)");
            nameBox.setValue(name);
        }
        if (PresetStore.exists(name) && !name.equals(confirmOverwrite)) {
            confirmOverwrite = name;
            status = "A preset called '" + name + "' exists. Click again to overwrite it, or type another name.";
            updateButtons();
            return;
        }
        UnitLoadout copy = cur.copy(minecraft.level.registryAccess());
        copy.name = name;
        confirmOverwrite = null;
        if (Presets.save(copy)) {
            status = "Saved '" + name + "'";
            com.frontline.client.CommanderClient.flash("Saved preset '" + name + "'");
            list = Presets.all();
            for (int i = 0; i < list.size(); i++) if (list.get(i).name.equals(name)) selected = i;
        } else status = "§cCould not save (see log)";
        updateButtons();
    }

    private void useSelected() {
        if (selected < 0 || selected >= list.size() || minecraft.level == null) return;
        onPick.accept(list.get(selected).copy(minecraft.level.registryAccess()));
        onClose();
    }

    private void deleteSelected() {
        if (selected < 0 || selected >= list.size()) return;
        String name = list.get(selected).name;
        if (Presets.isBuiltIn(name)) return;
        if (Presets.delete(name)) status = "Deleted '" + name + "'";
        list = Presets.all();
        selected = -1;
        updateButtons();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawString(font, title, 10, 8, 0xFFFFFFFF);
        g.drawString(font, "Click to select, double-click to use.", listX + listW + 10, listY, 0xFF9AA4AE);
        for (int i = 0; i < rows && scroll + i < list.size(); i++) {
            int idx = scroll + i;
            UnitLoadout l = list.get(idx);
            int y = listY + i * ROW;
            boolean over = mx >= listX && mx < listX + listW && my >= y && my < y + ROW - 2;
            int bg = idx == selected ? 0xFF3A5A7A : over ? 0xFF4A5868 : 0xFF232A31;
            g.fill(listX, y, listX + listW, y + ROW - 2, bg);
            if (!l.mainHand.isEmpty()) g.renderItem(l.mainHand, listX + 2, y + 1);
            String tag = Presets.isBuiltIn(l.name) ? " §7(built-in)" : "";
            g.drawString(font, font.plainSubstrByWidth(l.name, listW - 120) + tag, listX + 22, y + 2, 0xFFE6E6E6, false);
            String info = UnitEnums.Team.byId(l.team).name() + " · " + UnitEnums.Mode.byId(l.mode).label + " · smart " + l.smartness
                    + " · hp " + (int) l.maxHealth;
            g.drawString(font, font.plainSubstrByWidth(info, listW - 26), listX + 22, y + 11, 0xFF9AA4AE, false);
        }
        if (list.size() > rows) g.drawString(font, (scroll + 1) + "-" + Math.min(list.size(), scroll + rows) + " of " + list.size()
                + " (scroll)", listX, listY + rows * ROW, 0xFF9AA4AE);
        // details of the selected preset: its gear
        if (selected >= 0 && selected < list.size()) {
            UnitLoadout l = list.get(selected);
            int x = listX + listW + 10, y = listY + 14;
            if (x + 120 < width) {
                g.drawString(font, "Gear:", x, y, 0xFFFFFFFF);
                y += 12;
                int ix = x;
                for (ItemStack s : new ItemStack[]{l.mainHand, l.offHand, l.armor(EquipmentSlot.HEAD), l.armor(EquipmentSlot.CHEST),
                        l.armor(EquipmentSlot.LEGS), l.armor(EquipmentSlot.FEET)}) {
                    if (s.isEmpty()) continue;
                    g.renderItem(s, ix, y);
                    ix += 18;
                }
                for (ItemStack s : l.curios.values()) {
                    if (ix + 18 > width) break;
                    g.renderItem(s, ix, y);
                    ix += 18;
                }
            }
        }
        if (!status.isEmpty()) {
            var lines = font.split(Component.literal(status), Math.max(100, width - 230));
            int y = height - 26 - lines.size() * 10 - 2;
            for (var line : lines) {
                g.drawString(font, line, 214, y + 6, 0xFFE0C070);
                y += 10;
            }
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (button != 0 || mx < listX || mx >= listX + listW || my < listY) return false;
        int row = (int) ((my - listY) / ROW);
        int idx = scroll + row;
        if (row >= rows || idx >= list.size()) return false;
        long now = net.minecraft.Util.getMillis();
        boolean dbl = idx == lastClickIndex && now - lastClickTime < 350;
        lastClickIndex = idx;
        lastClickTime = now;
        selected = idx;
        nameBox.setValue(list.get(idx).name);
        confirmOverwrite = null;
        updateButtons();
        if (dbl) useSelected();
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        scroll = Math.max(0, Math.min(Math.max(0, list.size() - rows), scroll - (int) Math.signum(sy)));
        return true;
    }
}
