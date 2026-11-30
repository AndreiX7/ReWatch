package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Marker;
import com.wendify.rewatch.timeline.SpeedKey;
import com.wendify.rewatch.timeline.Timeline;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * The timeline: a time ruler, the camera track with its keyframes (diamonds) and the path segments between them, the
 * speed track, markers, the export range, and the red playhead. Drawn read-only on the HUD while flying, and fully
 * interactive in the editor: click to seek, drag keyframes to retime, scroll to zoom, drag with the middle button (or
 * Shift + scroll) to pan.
 */
public final class TimelineWidget {
    public static final int RULER_H = 14;
    public static final int TRACK_H = 16;
    public static final int SPEED_H = 22;
    public static final int MARKER_H = 10;
    public static final int LABEL_W = 52;
    public static final int HEIGHT = RULER_H + TRACK_H + SPEED_H + MARKER_H + 2;

    private int x, y, width;
    private double viewStart;
    private double viewEnd = -1;

    private enum Drag { NONE, PLAYHEAD, KEYFRAME, SPEED_KEY, PAN, RANGE_IN, RANGE_OUT }

    private Drag drag = Drag.NONE;
    private int dragId;
    private double dragOffsetMs;
    private double panAnchorMs;
    private double panAnchorX;
    private boolean dragEditStarted;
    @Nullable
    private Hover hover;

    /** What is under the mouse, for tooltips and the context menu. */
    public record Hover(@Nullable Keyframe keyframe, @Nullable SpeedKey speedKey, @Nullable Marker marker, double timeMs) {
    }

    public void setBounds(int x, int y, int width) {
        this.x = x;
        this.y = y;
        this.width = width;
    }

    public int height() {
        return HEIGHT;
    }

    private int trackLeft() {
        return x + LABEL_W;
    }

    private int trackWidth() {
        return Math.max(10, width - LABEL_W - 4);
    }

    private void ensureView(long duration) {
        if (viewEnd <= viewStart) {
            viewStart = 0;
            viewEnd = duration;
        }
        double span = viewEnd - viewStart;
        span = Math.max(250, Math.min(duration * 1.0, span));
        if (viewStart < 0) {
            viewStart = 0;
        }
        if (viewStart + span > duration) {
            viewStart = Math.max(0, duration - span);
        }
        viewEnd = viewStart + span;
    }

    public double msAt(double mouseX) {
        return viewStart + (mouseX - trackLeft()) / trackWidth() * (viewEnd - viewStart);
    }

    public int xAt(double ms) {
        return (int) Math.round(trackLeft() + (ms - viewStart) / (viewEnd - viewStart) * trackWidth());
    }

    /** Keeps the playhead in view while playing. */
    public void follow(double ms) {
        if (drag != Drag.NONE) {
            return;
        }
        double span = viewEnd - viewStart;
        if (ms > viewEnd - span * 0.05) {
            viewStart = ms - span * 0.2;
            viewEnd = viewStart + span;
        } else if (ms < viewStart) {
            viewStart = Math.max(0, ms - span * 0.1);
            viewEnd = viewStart + span;
        }
    }

    public void zoomAll(long duration) {
        viewStart = 0;
        viewEnd = duration;
    }

    // ------------------------------------------------------------------ drawing

    public void render(GuiGraphics g, EditorState editor, int mouseX, int mouseY, boolean interactive) {
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        ReplaySession session = editor.session();
        Timeline t = editor.timeline();
        long duration = session.durationMs();
        ensureView(duration);
        if (interactive) {
            follow(session.timeMs());
            ensureView(duration);
        }
        int left = trackLeft(), tw = trackWidth();
        int rulerY = y, camY = y + RULER_H, speedY = camY + TRACK_H, markY = speedY + SPEED_H;

        Theme.panel(g, x, y - 2, width, HEIGHT + 4);
        g.fill(left, camY, left + tw, camY + TRACK_H, Theme.TRACK);
        g.fill(left, speedY, left + tw, speedY + SPEED_H, Theme.TRACK_ALT);
        g.fill(left, markY, left + tw, markY + MARKER_H, Theme.TRACK);
        g.drawString(font, Component.translatable("rewatch.track.camera"), x + 4, camY + 4, Theme.TEXT_DIM, false);
        g.drawString(font, Component.translatable("rewatch.track.speed"), x + 4, speedY + 7, Theme.TEXT_DIM, false);
        g.drawString(font, Component.translatable("rewatch.track.markers"), x + 4, markY + 1, Theme.TEXT_FAINT, false);

        g.enableScissor(left, y - 2, left + tw, y + HEIGHT + 2);
        drawRuler(g, font, rulerY, left, tw);
        drawRange(g, t, rulerY, duration);
        drawCameraTrack(g, editor, t, camY);
        drawSpeedTrack(g, editor, t, speedY);
        drawMarkers(g, t, markY);
        int px = xAt(session.timeMs());
        g.fill(px, rulerY, px + 1, markY + MARKER_H, Theme.PLAYHEAD);
        Theme.diamond(g, px, rulerY + 3, 3, Theme.PLAYHEAD);
        g.disableScissor();

        hover = interactive ? hitTest(t, mouseX, mouseY) : null;
        if (interactive && hover != null && mouseX >= left && mouseX <= left + tw) {
            int hx = xAt(hover.timeMs());
            if (mouseY >= rulerY && mouseY < markY + MARKER_H) {
                g.fill(hx, rulerY, hx + 1, markY + MARKER_H, 0x40FFFFFF);
            }
        }
    }

