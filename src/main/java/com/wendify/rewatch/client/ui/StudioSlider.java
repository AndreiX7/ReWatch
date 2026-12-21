package com.wendify.rewatch.client.ui;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * A slider with its name on the left and its value on the right, filled up to the value. Drag it (or use the arrow
 * keys when focused); Shift drags finely; a double-click puts it back to its default. {@code onStart} runs once when a
 * change begins (to open an undo step), {@code onChange} on every move, {@code onEnd} when the mouse lets go.
 */
public class StudioSlider extends AbstractWidget {
    private final double min, max, step, defaultValue;
    private final DoubleFunction<String> format;
    private final DoubleConsumer onChange;
    @Nullable
    private Runnable onStart, onEnd;
    private double value;
    private boolean dragging;
    private long lastClick;
    private double grabX, grabValue;
    private int fill = Theme.ACCENT_DARK;

    public StudioSlider(int x, int y, int w, int h, Component label, double min, double max, double step, double value,
                        double defaultValue, DoubleFunction<String> format, DoubleConsumer onChange) {
        super(x, y, w, h, label);
        this.min = min;
        this.max = max;
        this.step = step;
        this.defaultValue = defaultValue;
        this.format = format;
        this.onChange = onChange;
        this.value = clamp(value);
    }

    public StudioSlider onStart(Runnable r) {
        this.onStart = r;
        return this;
    }

    public StudioSlider onEnd(Runnable r) {
        this.onEnd = r;
        return this;
    }

    public StudioSlider fill(int color) {
        this.fill = color;
        return this;
    }

    public double value() {
        return value;
    }

    private double clamp(double v) {
        v = Math.max(min, Math.min(max, v));
        if (step > 0) {
            v = min + Math.round((v - min) / step) * step;
        }
        return Math.max(min, Math.min(max, v));
    }

    private void set(double v) {
        v = clamp(v);
        if (v != value) {
            value = v;
            onChange.accept(v);
        }
    }

    private double fromMouse(double mx) {
        return min + (mx - getX() - 2) / Math.max(1, getWidth() - 4) * (max - min);
    }

    @Override
    public void onClick(double mx, double my) {
        long now = net.minecraft.Util.getMillis();
        boolean twice = now - lastClick < 300;
        lastClick = now;
        if (onStart != null) {
            onStart.run();
        }
        dragging = true;
        grabX = mx;
        grabValue = value;
        if (twice) {
            set(defaultValue);
        } else if (!net.minecraft.client.gui.screens.Screen.hasShiftDown()) {
            set(fromMouse(mx));
        }
    }

    @Override
    protected void onDrag(double mx, double my, double dx, double dy) {
        if (!dragging) {
            return;
        }
        if (net.minecraft.client.gui.screens.Screen.hasShiftDown()) {
            grabValue += dx / Math.max(1, getWidth() - 4) * (max - min) * 0.2;
            set(grabValue);
        } else {
            set(fromMouse(mx));
        }
    }

    @Override
    public void onRelease(double mx, double my) {
        if (dragging) {
            dragging = false;
            if (onEnd != null) {
                onEnd.run();
            }
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (!active || !isFocused()) {
            return false;
        }
        double d = step > 0 ? step : (max - min) / 100;
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT) {
            if (onStart != null) {
                onStart.run();
            }
            set(value + (key == GLFW.GLFW_KEY_LEFT ? -d : d));
            if (onEnd != null) {
                onEnd.run();
            }
            return true;
        }
        return false;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hot = active && (isHovered() || dragging);
        Theme.rounded(g, x, y, w, h, hot ? Theme.BUTTON_HOVER : Theme.BUTTON);
        double t = max > min ? (value - min) / (max - min) : 0;
        int fw = (int) Math.round((w - 4) * t);
        if (fw > 0) {
            g.fill(x + 2, y + 2, x + 2 + fw, y + h - 2, active ? fill : Theme.FIELD_BORDER);
        }
        int knob = x + 2 + fw;
        g.fill(Math.max(x + 1, knob - 1), y + 1, Math.min(x + w - 1, knob + 1), y + h - 1,
                hot ? 0xFFFFFFFF : Theme.TEXT_DIM);
        int ty = y + (h - 8) / 2;
        int color = active ? Theme.TEXT : Theme.TEXT_FAINT;
        String val = format.apply(value);
        int vw = font.width(val);
        String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(0, w - vw - 14));
        g.drawString(font, label, x + 5, ty, color, false);
        g.drawString(font, val, x + w - vw - 5, ty, color, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, getMessage().copy().append(": " + format.apply(value)));
    }
}
