package com.wendify.rewatch.client.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.wendify.rewatch.ReWatch;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** ReWatch's 16 x 16 pixel-art icons (textures/gui/sprites/icon), drawn tinted. */
public final class Icons {
    public static final int SIZE = 16;

    private Icons() {
    }

    public static ResourceLocation sprite(String name) {
        return ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "icon/" + name);
    }

    /** Draws an icon with its top-left corner at (x, y), tinted by an ARGB colour. */
    public static void draw(GuiGraphics g, String name, int x, int y, int color) {
        draw(g, name, x, y, SIZE, color);
    }

    public static void draw(GuiGraphics g, String name, int x, int y, int size, int color) {
        g.setColor(((color >> 16) & 0xFF) / 255F, ((color >> 8) & 0xFF) / 255F, (color & 0xFF) / 255F,
                ((color >>> 24) & 0xFF) / 255F);
        RenderSystem.enableBlend();
        g.blitSprite(sprite(name), x, y, size, size);
        g.setColor(1, 1, 1, 1);
    }
}