    private void drawRuler(GuiGraphics g, Font font, int rulerY, int left, int tw) {
        double span = viewEnd - viewStart;
        double[] steps = {50, 100, 250, 500, 1000, 2000, 5000, 10000, 15000, 30000, 60000, 120000, 300000, 600000};
        double step = steps[steps.length - 1];
        for (double s : steps) {
            if (tw / (span / s) >= 60) {
                step = s;
                break;
            }
        }
        double first = Math.floor(viewStart / step) * step;
        for (double ms = first; ms <= viewEnd; ms += step) {
            int px = xAt(ms);
            g.fill(px, rulerY + 9, px + 1, rulerY + RULER_H, Theme.TEXT_FAINT);
            String label = step < 1000 ? ReplaySession.formatTime(ms).substring(3) : ReplaySession.formatTime(ms).replaceAll("\\.000$", "");
            g.drawString(font, label, px + 2, rulerY + 1, Theme.TEXT_DIM, false);
            double sub = step / 5;
            for (int i = 1; i < 5; i++) {
                int sx = xAt(ms + sub * i);
                g.fill(sx, rulerY + 11, sx + 1, rulerY + RULER_H, 0xFF3A4352);
            }
        }
    }

    private void drawRange(GuiGraphics g, Timeline t, int rulerY, long duration) {
        if (t.inMs == null && t.outMs == null) {
            return;
        }
        int a = xAt(t.rangeStart());
        int b = xAt(t.rangeEnd(duration));
        g.fill(a, rulerY, b, rulerY + HEIGHT - 2, Theme.RANGE);
        g.fill(a, rulerY, a + 1, rulerY + HEIGHT - 2, Theme.ACCENT);
        g.fill(b, rulerY, b + 1, rulerY + HEIGHT - 2, Theme.ACCENT);
        g.fill(a, rulerY, a + 4, rulerY + 2, Theme.ACCENT);
        g.fill(b - 3, rulerY, b + 1, rulerY + 2, Theme.ACCENT);
    }

    private void drawCameraTrack(GuiGraphics g, EditorState editor, Timeline t, int camY) {
        List<Keyframe> keys = t.keyframes();
        int mid = camY + TRACK_H / 2;
        for (int i = 0; i < keys.size() - 1; i++) {
            Keyframe a = keys.get(i), b = keys.get(i + 1);
            int ax = xAt(a.timeMs), bx = xAt(b.timeMs);
            int color = segmentColor(a.easing);
            if (a.easing == Easing.HOLD) {
                for (int dx = ax; dx < bx; dx += 4) {
                    g.fill(dx, mid, Math.min(bx, dx + 2), mid + 1, color);
                }
            } else {
                g.fill(ax, mid - 1, bx, mid + 1, color);
                // Ease markers: a thinner line where the camera is slow.
                if (a.easing.easesIn()) {
                    g.fill(ax, mid - 2, ax + Math.min(10, (bx - ax) / 3), mid + 2, Theme.withAlpha(color, 0x60));
                }
            }
            if (a.follow != null || a.lookAt != null) {
                g.fill(ax, camY + 2, bx, camY + 3, Theme.MARKER);
            }
        }
        for (Keyframe k : keys) {
            int kx = xAt(k.timeMs);
            boolean selected = k.id == editor.selectedId();
            boolean hovered = hover != null && hover.keyframe() == k;
            Theme.diamond(g, kx, mid, selected ? 5 : 4, Theme.withAlpha(0x000000, 0xC0));
            Theme.diamond(g, kx, mid, selected ? 4 : 3, selected ? Theme.KEYFRAME_SELECTED : hovered ? 0xFFFFE29A : Theme.KEYFRAME);
        }
    }

    private static int segmentColor(Easing easing) {
        return switch (easing) {
            case SMOOTH -> 0xFFB98C2E;
            case LINEAR -> 0xFF8C8C8C;
            case HOLD -> 0xFF6F6F6F;
            default -> 0xFF4FA3FF;
        };
    }

