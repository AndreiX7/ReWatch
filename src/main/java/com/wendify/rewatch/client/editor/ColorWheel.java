package com.wendify.rewatch.client.editor;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.timeline.Grade;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/**
 * A colour wheel for the grade: drag the puck towards a colour to tint that range (shadows, midtones or highlights);
 * further out is stronger. Shift drags finely, a double click puts the puck back in the middle.
 */
final class ColorWheel extends AbstractWidget {
    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "dynamic/color_wheel");
    private static final int TEX = 96;
    private static boolean made;

    private final Supplier<Grade.Wheel> get;
    private final Consumer<Grade.Wheel> set;
    private final Runnable begin;
    private Runnable end = () -> {
    };
    private long lastClick;
    private double grabX, grabY, startX, startY;

    /**
     * @param begin called once when a drag starts (for undo)
     * @param set   called with the new wheel while dragging
     */
    ColorWheel(int x, int y, int size, Component name, Supplier<Grade.Wheel> get, Runnable begin, Consumer<Grade.Wheel> set) {
        super(x, y, size, size, name);
        this.get = get;
        this.begin = begin;
        this.set = set;
    }

    /** Called when the mouse lets go of the wheel. */
    ColorWheel onEnd(Runnable end) {
        this.end = end;
        return this;
    }

    @Override
    public void onRelease(double mx, double my) {
        end.run();
    }

    private static void make() {
        if (made) {
            return;
        }
        made = true;
        NativeImage image = new NativeImage(TEX, TEX, false);
        double c = (TEX - 1) / 2.0;
        for (int y = 0; y < TEX; y++) {
            for (int x = 0; x < TEX; x++) {
                double dx = (x - c) / c, dy = (c - y) / c;
                double r = Math.sqrt(dx * dx + dy * dy);
                if (r > 1.0) {
                    image.setPixelRGBA(x, y, 0);
                    continue;
                }
                double a = Math.atan2(dy, dx);
                int[] rgb = new int[3];
                for (int i = 0; i < 3; i++) {
                    // The same hue directions as Grade.Wheel.rgb(): red at 0 degrees, green at 120, blue at 240.
                    double v = 0.42 + 0.42 * Math.cos(a - Math.toRadians(120 * i)) * Math.min(1, r * 1.1);
                    rgb[i] = Mth.clamp((int) Math.round(v * 255), 0, 255);
                }
                // Soften the rim so the disc looks round at small sizes.
                double edge = Mth.clamp((1.0 - r) * c, 0, 1);
                int alpha = (int) Math.round(edge * 255);
                image.setPixelRGBA(x, y, alpha << 24 | rgb[2] << 16 | rgb[1] << 8 | rgb[0]);
            }
        }
        DynamicTexture texture = new DynamicTexture(image);
        texture.setFilter(true, false);
        Minecraft.getInstance().getTextureManager().register(TEXTURE, texture);
    }

    private double radius() {
        return width / 2.0 - 1;
    }

    private double cx() {
        return getX() + width / 2.0;
    }

    private double cy() {
        return getY() + height / 2.0;
    }

    @Override
    public boolean isMouseOver(double mx, double my) {
        double dx = mx - cx(), dy = my - cy();
        return active && visible && dx * dx + dy * dy <= (radius() + 2) * (radius() + 2);
    }

    @Override
    protected boolean clicked(double mx, double my) {
        return isMouseOver(mx, my);
    }

    @Override
    public void onClick(double mx, double my) {
        long now = Util.getMillis();
        Grade.Wheel w = get.get();
        begin.run();
        if (now - lastClick < 300) {
            lastClick = 0;
            set.accept(new Grade.Wheel(0, 0, w.level()));
            end.run();
            return;
        }
        lastClick = now;
        grabX = mx;
        grabY = my;
        startX = w.x();
        startY = w.y();
        if (!Screen.hasShiftDown()) {
            // A plain click puts the puck where the mouse is.
            moveTo(mx, my);
            startX = get.get().x();
            startY = get.get().y();
        }
    }

    @Override
    protected void onDrag(double mx, double my, double dx, double dy) {
        double scale = Screen.hasShiftDown() ? 0.2 : 1;
        double r = radius();
        Grade.Wheel w = get.get();
        set.accept(new Grade.Wheel(startX + (mx - grabX) / r * scale, startY - (my - grabY) / r * scale, w.level()));
    }

    private void moveTo(double mx, double my) {
        double r = radius();
        set.accept(new Grade.Wheel((mx - cx()) / r, (cy() - my) / r, get.get().level()));
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        make();
        int size = width;
        RenderSystem.enableBlend();
        g.blit(TEXTURE, getX(), getY(), size, size, 0, 0, TEX, TEX, TEX, TEX);
        RenderSystem.disableBlend();
        int mx = (int) Math.round(cx()), my = (int) Math.round(cy());
        // Cross hair in the middle.
        g.fill(mx - 3, my, mx + 4, my + 1, 0x60FFFFFF);
        g.fill(mx, my - 3, mx + 1, my + 4, 0x60FFFFFF);
        Grade.Wheel w = get.get();
        int px = (int) Math.round(cx() + w.x() * radius());
        int py = (int) Math.round(cy() - w.y() * radius());
        boolean hot = isHovered() || isFocused();
        g.fill(px - 3, py - 3, px + 4, py + 4, 0xFF000000);
        g.fill(px - 2, py - 2, px + 3, py + 3, hot ? Theme.TEXT : 0xFFD8DCE2);
        g.fill(px - 1, py - 1, px + 2, py + 2, 0xFF000000);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        defaultButtonNarrationText(out);
    }

    @Override
    public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) {
        // Silent: this is dragged, not pressed.
    }
}
