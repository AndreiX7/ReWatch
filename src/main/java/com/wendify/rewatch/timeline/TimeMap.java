package com.wendify.rewatch.timeline;

/**
 * Converts between video time and replay time over an export range, following the timeline's speed track: one
 * second of video covers {@code speed} seconds of replay. Built once per export (or preview) from a table of the
 * video time reached at evenly spaced replay times.
 */
public final class TimeMap {
    private static final double STEP_MS = 2.0;

    private final long startMs;
    private final long endMs;
    /** Video milliseconds elapsed at replay time {@code startMs + i * STEP_MS}. */
    private final double[] videoAt;

    public TimeMap(Timeline timeline, long startMs, long endMs) {
        this.startMs = startMs;
        this.endMs = Math.max(startMs, endMs);
        int steps = (int) Math.ceil((this.endMs - startMs) / STEP_MS);
        videoAt = new double[steps + 1];
        for (int i = 1; i <= steps; i++) {
            double mid = startMs + (i - 0.5) * STEP_MS;
            videoAt[i] = videoAt[i - 1] + STEP_MS / timeline.speedAt(mid);
        }
    }

    public long startMs() {
        return startMs;
    }

    public long endMs() {
        return endMs;
    }

    /** Length of the resulting video in milliseconds. */
    public double videoDurationMs() {
        double lastStepVideo = videoAt[videoAt.length - 1];
        double covered = (videoAt.length - 1) * STEP_MS;
        double overshoot = covered - (endMs - startMs);
        if (overshoot <= 0 || videoAt.length < 2) {
            return lastStepVideo;
        }
        double perStep = videoAt[videoAt.length - 1] - videoAt[videoAt.length - 2];
        return lastStepVideo - perStep * (overshoot / STEP_MS);
    }

    /** Replay time shown at a video time. */
    public double replayTimeAt(double videoMs) {
        if (videoMs <= 0) {
            return startMs;
        }
        int lo = 0, hi = videoAt.length - 1;
        if (videoMs >= videoAt[hi]) {
            return Math.min(endMs, startMs + hi * STEP_MS);
        }
        while (lo < hi - 1) {
            int mid = (lo + hi) >>> 1;
            if (videoAt[mid] <= videoMs) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double span = videoAt[hi] - videoAt[lo];
        double f = span <= 0 ? 0 : (videoMs - videoAt[lo]) / span;
        return Math.min(endMs, startMs + (lo + f) * STEP_MS);
    }

    /** Video time at which a replay time is shown. */
    public double videoTimeAt(double replayMs) {
        double pos = (replayMs - startMs) / STEP_MS;
        if (pos <= 0) {
            return 0;
        }
        int i = (int) Math.floor(pos);
        if (i >= videoAt.length - 1) {
            return videoAt[videoAt.length - 1];
        }
        return videoAt[i] + (videoAt[i + 1] - videoAt[i]) * (pos - i);
    }
}
