package com.wendify.rewatch.client.ui;

import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** An on / off switch with its label after it. */
public class Toggle extends AbstractWidget {
    private static final int SW = 18, SH = 10;

    private final Consumer<Boolean> onChange;
    private boolean on;

    public Toggle(int x, int y, Component label, boolean on, Consumer<Boolean> onChange) {
        super(x, y, SW + 5 + Minecraft.getInstance().font.width(label) + 2, 14, label);
        this.on = on;
        this.onChange = onChange;
    }

    public boolean isOn() {
        return on;
    }

    @Override
    public void onClick(double mx, double my) {
        on = !on;
        onChange.accept(on);
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int x = getX(), y = getY() + (getHeight() - SH) / 2;
        boolean hot = active && isHovered();
        int track = !active ? Theme.BUTTON : on ? (hot ? Theme.ACCENT_WARM_HOVER : Theme.ACCENT_WARM)
                : hot ? Theme.BUTTON_HOVER : Theme.FIELD_BORDER;
        Theme.rounded(g, x, y, SW, SH, track);
        int knob = active ? 0xFFFFFFFF : Theme.TEXT_FAINT;
        int kx = on ? x + SW - 8 : x + 2;
        Theme.rounded(g, kx, y + 2, 6, SH - 4, knob);
        int color = !active ? Theme.TEXT_FAINT : hot ? Theme.TEXT : Theme.TEXT_DIM;
        if (on && active) {
            color = Theme.TEXT;
        }
        g.drawString(font, getMessage(), x + SW + 5, (2 * getY() + getHeight() - 9) / 2 + 1, color, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, getMessage().copy().append(on ? ": on" : ": off"));
    }
}
