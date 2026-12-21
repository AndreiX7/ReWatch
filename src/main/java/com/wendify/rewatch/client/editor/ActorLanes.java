package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.Track;
import com.wendify.rewatch.timeline.TrackKey;
import com.wendify.rewatch.timeline.Xform;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.Nullable;

/** Actor lanes beyond Animation and Hide (Move for puppets; mouth and look later), drawn and edited by kind. */
final class ActorLanes {
    private ActorLanes() {
    }

    static List<TimelineWidget.Lane> extraLanes(Actor a, EditorState editor) {
        java.util.List<TimelineWidget.Lane> out = new java.util.ArrayList<>();
        if (editor.curveShown(a)) {
            out.add(TimelineWidget.Lane.CURVE);
        }
        if (a.kind == Actor.Kind.PUPPET) {
            out.add(TimelineWidget.Lane.MOVE);
        }
        // The mouth lane while it matters: the actor is selected, or it has mouth keys.
        if (editor.selectedActor() == a || !a.mouth().isEmpty()) {
            out.add(TimelineWidget.Lane.MOUTH);
        }
        if (editor.selectedActor() == a || !a.look().isEmpty()) {
            out.add(TimelineWidget.Lane.LOOK);
        }
        return out;
    }

    static List<? extends TrackKey<?>> keys(TimelineWidget.ActorRow row) {
        return switch (row.lane()) {
            case MOVE -> row.actor().move().keys();
            case MOUTH -> row.actor().mouth().keys();
            case LOOK -> row.actor().look().keys();
            default -> List.of();
        };
    }

    static void draw(TimelineWidget w, GuiGraphics g, EditorState editor, TimelineWidget.ActorRow row, int top,
            @Nullable TimelineWidget.ActorHover hover) {
        int h = row.lane().height, mid = top + h / 2;
        TrackKey<?> selected = editor.selectedActorKey();
        if (row.lane() == TimelineWidget.Lane.LOOK) {
            List<TrackKey<com.wendify.rewatch.timeline.Look>> keys = row.actor().look().keys();
            for (int i = 0; i < keys.size(); i++) {
                TrackKey<com.wendify.rewatch.timeline.Look> k = keys.get(i);
                int kx = w.xAt(k.timeMs);
                if (k.value != null && i + 1 < keys.size()) {
                    g.fill(kx, mid - 1, w.xAt(keys.get(i + 1).timeMs), mid + 1, Theme.withAlpha(Theme.ACTOR, 0x60));
                } else if (k.value != null) {
                    g.fill(kx, mid - 1, w.right(), mid + 1, Theme.withAlpha(Theme.ACTOR, 0x40));
                }
            }
            for (TrackKey<com.wendify.rewatch.timeline.Look> k : keys) {
                boolean hovered = hover != null && hover.key() == k;
                w.drawKey(g, w.xAt(k.timeMs), mid, k.easing, selected == k, hovered, k.value == null ? Theme.TEXT_FAINT : Theme.ACTOR);
            }
        } else if (row.lane() == TimelineWidget.Lane.MOUTH) {
            List<TrackKey<com.wendify.rewatch.timeline.MouthShape>> keys = row.actor().mouth().keys();
            int right = w.right();
            for (int i = 0; i < keys.size(); i++) {
                TrackKey<com.wendify.rewatch.timeline.MouthShape> k = keys.get(i);
                if (k.value == null) {
                    continue;
                }
                int kx = w.xAt(k.timeMs), nx = i + 1 < keys.size() ? w.xAt(keys.get(i + 1).timeMs) : Math.min(right, kx + 6);
                // Taller for a wider-open mouth.
                int open = Math.max(1, Math.round(k.value.jawAngle() / 0.6f * (h - 5)));
                g.fill(kx, mid + (h - 4) / 2 - open, Math.max(kx + 1, nx - 1), mid + (h - 4) / 2,
                        Theme.withAlpha(Theme.MOUTH, selected == k ? 0xFF : 0xA0));
            }
            for (TrackKey<com.wendify.rewatch.timeline.MouthShape> k : keys) {
                boolean hovered = hover != null && hover.key() == k;
                if (hovered || selected == k) {
                    g.fill(w.xAt(k.timeMs) - 1, top + 1, w.xAt(k.timeMs) + 1, top + h - 1, selected == k ? Theme.KEYFRAME_SELECTED : Theme.TEXT);
                }
            }
        } else if (row.lane() == TimelineWidget.Lane.MOVE) {
            List<TrackKey<Xform>> keys = row.actor().move().keys();
            for (int i = 0; i + 1 < keys.size(); i++) {
                TrackKey<Xform> k = keys.get(i);
                int kx = w.xAt(k.timeMs), nx = w.xAt(keys.get(i + 1).timeMs);
                if (k.easing == Easing.HOLD) {
                    for (int dx = kx; dx < nx; dx += 4) {
                        g.fill(dx, mid, Math.min(nx, dx + 2), mid + 1, Theme.withAlpha(Theme.ACTOR, 0x90));
                    }
                } else {
                    g.fill(kx, mid - 1, nx, mid + 1, Theme.withAlpha(Theme.ACTOR, 0x70));
                }
            }
            for (TrackKey<Xform> k : keys) {
                boolean hovered = hover != null && hover.key() == k;
                w.drawKey(g, w.xAt(k.timeMs), mid, k.easing, selected == k, hovered, Theme.ACTOR);
            }
        }
    }

    static void addKeyHere(EditorState editor, Actor a, TimelineWidget.Lane lane) {
        if (lane == TimelineWidget.Lane.MOVE) {
            editor.addMoveKeyHere(a, null);
        } else if (lane == TimelineWidget.Lane.MOUTH) {
            editor.addMouthKeyHere(a);
        } else if (lane == TimelineWidget.Lane.LOOK) {
            editor.addLookKeyHere(a, com.wendify.rewatch.timeline.Look.camera());
        }
    }

    /** Moves a key on whichever of the actor's lanes holds it. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void retime(Actor a, TrackKey<?> k, long t) {
        if (a.pose().key(k.id) != null) {
            ((Track) a.pose()).retime(k, t);
        } else if (a.hidden().key(k.id) != null) {
            ((Track) a.hidden()).retime(k, t);
        } else if (a.move().key(k.id) != null) {
            ((Track) a.move()).retime(k, t);
        } else if (a.mouth().key(k.id) != null) {
            ((Track) a.mouth()).retime(k, t);
        } else if (a.look().key(k.id) != null) {
            ((Track) a.look()).retime(k, t);
        }
    }
}
