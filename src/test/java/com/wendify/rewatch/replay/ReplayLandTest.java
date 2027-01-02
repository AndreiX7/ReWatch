package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ReplayLandTest {
    /** Land 16 chunks around the recorded player at chunk 0, 0. */
    private static boolean around(int x, int z) {
        return Math.abs(x) <= 16 && Math.abs(z) <= 16;
    }

    @Test
    void reachesToTheEdgeFromTheMiddle() {
        assertEquals(16 * 16 + 8, ReplayLand.reach(8, 8, 32, ReplayLandTest::around), 1e-9);
    }

    @Test
    void reachesLessFarFromACameraAwayFromThePlayer() {
        // 100 blocks behind: the land ends at z = 272.
        assertEquals(172, ReplayLand.reach(8, 100, 32, ReplayLandTest::around), 1e-9);
    }

    @Test
    void nothingAroundTheCamera() {
        assertEquals(0, ReplayLand.reach(8, 5000, 32, ReplayLandTest::around), 1e-9);
    }

    @Test
    void aHoleCountsAndCornersAreMeasuredStraight() {
        assertEquals(Math.hypot(3 * 16 - 8, 4 * 16 - 8), ReplayLand.reach(8, 8, 32, (x, z) -> x != 3 || z != 4), 1e-9);
    }

    @Test
    void endlessLandIsLimited() {
        assertEquals(32 * 16, ReplayLand.reach(8, 8, 32, (x, z) -> true), 1e-9);
    }

    @Test
    void keepsLandInASquareAroundTheCentre() {
        assertTrue(ReplayLand.keeps(5, 5, 32, 37, -27));
        assertFalse(ReplayLand.keeps(5, 5, 32, 38, 5));
    }
}