    private void drawSpeedTrack(GuiGraphics g, EditorState editor, Timeline t, int speedY) {
        int left = trackLeft(), tw = trackWidth();
        // 1x line, then the speed curve on a log scale (0.05x at the bottom, 16x at the top).
        int oneY = speedYFor(1.0, speedY);
        for (int dx = left; dx < left + tw; dx += 6) {
            g.fill(dx, oneY, dx + 3, oneY + 1, 0xFF3A4352);
        }
        if (!t.speedKeys().isEmpty()) {
            int prevY = -1;
            for (int px = left; px < left + tw; px += 2) {
                int sy = speedYFor(t.speedAt(msAt(px)), speedY);
                if (prevY >= 0) {
                    g.fill(px - 2, Math.min(prevY, sy), px, Math.max(prevY, sy) + 1, Theme.SPEED);
                }
                prevY = sy;
            }
            for (SpeedKey s : t.speedKeys()) {
                int sx = xAt(s.timeMs());
                int sy = speedYFor(s.speed(), speedY);
                boolean selected = s.id() == editor.selectedSpeedKey();
                Theme.square(g, sx, sy, selected ? 3 : 2, selected ? 0xFFFFFFFF : Theme.SPEED);
            }
        }
    }

    static int speedYFor(double speed, int speedY) {
        double lo = Math.log(0.05), hi = Math.log(16);
        double f = (Math.log(Math.max(0.05, Math.min(16, speed))) - lo) / (hi - lo);
        return speedY + SPEED_H - 3 - (int) Math.round(f * (SPEED_H - 6));
    }

    static double speedForY(double my, int speedY) {
        double lo = Math.log(0.05), hi = Math.log(16);
        double f = (speedY + SPEED_H - 3 - my) / (SPEED_H - 6);
        f = Math.max(0, Math.min(1, f));
        double s = Math.exp(lo + f * (hi - lo));
        // Snap to friendly values near them.
        for (double nice : new double[] {0.05, 0.1, 0.25, 0.5, 1, 2, 4, 8, 16}) {
            if (Math.abs(Math.log(s) - Math.log(nice)) < 0.08) {
                return nice;
            }
        }
        return Math.round(s * 100) / 100.0;
    }

    private void drawMarkers(GuiGraphics g, Timeline t, int markY) {
        for (Marker m : t.markers()) {
            int mx = xAt(m.timeMs());
            g.fill(mx, markY + 1, mx + 1, markY + MARKER_H - 1, Theme.MARKER);
            g.fill(mx + 1, markY + 1, mx + 5, markY + 4, Theme.MARKER);
        }
    }

    // ------------------------------------------------------------------ hit testing

    @Nullable
    private Hover hitTest(Timeline t, double mx, double my) {
        if (mx < trackLeft() - 4 || mx > trackLeft() + trackWidth() + 4 || my < y || my > y + HEIGHT) {
            return null;
        }
        int camY = y + RULER_H, speedY = camY + TRACK_H, markY = speedY + SPEED_H;
        if (my >= camY && my < speedY) {
            for (Keyframe k : t.keyframes()) {
                if (Math.abs(xAt(k.timeMs) - mx) <= 5) {
                    return new Hover(k, null, null, k.timeMs);
                }
            }
        } else if (my >= speedY && my < markY) {
            for (SpeedKey s : t.speedKeys()) {
                if (Math.abs(xAt(s.timeMs()) - mx) <= 4 && Math.abs(speedYFor(s.speed(), speedY) - my) <= 5) {
                    return new Hover(null, s, null, s.timeMs());
                }
            }
        } else if (my >= markY) {
            for (Marker m : t.markers()) {
                if (Math.abs(xAt(m.timeMs()) - mx) <= 4) {
                    return new Hover(null, null, m, m.timeMs());
                }
            }
        }
        return new Hover(null, null, null, msAt(mx));
    }

    @Nullable
    public Hover hover() {
        return hover;
    }

    public boolean isOver(double mx, double my) {
        return mx >= x && mx <= x + width && my >= y - 2 && my <= y + HEIGHT + 2;
    }

    // ------------------------------------------------------------------ mouse

