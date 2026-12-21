package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ClipsTest {
    @Test
    void sideFromYaw() {
        assertEquals(Clips.Side.FRONT, Clips.Side.of(10, 0));
        assertEquals(Clips.Side.BACK, Clips.Side.of(180, 0));
        assertEquals(Clips.Side.RIGHT, Clips.Side.of(90, 0));
        assertEquals(Clips.Side.LEFT, Clips.Side.of(270, 0));
        assertEquals(Clips.Side.FRONT, Clips.Side.of(355, 10));
    }

    @Test
    void everyClipStartsAtZeroAndRunsForward() {
        for (Clips.Clip c : Clips.Clip.values()) {
            List<Clips.Step> steps = Clips.build(c, null, 0.6, 1.8, true, Clips.Side.FRONT);
            assertFalse(steps.isEmpty(), c.id());
            assertEquals(0, steps.get(0).offsetMs(), c.id());
            for (int i = 1; i < steps.size(); i++) {
                assertTrue(steps.get(i).offsetMs() > steps.get(i - 1).offsetMs(), c.id());
            }
            Clips.Step last = steps.get(steps.size() - 1);
            assertEquals(c.holds, last.pose() != null, c.id());
        }
    }

    @Test
    void fallFlatFromTheFrontLandsOnItsBack() {
        List<Clips.Step> steps = Clips.build(Clips.Clip.FALL_FLAT, null, 0.6, 1.8, true, Clips.Side.FRONT);
        Pose end = steps.get(steps.size() - 1).pose();
        assertEquals(90, end.root().pitch(), 1e-9);
        assertEquals(Easing.HOLD, steps.get(steps.size() - 1).easing());
        List<Clips.Step> pig = Clips.build(Clips.Clip.FALL_FLAT, null, 0.9, 0.9, false, Clips.Side.FRONT);
        assertEquals(90, Math.abs(pig.get(pig.size() - 1).pose().root().roll()), 1e-9);
    }
}
