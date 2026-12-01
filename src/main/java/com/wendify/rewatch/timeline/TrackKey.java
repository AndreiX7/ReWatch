package com.wendify.rewatch.timeline;

import java.util.Arrays;
import org.jetbrains.annotations.Nullable;

/**
 * A key on one of the effect tracks (lens, shake): a value at a replay time, and how it blends into the next key.
 *
 * @param <T> the value type; null means the effect is off from here
 */
public final class TrackKey<T> {
    public int id;
    public long timeMs;
    @Nullable
    public T value;
    public Easing easing = Easing.SMOOTH;
    /** Control values (x1, y1, x2, y2) for {@link Easing#CUSTOM}. */
    public double[] curve = {0.42, 0.0, 0.58, 1.0};

    public TrackKey(int id, long timeMs, @Nullable T value) {
        this.id = id;
        this.timeMs = timeMs;
        this.value = value;
    }

    public TrackKey<T> copy() {
        TrackKey<T> k = new TrackKey<>(id, timeMs, value);
        k.easing = easing;
        k.curve = Arrays.copyOf(curve, 4);
        return k;
    }

    /**
     * How far from this key to the next one a moment is, after easing (0 at this key, 1 at the next). "Smooth" eases
     * gently in and out here, since a value (unlike a camera path) has nothing to flow through.
     */
    public double blend(double timeMs, long nextTimeMs) {
        if (nextTimeMs <= this.timeMs) {
            return 1;
        }
        double u = Math.max(0, Math.min(1, (timeMs - this.timeMs) / (double) (nextTimeMs - this.timeMs)));
        return easing == Easing.SMOOTH ? u * u * (3 - 2 * u) : easing.apply(u, curve);
    }
}
