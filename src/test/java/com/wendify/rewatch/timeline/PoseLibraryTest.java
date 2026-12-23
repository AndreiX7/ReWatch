package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PoseLibraryTest {
    @Test
    void mirrorSwapsSidesAndTwiceIsTheSame() {
        Pose wave = PoseLibrary.build(PoseLibrary.Entry.WAVE, 0.6, 1.8, null);
        Pose m = PoseLibrary.mirror(wave);
        assertEquals(-160, m.bones().get("left_arm").x(), 1e-9);
        assertEquals(20, m.bones().get("left_arm").z(), 1e-9);
        assertEquals(0, m.bones().get("right_arm").x(), 1e-9);
        assertEquals(wave, PoseLibrary.mirror(m));
    }

    /** Sideways reach of a hand, from the shoulder: negative is the body's right (the game turns a part x, then y, then z). */
    private static double reach(Pose.Bone b) {
        double x = Math.toRadians(b.x()), y = Math.toRadians(b.y()), z = Math.toRadians(b.z());
        double down = Math.cos(x), back = Math.sin(x);
        return Math.cos(z) * Math.sin(y) * back - Math.sin(z) * down;
    }

    @Test
    void raisedHandsNeverCrossTheFace() {
        for (PoseLibrary.Entry e : new PoseLibrary.Entry[] {PoseLibrary.Entry.WAVE, PoseLibrary.Entry.CHEER,
                PoseLibrary.Entry.HANDS_UP, PoseLibrary.Entry.T_POSE, PoseLibrary.Entry.SHRUG}) {
            Pose p = PoseLibrary.build(e, 0.6, 1.8, null);
            assertTrue(reach(p.bones().get("right_arm")) < -0.1, e + " right hand");
            if (e != PoseLibrary.Entry.WAVE) {
                assertTrue(reach(p.bones().get("left_arm")) > 0.1, e + " left hand");
            }
        }
    }

    @Test
    void everyEntrySetsAllLimbsAndFreezes() {
        for (PoseLibrary.Entry e : PoseLibrary.Entry.values()) {
            Pose p = PoseLibrary.build(e, 0.6, 1.8, null);
            assertTrue(p.freeze(), e.name());
            assertEquals(6, p.bones().size(), e.name());
        }
        assertTrue(PoseLibrary.build(PoseLibrary.Entry.SIT, 0.6, 1.8, null).root().y() < 0);
    }

    @Test
    void armSlidersGrowOutwardOnBothSides() {
        PartControls rightOut = PartControls.of("right_arm").get(1), leftOut = PartControls.of("left_arm").get(1);
        Pose.Bone r = rightOut.apply(Pose.Bone.of(0, 0, 0), 90), l = leftOut.apply(Pose.Bone.of(0, 0, 0), 90);
        assertEquals(90, r.z(), 1e-9);
        assertEquals(-90, l.z(), 1e-9);
        assertEquals(90, leftOut.toSlider(l), 1e-9);
        PartControls raise = PartControls.of("right_arm").get(0);
        assertEquals(-120, raise.apply(Pose.Bone.of(0, 0, 0), 120).x(), 1e-9);
        assertEquals(3, PartControls.of("tail_3").size());
    }
}
