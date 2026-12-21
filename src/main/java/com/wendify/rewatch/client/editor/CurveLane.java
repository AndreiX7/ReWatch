package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.PartControls;
import com.wendify.rewatch.timeline.Pose;
import com.wendify.rewatch.timeline.PoseBlend;
import com.wendify.rewatch.timeline.TrackKey;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * An actor's curve lane: one part's slider value (say "Right arm: raise forward") drawn over time, as the pose keys
 * blend it. Drag a key's dot up or down to change that value; drag the two handles between keys to shape the timing
 * of that move (the key's custom easing, so it times every part of that move alike).
 */
final class CurveLane {
    private CurveLane() {
    }

    /** What a press on the lane grabbed. */
    record Grab(int keyId, int handle) {
        /** handle: 0 the key's dot, 1 or 2 the segment's first or second handle, 3 the label (choose the slider). */
    }

    private static final int PAD = 4, HIT = 4;
    /** The value range shown, kept still while dragging. */
    private static double shownMin = -10, shownMax = 10;
    private static boolean frozenRange;
    @Nullable
    private static Grab hot;

    static List<PartControls> controls(EditorState editor) {
        return PartControls.of(editor.curveBone());
    }

    @Nullable
    static PartControls control(EditorState editor) {
        List<PartControls> cs = controls(editor);
        return cs.isEmpty() ? null : cs.get(Math.floorMod(editor.curveControl(), cs.size()));
    }

    /** The slider value a pose gives (0 for a part it leaves to the game), or NaN for "no pose". */
    static double valueOf(@Nullable Pose p, String bone, PartControls c) {
        if (p == null) {
            return Double.NaN;
        }
        return c.toSlider(p.bones().get(bone));
    }

    private static double valueAt(List<TrackKey<Pose>> keys, double t, String bone, PartControls c) {
        PoseBlend.Frame f = PoseBlend.at(keys, t);
        if (f == null) {
            return Double.NaN;
        }
        Pose.Bone b = f.bones().get(bone);
        return b == null ? 0 : c.toSlider(b) * b.weight();
    }

    /** The bezier controls a key's easing stands for (custom: its own), or null when it has no handles (hold). */
    @Nullable
    static double[] handlesOf(TrackKey<Pose> k) {
        return switch (k.easing) {
            case CUSTOM -> k.curve;
            case HOLD -> null;
            case LINEAR -> new double[] {0.33, 0.33, 0.67, 0.67};
            case SMOOTH -> new double[] {0.33, 0, 0.67, 1};
            case EASE_IN, EASE_IN_QUAD, EASE_IN_CUBIC, EASE_IN_EXPO -> new double[] {0.42, 0, 1, 1};
            case EASE_OUT, EASE_OUT_QUAD, EASE_OUT_CUBIC, EASE_OUT_EXPO -> new double[] {0, 0, 0.58, 1};
            case BACK_IN -> new double[] {0.36, 0, 0.66, -0.56};
            case BACK_OUT -> new double[] {0.34, 1.56, 0.64, 1};
            default -> new double[] {0.42, 0, 0.58, 1};
        };
    }

    private static int yOf(double v, int top, int h) {
        double u = (v - shownMin) / (shownMax - shownMin);
        return (int) Math.round(top + h - PAD - u * (h - 2 * PAD));
    }

    private static double vOf(double my, int top, int h) {
        double u = (top + h - PAD - my) / (double) (h - 2 * PAD);
        return shownMin + u * (shownMax - shownMin);
    }

    /** The value span a flat segment's handles are drawn over. */
    private static double flatSpan() {
        return (shownMax - shownMin) * 0.4;
    }

    private static double span(double va, double vb) {
        return Math.abs(vb - va) < 0.5 ? flatSpan() : vb - va;
    }

    private static void updateRange(List<TrackKey<Pose>> keys, TimelineWidget w, String bone, PartControls c) {
        if (frozenRange) {
            return;
        }
        double lo = 0, hi = 0;
        for (TrackKey<Pose> k : keys) {
            double v = valueOf(k.value, bone, c);
            if (!Double.isNaN(v)) {
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
        }
        for (int px = w.trackLeftX(); px < w.right(); px += 3) {
            double v = valueAt(keys, w.msAt(px), bone, c);
            if (!Double.isNaN(v)) {
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
        }
        double pad = Math.max(5, (hi - lo) * 0.12);
        lo -= pad;
        hi += pad;
        if (hi - lo < 30) {
            double mid = (hi + lo) / 2;
            lo = mid - 15;
            hi = mid + 15;
        }
        shownMin = lo;
        shownMax = hi;
    }

    static void draw(TimelineWidget w, GuiGraphics g, EditorState editor, Actor a, int top, int h, int mouseX,
                     int mouseY) {
        Font font = Minecraft.getInstance().font;
        PartControls c = control(editor);
        String bone = editor.curveBone();
        int left = w.trackLeftX(), right = w.right();
        g.fill(left, top, right, top + h, 0x30000000);
        if (c == null) {
            return;
        }
        List<TrackKey<Pose>> keys = a.pose().keys();
        updateRange(keys, w, bone, c);
        hot = grabAt(w, editor, a, top, h, mouseX, mouseY);
        // Zero line.
        if (shownMin < 0 && shownMax > 0) {
            int zy = yOf(0, top, h);
            for (int px = left; px < right; px += 4) {
                g.fill(px, zy, Math.min(right, px + 2), zy + 1, 0x40FFFFFF);
            }
        }
        // The curve.
        int lastY = Integer.MIN_VALUE;
        for (int px = left; px < right; px++) {
            double v = valueAt(keys, w.msAt(px), bone, c);
            if (Double.isNaN(v)) {
                lastY = Integer.MIN_VALUE;
                continue;
            }
            int py = yOf(v, top, h);
            int y0 = lastY == Integer.MIN_VALUE ? py : Math.min(lastY, py), y1 = lastY == Integer.MIN_VALUE ? py : Math.max(lastY, py);
            g.fill(px, y0, px + 1, y1 + 1, Theme.ACTOR);
            lastY = py;
        }
        // Handles between keys.
        for (int i = 0; i + 1 < keys.size(); i++) {
            TrackKey<Pose> ka = keys.get(i), kb = keys.get(i + 1);
            double[] hc = handlesOf(ka);
            double va = valueOf(ka.value, bone, c), vb = valueOf(kb.value, bone, c);
            int xa = w.xAt(ka.timeMs), xb = w.xAt(kb.timeMs);
            if (hc == null || Double.isNaN(va) || Double.isNaN(vb) || xb - xa < 30 || xb < left || xa > right) {
                continue;
            }
            double dv = span(va, vb);
            int h1x = w.xAt(ka.timeMs + hc[0] * (kb.timeMs - ka.timeMs)), h1y = yOf(va + hc[1] * dv, top, h);
            int h2x = w.xAt(ka.timeMs + hc[2] * (kb.timeMs - ka.timeMs)), h2y = yOf(va + hc[3] * dv, top, h);
            boolean custom = ka.easing == Easing.CUSTOM;
            int line = Theme.withAlpha(Theme.TEXT, custom ? 0x90 : 0x40);
            drawLine(g, xa, yOf(va, top, h), h1x, h1y, line);
            drawLine(g, xb, yOf(vb, top, h), h2x, h2y, line);
            boolean hot1 = hot != null && hot.keyId() == ka.id && hot.handle() == 1;
            boolean hot2 = hot != null && hot.keyId() == ka.id && hot.handle() == 2;
            Theme.diamond(g, h1x, h1y, hot1 ? 3 : 2, hot1 ? Theme.TEXT : custom ? Theme.KEYFRAME : Theme.TEXT_DIM);
            Theme.diamond(g, h2x, h2y, hot2 ? 3 : 2, hot2 ? Theme.TEXT : custom ? Theme.KEYFRAME : Theme.TEXT_DIM);
        }
        // Key dots.
        TrackKey<?> selected = editor.selectedActorKey();
        for (TrackKey<Pose> k : keys) {
            double v = valueOf(k.value, bone, c);
            if (Double.isNaN(v)) {
                continue;
            }
            int kx = w.xAt(k.timeMs), ky = yOf(v, top, h);
            boolean isHot = hot != null && hot.keyId() == k.id && hot.handle() == 0;
            boolean own = k.value.bones().containsKey(bone);
            int col = selected == k ? Theme.KEYFRAME_SELECTED : isHot ? Theme.TEXT : own ? Theme.ACTOR : Theme.TEXT_FAINT;
            g.fill(kx - 2, ky - 2, kx + 3, ky + 3, 0xFF101318);
            g.fill(kx - 1, ky - 1, kx + 2, ky + 2, col);
        }
        // What is shown, top left (click to pick another slider of the part).
        String partName = EditorScreen.partName(bone).getString();
        String text = partName + ": " + Component.translatable("rewatch.part_control." + c.id()).getString() + "  \u25b8";
        int tw = font.width(text);
        boolean labelHot = hot != null && hot.handle() == 3;
        g.fill(left + 2, top + 2, left + 6 + tw, top + 12, 0xA0101318);
        g.drawString(font, text, left + 4, top + 3, labelHot ? Theme.TEXT : Theme.TEXT_DIM, false);
        String hint = hot == null ? null : hot.handle() == 0 ? "rewatch.curve.hint.key"
                : hot.handle() == 3 ? "rewatch.curve.hint.label" : "rewatch.curve.hint.handle";
        if (hint != null) {
            String ht = Component.translatable(hint).getString();
            int hw = font.width(ht);
            g.fill(right - hw - 6, top + h - 12, right - 2, top + h - 2, 0xA0101318);
            g.drawString(font, ht, right - hw - 4, top + h - 11, Theme.TEXT_DIM, false);
        }
    }

    private static void drawLine(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= steps; i++) {
            double u = steps == 0 ? 0 : i / (double) steps;
            int px = (int) Math.round(x0 + (x1 - x0) * u), py = (int) Math.round(y0 + (y1 - y0) * u);
            g.fill(px, py, px + 1, py + 1, color);
        }
    }

    /** What the mouse is over on the lane, or null. */
    @Nullable
    static Grab grabAt(TimelineWidget w, EditorState editor, Actor a, int top, int h, double mx, double my) {
        PartControls c = control(editor);
        if (c == null || my < top || my >= top + h || mx < w.trackLeftX() - 2 || mx > w.right() + 2) {
            return null;
        }
        Font font = Minecraft.getInstance().font;
        String bone = editor.curveBone();
        String text = EditorScreen.partName(bone).getString() + ": "
                + Component.translatable("rewatch.part_control." + c.id()).getString() + "  \u25b8";
        if (mx >= w.trackLeftX() && mx <= w.trackLeftX() + 6 + font.width(text) && my < top + 12) {
            return new Grab(-1, 3);
        }
        List<TrackKey<Pose>> keys = a.pose().keys();
        for (int i = 0; i + 1 < keys.size(); i++) {
            TrackKey<Pose> ka = keys.get(i), kb = keys.get(i + 1);
            double[] hc = handlesOf(ka);
            double va = valueOf(ka.value, bone, c), vb = valueOf(kb.value, bone, c);
            int xa = w.xAt(ka.timeMs), xb = w.xAt(kb.timeMs);
            if (hc == null || Double.isNaN(va) || Double.isNaN(vb) || xb - xa < 30) {
                continue;
            }
            double dv = span(va, vb);
            for (int hn = 1; hn <= 2; hn++) {
                int hx = w.xAt(ka.timeMs + hc[hn == 1 ? 0 : 2] * (kb.timeMs - ka.timeMs));
                int hy = yOf(va + hc[hn == 1 ? 1 : 3] * dv, top, h);
                if (Math.abs(hx - mx) <= HIT && Math.abs(hy - my) <= HIT) {
                    return new Grab(ka.id, hn);
                }
            }
        }
        for (TrackKey<Pose> k : keys) {
            double v = valueOf(k.value, bone, c);
            if (!Double.isNaN(v) && Math.abs(w.xAt(k.timeMs) - mx) <= HIT && Math.abs(yOf(v, top, h) - my) <= HIT) {
                return new Grab(k.id, 0);
            }
        }
        return null;
    }

    static void beginDrag() {
        frozenRange = true;
    }

    static void endDrag() {
        frozenRange = false;
    }

    /** Applies a drag of what was grabbed to (mx, my). Returns true when something changed. */
    static boolean drag(TimelineWidget w, EditorState editor, Actor a, Grab grab, int top, int h, double mx, double my,
                        Runnable beginEdit) {
        PartControls c = control(editor);
        if (c == null) {
            return false;
        }
        String bone = editor.curveBone();
        List<TrackKey<Pose>> keys = a.pose().keys();
        for (int i = 0; i < keys.size(); i++) {
            TrackKey<Pose> k = keys.get(i);
            if (k.id != grab.keyId() || k.value == null) {
                continue;
            }
            if (grab.handle() == 0) {
                double v = Math.max(c.min(), Math.min(c.max(), Math.round(vOf(my, top, h))));
                Pose.Bone b = k.value.bones().getOrDefault(bone, Pose.Bone.of(0, 0, 0));
                if (Math.abs(c.toSlider(b) - v) < 0.5 && k.value.bones().containsKey(bone)) {
                    return false;
                }
                beginEdit.run();
                k.value = k.value.withBone(bone, c.apply(b, v));
                return true;
            }
            if (i + 1 >= keys.size()) {
                return false;
            }
            TrackKey<Pose> kb = keys.get(i + 1);
            double va = valueOf(k.value, bone, c), vb = valueOf(kb.value, bone, c);
            if (Double.isNaN(va) || Double.isNaN(vb)) {
                return false;
            }
            double dv = span(va, vb);
            double u = Math.max(0, Math.min(1, (w.msAt(mx) - k.timeMs) / (double) (kb.timeMs - k.timeMs)));
            double val = Math.max(-1.5, Math.min(2.5, (vOf(my, top, h) - va) / dv));
            double[] hc = handlesOf(k);
            if (hc == null) {
                return false;
            }
            double[] next = java.util.Arrays.copyOf(hc, 4);
            next[grab.handle() == 1 ? 0 : 2] = Math.round(u * 100) / 100.0;
            next[grab.handle() == 1 ? 1 : 3] = Math.round(val * 100) / 100.0;
            beginEdit.run();
            k.easing = Easing.CUSTOM;
            k.curve = next;
            return true;
        }
        return false;
    }
}
