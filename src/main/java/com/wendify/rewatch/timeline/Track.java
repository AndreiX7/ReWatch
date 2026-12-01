package com.wendify.rewatch.timeline;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/** The keys of one effect track, kept in time order. Ids come from the owning timeline so they are unique across it. */
public final class Track<T> {
    private final Timeline owner;
    private final List<TrackKey<T>> keys = new ArrayList<>();

    Track(Timeline owner) {
        this.owner = owner;
    }

    public List<TrackKey<T>> keys() {
        return keys;
    }

    public boolean isEmpty() {
        return keys.isEmpty();
    }

    /** Sets the value at a time: replaces the key already there, else adds one. */
    public TrackKey<T> set(long timeMs, @Nullable T value) {
        TrackKey<T> at = at(timeMs);
        if (at != null) {
            at.value = value;
            owner.touch();
            return at;
        }
        TrackKey<T> k = new TrackKey<>(owner.newId(), timeMs, value);
        keys.add(k);
        sort();
        return k;
    }

    /** Adds a key as it is (loading, undo). */
    public void add(TrackKey<T> key) {
        owner.ensureNextIdAbove(key.id);
        keys.add(key);
        sort();
    }

    @Nullable
    public TrackKey<T> at(long timeMs) {
        for (TrackKey<T> k : keys) {
            if (Math.abs(k.timeMs - timeMs) <= 1) {
                return k;
            }
        }
        return null;
    }

    @Nullable
    public TrackKey<T> key(int id) {
        for (TrackKey<T> k : keys) {
            if (k.id == id) {
                return k;
            }
        }
        return null;
    }

    /** The last key at or before a time. */
    @Nullable
    public TrackKey<T> before(double timeMs) {
        TrackKey<T> best = null;
        for (TrackKey<T> k : keys) {
            if (k.timeMs <= timeMs + 1) {
                best = k;
            }
        }
        return best;
    }

    public boolean remove(int id) {
        boolean removed = keys.removeIf(k -> k.id == id);
        if (removed) {
            owner.touch();
        }
        return removed;
    }

    /** Moves a key in time; keys never share a time. */
    public void retime(TrackKey<T> k, long newTime) {
        long t = Math.max(0, newTime);
        for (TrackKey<T> other : keys) {
            if (other != k && other.timeMs == t) {
                t += t >= k.timeMs ? -1 : 1;
            }
        }
        k.timeMs = t;
        sort();
    }

    public void sort() {
        keys.sort(Comparator.comparingLong(k -> k.timeMs));
        owner.touch();
    }

    void copyInto(Track<T> other) {
        for (TrackKey<T> k : keys) {
            other.keys.add(k.copy());
        }
    }
}
