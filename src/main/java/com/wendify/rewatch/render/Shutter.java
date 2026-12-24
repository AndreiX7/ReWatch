package com.wendify.rewatch.render;

import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.TimeMap;
import java.util.List;

/**
 * When the motion blur samples of a video frame are taken: spread evenly over the time the shutter is open, half of it
 * before the frame's moment and half after. A cut (the end of a camera hold) closes the shutter early, so a frame next
 * to it is blurred within its own shot and never shows a mix of both.
 */
final class Shutter {
    /** Two times closer than this are the same moment; only rounding is between them. */
    private static final double SAME_MS = 1e-6;

    private final TimeMap timeMap;
    /** Replay times at which the camera jumps, ascending. */
    private final long[] cuts;

    Shutter(TimeMap timeMap, List<Keyframe> keys) {
        this.timeMap = timeMap;
        this.cuts = cuts(keys);
    }

    /** The times of the keyframes that follow a hold. */
    static long[] cuts(List<Keyframe> keys) {
        long[] found = new long[Math.max(0, keys.size() - 1)];
        int n = 0;
        for (int i = 1; i < keys.size(); i++) {
            if (keys.get(i - 1).easing == Easing.HOLD) {
                found[n++] = keys.get(i).timeMs;
            }
        }
        return java.util.Arrays.copyOf(found, n);
    }

    /**
     * The replay time of one sample.
     *
     * @param frameMs the frame's moment in the video
     * @param openMs  how long the shutter is open, in video time
     */
    double sampleAt(double frameMs, double openMs, int sample, int samples) {
        double from = -openMs / 2, open = openMs;
        double moment = timeMap.replayTimeAt(Math.max(0, frameMs));
        double first = timeMap.replayTimeAt(Math.max(0, frameMs + from));
        double last = timeMap.replayTimeAt(Math.max(0, frameMs + from + open));
        double min = Double.NEGATIVE_INFINITY, max = Double.POSITIVE_INFINITY;
        for (long cut : cuts) {
            if (cut <= first || cut >= last) {
                continue;
            }
            if (cut <= moment + SAME_MS) {
                min = cut;
            } else {
                max = Math.nextDown((double) cut);
                break;
            }
        }
        if (min != Double.NEGATIVE_INFINITY || max != Double.POSITIVE_INFINITY) {
            double end = max == Double.POSITIVE_INFINITY ? from + open : timeMap.videoTimeAt(max) - frameMs;
            if (min != Double.NEGATIVE_INFINITY) {
                from = timeMap.videoTimeAt(min) - frameMs;
            }
            open = Math.max(0, end - from);
        }
        double at = timeMap.replayTimeAt(Math.max(0, frameMs + from + (sample + 0.5) * open / samples));
        return Math.max(min, Math.min(max, at));
    }
}
