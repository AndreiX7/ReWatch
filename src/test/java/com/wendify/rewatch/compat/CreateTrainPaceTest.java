package com.wendify.rewatch.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
                pace.reached(0, told * 3 - wheel, pace.begin(CreateTrainPace.tickOf(now, pace.tick, 3, pace.rolled(0, told * 3 - wheel))), false);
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
        pace.reached(0, 0, pace.begin(13), false);
        assertEquals(0, pace.step(0, 20));
    }

    @Test
    void aLongPauseStartsAnew() {
        assertEquals(500, CreateTrainPace.tickOf(500, 100, 3, Double.NaN));
        assertEquals(7, CreateTrainPace.tickOf(7, Double.NaN, 3, Double.NaN));
    }

    @Test
    void aWheelPutOnItsPlaceKeepsItsSpeed() {
        CreateTrainPace.Pace pace = new CreateTrainPace.Pace();
        pace.tick = 10;
        pace.left[0] = -1;
        pace.reached(0, 2, pace.begin(13), false);
        assertEquals(1, pace.speed[0]);
        // Track broke; Create finds no way to the next place and puts the wheel there. It belongs two ticks behind.
        pace.reached(0, 0, pace.begin(16), true);
        assertEquals(1, pace.speed[0]);
        assertEquals(-2, pace.step(0, 14));
    }

    @Test
    void theCarsOfATrainShareTheirTicks() {
        CreateTrainPace.Rounds train = new CreateTrainPace.Rounds();
        CreateTrainPace.Pace[] cars = {new CreateTrainPace.Pace(), new CreateTrainPace.Pace(), new CreateTrainPace.Pace()};
        // On time, late, much later, and earlier again after a jump back.
        for (double arriving : new double[] {100, 103, 108, 109, 140, 143, 60, 63}) {
            double first = train.tickFor(cars[0], arriving, 3, Double.NaN);
            assertEquals(first, train.tickFor(cars[1], arriving + 0.2, 3, Double.NaN));
            assertEquals(first, train.tickFor(cars[2], arriving + 0.4, 3, Double.NaN));
            assertEquals(arriving, first, 3);
        }
    }

    @Test
    void withoutAKnownSpeedCreateRollsTheWheels() {
        CreateTrainPace.Pace pace = new CreateTrainPace.Pace();
        pace.reached(0, 3, pace.begin(50), false);
        assertFalse(pace.even);
        pace.reached(0, 3, pace.begin(53), false);
        assertTrue(pace.even);
        pace.reached(0, 3, pace.begin(20), false);
        assertFalse(pace.even);
    }

    /** The server froze for half a second and then sent what it had missed in one go. */
    @Test
    void aWheelRollsOnWhileTheServerIsFrozen() {
        CreateTrainPace.Pace pace = new CreateTrainPace.Pace();
        double wheel = 0;
        int told = 0;
        for (int now = 0; now < 120; now++) {
            // The server's own time: it stands still, and then it catches up.
            double server = now < 50 ? now : now < 61 ? 50 : Math.min(now, 50 + (now - 61) * 2.2);
            while (told * 3 <= server) {
                pace.reached(0, told * 3 - wheel, pace.begin(CreateTrainPace.tickOf(now, pace.tick, 3, pace.rolled(0, told * 3 - wheel))), false);
                told++;
            }
            double step = pace.step(0, now - 2);
            wheel += step;
            pace.left[0] -= step;
            if (now > 12) {
                assertTrue(step > 0.7 && step < 1.3, "tick " + now + ": " + step);
            }
        }
    }

    @Test
    void anUncoupledCarGoesOnWhereItWas() {
        CreateTrainPace.Rounds train = new CreateTrainPace.Rounds();
        CreateTrainPace.Rounds alone = new CreateTrainPace.Rounds();
        CreateTrainPace.Pace car = new CreateTrainPace.Pace();
        car.tick = train.tickFor(car, 100, 3, Double.NaN);
        car.tick = train.tickFor(car, 103, 3, Double.NaN);
        assertEquals(106, alone.tickFor(car, 108, 3, Double.NaN), 0.1);
    }

    @Test
    void aTrainNotSeenForAWhileIsNotLate() {
        assertEquals(103, CreateTrainPace.tickOf(115, 100, 3, 3.2));
        assertEquals(115, CreateTrainPace.tickOf(115, 100, 3, 15.4));
    }
}
