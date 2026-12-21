package com.wendify.rewatch.timeline;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * A camera timeline for one recording. Everything sits on one time axis, the replay's own time in milliseconds: camera
 * keyframes, the speed track and the export range. Changing anything bumps {@link #version()} so caches can refresh.
 */
public final class Timeline {
    public String name = "Main";
    private final List<Keyframe> keyframes = new ArrayList<>();
    private final List<SpeedKey> speedKeys = new ArrayList<>();
    private final List<Marker> markers = new ArrayList<>();
    /** Depth of field: focus and aperture keys (a null value keeps everything sharp from there). */
    private final Track<Focus> lens = new Track<>(this);
    /** Camera shake keys (a null value keeps the camera steady from there). */
    private final Track<Shake> shake = new Track<>(this);
    /** Colour grade keys (a null value is the plain picture from there). */
    private final Track<Grade> grade = new Track<>(this);
    /** Entities this timeline animates (poses, puppets, mouths). */
    private final List<Actor> actors = new ArrayList<>();
    /** Voice lines on the Audio lane. */
    private final List<VoiceLine> voices = new ArrayList<>();
    /** Export range; null means the first / last keyframe (or the whole recording when there are none). */
    @Nullable
    public Long inMs;
    @Nullable
    public Long outMs;
    /** Time of day to show instead of the recorded one (0..24000 ticks), or null for as recorded. */
    @Nullable
    public Integer dayTime;
    /** Weather to show instead of the recorded one: "clear", "rain" or "thunder", or null for as recorded. */
    @Nullable
    public String weather;
    private int nextId = 1;
    private int version;

    public int version() {
        return version;
    }

    public void touch() {
        version++;
    }

    public int newId() {
        return nextId++;
    }

    public void ensureNextIdAbove(int id) {
        nextId = Math.max(nextId, id + 1);
    }

    // ------------------------------------------------------------------ camera keyframes

    public List<Keyframe> keyframes() {
        return keyframes;
    }

    public Keyframe addKeyframe(long timeMs, CameraPose pose) {
        Keyframe existing = keyframeAt(timeMs);
        if (existing != null) {
            existing.pose = pose;
            touch();
            return existing;
        }
        Keyframe k = new Keyframe(newId(), timeMs, pose);
        keyframes.add(k);
        sortKeyframes();
        return k;
    }

    public void addKeyframe(Keyframe k) {
        ensureNextIdAbove(k.id);
        keyframes.add(k);
        sortKeyframes();
    }

    public boolean removeKeyframe(int id) {
        boolean removed = keyframes.removeIf(k -> k.id == id);
        if (removed) {
            touch();
        }
        return removed;
    }

    @Nullable
    public Keyframe keyframe(int id) {
        for (Keyframe k : keyframes) {
            if (k.id == id) {
                return k;
            }
        }
        return null;
    }

    /** The keyframe exactly at this time, if any (within one millisecond). */
    @Nullable
    public Keyframe keyframeAt(long timeMs) {
        for (Keyframe k : keyframes) {
            if (Math.abs(k.timeMs - timeMs) <= 1) {
                return k;
            }
        }
        return null;
    }

    /** Moves a keyframe in time; keyframes never share a time, so it stops one millisecond short of a neighbour. */
    public void retime(Keyframe k, long newTime) {
        long t = Math.max(0, newTime);
        for (Keyframe other : keyframes) {
            if (other != k && other.timeMs == t) {
                t += t >= k.timeMs ? -1 : 1;
            }
        }
        k.timeMs = t;
        sortKeyframes();
    }

    public void sortKeyframes() {
        keyframes.sort(Comparator.comparingLong(k -> k.timeMs));
        touch();
    }

    @Nullable
    public Keyframe previousKeyframe(long timeMs) {
        Keyframe best = null;
        for (Keyframe k : keyframes) {
            if (k.timeMs < timeMs - 1) {
                best = k;
            }
        }
        return best;
    }

    @Nullable
    public Keyframe nextKeyframe(long timeMs) {
        for (Keyframe k : keyframes) {
            if (k.timeMs > timeMs + 1) {
                return k;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ effect tracks

    public Track<Focus> lens() {
        return lens;
    }

    public Track<Shake> shake() {
        return shake;
    }

    public Track<Grade> grade() {
        return grade;
    }

    // ------------------------------------------------------------------ actors

    public List<Actor> actors() {
        return actors;
    }

    public Actor addActor(java.util.UUID entity, Actor.Kind kind, String name) {
        Actor a = new Actor(this, newId(), entity, kind, name);
        actors.add(a);
        touch();
        return a;
    }

    /** Adds an actor as loaded (keeps its id). */
    public Actor loadActor(int id, java.util.UUID entity, Actor.Kind kind, String name) {
        ensureNextIdAbove(id);
        Actor a = new Actor(this, id, entity, kind, name);
        actors.add(a);
        return a;
    }

    @Nullable
    public Actor actor(int id) {
        for (Actor a : actors) {
            if (a.id == id) {
                return a;
            }
        }
        return null;
    }

    @Nullable
    public Actor actorFor(java.util.UUID entity) {
        for (Actor a : actors) {
            if (a.entity.equals(entity)) {
                return a;
            }
        }
        return null;
    }

    /** The actor that owns a key on one of its lanes. */
    @Nullable
    public Actor actorOfKey(int keyId) {
        for (Actor a : actors) {
            if (a.key(keyId) != null) {
                return a;
            }
        }
        return null;
    }

    public List<VoiceLine> voices() {
        return voices;
    }

    public VoiceLine addVoice(String file, String name, long startMs, long lengthMs) {
        VoiceLine v = new VoiceLine(newId(), file, name, startMs, lengthMs);
        voices.add(v);
        touch();
        return v;
    }

    /** Adds a voice line as loaded (keeps its id). */
    public VoiceLine loadVoice(int id, String file, String name, long startMs, long lengthMs) {
        ensureNextIdAbove(id);
        VoiceLine v = new VoiceLine(id, file, name, startMs, lengthMs);
        voices.add(v);
        return v;
    }

    @Nullable
    public VoiceLine voice(int id) {
        for (VoiceLine v : voices) {
            if (v.id == id) {
                return v;
            }
        }
        return null;
    }

    public boolean removeVoice(int id) {
        boolean removed = voices.removeIf(v -> v.id == id);
        if (removed) {
            touch();
        }
        return removed;
    }

    /** Adds a puppet actor with a new UUID (fixed for good, so the camera can attach to it). */
    public Actor addPuppet(PuppetSpec spec, String name) {
        Actor a = addActor(java.util.UUID.randomUUID(), Actor.Kind.PUPPET, name);
        a.puppet = spec;
        return a;
    }

    public boolean removeActor(int id) {
        boolean removed = actors.removeIf(a -> a.id == id);
        if (removed) {
            touch();
        }
        return removed;
    }

    // ------------------------------------------------------------------ speed track

    public List<SpeedKey> speedKeys() {
        return speedKeys;
    }

    public SpeedKey setSpeedKey(long timeMs, double speed) {
        for (int i = 0; i < speedKeys.size(); i++) {
            SpeedKey s = speedKeys.get(i);
            if (Math.abs(s.timeMs() - timeMs) <= 1) {
                SpeedKey replaced = s.withSpeed(speed);
                speedKeys.set(i, replaced);
                touch();
                return replaced;
            }
        }
        SpeedKey key = new SpeedKey(newId(), timeMs, speed, Easing.EASE_IN_OUT);
        speedKeys.add(key);
        sortSpeedKeys();
        return key;
    }

    public void replaceSpeedKey(SpeedKey key) {
        speedKeys.removeIf(s -> s.id() == key.id());
        ensureNextIdAbove(key.id());
        speedKeys.add(key);
        sortSpeedKeys();
    }

    public boolean removeSpeedKey(int id) {
        boolean removed = speedKeys.removeIf(s -> s.id() == id);
        if (removed) {
            touch();
        }
        return removed;
    }

    public void sortSpeedKeys() {
        speedKeys.sort(Comparator.comparingLong(SpeedKey::timeMs));
        touch();
    }

    /** Playback speed at a replay time: 1 without speed keys, otherwise blended between the keys around it. */
    public double speedAt(double timeMs) {
        if (speedKeys.isEmpty()) {
            return 1.0;
        }
        SpeedKey first = speedKeys.getFirst();
        if (timeMs <= first.timeMs()) {
            return first.speed();
        }
        for (int i = 0; i < speedKeys.size() - 1; i++) {
            SpeedKey a = speedKeys.get(i), b = speedKeys.get(i + 1);
            if (timeMs < b.timeMs()) {
                if (a.easing() == Easing.HOLD) {
                    return a.speed();
                }
                double u = (timeMs - a.timeMs()) / (double) Math.max(1, b.timeMs() - a.timeMs());
                double e = a.easing().apply(u, null);
                return a.speed() + (b.speed() - a.speed()) * e;
            }
        }
        return speedKeys.getLast().speed();
    }

    // ------------------------------------------------------------------ markers and range

    public List<Marker> markers() {
        return markers;
    }

    public void addMarker(Marker marker) {
        markers.add(marker);
        markers.sort(Comparator.comparingLong(Marker::timeMs));
        touch();
    }

    /** Start of the export range: the in point, else the first keyframe, else 0. */
    public long rangeStart() {
        if (inMs != null) {
            return inMs;
        }
        return keyframes.isEmpty() ? 0 : keyframes.getFirst().timeMs;
    }

    /** End of the export range: the out point, else the last keyframe, else the recording's end. */
    public long rangeEnd(long recordingDuration) {
        if (outMs != null) {
            return outMs;
        }
        return keyframes.size() < 2 ? recordingDuration : keyframes.getLast().timeMs;
    }

    public Timeline copy() {
        Timeline t = new Timeline();
        t.name = name;
        for (Keyframe k : keyframes) {
            t.keyframes.add(k.copy());
        }
        t.speedKeys.addAll(speedKeys);
        lens.copyInto(t.lens);
        shake.copyInto(t.shake);
        grade.copyInto(t.grade);
        t.markers.addAll(markers);
        for (Actor a : actors) {
            t.actors.add(a.copy(t));
        }
        for (VoiceLine v : voices) {
            t.voices.add(v.copy());
        }
        t.inMs = inMs;
        t.outMs = outMs;
        t.dayTime = dayTime;
        t.weather = weather;
        t.nextId = nextId;
        t.version = version + 1;
        return t;
    }
}
