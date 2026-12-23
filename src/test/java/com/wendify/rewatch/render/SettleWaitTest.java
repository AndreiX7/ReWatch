package com.wendify.rewatch.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SettleWaitTest {
    @Test
    void aReadyMomentIsTakenAtOnce() {
        SettleWait wait = new SettleWait();
        wait.begin(1_000);
        assertFalse(wait.hold(true, 1_000), "no extra frame when the land is there");
        assertEquals(0, wait.givenUp());
    }

    @Test
    void aMomentIsHeldUntilTheLandIsThere() {
        SettleWait wait = new SettleWait();
        wait.begin(0);
        for (long now = 0; now < SettleWait.LIMIT_MS; now += 100) {
            assertTrue(wait.hold(false, now), "at " + now + " ms");
        }
        assertFalse(wait.hold(true, SettleWait.LIMIT_MS + 5));
        assertEquals(0, wait.givenUp());
    }

    @Test
    void oneVerySlowFrameDoesNotUseUpTheWait() {
        SettleWait wait = new SettleWait();
        wait.begin(0);
        assertTrue(wait.hold(false, SettleWait.LIMIT_MS * 2), "drawn only once so far");
        assertFalse(wait.hold(true, SettleWait.LIMIT_MS * 2 + 10));
        assertEquals(0, wait.givenUp());
    }

    @Test
    void afterGivingUpTheNextWaitsAreShortUntilOneIsReady() {
        SettleWait wait = new SettleWait();
        assertEquals(SettleWait.LIMIT_MS, giveUpAfter(wait));
        assertEquals(SettleWait.LIMIT_AFTER_GIVING_UP_MS, giveUpAfter(wait));
        assertEquals(2, wait.givenUp());
        wait.begin(0);
        assertFalse(wait.hold(true, 0));
        assertEquals(SettleWait.LIMIT_MS, giveUpAfter(wait));
        assertEquals(3, wait.givenUp());
    }

    private static long giveUpAfter(SettleWait wait) {
        wait.begin(0);
        long now = 0;
        while (wait.hold(false, now)) {
            now += 100;
        }
        return now;
    }
}
