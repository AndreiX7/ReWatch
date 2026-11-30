package com.wendify.rewatch.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Colours and small drawing helpers shared by every ReWatch screen, so they look like one tool. */
public final class Theme {
    public static final int PANEL = 0xE0141821;
    public static final int PANEL_LIGHT = 0xE01E2430;
    public static final int PANEL_BORDER = 0xFF2E3746;
    public static final int TRACK = 0xFF232A36;
    public static final int TRACK_ALT = 0xFF1B212B;
    public static final int TEXT = 0xFFE8ECF2;
    public static final int TEXT_DIM = 0xFF8A94A6;
    public static final int TEXT_FAINT = 0xFF5C6678;
    public static final int ACCENT = 0xFF4FA3FF;
    public static final int ACCENT_DARK = 0xFF2B6FBF;
    public static final int PLAYHEAD = 0xFFFF5A5F;
    public static final int KEYFRAME = 0xFFFFC857;
    public static final int KEYFRAME_SELECTED = 0xFFFFFFFF;
    public static final int SPEED = 0xFF7BD389;
    public static final int MARKER = 0xFFC792EA;
    public static final int RANGE = 0x404FA3FF;
    public static final int RECORD = 0xFFFF3B3B;
    public static final int WARNING = 0xFFFFB347;
    public static final int HOVER = 0x30FFFFFF;

    private Theme() {
    }

    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, PANEL);
        outline(g, x, y, w, h, PANEL_BORDER);
    }

    public static void outline(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    /** A diamond of half-size r centred at (cx, cy), the keyframe symbol. */
    public static void diamond(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int half = r - Math.abs(dy);
            g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    /** A small square (speed keys). */
    public static void square(GuiGraphics g, int cx, int cy, int r, int color) {
        g.fill(cx - r, cy - r, cx + r + 1, cy + r + 1, color);
    }

    /** Text with a shortcut hint after it, dimmer: "Play  Space". */
    public static void labelWithKey(GuiGraphics g, Font font, Component label, String key, int x, int y) {
        g.drawString(font, label, x, y, TEXT, false);
        g.drawString(font, key, x + font.width(label) + 6, y, TEXT_FAINT, false);
    }

    public static int withAlpha(int color, int alpha) {
        return (alpha << 24) | (color & 0xFFFFFF);
    }
}