    /** Returns true if the click was on the timeline. Right clicks are left to the screen (context menu). */
    public boolean mouseClicked(EditorState editor, double mx, double my, int button) {
        if (!isOver(mx, my) || mx < trackLeft() - 4) {
            return false;
        }
        Timeline t = editor.timeline();
        ReplaySession session = editor.session();
        Hover h = hitTest(t, mx, my);
        if (button == 2) {
            drag = Drag.PAN;
            panAnchorMs = viewStart;
            panAnchorX = mx;
            return true;
        }
        if (button != 0 || h == null) {
            return button == 1;
        }
        int camY = y + RULER_H, speedY = camY + TRACK_H;
        if (my < camY) {
            // Ruler: grab the range ends if close, else scrub.
            long duration = session.durationMs();
            if ((t.inMs != null || t.outMs != null) && Math.abs(xAt(t.rangeStart()) - mx) <= 3) {
                drag = Drag.RANGE_IN;
                editor.beginEdit("Move start");
                return true;
            }
            if ((t.inMs != null || t.outMs != null) && Math.abs(xAt(t.rangeEnd(duration)) - mx) <= 3) {
                drag = Drag.RANGE_OUT;
                editor.beginEdit("Move end");
                return true;
            }
            drag = Drag.PLAYHEAD;
            session.seek(snap(msAt(mx)));
            return true;
        }
        if (h.keyframe() != null) {
            editor.select(h.keyframe().id);
            drag = Drag.KEYFRAME;
            dragId = h.keyframe().id;
            dragOffsetMs = msAt(mx) - h.keyframe().timeMs;
            dragEditStarted = false;
            return true;
        }
        if (h.speedKey() != null) {
            editor.selectSpeedKey(h.speedKey().id());
            drag = Drag.SPEED_KEY;
            dragId = h.speedKey().id();
            dragEditStarted = false;
            return true;
        }
        if (my >= speedY && my < speedY + SPEED_H && Screen.hasControlDown()) {
            // Ctrl+click on the speed track adds a speed key there.
            editor.beginEdit("Add speed key");
            SpeedKey key = t.setSpeedKey(Math.round(snap(msAt(mx))), speedForY(my, speedY));
            editor.selectSpeedKey(key.id());
            editor.changed();
            return true;
        }
        if (h.marker() != null) {
            session.seek(h.marker().timeMs());
            return true;
        }
        editor.select(-1);
        drag = Drag.PLAYHEAD;
        session.seek(snap(msAt(mx)));
        return true;
    }

    public boolean mouseDragged(EditorState editor, double mx, double my) {
        Timeline t = editor.timeline();
        ReplaySession session = editor.session();
        switch (drag) {
            case PLAYHEAD -> session.seek(snap(msAt(mx)));
            case PAN -> {
                double span = viewEnd - viewStart;
                viewStart = panAnchorMs - (mx - panAnchorX) / trackWidth() * span;
                viewEnd = viewStart + span;
            }
            case KEYFRAME -> {
                Keyframe k = t.keyframe(dragId);
                if (k != null) {
                    long target = Math.round(snap(msAt(mx) - dragOffsetMs));
                    target = Math.max(0, Math.min(session.durationMs(), target));
                    if (target != k.timeMs) {
                        if (!dragEditStarted) {
                            editor.beginEdit("Move keyframe");
                            dragEditStarted = true;
                        }
                        t.retime(k, target);
                        editor.changed();
                    }
                }
            }
            case SPEED_KEY -> {
                SpeedKey s = t.speedKeys().stream().filter(k -> k.id() == dragId).findFirst().orElse(null);
                if (s != null) {
                    if (!dragEditStarted) {
                        editor.beginEdit("Change speed");
                        dragEditStarted = true;
                    }
                    int speedY = y + RULER_H + TRACK_H;
                    long time = Math.round(snap(msAt(mx)));
                    t.replaceSpeedKey(new SpeedKey(s.id(), Math.max(0, time), speedForY(my, speedY), s.easing()));
                    editor.changed();
                }
            }
            case RANGE_IN -> {
                t.inMs = Math.round(snap(msAt(mx)));
                if (t.outMs == null) {
                    t.outMs = session.durationMs();
                }
                editor.changed();
            }
            case RANGE_OUT -> {
                t.outMs = Math.round(snap(msAt(mx)));
                if (t.inMs == null) {
                    t.inMs = 0L;
                }
                editor.changed();
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    public boolean mouseReleased() {
        boolean was = drag != Drag.NONE;
        drag = Drag.NONE;
        return was;
    }

    public boolean mouseScrolled(EditorState editor, double mx, double my, double amount) {
        if (!isOver(mx, my)) {
            return false;
        }
        long duration = editor.session().durationMs();
        ensureView(duration);
        double span = viewEnd - viewStart;
        if (Screen.hasShiftDown()) {
            double shift = -amount * span * 0.1;
            viewStart += shift;
            viewEnd += shift;
        } else {
            double anchor = msAt(mx);
            double factor = amount > 0 ? 0.8 : 1.25;
            double newSpan = Math.max(250, Math.min(duration, span * factor));
            double f = (anchor - viewStart) / span;
            viewStart = anchor - f * newSpan;
            viewEnd = viewStart + newSpan;
        }
        ensureView(duration);
        return true;
    }

    private double snap(double ms) {
        EditorState e = EditorState.currentOrNull();
        boolean snap = e == null || e.snapToTicks;
        if (Screen.hasShiftDown()) {
            snap = !snap;
        }
        return snap ? Math.round(ms / 50.0) * 50.0 : ms;
    }
}
