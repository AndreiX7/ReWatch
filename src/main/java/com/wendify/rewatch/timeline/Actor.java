package com.wendify.rewatch.timeline;

import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * An entity the timeline animates: a recorded one (a mob or player from the recording, found by UUID) or a puppet
 * that exists only in the replay. Its lanes are ordinary tracks, so they share keys, easing and undo with the rest.
 */
public final class Actor {
    public enum Kind {
        RECORDED, PUPPET;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        public static Kind byId(String id) {
            return "puppet".equals(id) ? PUPPET : RECORDED;
        }
    }

    public final int id;
    public UUID entity;
    public Kind kind;
    public String name;
    /** The eye toggle: off shows the entity as recorded, as if it were not animated. */
    public boolean visible = true;
    /** Animation lane: pose keys (null = back to the game's own animation from there). */
    final Track<Pose> pose;
    /** Recorded actors: true hides the entity from there, false shows it again. */
    final Track<Boolean> hidden;

    Actor(Timeline owner, int id, UUID entity, Kind kind, String name) {
        this.id = id;
        this.entity = entity;
        this.kind = kind;
        this.name = name;
        this.pose = new Track<>(owner);
        this.hidden = new Track<>(owner);
    }

    public Track<Pose> pose() {
        return pose;
    }

    public Track<Boolean> hidden() {
        return hidden;
    }

    /** Whether the entity is hidden at a time: the last hide key at or before it says so. */
    public boolean hiddenAt(double timeMs) {
        TrackKey<Boolean> k = hidden.before(timeMs);
        return k != null && Boolean.TRUE.equals(k.value);
    }

    @Nullable
    public TrackKey<?> key(int keyId) {
        TrackKey<?> k = pose.key(keyId);
        return k != null ? k : hidden.key(keyId);
    }

    Actor copy(Timeline owner) {
        Actor a = new Actor(owner, id, entity, kind, name);
        a.visible = visible;
        pose.copyInto(a.pose);
        hidden.copyInto(a.hidden);
        return a;
    }
}
