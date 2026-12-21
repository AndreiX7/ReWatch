package com.wendify.rewatch.client.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GizmoMathTest {
    private static final double EPS = 1e-9;

    @Test
    void rayHitsTheNearFaceOfABoxAhead() {
        assertEquals(4, GizmoMath.rayBox(0, 0, 0, 0, 0, 1, -1, -1, 4, 1, 1, 6), EPS);
    }

    @Test
    void rayMissesABoxBesideIt() {
        assertEquals(GizmoMath.MISS, GizmoMath.rayBox(0, 0, 0, 0, 0, 1, 2, -1, 4, 3, 1, 6), EPS);
    }

    @Test
    void rayMissesABoxBehindIt() {
        assertEquals(GizmoMath.MISS, GizmoMath.rayBox(0, 0, 0, 0, 0, 1, -1, -1, -6, 1, 1, -4), EPS);
    }

    @Test
    void rayFromInsideHitsAtZero() {
        assertEquals(0, GizmoMath.rayBox(0, 0, 0, 1, 0, 0, -1, -1, -1, 1, 1, 1), EPS);
    }

    @Test
    void rayParallelToASlabOutsideItMisses() {
        assertEquals(GizmoMath.MISS, GizmoMath.rayBox(0, 5, 0, 1, 0, 0, 2, -1, -1, 4, 1, 1), EPS);
    }

    @Test
    void diagonalRayEntersWhereTheLastSlabOpens() {
        double t = GizmoMath.rayBox(0, 0, 0, 1, 1, 0, 2, 3, -1, 10, 10, 1);
        assertEquals(3, t, EPS); // x opens at 2, y at 3: inside both only from 3
    }

    @Test
    void segmentDistanceToTheMiddleAndPastTheEnd() {
        assertEquals(2, GizmoMath.segmentDistance(5, 2, 0, 0, 10, 0), EPS);
        assertEquals(5, GizmoMath.segmentDistance(13, 4, 0, 0, 10, 0), EPS);
        assertEquals(1, GizmoMath.segmentDistance(1, 1, 1, 0, 1, 0), EPS); // a segment of zero length
    }

    @Test
    void sweepIsTheAngleTurnedAroundTheCentre() {
        assertEquals(90, GizmoMath.sweepDegrees(0, 0, 1, 0, 0, 1), EPS);
        assertEquals(-90, GizmoMath.sweepDegrees(0, 0, 0, 1, 1, 0), EPS);
        assertEquals(45, GizmoMath.sweepDegrees(10, 10, 12, 10, 12, 12), EPS);
    }

    @Test
    void sweepTakesTheShortWayAcrossTheSeam() {
        // From just above the negative x axis to just below it is a small turn, not almost a full one.
        double a = Math.toRadians(170), b = Math.toRadians(-170);
        assertEquals(20, GizmoMath.sweepDegrees(0, 0, Math.cos(a), Math.sin(a), Math.cos(b), Math.sin(b)), 1e-6);
    }

    @Test
    void sweepAtTheCentreIsZero() {
        assertEquals(0, GizmoMath.sweepDegrees(3, 3, 3, 3, 5, 5), EPS);
    }

    @Test
    void dragFollowingQToTIsPositive() {
        // q lands right of the centre, t below it (screen y down): q to t sweeps +90 in screen angles.
        assertEquals(30, GizmoMath.ringDragDegrees(0, 0, 10, 0, 0, 10, 10, 0,
                10 * Math.cos(Math.toRadians(30)), 10 * Math.sin(Math.toRadians(30))), 1e-6);
    }

    @Test
    void dragAgainstQToTIsNegative() {
        assertEquals(-30, GizmoMath.ringDragDegrees(0, 0, 10, 0, 0, 10,
                10 * Math.cos(Math.toRadians(30)), 10 * Math.sin(Math.toRadians(30)), 10, 0), 1e-6);
    }

    @Test
    void aRingSeenFromBehindTurnsTheOtherWay() {
        // The same mouse move, with t on the other side of q (the axis now faces away, or the model is mirrored).
        double x1 = 10 * Math.cos(Math.toRadians(30)), y1 = 10 * Math.sin(Math.toRadians(30));
        assertEquals(-30, GizmoMath.ringDragDegrees(0, 0, 10, 0, 0, -10, 10, 0, x1, y1), 1e-6);
    }

    @Test
    void ringRadiusIsNineTenthsOfTheBiggestSideButNeverTiny() {
        assertEquals(0.45, GizmoMath.ringRadius(0.5, 0.1), EPS);
        assertEquals(0.1, GizmoMath.ringRadius(0.05, 0.1), EPS);
    }
}
