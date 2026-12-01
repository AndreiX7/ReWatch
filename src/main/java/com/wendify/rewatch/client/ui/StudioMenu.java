package com.wendify.rewatch.client.ui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * A pop-up list of actions (right-click menus, drop-downs): an icon, the label and its shortcut on each row, with
 * separators between groups. Drawn above everything; the screen passes clicks to it first.
 */
public final class StudioMenu {
    private static final int ROW = 14, SEPARATOR = 5, PAD = 2;

    public static final class Item {
        final Component label;
        final Runnable action;
        @Nullable
        String icon;
        int iconColor = Theme.TEXT_DIM;
        @Nullable
        String shortcut;
        boolean checked;
        boolean danger;
        boolean enabled = true;

        Item(Component label, Runnable action) {
            this.label = label;
            this.action = action;
        }

        public Item icon(@Nullable String icon, int color) {
            this.icon = icon;
            this.iconColor = color;
            return this;
        }

        public Item icon(@Nullable String icon) {
            return icon(icon, Theme.TEXT_DIM);
        }

        public Item shortcut(@Nullable String shortcut) {
            this.shortcut = shortcut;
            return this;
        }

        public Item checked(boolean checked) {
            this.checked = checked;
            return this;
        }

        public Item danger() {
            this.danger = true;
            return this;
        }

        public Item enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }
    }

    /** A null entry is a separator. */
    private final List<Item> items = new ArrayList<>();
    private int x, y;
    private int minWidth;

    public StudioMenu(int x, int y) {
        this.x = x;
        this.y = y;
    }

    /** Makes the menu at least this wide (a drop-down as wide as its button). */
    public StudioMenu minWidth(int w) {
        this.minWidth = w;
        return this;
    }

    public Item add(Component label, Runnable action) {
        Item item = new Item(label, action);
        items.add(item);
        return item;
    }

    public void separator() {
        if (!items.isEmpty() && items.getLast() != null) {
            items.add(null);
        }
    }

    public boolean isEmpty() {
        return items.stream().noneMatch(i -> i != null);
    }

    private static Font font() {
        return Minecraft.getInstance().font;
    }

    /** Where row text starts: after the icon column, when any row has an icon. */
    private int textInset() {
        return items.stream().anyMatch(i -> i != null && i.icon != null) ? 22 : 8;
    }

    public int width() {
        Font font = font();
        int w = minWidth;
        for (Item i : items) {
            if (i != null) {
                int keyW = i.shortcut != null ? font.width(i.shortcut) + 10 : i.checked ? 14 : 0;
                w = Math.max(w, textInset() + font.width(i.label) + keyW + 8);
            }
        }
        return w;
    }

    public int height() {
        int h = 2 * PAD;
        for (Item i : items) {
            h += i == null ? SEPARATOR : ROW;
        }
        if (!items.isEmpty() && items.getLast() == null) {
            h -= SEPARATOR;
        }
        return h;
    }

    /** Keeps the whole menu on screen. */
    public StudioMenu fitTo(int screenW, int screenH) {
        int w = width(), h = height();
        if (x + w > screenW - 2) {
            x = Math.max(2, screenW - w - 2);
        }
        if (y + h > screenH - 2) {
            y = Math.max(2, screenH - h - 2);
        }
        return this;
    }

    public boolean isOver(double mx, double my) {
        return mx >= x && mx < x + width() && my >= y && my < y + height();
    }

    @Nullable
    private Item itemAt(double mx, double my) {
        if (mx < x || mx >= x + width()) {
            return null;
        }
        int ry = y + PAD;
        for (Item i : items) {
            int rh = i == null ? SEPARATOR : ROW;
            if (i != null && my >= ry && my < ry + rh) {
                return i;
            }
            ry += rh;
        }
        return null;
    }

    public void render(GuiGraphics g, int mx, int my) {
        Font font = font();
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        int w = width(), h = height();
        Theme.roundedBox(g, x, y, w, h, Theme.MENU, Theme.PANEL_BORDER);
        Item hover = itemAt(mx, my);
        int ry = y + PAD;
        for (Item i : items) {
            if (i == null) {
                g.fill(x + 4, ry + SEPARATOR / 2, x + w - 4, ry + SEPARATOR / 2 + 1, Theme.PANEL_BORDER);
                ry += SEPARATOR;
                continue;
            }
            boolean hot = i == hover && i.enabled;
            if (hot) {
                Theme.rounded(g, x + 2, ry, w - 4, ROW, i.danger ? 0xFF4A2A2E : Theme.BUTTON_HOVER);
            } else if (i.checked) {
                Theme.rounded(g, x + 2, ry, w - 4, ROW, Theme.SELECTED);
            }
            int text = !i.enabled ? Theme.TEXT_FAINT : i.danger ? Theme.DANGER : i.checked ? Theme.SELECTED_TEXT : Theme.TEXT;
            if (i.icon != null) {
                Icons.draw(g, i.icon, x + 5, ry + 1, 12, !i.enabled ? Theme.TEXT_FAINT : i.danger ? Theme.DANGER : i.iconColor);
            }
            g.drawString(font, i.label, x + textInset(), ry + 3, text, false);
            if (i.shortcut != null) {
                g.drawString(font, i.shortcut, x + w - 6 - font.width(i.shortcut), ry + 3, Theme.TEXT_FAINT, false);
            } else if (i.checked) {
                Icons.draw(g, "check", x + w - 16, ry + 1, 12, Theme.SELECTED_TEXT);
            }
            ry += ROW;
        }
        g.pose().popPose();
    }

    /** Runs the clicked item. Returns whether the click was on the menu (the caller closes it either way). */
    public boolean click(double mx, double my) {
        Item i = itemAt(mx, my);
        if (i != null && i.enabled) {
            i.action.run();
        }
        return isOver(mx, my);
    }
}
