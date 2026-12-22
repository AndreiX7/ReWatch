package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SeekPlanTest {
    @Test
    void playsTheLastTwoSecondsBeforeTheTarget() {
        assertEquals(5000, SeekPlan.rebuildFrom(7000));
        assertEquals(40, SeekPlan.steps(5000, 7000).length);
        // Also when the target is between two ticks.
        assertEquals(40, SeekPlan.steps(SeekPlan.rebuildFrom(7012), 7012).length);
        assertEquals(40, SeekPlan.steps(SeekPlan.rebuildFrom(7025), 7025).length);
    }

    @Test
    void neverStartsBeforeTheRecording() {
        assertEquals(0, SeekPlan.rebuildFrom(700));
        assertEquals(14, SeekPlan.steps(0, 700).length);
        assertEquals(0, SeekPlan.steps(0, 0).length);
    }

    @Test
    void stepsAreOneTickApartAndEndOnTheTarget() {
        for (double[] range : new double[][] {{5000, 7000}, {5012, 7033}, {0, 730}, {130, 231}}) {
            double[] times = SeekPlan.steps(range[0], range[1]);
            assertEquals(range[1], times[times.length - 1]);
            assertTrue(times[0] >= range[0]);
            for (int i = 1; i < times.length; i++) {
                assertTrue(times[i] >= times[i - 1] && times[i] - times[i - 1] <= ReplaySession.TICK_MS + 1e-9);
            }
        }
    }

    @Test
    void manySmallStepsAddUpToOneLongOne() {
        int ticks = 0;
        for (double t = 1000; t < 2000; t += 10) {
            ticks += SeekPlan.steps(t, t + 10).length;
        }
        assertEquals(SeekPlan.steps(1000, 2000).length, ticks);
    }

    @Test
    void goingBackHasNoSteps() {
        assertEquals(0, SeekPlan.steps(3000, 1000).length);
    }
}
