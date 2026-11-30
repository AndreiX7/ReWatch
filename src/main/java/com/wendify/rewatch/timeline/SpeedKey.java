package com.wendify.rewatch.timeline;

/**
 * A point on the speed track: from {@code timeMs} (replay time) the replay plays at {@code speed} times real time,
 * blending to the next speed key with {@code easing}. Speed 0.5 is half-speed slow motion; 4 is a fast time-lapse.
 */
public record SpeedKey(int id, long timeMs, double speed, Easing easing) {
    public static final double MIN = 0.01;
    public static final double MAX = 64.0;

    public SpeedKey {
        speed = Math.max(MIN, Math.min(MAX, speed));
    }

    public SpeedKey withTime(long newTime) {
        return new SpeedKey(id, newTime, speed, easing);
    }

    public SpeedKey withSpeed(double newSpeed) {
        return new SpeedKey(id, timeMs, newSpeed, easing);
    }

    public SpeedKey withEasing(Easing newEasing) {
        return new SpeedKey(id, timeMs, speed, newEasing);
    }
}
