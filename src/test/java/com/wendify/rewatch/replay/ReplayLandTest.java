package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.level.ChunkPos;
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

    @Test
    void nothingIsBehindAGapWithLandAllAround() {
        assertTrue(ReplayLand.behindGaps(3, -2, 16, ReplayLandTest::around).isEmpty());
    }

    @Test
    void landSeenFromOutsideIsBehindAGap() {
        var behind = ReplayLand.behindGaps(0, 20, 16, ReplayLandTest::around);
        assertTrue(behind.contains(ChunkPos.asLong(0, 16)));
        assertTrue(behind.contains(ChunkPos.asLong(-5, 8)));
        assertFalse(behind.contains(ChunkPos.asLong(0, 17)));
    }

    @Test
    void onlyLandBehindAMissingPieceIsBehindAGap() {
        var behind = ReplayLand.behindGaps(0, 0, 16, (x, z) -> x != 3 || z != 0);
        assertTrue(behind.contains(ChunkPos.asLong(4, 0)));
        assertTrue(behind.contains(ChunkPos.asLong(16, 0)));
        assertFalse(behind.contains(ChunkPos.asLong(-4, 0)));
        assertFalse(behind.contains(ChunkPos.asLong(3, 5)));
    }

    @Test
    void sectionsWithTheSurfaceStay() {
        assertEquals(4, ReplayLand.sectionsBelow(71));
        assertEquals(4, ReplayLand.sectionsBelow(64));
        assertEquals(3, ReplayLand.sectionsBelow(63));
        assertEquals(-1, ReplayLand.sectionsBelow(-1));
    }
}
