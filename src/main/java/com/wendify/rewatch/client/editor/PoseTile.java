package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.timeline.Pose;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** A pose library button: a little stick figure in the pose (seen from the front) over its name. */
public class PoseTile extends AbstractWidget {
    private final Pose pose;
    private final Runnable action;
    private boolean selected;

    public PoseTile(int x, int y, int w, int h, Component name, Pose pose, Runnable action) {
        super(x, y, w, h, name);
        this.pose = pose;
        this.action = action;
    }

    public PoseTile selected(boolean on) {
        this.selected = on;
        return this;
    }

    @Override
    public void onClick(double mx, double my) {
        action.run();
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean hot = active && isHovered();
        Theme.rounded(g, x, y, w, h, selected ? Theme.SELECTED : hot ? Theme.BUTTON_HOVER : Theme.BUTTON);
        int color = selected ? Theme.SELECTED_TEXT : hot ? Theme.TEXT : Theme.TEXT_DIM;
        draw(g, pose, x + w / 2, y + 3, h - 14, color);
        String name = font.plainSubstrByWidth(getMessage().getString(), w - 2);
        g.drawString(font, name, x + (w - font.width(name)) / 2, y + h - 10, color, false);
    }

    /**
     * Draws a stick figure in a pose, front view, {@code size} pixels tall, its head centred on {@code cx} at the top.
     * Lying poses (turned past 45 degrees) are drawn on their side.
     */
    static void draw(GuiGraphics g, Pose pose, int cx, int top, int size, int color) {
        Map<String, Pose.Bone> b = pose.bones();
        double u = size / 32.0; // model pixels to screen pixels (a player is 32 model pixels tall)
        Pose.Root r = pose.root();
        boolean lying = Math.abs(r.pitch()) > 45 || Math.abs(r.roll()) > 45;
        double drop = Math.max(-0.45, Math.min(0, r.y() / 1.8)) * 32; // sitting / kneeling lowers the body
        // Model space: x to the figure's left on screen, y down, origin at the neck.
        double[][] seg = new double[6][];
        double[] sR = {-5, 2}, sL = {5, 2}, hR = {-2, 12}, hL = {2, 12};
        seg[0] = limb(sR, b.get("right_arm"), 10);
        seg[1] = limb(sL, b.get("left_arm"), 10);
        seg[2] = limb(hR, b.get("right_leg"), 12);
        seg[3] = limb(hL, b.get("left_leg"), 12);
        int ox = cx, oy = top + (int) Math.round((6 - drop) * u);
        java.util.function.BiConsumer<double[], double[]> line = (p, q) -> {
            double[] a = turn(p, lying), c = turn(q, lying);
            line(g, ox + (int) Math.round(a[0] * u), oy + (int) Math.round(a[1] * u), ox + (int) Math.round(c[0] * u),
                    oy + (int) Math.round(c[1] * u), color);
        };
        line.accept(new double[] {0, 0}, new double[] {0, 12});
        line.accept(sR, sL);
        line.accept(hR, hL);
        line.accept(sR, seg[0]);
        line.accept(sL, seg[1]);
        line.accept(hR, seg[2]);
        line.accept(hL, seg[3]);
        // Head: a small square, nodding moves it a little.
        Pose.Bone hb = b.get("head");
        double tilt = hb == null ? 0 : Math.toRadians(hb.z());
        double[] head = turn(new double[] {-Math.sin(tilt) * 4, -4}, lying);
        int hx = ox + (int) Math.round(head[0] * u), hy = oy + (int) Math.round(head[1] * u);
        int hs = Math.max(2, (int) Math.round(3.5 * u));
        g.renderOutline(hx - hs, hy - hs, hs * 2 + 1, hs * 2 + 1, color);
    }

    /** Where a limb ends: hanging down {@code len} model pixels, turned like the game turns a part (Z, Y, then X). */
    private static double[] limb(double[] from, Pose.Bone bone, double len) {
        double x = 0, y = len, z = 0;
        if (bone != null) {
            double ax = Math.toRadians(bone.x()), ay = Math.toRadians(bone.y()), az = Math.toRadians(bone.z());
            double y1 = y * Math.cos(ax), z1 = y * Math.sin(ax);
            double x2 = x * Math.cos(ay) + z1 * Math.sin(ay);
            double x3 = x2 * Math.cos(az) - y1 * Math.sin(az), y3 = x2 * Math.sin(az) + y1 * Math.cos(az);
            x = x3;
            y = y3;
        }
        // Seen from the front, the game's model x (towards the body's left) is the viewer's right, as on screen.
        return new double[] {from[0] + x, from[1] + y};
    }

    private static double[] turn(double[] p, boolean lying) {
        return lying ? new double[] {p[1] - 6, -p[0] + 8} : p;
    }

    private static void line(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0), sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1, err = dx + dy;
        for (int i = 0; i < 200; i++) {
            g.fill(x0, y0, x0 + 1, y0 + 1, color);
            if (x0 == x1 && y0 == y1) {
                return;
            }
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x0 += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y0 += sy;
            }
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, getMessage());
    }
}
