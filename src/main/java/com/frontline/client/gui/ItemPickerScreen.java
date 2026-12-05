package com.frontline.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Grid of items with a search box. Left-click picks. "All items" widens the list to the whole registry. */
public class ItemPickerScreen extends FrontlineSubScreen {
    private static final int CELL = 20;
    private final Supplier<List<ItemStack>> source;
    private final Consumer<ItemStack> onPick;
    private List<ItemStack> base;
    private List<ItemStack> shown = new ArrayList<>();
    private EditBox search;
    private boolean showAll;
    private int scroll;
    private int gridX, gridY, cols, rows;

    public ItemPickerScreen(Screen parent, String title, Supplier<List<ItemStack>> source, Consumer<ItemStack> onPick) {
        super(Component.literal(title), parent);
        this.source = source;
        this.onPick = onPick;
    }

    @Override
    protected void init() {
        if (base == null) base = showAll ? ItemCatalog.all() : source.get();
        search = new EditBox(font, 10, 22, Math.min(220, width - 140), 16, Component.literal("search"));
        search.setHint(Component.literal("Search..."));
        search.setResponder(s -> refilter());
        addRenderableWidget(search);
        setInitialFocus(search);
        addRenderableWidget(Widgets.dynamic(width - 125, 21, 70, 18, () -> showAll ? "All items" : "Suggested", () -> {
            showAll = !showAll;
            base = showAll ? ItemCatalog.all() : source.get();
            refilter();
        }));
        addRenderableWidget(Widgets.button(width - 52, 21, 44, 18, "Back", this::onClose));
        gridX = 10;
        gridY = 46;
        cols = Math.max(1, (width - 20) / CELL);
        rows = Math.max(1, (height - gridY - 10) / CELL);
        refilter();
    }

    private void refilter() {
        String q = search == null ? "" : search.getValue().trim();
        shown = base.stream().filter(s -> ItemCatalog.matches(s, q)).toList();
        scroll = 0;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawString(font, title, 10, 8, 0xFFFFFFFF);
        g.drawString(font, shown.size() + " items" + (base.isEmpty() ? "  (nothing suggested, try 'All items')" : ""), 240, 8, 0xFF9AA4AE);
        ItemStack hovered = ItemStack.EMPTY;
        int start = scroll * cols;
        for (int i = 0; i < cols * rows && start + i < shown.size(); i++) {
            int x = gridX + (i % cols) * CELL, y = gridY + (i / cols) * CELL;
            boolean over = mx >= x && mx < x + CELL && my >= y && my < y + CELL;
            g.fill(x, y, x + CELL - 1, y + CELL - 1, over ? 0xFF4A5868 : 0xFF232A31);
            ItemStack s = shown.get(start + i);
            g.renderItem(s, x + 2, y + 2);
            if (over) hovered = s;
        }
        if (!hovered.isEmpty()) g.renderTooltip(font, hovered, mx, my);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (button != 0) return false;
        int cx = (int) ((mx - gridX) / CELL), cy = (int) ((my - gridY) / CELL);
        if (mx < gridX || my < gridY || cx >= cols || cy >= rows) return false;
        int idx = scroll * cols + cy * cols + cx;
        if (idx >= 0 && idx < shown.size()) {
            onPick.accept(shown.get(idx).copy());
            onClose();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int maxScroll = Math.max(0, (shown.size() + cols - 1) / cols - rows);
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(sy)));
        return true;
    }
}
