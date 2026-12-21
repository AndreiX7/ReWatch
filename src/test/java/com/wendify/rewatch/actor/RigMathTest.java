package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.wendify.rewatch.timeline.Pose;
import org.junit.jupiter.api.Test;

class RigMathTest {
    private static final double EPS = 1e-5;

    @Test
    void overrideFullWeightReplacesTheGameAngle() {
        assertEquals(Math.toRadians(45), RigMath.blend(1.2f, 45, Pose.Mode.OVERRIDE, 1), EPS);
        assertEquals(Math.toRadians(270), RigMath.blend(0f, 270, Pose.Mode.OVERRIDE, 1), EPS);
    }

    @Test
    void overrideZeroWeightKeepsTheGameAngle() {
        assertEquals(0.7f, RigMath.blend(0.7f, 90, Pose.Mode.OVERRIDE, 0), EPS);
    }

    @Test
    void overrideHalfWeightIsHalfway() {
        assertEquals(Math.toRadians(45), RigMath.blend(0f, 90, Pose.Mode.OVERRIDE, 0.5), EPS);
    }

    @Test
    void overrideTakesTheShortWayRound() {
        // From 170 degrees to -170 degrees is 20 degrees forward, not 340 back.
        float game = (float) Math.toRadians(170);
        assertEquals(Math.toRadians(180), RigMath.blend(game, -170, Pose.Mode.OVERRIDE, 0.5), 1e-4);
    }

    @Test
    void additiveAddsScaledAngle() {
        assertEquals(0.5 + Math.toRadians(30), RigMath.blend(0.5f, 60, Pose.Mode.ADDITIVE, 0.5), EPS);
        assertEquals(0.5 + Math.toRadians(60), RigMath.blend(0.5f, 60, Pose.Mode.ADDITIVE, 1), EPS);
    }

    @Test
    void weightIsClamped() {
        assertEquals(Math.toRadians(60), RigMath.blend(0f, 60, Pose.Mode.ADDITIVE, 3), EPS);
        assertEquals(0.25f, RigMath.blend(0.25f, 60, Pose.Mode.ADDITIVE, -1), EPS);
    }

    @Test
    void wrapStaysInHalfOpenRange() {
        assertEquals(0, RigMath.wrap(Math.PI * 4), EPS);
        assertEquals(-Math.PI, RigMath.wrap(Math.PI), EPS);
        assertEquals(Math.PI / 2, RigMath.wrap(-Math.PI * 1.5), EPS);
    }

    @Test
    void snakeCase() {
        assertEquals("right_hind_leg", RigMath.snake("rightHindLeg"));
        assertEquals("head", RigMath.snake("head"));
        assertEquals("right_head", RigMath.snake("right_head"));
        assertEquals("neck_1", RigMath.snake("neck1"));
    }
}
