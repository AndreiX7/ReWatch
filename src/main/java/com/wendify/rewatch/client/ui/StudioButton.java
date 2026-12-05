package com.wendify.rewatch.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * A flat button in ReWatch's studio style, with an optional pixel-art icon. Replaces Minecraft's stone buttons in the
 * editor so its many small controls read as one tool.
 */
public class StudioButton extends Button {
    public enum Style {
        /** A normal button with its own background. */
        NORMAL,
        /** An icon button inside a group box: no background until hovered or selected. */
        GROUP,
        /** The main action of a screen (Export). */
        ACCENT,
        /** A destructive action (Delete): normal background, red text. */
        DANGER,
        /** A section heading in the inspector: text only, left aligned. */
        HEADER,
        /** A foldable section's heading: a shaded band, brighter when hovered, text left aligned. */
        SECTION
    }

    private final Style style;
    @Nullable
    private String icon;
    private boolean selected;
    private boolean dropdown;

    public StudioButton(int x, int y, int w, int h, Component message, @Nullable String icon, Style style, OnPress onPress) {
        super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
        this.style = style;
        this.icon = icon;
    }

    public StudioButton selected(boolean selected) {
        this.selected = selected;
        return this;
    }

    public boolean isSelected() {
        return selected;
    }

    /** Shows a chevron at the right and puts the text on the left: the button opens a list. */
    public StudioButton dropdown() {
        this.dropdown = true;
        return this;
    }

    public void setIcon(@Nullable String icon) {
        this.icon = icon;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hot = active && isHovered();
        int bg;
        int fg;
        switch (style) {
            case ACCENT -> {
                bg = !active ? Theme.BUTTON : hot ? Theme.ACCENT_WARM_HOVER : Theme.ACCENT_WARM;
                fg = active ? Theme.ON_WARM : Theme.TEXT_FAINT;
            }
            case GROUP -> {
                bg = selected ? Theme.SELECTED : hot ? Theme.BUTTON_HOVER : 0;
                fg = !active ? Theme.TEXT_FAINT : selected ? Theme.SELECTED_TEXT : Theme.TEXT;
            }
            case HEADER -> {
                bg = hot ? Theme.HOVER : 0;
                fg = hot ? Theme.TEXT : Theme.TEXT_DIM;
            }
            case SECTION -> {
                bg = hot ? Theme.SECTION_HOVER : Theme.SECTION;
                fg = Theme.TEXT;
            }
            case DANGER -> {
                bg = hot ? 0xFF4A2A2E : Theme.BUTTON;
                fg = active ? Theme.DANGER : Theme.TEXT_FAINT;
            }
            default -> {
                bg = selected ? Theme.SELECTED : hot ? Theme.BUTTON_HOVER : Theme.BUTTON;
                fg = !active ? Theme.TEXT_FAINT : selected ? Theme.SELECTED_TEXT : Theme.TEXT;
            }
        }
        if (bg != 0) {
            Theme.rounded(g, x, y, w, h, bg);
        }
        Font font = Minecraft.getInstance().font;
        Component text = getMessage();
        boolean hasText = !text.getString().isEmpty();
        int iconSize = h >= 18 ? 16 : 12;
        if (style == Style.HEADER) {
            g.drawString(font, text, x + 2, y + (h - 8) / 2, fg, false);
            return;
        }
        if (style == Style.SECTION) {
            g.drawString(font, text, x + 4, y + (h - 8) / 2, fg, false);
            return;
        }
        if (icon != null && !hasText) {
            Icons.draw(g, icon, x + (w - iconSize) / 2, y + (h - iconSize) / 2, iconSize, fg);
            return;
        }
        int left = x + 3;
        if (icon != null) {
            Icons.draw(g, icon, x + 3, y + (h - iconSize) / 2, iconSize, fg);
            left += iconSize + 3;
        }
        if (dropdown) {
            int right = x + w - 14;
            Icons.draw(g, "chevron_down", right + 1, y + (h - 12) / 2, 12, Theme.TEXT_DIM);
            int textLeft = icon != null ? left : x + 6;
            g.enableScissor(textLeft, y, right, y + h);
            g.drawString(font, text, textLeft, (2 * y + h - 9) / 2 + 1, fg, false);
            g.disableScissor();
            return;
        }
        int right = x + w - 4;
        if (style == Style.ACCENT && font.width(text) <= right - left) {
            // Dark text on the orange: no shadow, which would smear it.
            int tx = left + (right - left - font.width(text)) / 2;
            g.drawString(font, text, tx, (2 * y + h - 9) / 2 + 1, fg | 0xFF000000, false);
            return;
        }
        // Minecraft's own label drawing: centred, and scrolling when it does not fit.
        AbstractWidget.renderScrollingString(g, font, text, left, y, right, y + h, fg | 0xFF000000);
    }
}
