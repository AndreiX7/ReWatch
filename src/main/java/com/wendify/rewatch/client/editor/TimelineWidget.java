package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Icons;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.Pose;
import com.wendify.rewatch.timeline.Focus;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Lens;
import com.wendify.rewatch.timeline.Marker;
import com.wendify.rewatch.render.ColorGrade;
import com.wendify.rewatch.timeline.Grade;
import com.wendify.rewatch.timeline.Shake;
import com.wendify.rewatch.timeline.SpeedKey;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.Track;
import com.wendify.rewatch.timeline.TrackKey;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * The timeline: a time ruler, one lane per property (camera, lens, shake, speed, markers), the export range, the red
 * playhead and an overview bar of the whole recording. Click to seek, drag keys to retime, Ctrl+click a lane to add a
 * key, scroll to zoom, drag with the middle button (or Shift + scroll, or the overview bar) to pan.
 */
public final class TimelineWidget {
    public static final int RULER_H = 14;
    public static final int OVERVIEW_H = 7;
    public static final int LABEL_W = 62;

    /** The rows of the timeline, top to bottom. Lens and shake only show once used (or added with "+ lane"). */
    public enum Lane {
        CAMERA(18, "camera", "rewatch.track.camera", Theme.KEYFRAME),
        LENS(20, "lens", "rewatch.track.lens", Theme.LENS),
        SHAKE(20, "shake", "rewatch.track.shake", Theme.SHAKE),
        GRADE(18, "grade", "rewatch.track.grade", Theme.GRADE),
        SPEED(22, "speed", "rewatch.track.speed", Theme.SPEED),
        MARKERS(12, "marker", "rewatch.track.markers", Theme.MARKER),
        /** An actor's Animation lane (pose keys); the label is the actor's name. */
        ACTOR(18, "target", "rewatch.track.actor", Theme.ACTOR),
        /** Voice lines. */
        AUDIO(22, "sound", "rewatch.track.audio", Theme.MOUTH),
        /** A puppet's Move lane (where it stands). */
        MOVE(16, "path", "rewatch.track.move", Theme.ACTOR),
        /** Whom the head turns to. */
        LOOK(12, "target", "rewatch.track.look", Theme.ACTOR),
        /** Mouth shapes over time. */
        MOUTH(14, "mouth", "rewatch.track.mouth", Theme.MOUTH),
        /** A recorded actor's hide/show keys. */
        HIDE(12, "eye_off", "rewatch.track.hide", Theme.TEXT_DIM),
        /** One part's value over time, with timing handles (shown on request). */
        CURVE(58, "path", "rewatch.track.curve", Theme.ACTOR);

        final int height;
        final String icon;
        final String label;
        final int color;

        Lane(int height, String icon, String label, int color) {
            this.height = height;
            this.icon = icon;
            this.label = label;
            this.color = color;
        }
    }

    private int x, y, width;
    private double viewStart;
    private double viewEnd = -1;
    private List<Lane> lanes = List.of(Lane.CAMERA, Lane.SPEED, Lane.MARKERS);
    /** One actor's row under the fixed lanes. */
    public record ActorRow(Lane lane, Actor actor) {
    }

    private List<ActorRow> actorRows = List.of();

    /** An actor's row and key under the mouse. */
    public record ActorHover(Actor actor, Lane lane, @Nullable TrackKey<?> key, double timeMs) {
    }

    @Nullable
    private ActorHover actorHover;

    private enum Drag { NONE, PLAYHEAD, CURVE, ACTOR_KEY, VOICE, KEYFRAME, SPEED_KEY, LENS_KEY, SHAKE_KEY, GRADE_KEY, PAN, OVERVIEW, RANGE_IN, RANGE_OUT }

    private Drag drag = Drag.NONE;
    private int dragId;
    private double dragOffsetMs;
    private double panAnchorMs;
    private double panAnchorX;
    private boolean dragEditStarted;
    @Nullable
    private Hover hover;

    /** What is under the mouse, for tooltips and the context menu. */
    public record Hover(@Nullable Lane lane, @Nullable Keyframe keyframe, @Nullable SpeedKey speedKey,
                        @Nullable TrackKey<Focus> lensKey, @Nullable TrackKey<Shake> shakeKey, @Nullable Marker marker,
                        @Nullable TrackKey<Grade> gradeKey, double timeMs) {
        static Hover at(@Nullable Lane lane, double timeMs) {
            return new Hover(lane, null, null, null, null, null, null, timeMs);
        }
    }

    public void setBounds(int x, int y, int width) {
        this.x = x;
        this.y = y;
        this.width = width;
    }

    /** Which lanes the timeline shows for this editor right now. */
    public static List<Lane> lanesFor(EditorState editor) {
        List<Lane> out = new ArrayList<>();
        out.add(Lane.CAMERA);
        if (editor.lensLane()) {
            out.add(Lane.LENS);
        }
        if (editor.shakeLane()) {
            out.add(Lane.SHAKE);
        }
        if (editor.gradeLane()) {
            out.add(Lane.GRADE);
        }
        out.add(Lane.SPEED);
        if (!editor.timeline().voices().isEmpty()) {
            out.add(Lane.AUDIO);
        }
        out.add(Lane.MARKERS);
        return out;
    }

    /** Each actor's rows: its Animation lane, then (for recorded entities) its hide lane. */
    public static List<ActorRow> actorRowsFor(EditorState editor) {
        List<ActorRow> out = new ArrayList<>();
        for (Actor a : editor.timeline().actors()) {
            out.add(new ActorRow(Lane.ACTOR, a));
            for (Lane extra : ActorLanes.extraLanes(a, editor)) {
                out.add(new ActorRow(extra, a));
            }
            // The hide lane only while it matters: the actor is selected, or it has hide keys.
            if (a.kind == Actor.Kind.RECORDED && (editor.selectedActor() == a || !a.hidden().isEmpty())) {
                out.add(new ActorRow(Lane.HIDE, a));
            }
        }
        return out;
    }

    /** The most height actor rows may take (they scroll past it), so many actors leave the world in view. */
    private static int actorCap() {
        int screen = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        // Whole rows, about a quarter of the screen.
        return Math.max(Lane.ACTOR.height * 2, (screen * 24 / 100 + Lane.ACTOR.height - 1) / Lane.ACTOR.height * Lane.ACTOR.height);
    }

    private static int actorTotal(List<ActorRow> rows) {
        int h = 0;
        for (ActorRow r : rows) {
            h += r.lane().height;
        }
        return h;
    }

