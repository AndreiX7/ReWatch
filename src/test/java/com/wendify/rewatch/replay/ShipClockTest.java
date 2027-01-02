package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class ShipClockTest {
    private static ShipClock filled(double from, double to, double msPerTick, double jitter) {
        ShipClock clock = new ShipClock();
        Random random = new Random(7);
        int tick = 1000;
        for (double t = from; t <= to; t += msPerTick) {
            clock.note(t + random.nextDouble() * jitter, tick++);
        }
        return clock;
    }

    @Test
    void knowsNothingWithoutMessages() {
        assertTrue(Double.isNaN(new ShipClock().pointer(500)));
        assertTrue(Double.isNaN(filled(1000, 2000, 50, 0).pointer(900)));
    }

    @Test
    void oneMessageIsEnough() {
        ShipClock clock = new ShipClock();
        clock.note(1000, 40);
        assertEquals(40 - ShipClock.BEHIND, clock.pointer(1000), 1e-9);
        assertEquals(40 - ShipClock.BEHIND + 1, clock.pointer(1050), 1e-9);
    }

    @Test
    void runsEvenlyThroughUnevenArrivals() {
        ShipClock clock = new ShipClock();
        Random random = new Random(3);
        double before = Double.NaN;
        for (int i = 0; i < 400; i++) {
            clock.note(i * 50 + random.nextDouble() * 40, 1000 + i);
            double now = clock.pointer(i * 50 + 40);
            if (i > 40) {
                assertEquals(1, now - before, 0.12);
            }
            before = now;
        }
    }

    @Test
    void followsASlowServer() {
        ShipClock clock = filled(0, 5000, 100, 0);
        assertEquals(0.5, clock.pointer(4950) - clock.pointer(4900), 0.01);
    }

    @Test
    void endsAtTheLastPlaceWhenShipsRest() {
        ShipClock clock = filled(0, 2000, 50, 0);
        assertEquals(1040, clock.pointer(2100), 1e-6);
        assertEquals(1040, clock.pointer(60_000), 1e-9);
    }

    @Test
    void startsAgainAfterARest() {
        ShipClock clock = filled(0, 2000, 50, 0);
        clock.note(60_000, 2200);
        assertEquals(2200 - ShipClock.BEHIND, clock.pointer(60_000), 1e-9);
    }

    @Test
    void forgetsAnotherWorldsCounter() {
        ShipClock clock = filled(0, 2000, 50, 0);
        clock.note(2050, 5);
        assertEquals(5 - ShipClock.BEHIND, clock.pointer(2050), 1e-9);
    }

    @Test
    void sameAfterAJumpAsWhenPlaying() {
        ShipClock played = filled(0, 60_000, 50, 0);
        ShipClock jumped = new ShipClock();
        for (int i = 1160; i <= 1200; i++) {
            jumped.note(i * 50, 1000 + i);
        }
        assertEquals(played.pointer(60_000), jumped.pointer(60_000), 1e-6);
    }
}
