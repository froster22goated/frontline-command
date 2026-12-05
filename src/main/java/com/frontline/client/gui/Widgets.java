package com.frontline.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** Small widgets shared by the commander and loadout screens. */
public final class Widgets {
    private Widgets() {}

    /** Integer / decimal slider with a label. */
    public static class Slider extends AbstractSliderButton {
        private final String label;
        private final double min, max, step;
        private final DoubleConsumer onChange;
        private final Function<Double, String> fmt;
        private final boolean applyOnRelease;
        private double lastApplied;

        public Slider(int x, int y, int w, int h, String label, double min, double max, double step, double value,
                      Function<Double, String> fmt, boolean applyOnRelease, DoubleConsumer onChange) {
            super(x, y, w, h, Component.empty(), (Mth.clamp(value, min, max) - min) / (max - min));
            this.label = label;
            this.min = min;
            this.max = max;
            this.step = step;
            this.onChange = onChange;
            this.fmt = fmt;
            this.applyOnRelease = applyOnRelease;
            this.lastApplied = value();
            updateMessage();
        }

        public double value() {
            double v = min + (max - min) * this.value;
            return step > 0 ? Math.round(v / step) * step : v;
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(label + ": " + fmt.apply(value())));
        }

        @Override
        protected void applyValue() {
            if (!applyOnRelease) onChange.accept(value());
        }

        @Override
        public void onRelease(double mouseX, double mouseY) {
            super.onRelease(mouseX, mouseY);
            if (applyOnRelease && value() != lastApplied) {
                lastApplied = value();
                onChange.accept(value());
            }
        }
    }

    public static String i(double d) {
        return String.valueOf((int) Math.round(d));
    }

    public static String f1(double d) {
        return String.format("%.1f", d);
    }

    public static String pct(double d) {
        return (int) Math.round(d) + "%";
    }

    /** A button whose label is recomputed after every press. */
    public static Button dynamic(int x, int y, int w, int h, Supplier<String> label, Runnable onPress) {
        Button[] ref = new Button[1];
        ref[0] = Button.builder(Component.literal(label.get()), b -> {
            onPress.run();
            b.setMessage(Component.literal(label.get()));
        }).bounds(x, y, w, h).build();
        return ref[0];
    }

    public static Button button(int x, int y, int w, int h, String label, Runnable onPress) {
        return Button.builder(Component.literal(label), b -> onPress.run()).bounds(x, y, w, h).build();
    }

    /** Equipment slot: shows the item; left-click picks, right-click clears. */
    public static class ItemButton extends Button {
        private final Supplier<ItemStack> stack;
        private final String slotName;
        private final Runnable onClear;

        public ItemButton(int x, int y, String slotName, Supplier<ItemStack> stack, Runnable onPick, Runnable onClear) {
            super(x, y, 20, 20, Component.empty(), b -> onPick.run(), DEFAULT_NARRATION);
            this.stack = stack;
            this.slotName = slotName;
            this.onClear = onClear;
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            if (button == 1 && active && visible && isMouseOver(mx, my)) {
                onClear.run();
                return true;
            }
            return super.mouseClicked(mx, my, button);
        }

        @Override
        protected boolean isValidClickButton(int button) {
            return button == 0;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int border = isHoveredOrFocused() ? 0xFFFFFFFF : 0xFF5A6470;
            g.fill(getX(), getY(), getX() + width, getY() + height, border);
            g.fill(getX() + 1, getY() + 1, getX() + width - 1, getY() + height - 1, 0xFF1E242B);
            ItemStack s = stack.get();
            if (!s.isEmpty()) {
                g.renderItem(s, getX() + 2, getY() + 2);
                g.renderItemDecorations(Minecraft.getInstance().font, s, getX() + 2, getY() + 2);
            }
            var font = Minecraft.getInstance().font;
            String text = slotName;
            if (!s.isEmpty()) text += ": " + s.getHoverName().getString();
            g.drawString(font, font.plainSubstrByWidth(text, 120), getX() + 23, getY() + 6, s.isEmpty() ? 0xFF8A949E : 0xFFE6E6E6, false);
            if (isHovered() && !s.isEmpty()) {
                g.renderTooltip(font, s, mouseX, mouseY);
            }
        }
    }

    public static <T> T cycle(T[] values, T cur, boolean back) {
        int i = 0;
        for (int k = 0; k < values.length; k++) if (values[k] == cur) i = k;
        return values[Math.floorMod(i + (back ? -1 : 1), values.length)];
    }

    @SuppressWarnings("unused")
    private static void unused(Consumer<?> c) {}
}