    /** The full height for the lanes this editor shows. */
    public static int heightFor(EditorState editor) {
        int h = RULER_H + OVERVIEW_H + 3;
        for (Lane l : lanesFor(editor)) {
            h += l.height;
        }
        return h + Math.min(actorCap(), actorTotal(actorRowsFor(editor)));
    }

    private int actorVisible() {
        return Math.min(actorCap(), actorTotal(actorRows));
    }

    /** How far the actor rows are scrolled (pixels). */
    private int actorScroll;

    private int height() {
        int h = RULER_H + OVERVIEW_H + 3;
        for (Lane l : lanes) {
            h += l.height;
        }
        return h + actorVisible();
    }

    private int fixedBottom() {
        int ly = y + RULER_H;
        for (Lane l : lanes) {
            ly += l.height;
        }
        return ly;
    }

    private int actorRowTop(int index) {
        int ly = fixedBottom() - actorScroll;
        for (int i = 0; i < index; i++) {
            ly += actorRows.get(i).lane().height;
        }
        return ly;
    }

    /** The index of the actor row at a height, or -1. */
    private int actorRowAt(double my) {
        if (my < fixedBottom() || my >= fixedBottom() + actorVisible()) {
            return -1;
        }
        int ly = fixedBottom() - actorScroll;
        for (int i = 0; i < actorRows.size(); i++) {
            int h = actorRows.get(i).lane().height;
            if (my >= ly && my < ly + h) {
                return i;
            }
            ly += h;
        }
        return -1;
    }

    private int laneTop(Lane lane) {
        int ly = y + RULER_H;
        for (Lane l : lanes) {
            if (l == lane) {
                return ly;
            }
            ly += l.height;
        }
        return -1;
    }

    private int lanesBottom() {
        return fixedBottom() + actorVisible();
    }

    @Nullable
    private Lane laneAt(double my) {
        int ly = y + RULER_H;
        for (Lane l : lanes) {
            if (my >= ly && my < ly + l.height) {
                return l;
            }
            ly += l.height;
        }
        return null;
    }

