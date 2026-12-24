package com.wendify.rewatch.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.PathEvaluator;
import com.wendify.rewatch.timeline.TimeMap;
import com.wendify.rewatch.timeline.Timeline;
import org.junit.jupiter.api.Test;

class ShutterTest {
    private static final int SAMPLES = 8;

    /** Two still shots, at x = 0 and x = 100, with a cut between them. */
    private static Timeline twoShots(long cutMs) {
        Timeline t = new Timeline();
        t.addKeyframe(0, new CameraPose(0, 64, 0, 0, 0, 0, 70)).easing = Easing.HOLD;
        t.addKeyframe(cutMs, new CameraPose(100, 64, 0, 0, 0, 0, 70)).easing = Easing.HOLD;
        t.addKeyframe(4000, new CameraPose(100, 64, 0, 0, 0, 0, 70));
        return t;
    }

    @Test
    void noFrameMixesTwoShots() {
        for (double speed : new double[] {0.25, 1, 3.1}) {
            for (long cut = 1990; cut <= 2010; cut++) {
                Timeline t = twoShots(cut);
                t.setSpeedKey(0, speed);
                TimeMap map = new TimeMap(t, 0, 4000);
                Shutter shutter = new Shutter(map, t.keyframes());
                PathEvaluator path = new PathEvaluator(t);
                double before = -1;
                int frames = (int) (map.videoDurationMs() / 1000 * 60);
                for (int f = 0; f < frames; f++) {
                    double first = path.evaluate(shutter.sampleAt(f * 1000.0 / 60, 1000.0 / 60, 0, SAMPLES), null).x();
                    for (int s = 0; s < SAMPLES; s++) {
                        double at = shutter.sampleAt(f * 1000.0 / 60, 1000.0 / 60, s, SAMPLES);
                        assertEquals(first, path.evaluate(at, null).x(), "cut " + cut + ", speed " + speed + ", frame " + f);
                        assertTrue(at >= before, "time never runs backwards");
                        before = at;
                    }
                }
            }
        }
    }

    @Test
    void awayFromCutsTheSamplesFillTheWholeShutter() {
        Timeline t = twoShots(2000);
        TimeMap map = new TimeMap(t, 0, 4000);
        Shutter shutter = new Shutter(map, t.keyframes());
        for (int s = 0; s < SAMPLES; s++) {
            assertEquals(1000 - 5 + (s + 0.5) * 10 / SAMPLES, shutter.sampleAt(1000, 10, s, SAMPLES), 1e-6);
        }
    }

    @Test
    void aCutClosesTheShutterOnItsSideOnly() {
        Timeline t = twoShots(2003);
        Shutter shutter = new Shutter(new TimeMap(t, 0, 4000), t.keyframes());
        // The frame at 2000 belongs to the first shot: open from 1995 to the cut.
        assertEquals(1995 + 0.5 * 8 / SAMPLES, shutter.sampleAt(2000, 10, 0, SAMPLES), 1e-6);
        assertEquals(1995 + 7.5 * 8 / SAMPLES, shutter.sampleAt(2000, 10, 7, SAMPLES), 1e-6);
        // The frame at 2004 belongs to the second: open from the cut to 2009.
        assertEquals(2003 + 0.5 * 6 / SAMPLES, shutter.sampleAt(2004, 10, 0, SAMPLES), 1e-6);
        assertEquals(2003 + 7.5 * 6 / SAMPLES, shutter.sampleAt(2004, 10, 7, SAMPLES), 1e-6);
    }

    @Test
    void onlyTheEndOfAHoldIsACut() {
        Timeline t = twoShots(2000);
        t.keyframes().get(1).easing = Easing.LINEAR;
        assertArrayEquals(new long[] {2000}, Shutter.cuts(t.keyframes()));
        assertArrayEquals(new long[0], Shutter.cuts(new Timeline().keyframes()));
    }
}
