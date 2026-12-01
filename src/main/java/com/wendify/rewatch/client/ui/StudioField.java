package com.wendify.rewatch.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * A text field in the studio style: a dark rounded box that lights up when focused. It is Minecraft's own text box
 * (so typing, selection and copy / paste behave as usual) without its border, placed inside a padded frame.
 */
public class StudioField extends EditBox {
    private static final int PAD_X = 4;

    private final int padY;
    private final int outerH;
    private boolean editable = true;

    public StudioField(Font font, int x, int y, int w, int h, Component name) {
        super(font, x + PAD_X, y + (h - 8) / 2, w - 2 * PAD_X, 8, name);
        this.padY = (h - 8) / 2;
        this.outerH = h;
        setBordered(false);
        setTextColor(Theme.TEXT);
        setTextColorUneditable(Theme.TEXT_DIM);
    }

    @Override
    public void setEditable(boolean editable) {
        super.setEditable(editable);
        this.editable = editable;
    }

    private int outerX() {
        return getX() - PAD_X;
    }

    private int outerY() {
        return getY() - padY;
    }

    private int outerW() {
        return getWidth() + 2 * PAD_X;
    }

    private boolean inFrame(double mx, double my) {
        return mx >= outerX() && mx < outerX() + outerW() && my >= outerY() && my < outerY() + outerH;
    }

    @Override
    public boolean isMouseOver(double mx, double my) {
        return visible && active && inFrame(mx, my);
    }

    @Override
    protected boolean clicked(double mx, double my) {
        return visible && active && inFrame(mx, my);
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (!isVisible()) {
            return;
        }
        int border = isFocused() ? Theme.ACCENT_DARK : isHovered() && editable ? Theme.BUTTON_HOVER : Theme.FIELD_BORDER;
        Theme.roundedBox(g, outerX(), outerY(), outerW(), outerH, Theme.FIELD, border);
        super.renderWidget(g, mouseX, mouseY, partialTick);
    }
}
