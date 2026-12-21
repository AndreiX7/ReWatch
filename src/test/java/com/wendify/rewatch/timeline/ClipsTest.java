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

    private static final List<Clips.Clip> NEW = List.of(Clips.Clip.JUMP, Clips.Clip.SIT_DOWN, Clips.Clip.STAND_UP,
            Clips.Clip.CLAP, Clips.Clip.CHEER, Clips.Clip.BOW);

    @Test
    void newClipsHaveIdsHoldsAndLimbNeeds() {
        assertEquals("jump", Clips.Clip.JUMP.id());
        assertEquals("sit_down", Clips.Clip.SIT_DOWN.id());
        assertEquals("stand_up", Clips.Clip.STAND_UP.id());
        assertEquals("clap", Clips.Clip.CLAP.id());
        assertEquals("cheer", Clips.Clip.CHEER.id());
        assertEquals("bow", Clips.Clip.BOW.id());
        assertTrue(Clips.Clip.SIT_DOWN.holds);
        for (Clips.Clip c : List.of(Clips.Clip.JUMP, Clips.Clip.STAND_UP, Clips.Clip.CLAP, Clips.Clip.CHEER, Clips.Clip.BOW)) {
            assertFalse(c.holds, c.id());
        }
        assertFalse(Clips.Clip.JUMP.needsLimbs());
        assertFalse(Clips.Clip.BOW.needsLimbs());
        assertTrue(Clips.Clip.SIT_DOWN.needsLimbs());
        assertTrue(Clips.Clip.STAND_UP.needsLimbs());
        assertTrue(Clips.Clip.CLAP.needsLimbs());
        assertTrue(Clips.Clip.CHEER.needsLimbs());
        for (Clips.Clip c : NEW) {
            assertFalse(c.directional(), c.id());
        }
    }

    @Test
    void newClipsStartFromTheGivenPose() {
        Pose start = Pose.NEUTRAL.withBone("head", Pose.Bone.of(5, 0, 0));
        for (Clips.Clip c : NEW) {
            List<Clips.Step> steps = Clips.build(c, start, 0.6, 1.8, true, Clips.Side.FRONT);
            assertSame(start, steps.get(0).pose(), c.id());
            assertTrue(steps.size() >= 3, c.id());
            Clips.Step last = steps.get(steps.size() - 1);
            assertEquals(c.holds ? Easing.HOLD : Easing.SMOOTH, last.easing(), c.id());
        }
    }

    @Test
    void jumpCrouchesRisesAndLandsScaledToTheBody() {
        List<Clips.Step> steps = Clips.build(Clips.Clip.JUMP, null, 0.6, 1.8, true, Clips.Side.FRONT);
        assertNull(steps.get(0).pose());
        double crouch = steps.get(1).pose().root().y();
        double peak = steps.stream().filter(st -> st.pose() != null).mapToDouble(st -> st.pose().root().y()).max().orElseThrow();
        double land = steps.get(steps.size() - 2).pose().root().y();
        assertTrue(crouch < 0);
        assertTrue(land < 0);
        assertEquals(1.8 * 0.32, peak, 1e-9);
        assertTrue(steps.get(1).pose().bones().containsKey("right_leg"));
        // A bigger body jumps higher, by its size.
        List<Clips.Step> big = Clips.build(Clips.Clip.JUMP, null, 1.4, 3.6, true, Clips.Side.FRONT);
        double bigPeak = big.stream().filter(st -> st.pose() != null).mapToDouble(st -> st.pose().root().y()).max().orElseThrow();
        assertEquals(2 * peak, bigPeak, 1e-9);
    }

    @Test
    void limblessBodiesGetRootOnlyJumpAndBow() {
        for (Clips.Clip c : List.of(Clips.Clip.JUMP, Clips.Clip.BOW)) {
            List<Clips.Step> steps = Clips.build(c, null, 0.9, 0.9, false, Clips.Side.FRONT);
            boolean moves = false;
            for (Clips.Step st : steps) {
                if (st.pose() != null) {
                    assertTrue(st.pose().bones().isEmpty(), c.id());
                    moves |= !st.pose().root().isIdentity();
                }
            }
            assertTrue(moves, c.id());
        }
    }

    @Test
    void sitDownEndsHeldLikeSitAndStandUpBeginsSeated() {
        List<Clips.Step> sit = Clips.build(Clips.Clip.SIT, null, 0.6, 1.8, true, Clips.Side.FRONT);
        List<Clips.Step> down = Clips.build(Clips.Clip.SIT_DOWN, null, 0.6, 1.8, true, Clips.Side.FRONT);
        assertEquals(sit.get(sit.size() - 1).pose(), down.get(down.size() - 1).pose());
        assertEquals(Easing.HOLD, down.get(down.size() - 1).easing());
        List<Clips.Step> up = Clips.build(Clips.Clip.STAND_UP, null, 0.6, 1.8, true, Clips.Side.FRONT);
        assertEquals(sit.get(sit.size() - 1).pose(), up.get(0).pose());
        assertNull(up.get(up.size() - 1).pose());
    }

    @Test
    void clapBringsTheHandsInAndOutRepeatedly() {
        List<Clips.Step> steps = Clips.build(Clips.Clip.CLAP, null, 0.6, 1.8, true, Clips.Side.FRONT);
        int shut = 0;
        for (Clips.Step st : steps) {
            if (st.pose() != null && st.pose().bones().get("right_arm").y() < 0) {
                shut++;
                assertTrue(st.pose().bones().get("left_arm").y() > 0);
                assertTrue(st.pose().bones().get("right_arm").x() < -45);
            }
        }
        assertEquals(5, shut);
    }

    @Test
    void cheerRaisesBothArmsAndBowKeepsTheHips() {
        List<Clips.Step> cheer = Clips.build(Clips.Clip.CHEER, null, 0.6, 1.8, true, Clips.Side.FRONT);
        Pose up = cheer.get(1).pose();
        assertTrue(up.bones().get("right_arm").x() < -150);
        assertTrue(up.bones().get("left_arm").x() < -150);
        List<Clips.Step> bow = Clips.build(Clips.Clip.BOW, null, 0.6, 1.8, true, Clips.Side.FRONT);
        Pose.Root r = bow.get(1).pose().root();
        assertTrue(r.pitch() < 0, "bends forward");
        assertEquals(-r.pitch(), bow.get(1).pose().bones().get("right_leg").x(), 1e-9);
        // The hip (0.42 of the height up) stays where it was: pitch about the feet, then the root shift.
        double hip = 1.8 * 0.42, a = Math.toRadians(r.pitch());
        double hipY = hip * Math.cos(a) + r.y();
        double hipZ = hip * Math.sin(a) - r.z();
        assertEquals(hip, hipY, 1e-9);
        assertEquals(0, hipZ, 1e-9);
    }
}
