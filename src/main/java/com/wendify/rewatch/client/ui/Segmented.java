package com.wendify.rewatch.client.ui;

import java.util.List;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** A row of choices where exactly one is picked, all visible at once (frame rate, quality, blur samples). */
public class Segmented extends AbstractWidget {
    private final List<Component> options;
    private final IntConsumer onPick;
    private int selected;

    public Segmented(int x, int y, int w, int h, List<Component> options, int selected, IntConsumer onPick) {
        super(x, y, w, h, Component.empty());
        this.options = options;
        this.selected = selected;
        this.onPick = onPick;
    }

    private int segmentX(int i) {
        return getX() + 1 + (getWidth() - 2) * i / options.size();
    }

    private int segmentAt(double mx) {
        for (int i = 0; i < options.size(); i++) {
            if (mx >= segmentX(i) && mx < segmentX(i + 1)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public void onClick(double mx, double my) {
        int i = segmentAt(mx);
        if (i >= 0 && i != selected) {
            selected = i;
            onPick.accept(i);
        }
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        Font font = Minecraft.getInstance().font;
        Theme.rounded(g, x, y, w, h, Theme.GROUP);
        int hover = active && isHovered() ? segmentAt(mouseX) : -1;
        for (int i = 0; i < options.size(); i++) {
            int sx = segmentX(i), ex = segmentX(i + 1) - (i < options.size() - 1 ? 1 : 0);
            boolean on = i == selected;
            if (on) {
                Theme.rounded(g, sx, y + 1, ex - sx, h - 2, active ? Theme.SELECTED : Theme.BUTTON);
            } else if (i == hover) {
                Theme.rounded(g, sx, y + 1, ex - sx, h - 2, Theme.BUTTON_HOVER);
            }
            int color = !active ? Theme.TEXT_FAINT : on ? Theme.SELECTED_TEXT : Theme.TEXT_DIM;
            if (i == hover && !on) {
                color = Theme.TEXT;
            }
            Component label = options.get(i);
            int lw = font.width(label);
            g.drawString(font, label, sx + (ex - sx - lw + 1) / 2,(2 * y + h - 9) / 2 + 1, color, false);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, options.get(selected));
    }
}
