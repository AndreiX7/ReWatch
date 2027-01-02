package com.wendify.rewatch.replay;

/**
 * Tells which tick of the server's ship counter a replay time shows. The recording holds that counter with the time it
 * arrived; arrivals are uneven, so a line through the last second of them gives an even clock. Flying ships (Sable) are
 * then drawn where they were at that tick, whether the replay plays, crawls, stands still or is being exported.
 */
final class ShipClock {
    /** How much of the past the line goes through. */
    static final double WINDOW_MS = 1050;
    /** How many ticks ships are shown behind the newest message, so that there is always a place to move towards. */
    static final double BEHIND = 2;
    private static final double TICK_MS = 50;
    /** With fewer messages than this the server's speed is not worked out but taken as normal. */
    private static final int ENOUGH = 6;

    private double[] times = new double[64];
    private int[] ticks = new int[64];
    private int size;

    void reset() {
        size = 0;
    }

    boolean isEmpty() {
        return size == 0;
    }

    void note(double timeMs, int tick) {
        if (size > 0 && (tick < ticks[size - 1] || timeMs < times[size - 1])) {
            // Another world's counter, or an earlier moment: what was known says nothing about it.
            size = 0;
        }
        if (size > 0 && tick == ticks[size - 1]) {
            return;
        }
        int old = 0;
        while (old < size - 1 && times[old] < timeMs - 2 * WINDOW_MS) {
            old++;
        }
        if (old > 0 && (old > 32 || size == times.length)) {
            size -= old;
            System.arraycopy(times, old, times, 0, size);
            System.arraycopy(ticks, old, ticks, 0, size);
        }
        if (size == times.length) {
            times = java.util.Arrays.copyOf(times, size * 2);
            ticks = java.util.Arrays.copyOf(ticks, size * 2);
        }
        times[size] = timeMs;
        ticks[size++] = tick;
    }

    /** @return the tick to show at that time, or NaN when nothing is known */
    double pointer(double timeMs) {
        int last = size - 1;
        while (last >= 0 && times[last] > timeMs) {
            last--;
        }
        if (last < 0) {
            return Double.NaN;
        }
        double newest = times[last];
        double sumTime = 0, sumTick = 0;
        int n = 0;
        // Measured back from the newest message, so that a line is still there after the server has gone quiet.
        for (int i = last; i >= 0 && times[i] >= newest - WINDOW_MS; i--, n++) {
            sumTime += times[i] - newest;
            sumTick += ticks[i] - ticks[last];
        }
        double meanTime = sumTime / n, meanTick = sumTick / n;
        double slope = 1 / TICK_MS;
        if (n >= ENOUGH) {
            double across = 0, along = 0;
            for (int i = last; i > last - n; i--) {
                double dt = times[i] - newest - meanTime;
                across += dt * (ticks[i] - ticks[last] - meanTick);
                along += dt * dt;
            }
            if (along > 0) {
                slope = Math.max(0.2, Math.min(across / along * TICK_MS, 2)) / TICK_MS;
            }
        }
        double tick = ticks[last] + meanTick + slope * (timeMs - newest - meanTime) - BEHIND;
        // Ships at rest send nothing: they end at their last place.
        return Math.min(tick, ticks[last]);
    }
}