    private int overviewTop() {
        return lanesBottom() + 2;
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
        lastMouseX = interactive ? mouseX : -1000;
        lastMouseY = interactive ? mouseY : -1000;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        ReplaySession session = editor.session();
        Timeline t = editor.timeline();
        lanes = lanesFor(editor);
        actorRows = actorRowsFor(editor);
        actorScroll = Math.max(0, Math.min(actorScroll, actorTotal(actorRows) - actorVisible()));
        long duration = session.durationMs();
        ensureView(duration);
        if (interactive) {
            follow(session.timeMs());
            ensureView(duration);
        }
        int left = trackLeft(), tw = trackWidth();
        int bottom = lanesBottom();
        hover = interactive ? hitTest(t, mouseX, mouseY) : null;
        actorHover = interactive ? actorHitTest(mouseX, mouseY) : null;
        hoveredEvent = interactive && (actorHover == null || actorHover.key() == null) ? eventAt(mouseX, mouseY) : null;

        Theme.panel(g, x, y - 2, width, height() + 4);
        // Lane labels and backgrounds.
        g.fill(x + 1, y, left - 2, bottom, Theme.LANE_LABEL);
        int ly = y + RULER_H;
        boolean alt = false;
        for (Lane lane : lanes) {
            g.fill(left, ly, left + tw, ly + lane.height, alt ? Theme.TRACK_ALT : Theme.TRACK);
            boolean laneHovered = interactive && mouseX >= left && mouseX < left + tw && mouseY >= ly && mouseY < ly + lane.height;
            if (laneHovered) {
                g.fill(left, ly, left + tw, ly + lane.height, 0x0CFFFFFF);
            }
            int iy = ly + (lane.height - 12) / 2;
            Icons.draw(g, lane.icon, x + 4, iy, 12, Theme.withAlpha(lane.color, 0xD0));
            if (lane != Lane.MARKERS) {
                g.drawString(font, Component.translatable(lane.label), x + 19, ly + (lane.height - 8) / 2, Theme.TEXT_DIM, false);
            }
            if (lane == Lane.LENS || lane == Lane.SHAKE || lane == Lane.GRADE) {
                boolean hot = interactive && overAddKey(lane, mouseX, mouseY);
                g.drawString(font, "+", left - 9, ly + (lane.height - 8) / 2, hot ? Theme.TEXT : Theme.TEXT_FAINT, false);
            }
            ly += lane.height;
            alt = !alt;
        }
        g.enableScissor(x, fixedBottom(), x + width, lanesBottom());
        for (int i = 0; i < actorRows.size(); i++) {
            ActorRow row = actorRows.get(i);
            int top = actorRowTop(i), h = row.lane().height;
            boolean selected = editor.selectedActor() == row.actor();
            g.fill(left, top, left + tw, top + h, alt ? Theme.TRACK_ALT : Theme.TRACK);
            if (selected) {
                g.fill(x + 1, top, left - 2, top + h, 0x22FFFFFF);
            }
            if (row.lane() == Lane.ACTOR) {
                g.fill(x + 1, top, left + tw, top + 1, 0xFF2C333D);
                boolean eyeHot = interactive && overEye(i, mouseX, mouseY);
                Icons.draw(g, row.actor().visible ? "eye" : "eye_off", x + 3, top + (h - 12) / 2, 12,
                        eyeHot ? Theme.TEXT : Theme.withAlpha(row.actor().visible ? Theme.ACTOR : Theme.TEXT_FAINT, 0xD0));
                String name = font.plainSubstrByWidth(row.actor().name, LABEL_W - 20);
                g.drawString(font, name, x + 17, top + (h - 8) / 2, selected ? Theme.TEXT : Theme.TEXT_DIM, false);
            } else {
                Icons.draw(g, row.lane().icon, x + 17, top + (h - 10) / 2, 10, Theme.withAlpha(row.lane().color, 0xA0));
                g.drawString(font, Component.translatable(row.lane().label), x + 29, top + (h - 8) / 2, Theme.TEXT_FAINT, false);
            }
            alt = !alt;
        }
        g.disableScissor();
        if (actorTotal(actorRows) > actorVisible()) {
            // A scroll bar at the label column's edge.
            int total = actorTotal(actorRows), vis = actorVisible(), top0 = fixedBottom();
            int barH = Math.max(6, vis * vis / total), barY = top0 + (vis - barH) * actorScroll / (total - vis);
            g.fill(left - 3, top0, left - 1, top0 + vis, 0x30FFFFFF);
            g.fill(left - 3, barY, left - 1, barY + barH, 0xA0FFFFFF);
        }
        if (canAddLane(editor)) {
            boolean hot = interactive && overAddLane(mouseX, mouseY);
            g.drawString(font, Component.translatable("rewatch.track.add_lane"), x + 5, y + 3, hot ? Theme.TEXT : Theme.TEXT_FAINT, false);
        }

        g.enableScissor(left, y - 2, left + tw, bottom + 1);
        drawRuler(g, font, y, left, tw);
        drawRange(g, t, y, bottom, duration);
        for (Lane lane : lanes) {
            int top = laneTop(lane);
            switch (lane) {
                case CAMERA -> drawCameraLane(g, editor, t, top, lane.height);
                case LENS -> drawLensLane(g, editor, t, top, lane.height);
                case SHAKE -> drawShakeLane(g, editor, t, top, lane.height);
                case GRADE -> drawGradeLane(g, editor, t, top, lane.height);
                case SPEED -> drawSpeedLane(g, editor, t, top, lane.height);
                case MARKERS -> drawMarkers(g, t, top, lane.height);
                case AUDIO -> drawVoices(g, editor, top, lane.height, mouseX, mouseY);
                default -> {
                }
            }
        }
        g.enableScissor(x, fixedBottom(), x + width, lanesBottom());
        for (int i = 0; i < actorRows.size(); i++) {
            drawActorRow(g, editor, actorRows.get(i), actorRowTop(i));
        }
        g.disableScissor();
        if (interactive && hover != null && mouseX >= left && mouseX <= left + tw && mouseY >= y && mouseY < bottom) {
            int hx = xAt(hover.timeMs());
            g.fill(hx, y, hx + 1, bottom, 0x40FFFFFF);
        }
        int px = xAt(session.timeMs());
        g.fill(px, y, px + 1, bottom, Theme.PLAYHEAD);
        Theme.diamond(g, px, y + 3, 3, Theme.PLAYHEAD);
        g.disableScissor();

        drawOverview(g, editor, t, duration);

        // The time above the playhead while it is dragged, or under the mouse on the ruler.
        boolean onRuler = interactive && mouseX >= left && mouseX <= left + tw && mouseY >= y && mouseY < y + RULER_H;
        if (drag == Drag.PLAYHEAD || onRuler) {
            double ms = drag == Drag.PLAYHEAD ? session.timeMs() : snap(msAt(mouseX));
            String label = ReplaySession.formatTime(ms);
            int bw = font.width(label) + 8;
            int bx = Math.max(left, Math.min(left + tw - bw, xAt(ms) - bw / 2));
            g.pose().pushPose();
            g.pose().translate(0, 0, 200);
            Theme.rounded(g, bx, y - 13, bw, 12, drag == Drag.PLAYHEAD ? Theme.PLAYHEAD : Theme.BUTTON_HOVER);
            g.drawString(font, label, bx + 4, y - 11, drag == Drag.PLAYHEAD ? 0xFF2A0D0E : Theme.TEXT, false);
            g.pose().popPose();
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

    private void drawRange(GuiGraphics g, Timeline t, int rulerY, int bottom, long duration) {
        if (t.inMs == null && t.outMs == null) {
            return;
        }
        int a = xAt(t.rangeStart());
        int b = xAt(t.rangeEnd(duration));
        g.fill(a, rulerY, b, bottom, Theme.RANGE);
        g.fill(a, rulerY, a + 1, bottom, Theme.ACCENT);
        g.fill(b, rulerY, b + 1, bottom, Theme.ACCENT);
        g.fill(a, rulerY, a + 4, rulerY + 2, Theme.ACCENT);
        g.fill(b - 3, rulerY, b + 1, rulerY + 2, Theme.ACCENT);
    }

    /** A key's symbol, shaped by how it blends into the next: a circle for smooth, a square for hold, else a diamond. */
    private static void keyShape(GuiGraphics g, int cx, int cy, int r, Easing easing, int color) {
        switch (easing) {
            case SMOOTH -> Theme.circle(g, cx, cy, r - 1, color);
            case HOLD -> Theme.square(g, cx, cy, r - 1, color);
            default -> Theme.diamond(g, cx, cy, r, color);
        }
    }

    private static void key(GuiGraphics g, int cx, int cy, Easing easing, boolean selected, boolean hovered, int color) {
        int r = selected ? 5 : 4;
        keyShape(g, cx, cy, r + 1, easing, Theme.withAlpha(0x000000, 0xC0));
        keyShape(g, cx, cy, r, easing, selected ? Theme.KEYFRAME_SELECTED : hovered ? brighten(color) : color);
    }

    private static int brighten(int color) {
        int r = Math.min(255, ((color >> 16) & 0xFF) + 40), gg = Math.min(255, ((color >> 8) & 0xFF) + 40), b = Math.min(255, (color & 0xFF) + 40);
        return 0xFF000000 | (r << 16) | (gg << 8) | b;
    }

    private void drawCameraLane(GuiGraphics g, EditorState editor, Timeline t, int top, int h) {
        List<Keyframe> keys = t.keyframes();
        int mid = top + h / 2;
        if (!keys.isEmpty()) {
            // Before the first keyframe and after the last the camera does not move: shaded, with a dotted hold line.
            int left = trackLeft(), right = left + trackWidth();
            int fx = Math.max(left, Math.min(right, xAt(keys.getFirst().timeMs)));
            int lx = Math.max(left, Math.min(right, xAt(keys.getLast().timeMs)));
            heldSpan(g, left, fx, top, h, mid);
            heldSpan(g, lx, right, top, h, mid);
        }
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
            }
            if (a.attach != null || a.lookAt != null) {
                g.fill(ax, top + 2, bx, top + 3, Theme.MARKER);
            }
        }
        for (Keyframe k : keys) {
            boolean selected = k.id == editor.selectedId();
            boolean hovered = hover != null && hover.keyframe() == k;
            key(g, xAt(k.timeMs), mid, k.easing, selected, hovered, Theme.KEYFRAME);
        }
    }

