package com.wendify.rewatch.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Colours and small drawing helpers shared by every ReWatch screen, so they look like one tool: dark slate panels,
 * grouped controls, and one warm accent for the main action.
 */
public final class Theme {
    public static final int PANEL = 0xF0161A21;
    public static final int PANEL_LIGHT = 0xF01C2129;
    public static final int PANEL_BORDER = 0xFF2C333D;
    /** The rounded box behind a group of icon buttons. */
    public static final int GROUP = 0xFF232A33;
    /** Foldable section headings in the inspector, and when hovered. */
    public static final int SECTION = 0xFF262E39;
    public static final int SECTION_HOVER = 0xFF303A47;
    public static final int BUTTON = 0xFF2A313C;
    public static final int BUTTON_HOVER = 0xFF364150;
    public static final int SELECTED = 0xFF35496A;
    public static final int SELECTED_TEXT = 0xFFA9CBFF;
    public static final int ACCENT_WARM = 0xFFF0A84A;
    public static final int ACCENT_WARM_HOVER = 0xFFFFBC63;
    public static final int ON_WARM = 0xFF1B1206;
    public static final int DANGER = 0xFFFF8A80;
    public static final int TRACK = 0xFF1F252E;
    public static final int TRACK_ALT = 0xFF1A1F27;
    public static final int LANE_LABEL = 0xFF181C23;
    public static final int TEXT = 0xFFE8ECF2;
    public static final int TEXT_DIM = 0xFF8A95A3;
    public static final int TEXT_FAINT = 0xFF5C6678;
    public static final int ACCENT = 0xFF5AA7FF;
    public static final int ACCENT_DARK = 0xFF2B6FBF;
    public static final int PLAYHEAD = 0xFFFF5A5F;
    public static final int KEYFRAME = 0xFFF0B45A;
    public static final int KEYFRAME_SELECTED = 0xFFFFFFFF;
    public static final int LENS = 0xFF7FB0FF;
    public static final int SHAKE = 0xFF6FD3A8;
    public static final int GRADE = 0xFFFF8FC8;
    public static final int IMPACT = 0xFFFF9466;
    public static final int SPEED = 0xFFB59CFF;
    public static final int MARKER = 0xFFC792EA;
    /** Actor rows (poses, puppets). */
    public static final int ACTOR = 0xFF9BE07A;
    public static final int MOUTH = 0xFFFF9EB5;
    public static final int RANGE = 0x305AA7FF;
    public static final int RECORD = 0xFFFF3B3B;
    public static final int WARNING = 0xFFFFB347;
    public static final int HOVER = 0x24FFFFFF;
    /** Text fields and the inside of switches. */
    public static final int FIELD = 0xFF0E1117;
    public static final int FIELD_BORDER = 0xFF323A47;
    /** Pop-up menus: a step lighter than panels, and opaque. */
    public static final int MENU = 0xFF1C2129;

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

    /** A box with its corners cut by one pixel, which reads as rounded at Minecraft's pixel scale. */
    public static void rounded(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x + 1, y, x + w - 1, y + h, color);
        g.fill(x, y + 1, x + 1, y + h - 1, color);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    /** A rounded box with a one-pixel border of another colour. */
    public static void roundedBox(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
        rounded(g, x, y, w, h, border);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
    }

    /** A diamond of half-size r centred at (cx, cy), the keyframe symbol. */
    public static void diamond(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int half = r - Math.abs(dy);
            g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    /** A filled circle (keys with smooth easing). */
    public static void circle(GuiGraphics g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int half = (int) Math.floor(Math.sqrt(r * r + 0.6 * r - dy * dy));
            g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    /** A small square (holds, speed keys). */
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
