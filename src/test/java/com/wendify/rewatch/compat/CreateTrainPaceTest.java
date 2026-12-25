package com.wendify.rewatch.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CreateTrainPaceTest {
    /** A wheel rolling one block per tick, told every three ticks; each message comes late by up to {@code late} ticks. */
    @Test
    void aWheelRollsEvenlyWhenMessagesComeUnevenly() {
        int[] late = {0, 2, 0, 1, 3, 0, 0, 2, 1, 0, 4, 1, 0, 0, 2, 0};
        CreateTrainPace.Pace pace = new CreateTrainPace.Pace();
        double wheel = 0;
        int told = 0;
        for (int now = 0; now < 150; now++) {
            while (told * 3 + late[told % late.length] <= now) {
                double tick = CreateTrainPace.tickOf(now, pace.tick, 3);
                pace.reached(0, told * 3 - wheel, tick, told > 0);
                pace.tick = tick;
                told++;
            }
            double step = pace.step(0, now - 2);
            wheel += step;
            pace.left[0] -= step;
            if (now > 12) {
                assertTrue(step > 0.85 && step < 1.15, "tick " + now + ": " + step);
            }
        }
        assertEquals(147, wheel, 1.5);
    }

    @Test
    void aStoppedWheelStays() {
        CreateTrainPace.Pace pace = new CreateTrainPace.Pace();
        pace.tick = 10;
        pace.reached(0, 0, 13, true);
        pace.tick = 13;
        assertEquals(0, pace.step(0, 20));
    }

    @Test
    void aLongPauseStartsAnew() {
        assertEquals(500, CreateTrainPace.tickOf(500, 100, 3));
        assertEquals(7, CreateTrainPace.tickOf(7, Double.NaN, 3));
    }
}
