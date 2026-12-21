package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.Track;
import com.wendify.rewatch.timeline.TrackKey;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import org.jetbrains.annotations.Nullable;

/** Actor lanes beyond Animation and Hide (move, mouth, look), drawn and edited by kind. */
final class ActorLanes {
    private ActorLanes() {
    }

    static List<TimelineWidget.Lane> extraLanes(Actor a) {
        return List.of();
    }

    static List<? extends TrackKey<?>> keys(TimelineWidget.ActorRow row) {
        return List.of();
    }

    static void draw(TimelineWidget w, GuiGraphics g, EditorState editor, TimelineWidget.ActorRow row, int top,
            @Nullable TimelineWidget.ActorHover hover) {
    }

    static void addKeyHere(EditorState editor, Actor a, TimelineWidget.Lane lane) {
    }

    /** Moves a key on whichever of the actor's lanes holds it. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void retime(Actor a, TrackKey<?> k, long t) {
        if (a.pose().key(k.id) != null) {
            ((Track) a.pose()).retime(k, t);
        } else if (a.hidden().key(k.id) != null) {
            ((Track) a.hidden()).retime(k, t);
        }
    }
}
