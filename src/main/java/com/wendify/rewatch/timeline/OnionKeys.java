package com.wendify.rewatch.timeline;

import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Which keys the onion skin shows around the playhead: the nearest key strictly before it and the nearest strictly
 * after it. A key at the playhead (within half a millisecond, as {@link PoseBlend} counts it) is neither: the real
 * entity already shows it. A side whose nearest key is a "no pose" key (value null) shows nothing, rather than reaching
 * past it to an older pose. Pure maths, no Minecraft.
 */
public final class OnionKeys {
    /** Half a millisecond either way counts as "at the playhead", like {@link PoseBlend#at}. */
    static final double AT = 0.5;

    /** The keys to ghost; either may be null for no ghost on that side. Non-null keys always have a value. */
    public record Around<T>(@Nullable TrackKey<T> before, @Nullable TrackKey<T> after) {
        public static final Around<?> NONE = new Around<>(null, null);

        public boolean isEmpty() {
            return before == null && after == null;
        }
    }

    private OnionKeys() {
    }

    /** The previous and next keys around a time (the list need not be sorted). */
    @SuppressWarnings("unchecked")
    public static <T> Around<T> around(@Nullable List<TrackKey<T>> keys, double timeMs) {
        if (keys == null || keys.isEmpty()) {
            return (Around<T>) Around.NONE;
        }
        TrackKey<T> before = null, after = null;
        for (TrackKey<T> k : keys) {
            if (k == null) {
                continue;
            }
            if (k.timeMs < timeMs - AT) {
                if (before == null || k.timeMs >= before.timeMs) {
                    before = k;
                }
            } else if (k.timeMs > timeMs + AT) {
                if (after == null || k.timeMs < after.timeMs) {
                    after = k;
                }
            }
        }
        if (before != null && before.value == null) {
            before = null;
        }
        if (after != null && after.value == null) {
            after = null;
        }
        return new Around<>(before, after);
    }
}
