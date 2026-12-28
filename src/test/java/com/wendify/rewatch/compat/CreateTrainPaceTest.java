package com.wendify.rewatch.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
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
                pace.reached(0, told * 3 - wheel, pace.begin(CreateTrainPace.tickOf(now, pace.tick, 3, pace.rolled(0, told * 3 - wheel), 0.02)), false);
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
        assertEquals(500, CreateTrainPace.tickOf(500, 100, 3, Double.NaN, 0.02));
        assertEquals(7, CreateTrainPace.tickOf(7, Double.NaN, 3, Double.NaN, 0.02));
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

    /** A jump lands just before a place is told. The one from the snapshot is almost three ticks old by then. */
    @Test
    void afterAJumpTheTrainIsNotLeftAhead() {
        CreateTrainPace.Rounds train = new CreateTrainPace.Rounds();
        CreateTrainPace.Pace car = new CreateTrainPace.Pace();
        double wheel = 48;
        double told = 48;
        double next = 51;
        for (int now = 0; now < 60; now++) {
            double time = 50.7 + now;
            boolean first = now == 0;
            if (first || next <= time) {
                double arriving = first ? time : next;
                told = first ? 48 : next;
                double distance = told - wheel;
                car.reached(0, distance, car.begin(train.tickFor(car, arriving, 3, car.rolled(0, distance))), false);
                next += first ? 0 : 3;
            }
            double step = car.even ? car.step(0, time - 2) : Math.min(1, car.left[0]);
            wheel += step;
            car.left[0] -= step;
            if (now > 3) {
                assertEquals(time - 2, wheel, 0.1, "tick " + now);
                assertEquals(1, step, 0.05, "tick " + now);
            }
        }
    }

    @Test
    void aLateFirstPlaceIsForgottenSoon() {
        CreateTrainPace.Rounds train = new CreateTrainPace.Rounds();
        CreateTrainPace.Pace car = new CreateTrainPace.Pace();
        double tick = 0;
        for (int i = 0; i < 20; i++) {
            car.tick = tick = train.tickFor(car, 100 + 3 * i + (i == 1 ? 2 : 0), 3, Double.NaN);
        }
        assertEquals(157, tick, 0.2);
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
                pace.reached(0, told * 3 - wheel, pace.begin(CreateTrainPace.tickOf(now, pace.tick, 3, pace.rolled(0, told * 3 - wheel), 0.02)), false);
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

    /** Every train is told its places in its own rhythm; the wheels must not notice the change. */
    @Test
    void anUncoupledCarRollsOnInItsNewRhythm() {
        // The first place after uncoupling, and the one after which the new rhythm starts: by ticks since the last one.
        for (int[] steps : new int[][] {{3, 1}, {3, 2}, {3, 3}, {1, 3}, {2, 1}, {1, 1}, {0, 2}, {3, 0}, {4, 3}}) {
            CreateTrainPace.Rounds train = new CreateTrainPace.Rounds();
            CreateTrainPace.Rounds alone = new CreateTrainPace.Rounds();
            CreateTrainPace.Pace car = new CreateTrainPace.Pace();
            double wheel = 98;
            int next = 100;
            int told = 0;
            for (int now = 100; now < 220; now++) {
                while (next <= now) {
                    double distance = next - wheel;
                    double tick = (told < 20 ? train : alone).tickFor(car, now + 0.6, 3, car.rolled(0, distance));
                    car.reached(0, distance, car.begin(tick), false);
                    next += told == 19 ? steps[0] : told == 20 ? steps[1] : 3;
                    told++;
                }
                double step = car.even ? car.step(0, now + 0.6 - 2) : Math.min(1, car.left[0]);
                wheel += step;
                car.left[0] -= step;
                if (now > 110) {
                    assertEquals(1, step, 0.1, steps[0] + ", " + steps[1] + " at " + now);
                    assertEquals(now - 2, wheel, 0.7, steps[0] + ", " + steps[1] + " at " + now);
                }
            }
        }
    }

    @Test
    void aCarUncoupledWhileStandingFindsItsRhythmBeforeItRolls() {
        CreateTrainPace.Rounds alone = new CreateTrainPace.Rounds();
        CreateTrainPace.Pace car = new CreateTrainPace.Pace();
        car.tick = 100;
        double tick = 0;
        for (int arriving = 103; arriving < 180; arriving += arriving == 103 ? 1 : 3) {
            tick = car.tick = alone.tickFor(car, arriving, 3, Double.NaN);
        }
        assertEquals(179, tick, 0.5);
    }

    @Test
    void aTrainNotSeenForAWhileIsNotLate() {
        assertEquals(103, CreateTrainPace.tickOf(115, 100, 3, 3.2, 0.02));
        assertEquals(115, CreateTrainPace.tickOf(115, 100, 3, 15.4, 0.02));
    }

    /** After a jump a car is another object with the same number: what is known must not go when the old one does. */
    @Test
    void aCarThatIsMadeAnewStartsAnew() {
        record Car(int id) {
        }
        Car before = new Car(7);
        Car after = new Car(7);
        CreateTrainPace.Pace pace = CreateTrainPace.paceOf(before);
        assertSame(pace, CreateTrainPace.paceOf(before));
        assertNotSame(pace, CreateTrainPace.paceOf(after));
    }

    @Test
    void aNewCarOfARollingTrainIsNotARoundBehind() {
        CreateTrainPace.Rounds train = new CreateTrainPace.Rounds();
        CreateTrainPace.Pace old = new CreateTrainPace.Pace();
        for (int i = 0; i < 20; i++) {
            old.tick = train.tickFor(old, 100 + 3 * i, 3, Double.NaN);
        }
        // The next round comes a little early, and the first to hear of it is new.
        CreateTrainPace.Pace first = new CreateTrainPace.Pace();
        CreateTrainPace.Pace second = new CreateTrainPace.Pace();
        double tick = train.tickFor(first, 159.8, 3, Double.NaN);
        assertEquals(160, tick, 0.1);
        assertEquals(tick, train.tickFor(second, 159.9, 3, Double.NaN));
    }
}
