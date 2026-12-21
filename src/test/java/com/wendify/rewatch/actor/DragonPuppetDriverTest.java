package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.wendify.rewatch.timeline.Xform;
import org.junit.jupiter.api.Test;

class DragonPuppetDriverTest {
    @Test
    void historyFollowsThePathTickByTick() {
        double[][] pos = new double[64][3];
        // Climbing one block per second, heading 0.
        DragonPuppetDriver.fill(pos, t -> new Xform(0, t / 1000.0, 0, 0, 0, 0), 10_000, 1f, 0, 0);
        assertEquals(10.0, pos[63][1], 1e-9);
        assertEquals(9.95, pos[62][1], 1e-9);
        assertEquals(180, Math.abs(pos[63][0]), 1e-9);
        // Half way through a tick the newest slot is half a tick ahead, so vanilla's blend lands on renderMs.
        DragonPuppetDriver.fill(pos, t -> new Xform(0, t / 1000.0, 0, 0, 0, 0), 10_000, 0.5f, 0, 0);
        double read = pos[63][1] + (pos[62][1] - pos[63][1]) * (1 - 0.5f);
        assertEquals(10.0, read, 1e-9);
    }

    @Test
    void noPathKeepsWhereItIs() {
        double[][] pos = new double[64][3];
        DragonPuppetDriver.fill(pos, t -> null, 0, 1f, 33f, 70);
        assertEquals(33, pos[0][0], 1e-9);
        assertEquals(70, pos[40][1], 1e-9);
    }
}