    /** Time where the camera is held still: darker, with a dotted line. */
    private static void heldSpan(GuiGraphics g, int from, int to, int top, int h, int mid) {
        if (to <= from) {
            return;
        }
        g.fill(from, top, to, top + h, 0x38000000);
        for (int dx = from; dx < to; dx += 4) {
            g.fill(dx, mid, Math.min(to, dx + 2), mid + 1, 0xFF4A505C);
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

    // Lens lane: focus distance on a log scale (near at the bottom, far at the top); the shading shows how wide the
    // aperture is, so how strong the blur gets.
    private static final double NEAR = 0.3, FAR = 300;

    private static int focusY(double distance, int top, int h) {
        double f = (Math.log(Math.max(NEAR, Math.min(FAR, distance))) - Math.log(NEAR)) / (Math.log(FAR) - Math.log(NEAR));
        return top + h - 3 - (int) Math.round(f * (h - 6));
    }

    private static double focusDistance(@Nullable Focus f) {
        if (f == null) {
            return NEAR;
        }
        return f.mode() == Focus.Mode.CENTER ? Math.sqrt(NEAR * FAR) : f.distance();
    }

    private void drawLensLane(GuiGraphics g, EditorState editor, Timeline t, int top, int h) {
        List<TrackKey<Focus>> keys = t.lens().keys();
        int left = trackLeft(), tw = trackWidth();
        int prevY = Integer.MIN_VALUE;
        for (int px = left; px < left + tw; px += 2) {
            Lens lens = Lens.along(keys, msAt(px), k -> Double.NaN);
            if (lens.sharp()) {
                prevY = Integer.MIN_VALUE;
                continue;
            }
            double distance = lens.fixedInverse() > 1e-6 ? 1 / lens.fixedInverse() : FAR;
            if (lens.centreWeight() > 0.5) {
                distance = Math.sqrt(NEAR * FAR);
            }
            int ly = focusY(distance, top, h);
            int strength = (int) Math.round(Math.min(1, lens.aperture() * 2) * 0x50) + 0x10;
            g.fill(px, ly, px + 2, top + h - 1, Theme.withAlpha(Theme.LENS, strength));
            boolean dashed = lens.centreWeight() > 0.5 && ((px / 2) % 3 == 0);
            if (!dashed) {
                if (prevY != Integer.MIN_VALUE) {
                    g.fill(px, Math.min(prevY, ly), px + 1, Math.max(prevY, ly) + 1, Theme.LENS);
                }
                g.fill(px, ly, px + 2, ly + 1, Theme.LENS);
            }
            prevY = ly;
        }
        TrackKey<Focus> selected = editor.selectedLensKey();
        for (TrackKey<Focus> k : keys) {
            int ky = k.value == null ? top + h - 4 : focusY(focusDistance(k.value), top, h);
            boolean hovered = hover != null && hover.lensKey() == k;
            key(g, xAt(k.timeMs), ky, k.easing, selected == k, hovered, k.value == null ? Theme.TEXT_FAINT : Theme.LENS);
        }
    }

    private void drawShakeLane(GuiGraphics g, EditorState editor, Timeline t, int top, int h) {
        List<TrackKey<Shake>> keys = t.shake().keys();
        int left = trackLeft(), tw = trackWidth();
        int mid = top + h / 2;
        int prevY = Integer.MIN_VALUE;
        for (int px = left; px < left + tw; px++) {
            double ms = msAt(px);
            double lasting = Math.min(1, Shake.lastingAmount(keys, ms) / 2);
            double impact = Math.min(1, Shake.impactAmount(keys, ms) / 2);
            if (lasting <= 0.001 && impact <= 0.001) {
                prevY = Integer.MIN_VALUE;
                continue;
            }
            double amp = h / 2.0 - 3;
            int sy = mid + (int) Math.round(Math.sin(px * 0.45) * lasting * amp + Math.sin(px * 1.4) * impact * amp);
            int color = impact > lasting ? Theme.IMPACT : Theme.SHAKE;
            if (prevY != Integer.MIN_VALUE) {
                g.fill(px, Math.min(prevY, sy), px + 1, Math.max(prevY, sy) + 1, color);
            }
            prevY = sy;
        }
        TrackKey<Shake> selected = editor.selectedShakeKey();
        for (TrackKey<Shake> k : keys) {
            boolean impact = k.value != null && k.value.style() == Shake.Style.IMPACT;
            boolean hovered = hover != null && hover.shakeKey() == k;
            int color = k.value == null ? Theme.TEXT_FAINT : impact ? Theme.IMPACT : Theme.SHAKE;
            key(g, xAt(k.timeMs), mid, impact ? Easing.LINEAR : k.easing, selected == k, hovered, color);
        }
    }

    /** The look along the timeline: a sky and a grass colour as the grade makes them, then the keys. */
    private void drawGradeLane(GuiGraphics g, EditorState editor, Timeline t, int top, int h) {
        List<TrackKey<Grade>> keys = t.grade().keys();
        int left = trackLeft(), tw = trackWidth();
        if (!keys.isEmpty()) {
            int band = h - 6, half = band / 2;
            for (int px = left; px < left + tw; px += 2) {
                Grade.Frame f = Grade.along(keys, msAt(px));
                g.fill(px, top + 3, px + 2, top + 3 + half, ColorGrade.swatch(f.grade(), ColorGrade.SKY));
                g.fill(px, top + 3 + half, px + 2, top + 3 + band, ColorGrade.swatch(f.grade(), ColorGrade.GRASS));
            }
        }
        TrackKey<Grade> selected = editor.selectedGradeKey();
        for (TrackKey<Grade> k : keys) {
            boolean hovered = hover != null && hover.gradeKey() == k;
            key(g, xAt(k.timeMs), top + h / 2, k.easing, selected == k, hovered, k.value == null ? Theme.TEXT_FAINT : Theme.GRADE);
        }
    }

    private void drawSpeedLane(GuiGraphics g, EditorState editor, Timeline t, int top, int h) {
        int left = trackLeft(), tw = trackWidth();
        // 1x line, then the speed curve on a log scale (0.05x at the bottom, 16x at the top).
        int oneY = speedYFor(1.0, top, h);
        for (int dx = left; dx < left + tw; dx += 6) {
            g.fill(dx, oneY, dx + 3, oneY + 1, 0xFF3A4352);
        }
        if (!t.speedKeys().isEmpty()) {
            int prevY = -1;
            for (int px = left; px < left + tw; px += 2) {
                int sy = speedYFor(t.speedAt(msAt(px)), top, h);
                if (prevY >= 0) {
                    g.fill(px - 2, Math.min(prevY, sy), px, Math.max(prevY, sy) + 1, Theme.SPEED);
                }
                prevY = sy;
            }
            for (SpeedKey s : t.speedKeys()) {
                boolean selected = s.id() == editor.selectedSpeedKey();
                boolean hovered = hover != null && hover.speedKey() == s;
                key(g, xAt(s.timeMs()), speedYFor(s.speed(), top, h), s.easing(), selected, hovered, Theme.SPEED);
            }
        }
    }

    static int speedYFor(double speed, int top, int h) {
        double lo = Math.log(0.05), hi = Math.log(16);
        double f = (Math.log(Math.max(0.05, Math.min(16, speed))) - lo) / (hi - lo);
        return top + h - 4 - (int) Math.round(f * (h - 8));
    }

    static double speedForY(double my, int top, int h) {
        double lo = Math.log(0.05), hi = Math.log(16);
        double f = (top + h - 4 - my) / (h - 8);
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

    private void drawActorRow(GuiGraphics g, EditorState editor, ActorRow row, int top) {
        Actor a = row.actor();
        int h = row.lane().height, mid = top + h / 2;
        TrackKey<?> selected = editor.selectedActorKey();
        int left = trackLeft(), right = left + trackWidth();
        if (row.lane() == Lane.ACTOR) {
            List<TrackKey<Pose>> keys = a.pose().keys();
            for (int i = 0; i < keys.size(); i++) {
                TrackKey<Pose> k = keys.get(i);
                int kx = xAt(k.timeMs);
                int nx = i + 1 < keys.size() ? xAt(keys.get(i + 1).timeMs) : (k.value != null ? right : kx);
                if (k.value != null) {
                    // Posed from here: a band (dotted while held still).
                    if (k.easing == Easing.HOLD || i + 1 == keys.size()) {
                        for (int dx = kx; dx < nx; dx += 4) {
                            g.fill(dx, mid, Math.min(nx, dx + 2), mid + 1, Theme.withAlpha(Theme.ACTOR, 0xA0));
                        }
                    } else {
                        g.fill(kx, mid - 1, nx, mid + 1, Theme.withAlpha(Theme.ACTOR, 0x90));
                    }
                    if (k.value.pin() != null) {
                        g.fill(kx, top + 2, nx, top + 3, Theme.MARKER);
                    }
                } else if (i + 1 < keys.size() && keys.get(i + 1).value != null && k.easing != Easing.HOLD) {
                    g.fill(kx, mid, nx, mid + 1, Theme.withAlpha(Theme.ACTOR, 0x50));
                }
            }
            for (TrackKey<Pose> k : keys) {
                boolean hovered = actorHover != null && actorHover.key() == k;
                key(g, xAt(k.timeMs), mid, k.easing, selected == k, hovered, k.value == null ? Theme.TEXT_FAINT : Theme.ACTOR);
            }
            // Suggested moments: small marks along the bottom of the row.
            for (com.wendify.rewatch.actor.EventScanner.Event ev : ActorEvents.forActor(a)) {
                int ex = xAt(ev.timeMs());
                if (ex < left || ex > right) {
                    continue;
                }
                int c = ActorEvents.color(ev.kind());
                boolean hov = hoveredEvent != null && hoveredEvent.event() == ev;
                g.fill(ex - 1, top + h - 5, ex + 2, top + h - 1, hov ? Theme.TEXT : c);
                g.fill(ex, top + h - 7, ex + 1, top + h - 5, hov ? Theme.TEXT : c);
            }
        } else if (row.lane() == Lane.HIDE) {
            List<TrackKey<Boolean>> keys = a.hidden().keys();
            for (int i = 0; i < keys.size(); i++) {
                TrackKey<Boolean> k = keys.get(i);
                if (Boolean.TRUE.equals(k.value)) {
                    int kx = xAt(k.timeMs), nx = i + 1 < keys.size() ? xAt(keys.get(i + 1).timeMs) : right;
                    g.fill(kx, top + 2, nx, top + h - 2, 0x50000000);
                    for (int dx = kx; dx < nx; dx += 6) {
                        g.fill(dx, top + h - 3, Math.min(nx, dx + 3), top + h - 2, Theme.TEXT_FAINT);
                    }
                }
            }
            for (TrackKey<Boolean> k : keys) {
                boolean hovered = actorHover != null && actorHover.key() == k;
                Theme.square(g, xAt(k.timeMs), mid, selected == k ? 4 : 3, selected == k ? Theme.KEYFRAME_SELECTED
                        : hovered ? Theme.TEXT : Boolean.TRUE.equals(k.value) ? Theme.TEXT_DIM : Theme.ACTOR);
            }
        } else if (row.lane() == Lane.CURVE) {
            CurveLane.draw(this, g, editor, a, top, h, lastMouseX, lastMouseY);
        } else {
            ActorLanes.draw(this, g, editor, row, top, actorHover);
        }
    }

    private void drawVoices(GuiGraphics g, EditorState editor, int top, int h, int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        int left = trackLeft(), right = left + trackWidth();
        for (com.wendify.rewatch.timeline.VoiceLine v : editor.timeline().voices()) {
            int x0 = Math.max(left, xAt(v.startMs)), x1 = Math.min(right, xAt(v.endMs()));
            if (x1 <= x0) {
                continue;
            }
            boolean selected = editor.selectedVoice() == v;
            boolean hovered = voiceAt(editor, mouseX, mouseY) == v;
            g.fill(x0, top + 2, x1, top + h - 2, Theme.withAlpha(Theme.MOUTH, selected ? 0xC0 : hovered ? 0x90 : 0x60));
            if (selected) {
                g.renderOutline(x0, top + 2, x1 - x0, h - 4, Theme.KEYFRAME_SELECTED);
            }
            float[] peaks = com.wendify.rewatch.actor.VoiceAssets.peaks(v);
            int mid = top + h / 2, half = (h - 6) / 2;
            if (peaks != null) {
                int wave = Theme.withAlpha(0xFFFFFFFF, selected ? 0xB0 : 0x80);
                for (int px = x0; px < x1; px++) {
                    double a = msAt(px) - v.startMs + v.trimStartMs, b = msAt(px + 1) - v.startMs + v.trimStartMs;
                    int i0 = (int) Math.max(0, Math.floor(a / com.wendify.rewatch.actor.VoiceAssets.PEAK_MS));
                    int i1 = (int) Math.min(peaks.length, Math.ceil(b / com.wendify.rewatch.actor.VoiceAssets.PEAK_MS));
                    float m = 0;
                    for (int i = i0; i < Math.max(i1, i0 + 1) && i < peaks.length; i++) {
                        m = Math.max(m, peaks[i]);
                    }
                    int bh = Math.max(0, Math.round(m * half));
                    if (bh > 0) {
                        g.fill(px, mid - bh, px + 1, mid + bh + 1, wave);
                    }
                }
            }
            String label = font.plainSubstrByWidth(v.name, Math.max(0, x1 - x0 - 6));
            g.enableScissor(x0, top, x1, top + h);
            g.fill(x0 + 1, top + 3, x0 + 4 + font.width(label), top + 12, Theme.withAlpha(0xFF000000, 0x70));
            g.drawString(font, label, x0 + 2, top + 4, Theme.TEXT, false);
            g.disableScissor();
        }
    }

    /** The voice line under the mouse on the Audio lane, or null. */
    @Nullable
    public com.wendify.rewatch.timeline.VoiceLine voiceAt(EditorState editor, double mx, double my) {
        if (!lanes.contains(Lane.AUDIO)) {
            return null;
        }
        int top = laneTop(Lane.AUDIO);
        if (my < top || my >= top + Lane.AUDIO.height || mx < trackLeft() || mx > trackLeft() + trackWidth()) {
            return null;
        }
        double t = msAt(mx);
        com.wendify.rewatch.timeline.VoiceLine hit = null;
        for (com.wendify.rewatch.timeline.VoiceLine v : editor.timeline().voices()) {
            if (t >= v.startMs && t < v.endMs()) {
                hit = v;
            }
        }
        return hit;
    }

    // Shared with ActorLanes.
    void drawKey(GuiGraphics g, int cx, int cy, Easing easing, boolean selected, boolean hovered, int color) {
        key(g, cx, cy, easing, selected, hovered, color);
    }

    int left() {
        return trackLeft();
    }

    int trackLeftX() {
        return trackLeft();
    }

    @Nullable
    private CurveLane.Grab curveGrab;
    private Actor curveActor;
    private int curveRowIndex;
    private int lastMouseX, lastMouseY;

    int right() {
        return trackLeft() + trackWidth();
    }

    @Nullable
    private ActorHover actorHitTest(double mx, double my) {
        if (mx < trackLeft() - 4 || mx > trackLeft() + trackWidth() + 4) {
            return null;
        }
        int i = actorRowAt(my);
        if (i < 0) {
            return null;
        }
        ActorRow row = actorRows.get(i);
        List<? extends TrackKey<?>> keys = row.lane() == Lane.ACTOR ? row.actor().pose().keys()
                : row.lane() == Lane.HIDE ? row.actor().hidden().keys() : ActorLanes.keys(row);
        for (TrackKey<?> k : keys) {
            if (Math.abs(xAt(k.timeMs) - mx) <= 5) {
                return new ActorHover(row.actor(), row.lane(), k, k.timeMs);
            }
        }
        return new ActorHover(row.actor(), row.lane(), null, msAt(mx));
    }

    @Nullable
    public ActorHover actorHover() {
        return actorHover;
    }

    /** A suggested event under the mouse, on an actor row. */
    public record EventHover(Actor actor, com.wendify.rewatch.actor.EventScanner.Event event) {
    }

    @Nullable
    private EventHover hoveredEvent;

    @Nullable
    public EventHover eventHover() {
        return hoveredEvent;
    }

    @Nullable
    EventHover eventAt(double mx, double my) {
        if (mx < trackLeft() - 3 || mx > trackLeft() + trackWidth() + 3) {
            return null;
        }
        int i = actorRowAt(my);
        if (i < 0 || actorRows.get(i).lane() != Lane.ACTOR) {
            return null;
        }
        int top = actorRowTop(i);
        if (my < top + actorRows.get(i).lane().height - 8) {
            return null;
        }
        Actor a = actorRows.get(i).actor();
        EventHover best = null;
        double bestD = 4;
        for (com.wendify.rewatch.actor.EventScanner.Event ev : ActorEvents.forActor(a)) {
            double d = Math.abs(xAt(ev.timeMs()) - mx);
            if (d < bestD) {
                bestD = d;
                best = new EventHover(a, ev);
            }
        }
        return best;
    }

    private boolean overEye(int rowIndex, double mx, double my) {
        int top = actorRowTop(rowIndex);
        return mx >= x + 2 && mx < x + 16 && my >= top && my < top + actorRows.get(rowIndex).lane().height;
    }

    /** The actor row under the mouse in the label column (to select or toggle it), or null. */
    @Nullable
    public ActorRow actorLabelAt(double mx, double my) {
        if (mx < x || mx >= trackLeft() - 2) {
            return null;
        }
        int i = actorRowAt(my);
        return i < 0 ? null : actorRows.get(i);
    }

    private void drawMarkers(GuiGraphics g, Timeline t, int top, int h) {
        for (Marker m : t.markers()) {
            int mx = xAt(m.timeMs());
            g.fill(mx, top + 1, mx + 1, top + h - 1, Theme.MARKER);
            g.fill(mx + 1, top + 1, mx + 5, top + 5, Theme.MARKER);
        }
    }

    /** The whole recording in a thin bar: keyframes, the part of it in view, and the playhead. Drag it to pan. */
    private void drawOverview(GuiGraphics g, EditorState editor, Timeline t, long duration) {
        int left = trackLeft(), tw = trackWidth(), oy = overviewTop();
        g.fill(left, oy, left + tw, oy + OVERVIEW_H, Theme.TRACK_ALT);
        double d = Math.max(1, duration);
        for (Keyframe k : t.keyframes()) {
            int kx = left + (int) Math.round(k.timeMs / d * tw);
            g.fill(kx, oy + 2, kx + 1, oy + OVERVIEW_H - 2, Theme.withAlpha(Theme.KEYFRAME, 0xA0));
        }
        int a = left + (int) Math.round(viewStart / d * tw), b = left + (int) Math.round(viewEnd / d * tw);
        if (b - a < tw - 1) {
            g.fill(a, oy, Math.max(a + 3, b), oy + OVERVIEW_H, 0x30FFFFFF);
            Theme.outline(g, a, oy, Math.max(3, b - a), OVERVIEW_H, 0x70FFFFFF);
        }
        int px = left + (int) Math.round(editor.session().timeMs() / d * tw);
        g.fill(px, oy, px + 1, oy + OVERVIEW_H, Theme.PLAYHEAD);
    }

    // ------------------------------------------------------------------ hit testing

    @Nullable
    private Hover hitTest(Timeline t, double mx, double my) {
        if (mx < trackLeft() - 4 || mx > trackLeft() + trackWidth() + 4 || my < y || my >= lanesBottom()) {
            return null;
        }
        Lane lane = laneAt(my);
        if (lane == null) {
            return Hover.at(null, msAt(mx));
        }
        int top = laneTop(lane), h = lane.height;
        switch (lane) {
            case CAMERA -> {
                for (Keyframe k : t.keyframes()) {
                    if (Math.abs(xAt(k.timeMs) - mx) <= 5) {
                        return new Hover(lane, k, null, null, null, null, null, k.timeMs);
                    }
                }
            }
            case LENS -> {
                for (TrackKey<Focus> k : t.lens().keys()) {
                    if (Math.abs(xAt(k.timeMs) - mx) <= 5) {
                        return new Hover(lane, null, null, k, null, null, null, k.timeMs);
                    }
                }
            }
            case SHAKE -> {
                for (TrackKey<Shake> k : t.shake().keys()) {
                    if (Math.abs(xAt(k.timeMs) - mx) <= 5) {
                        return new Hover(lane, null, null, null, k, null, null, k.timeMs);
                    }
                }
            }
            case GRADE -> {
                for (TrackKey<Grade> k : t.grade().keys()) {
                    if (Math.abs(xAt(k.timeMs) - mx) <= 5) {
                        return new Hover(lane, null, null, null, null, null, k, k.timeMs);
                    }
                }
            }
            case SPEED -> {
                for (SpeedKey s : t.speedKeys()) {
                    if (Math.abs(xAt(s.timeMs()) - mx) <= 4 && Math.abs(speedYFor(s.speed(), top, h) - my) <= 5) {
                        return new Hover(lane, null, s, null, null, null, null, s.timeMs());
                    }
                }
            }
            case MARKERS -> {
                for (Marker m : t.markers()) {
                    if (Math.abs(xAt(m.timeMs()) - mx) <= 4) {
                        return new Hover(lane, null, null, null, null, m, null, m.timeMs());
                    }
                }
            }
        }
        return Hover.at(lane, msAt(mx));
    }

    @Nullable
    public Hover hover() {
        return hover;
    }

    public boolean isOver(double mx, double my) {
        return mx >= x && mx <= x + width && my >= y - 2 && my <= y + height() + 2;
    }

    private static boolean canAddLane(EditorState editor) {
        // "Animate an entity..." is always on the menu.
        return true;
    }

    /** Whether the mouse is on "+ lane" (top left), which adds the lens or shake lane. */
    public boolean overAddLane(double mx, double my) {
        EditorState e = EditorState.currentOrNull();
        return e != null && canAddLane(e) && mx >= x + 2 && mx < trackLeft() - 2 && my >= y && my < y + RULER_H;
    }

    /** Whether the mouse is on a lane's "+", which adds a key there at the playhead. */
    private boolean overAddKey(Lane lane, double mx, double my) {
        int top = laneTop(lane);
        return top >= 0 && mx >= trackLeft() - 12 && mx < trackLeft() - 1 && my >= top && my < top + lane.height;
    }

    // ------------------------------------------------------------------ mouse

    /** Returns true if the click was on the timeline. Right clicks are left to the screen (context menu). */
    public boolean mouseClicked(EditorState editor, double mx, double my, int button) {
        if (!isOver(mx, my)) {
            return false;
        }
        Timeline t = editor.timeline();
        ReplaySession session = editor.session();
        if (button == 0) {
            for (Lane lane : List.of(Lane.LENS, Lane.SHAKE, Lane.GRADE)) {
                if (lanes.contains(lane) && overAddKey(lane, mx, my)) {
                    addKeyHere(editor, lane);
                    return true;
                }
            }
        }
        int actorIndex = actorRowAt(my);
        if (button == 0 && actorIndex >= 0 && mx < trackLeft() - 2) {
            ActorRow row = actorRows.get(actorIndex);
            if (row.lane() == Lane.ACTOR && overEye(actorIndex, mx, my)) {
                editor.beginEdit(row.actor().visible ? "Hide edits" : "Show edits");
                row.actor().visible = !row.actor().visible;
                editor.changed();
            } else {
                editor.selectActor(row.actor().id, -1);
            }
            return true;
        }
        if (mx < trackLeft() - 4) {
            return button == 0;
        }
        int oy = overviewTop();
        if (button == 0 && my >= oy - 1 && my < oy + OVERVIEW_H + 2) {
            drag = Drag.OVERVIEW;
            centreViewOn(mx, session.durationMs());
            return true;
        }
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
        if (my < y + RULER_H) {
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
        dragEditStarted = false;
        dragOffsetMs = msAt(mx) - h.timeMs();
        com.wendify.rewatch.timeline.VoiceLine voice = voiceAt(editor, mx, my);
        if (voice != null) {
            editor.selectVoice(voice.id);
            drag = Drag.VOICE;
            dragId = voice.id;
            dragOffsetMs = msAt(mx) - voice.startMs;
            return true;
        }
        if (actorIndex >= 0 && actorRows.get(actorIndex).lane() == Lane.CURVE) {
            ActorRow row = actorRows.get(actorIndex);
            int top = actorRowTop(actorIndex);
            CurveLane.Grab grab = CurveLane.grabAt(this, editor, row.actor(), top, row.lane().height, mx, my);
            if (grab != null && grab.handle() == 3) {
                editor.cycleCurveControl();
                return true;
            }
            if (grab != null) {
                editor.selectActor(row.actor().id, grab.keyId());
                curveGrab = grab;
                curveActor = row.actor();
                curveRowIndex = actorIndex;
                drag = Drag.CURVE;
                CurveLane.beginDrag();
                return true;
            }
            drag = Drag.PLAYHEAD;
            session.seek(snap(msAt(mx)));
            return true;
        }
        ActorHover ah = actorHitTest(mx, my);
        if (ah != null) {
            if (ah.key() != null) {
                editor.selectActor(ah.actor().id, ah.key().id);
                drag = Drag.ACTOR_KEY;
                dragId = ah.key().id;
                dragOffsetMs = msAt(mx) - ah.key().timeMs;
                return true;
            }
            if (Screen.hasControlDown()) {
                long at = Math.round(snap(msAt(mx)));
                session.seek(at);
                addActorKeyHere(editor, ah.actor(), ah.lane());
                return true;
            }
        }
        if (h.keyframe() != null) {
            editor.select(h.keyframe().id);
            drag = Drag.KEYFRAME;
            dragId = h.keyframe().id;
            return true;
        }
        if (h.lensKey() != null) {
            editor.selectLensKey(h.lensKey().id);
            drag = Drag.LENS_KEY;
            dragId = h.lensKey().id;
            return true;
        }
        if (h.shakeKey() != null) {
            editor.selectShakeKey(h.shakeKey().id);
            drag = Drag.SHAKE_KEY;
            dragId = h.shakeKey().id;
            return true;
        }
        if (h.gradeKey() != null) {
            editor.selectGradeKey(h.gradeKey().id);
            drag = Drag.GRADE_KEY;
            dragId = h.gradeKey().id;
            return true;
        }
        if (h.speedKey() != null) {
            editor.selectSpeedKey(h.speedKey().id());
            drag = Drag.SPEED_KEY;
            dragId = h.speedKey().id();
            return true;
        }
        if (Screen.hasControlDown() && h.lane() != null) {
            // Ctrl+click on a lane adds a key there.
            long at = Math.round(snap(msAt(mx)));
            switch (h.lane()) {
                case SPEED -> {
                    editor.beginEdit("Add speed key");
                    int top = laneTop(Lane.SPEED);
                    SpeedKey key = t.setSpeedKey(at, speedForY(my, top, Lane.SPEED.height));
                    editor.selectSpeedKey(key.id());
                    editor.changed();
                    return true;
                }
                case LENS, SHAKE, GRADE -> {
                    session.seek(at);
                    addKeyHere(editor, h.lane());
                    return true;
                }
                default -> {
                }
            }
        }
        if (h.marker() != null) {
            session.seek(h.marker().timeMs());
            return true;
        }
        editor.clearSelection();
        drag = Drag.PLAYHEAD;
        session.seek(snap(msAt(mx)));
        return true;
    }

    static void addActorKeyHere(EditorState editor, Actor a, Lane lane) {
        switch (lane) {
            case ACTOR -> editor.addPoseKeyHere(a);
            case HIDE -> editor.addHideKeyHere(a);
            default -> ActorLanes.addKeyHere(editor, a, lane);
        }
    }

    private static void addKeyHere(EditorState editor, Lane lane) {
        switch (lane) {
            case LENS -> editor.addLensKeyHere();
            case SHAKE -> editor.addShakeKeyHere();
            case GRADE -> editor.addGradeKeyHere();
            default -> {
            }
        }
    }

    private void centreViewOn(double mx, long duration) {
        double span = viewEnd - viewStart;
        double f = Math.max(0, Math.min(1, (mx - trackLeft()) / trackWidth()));
        viewStart = f * duration - span / 2;
        viewEnd = viewStart + span;
        ensureView(duration);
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
            case OVERVIEW -> centreViewOn(mx, session.durationMs());
            case KEYFRAME -> {
                Keyframe k = t.keyframe(dragId);
                if (k != null) {
                    long target = target(session, mx);
                    if (target != k.timeMs) {
                        startEdit(editor, "Move keyframe");
                        t.retime(k, target);
                        editor.changed();
                    }
                }
            }
            case VOICE -> {
                com.wendify.rewatch.timeline.VoiceLine v = t.voice(dragId);
                if (v != null) {
                    long target = target(session, mx);
                    if (target != v.startMs) {
                        startEdit(editor, "Move voice line");
                        editor.moveVoice(v, target);
                    }
                }
            }
            case CURVE -> {
                if (curveGrab != null && curveActor != null && curveRowIndex < actorRows.size()) {
                    int top = actorRowTop(curveRowIndex);
                    if (CurveLane.drag(this, editor, curveActor, curveGrab, top, Lane.CURVE.height, mx, my,
                            () -> startEdit(editor, curveGrab.handle() == 0 ? "Change curve key" : "Shape timing"))) {
                        editor.changed();
                    }
                }
            }
            case ACTOR_KEY -> {
                Actor a = editor.selectedActor();
                TrackKey<?> k = editor.selectedActorKey();
                if (a != null && k != null && k.id == dragId) {
                    long target = target(session, mx);
                    if (target != k.timeMs) {
                        startEdit(editor, "Move actor key");
                        ActorLanes.retime(a, k, target);
                        editor.changed();
                    }
                }
            }
            case LENS_KEY -> retimeTrackKey(editor, t.lens(), session, mx, "Move lens key");
            case SHAKE_KEY -> retimeTrackKey(editor, t.shake(), session, mx, "Move shake key");
            case GRADE_KEY -> retimeTrackKey(editor, t.grade(), session, mx, "Move grade key");
            case SPEED_KEY -> {
                SpeedKey s = t.speedKeys().stream().filter(k -> k.id() == dragId).findFirst().orElse(null);
                if (s != null) {
                    startEdit(editor, "Change speed");
                    int top = laneTop(Lane.SPEED);
                    long time = Math.round(snap(msAt(mx)));
                    t.replaceSpeedKey(new SpeedKey(s.id(), Math.max(0, time), speedForY(my, top, Lane.SPEED.height), s.easing()));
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

    private long target(ReplaySession session, double mx) {
        long target = Math.round(snap(msAt(mx) - dragOffsetMs));
        return Math.max(0, Math.min(session.durationMs(), target));
    }

    private void startEdit(EditorState editor, String what) {
        if (!dragEditStarted) {
            editor.beginEdit(what);
            dragEditStarted = true;
        }
    }

    private <T> void retimeTrackKey(EditorState editor, Track<T> track, ReplaySession session, double mx, String what) {
        TrackKey<T> k = track.key(dragId);
        if (k != null) {
            long target = target(session, mx);
            if (target != k.timeMs) {
                startEdit(editor, what);
                track.retime(k, target);
                editor.changed();
            }
        }
    }

    public boolean mouseReleased() {
        if (drag == Drag.CURVE) {
            CurveLane.endDrag();
            curveGrab = null;
        }
        boolean was = drag != Drag.NONE;
        drag = Drag.NONE;
        return was;
    }

    public boolean mouseScrolled(EditorState editor, double mx, double my, double amount) {
        if (!isOver(mx, my)) {
            return false;
        }
        // Over the actor rows' names: scroll the rows (when they overflow).
        if (mx < trackLeft() && my >= fixedBottom() && my < lanesBottom() && actorTotal(actorRows) > actorVisible()) {
            actorScroll = Math.max(0, Math.min(actorTotal(actorRows) - actorVisible(), actorScroll - (int) Math.round(amount * 12)));
            return true;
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
