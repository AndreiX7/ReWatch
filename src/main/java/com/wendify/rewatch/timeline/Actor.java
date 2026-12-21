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
    /** Puppets: what the entity is (null for recorded actors). */
    @Nullable
    public PuppetSpec puppet;
    /** Puppets: where it stands over time. */
    final Track<Xform> move;
    /** Mouth lane: a shape from each key on (a key with no shape takes the mouth away). */
    final Track<MouthShape> mouth;
    public MouthStyle mouthStyle = MouthStyle.FINE;
    /** Look lane: whom the head turns to. */
    final Track<Look> look;

    Actor(Timeline owner, int id, UUID entity, Kind kind, String name) {
        this.id = id;
        this.entity = entity;
        this.kind = kind;
        this.name = name;
        this.pose = new Track<>(owner);
        this.hidden = new Track<>(owner);
        this.move = new Track<>(owner);
        this.mouth = new Track<>(owner);
        this.look = new Track<>(owner);
    }

    public Track<Look> look() {
        return look;
    }

    /**
     * The look at a time: the target of the last key at or before it, with its amount blended toward the next key
     * (a no-look key blends to 0). Null where the head is the game's.
     */
    @Nullable
    public Look lookAt(double timeMs) {
        java.util.List<TrackKey<Look>> keys = look.keys();
        TrackKey<Look> a = look.before(timeMs);
        if (a == null) {
            return null;
        }
        int i = keys.indexOf(a);
        TrackKey<Look> b = i + 1 < keys.size() ? keys.get(i + 1) : null;
        if (b == null || a.easing == Easing.HOLD) {
            return a.value;
        }
        double u = a.blend(timeMs, b.timeMs);
        double wa = a.value == null ? 0 : a.value.weight(), wb = b.value == null ? 0 : b.value.weight();
        Look target = a.value != null ? a.value : b.value;
        if (target == null) {
            return null;
        }
        if (a.value != null && b.value != null && (a.value.target() != b.value.target() || a.value.actorId() != b.value.actorId())) {
            // A new target: hold this one, then turn at the key.
            return a.value;
        }
        double w = wa + (wb - wa) * u;
        return w <= 1e-4 ? null : target.withWeight(w);
    }

    public Track<MouthShape> mouth() {
        return mouth;
    }

    /** The mouth at a time, or null where there is none (before the first key, or after a no-mouth key). */
    @Nullable
    public MouthShape mouthAt(double timeMs) {
        TrackKey<MouthShape> k = mouth.before(timeMs);
        return k == null ? null : k.value;
    }

    public Track<Xform> move() {
        return move;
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
        if (k == null) {
            k = hidden.key(keyId);
        }
        if (k == null) {
            k = move.key(keyId);
        }
        if (k == null) {
            k = mouth.key(keyId);
        }
        return k != null ? k : look.key(keyId);
    }

    Actor copy(Timeline owner) {
        Actor a = new Actor(owner, id, entity, kind, name);
        a.visible = visible;
        a.puppet = puppet;
        move.copyInto(a.move);
        mouth.copyInto(a.mouth);
        look.copyInto(a.look);
        a.mouthStyle = mouthStyle;
        pose.copyInto(a.pose);
        hidden.copyInto(a.hidden);
        return a;
    }
}
