package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class AttachTest {
    private static final double[] CART = {10, 64, -5, 90, 0};

    @Test
    void localAndWorldRoundTrip() {
        CameraPose world = new CameraPose(13, 66, -2, 30, -20, 4, 60);
        for (boolean turn : new boolean[] {false, true}) {
            double[] anchor = {10, 64, -5, 123, 17};
            CameraPose local = Attach.toLocal(anchor, turn, world);
            double[] v = {local.x(), local.y(), local.z(), local.yaw(), local.pitch(), local.roll()};
            Attach.toWorld(anchor, turn, v);
            assertEquals(13, v[0], 1e-9);
            assertEquals(66, v[1], 1e-9);
            assertEquals(-2, v[2], 1e-9);
            assertEquals(30, PathEvaluator.wrapDegrees(v[3]), 1e-4);
            assertEquals(-20, v[4], 1e-4);
            assertEquals(4, v[5], 1e-4);
        }
    }

    @Test
    void cameraLookingForwardAddsTheEntitysTilt() {
        // An arrow flying east (yaw -90) and diving 30 degrees; a camera on it looking ahead and 5 degrees down.
        double[] v = {0, 0, 0, 0, 5, 0};
        Attach.toWorld(new double[] {0, 0, 0, -90, 30}, true, v);
        assertEquals(-90, PathEvaluator.wrapDegrees(v[3]), 1e-6);
        assertEquals(35, v[4], 1e-6);
        assertEquals(0, v[5], 1e-6);
    }

    @Test
    void cameraLookingBackTiltsTheOtherWay() {
        // The same diving arrow with a camera looking back (a GoPro on the tip): it looks west and up.
        double[] v = {0, 0, 0, 180, 0, 0};
        Attach.toWorld(new double[] {0, 0, 0, -90, 30}, true, v);
        assertEquals(90, PathEvaluator.wrapDegrees(v[3]), 1e-6);
        assertEquals(-30, v[4], 1e-6);
        assertEquals(0, Math.abs(PathEvaluator.wrapDegrees(v[5])), 1e-6);
    }

    @Test
    void cameraLookingSidewaysRollsWithTheDive() {
        // Looking out of the side of a diving arrow: level heading, the horizon tilted by the dive.
        double[] v = {0, 0, 0, 90, 0, 0};
        Attach.toWorld(new double[] {0, 0, 0, 0, 30}, true, v);
        assertEquals(0, v[4], 1e-6);
        assertEquals(30, Math.abs(v[5]), 1e-6);
        // Looking out of the other side rolls the other way.
        double[] w = {0, 0, 0, -90, 0, 0};
        Attach.toWorld(new double[] {0, 0, 0, 0, 30}, true, w);
        assertEquals(-v[5], w[5], 1e-6);
    }

    @Test
    void turningOffsetFollowsHeading() {
        // Two blocks behind a cart facing south (yaw 0) is z - 2; once it faces west (yaw 90) it is x + 2.
        double[] v = {0, 0, -2, 0, 0};
        Attach.toWorld(CART, true, v);
        assertEquals(12, v[0], 1e-9);
        assertEquals(-5, v[2], 1e-9);
        assertEquals(90, v[3], 1e-9);
        // Without turning, the offset and direction stay as they are.
        double[] w = {0, 0, -2, 0, 0};
        Attach.toWorld(CART, false, w);
        assertEquals(10, w[0], 1e-9);
        assertEquals(-7, w[2], 1e-9);
        assertEquals(0, w[3], 1e-9);
    }

    @Test
    void historyHoldsLastPlaceAndBlends() {
        AnchorHistory h = new AnchorHistory();
        assertNull(h.raw(0));
        h.put(10, new double[] {0, 0, 0, 0, 0});
        h.put(11, new double[] {1, 0, 0, 10, 0});
        double[] mid = h.raw(525);
        assertNotNull(mid);
        assertEquals(0.5, mid[0], 1e-9);
        assertEquals(5, mid[3], 1e-9);
        // Gone after tick 11: the camera stays where it ended.
        assertEquals(1, h.raw(5000)[0], 1e-9);
    }

    @Test
    void smoothingEvensOutTurnsButNotPosition() {
        AnchorHistory h = new AnchorHistory();
        for (int t = 0; t <= 20; t++) {
            h.put(t, new double[] {t, t % 2 == 0 ? 0 : 1, 0, t < 20 ? 0 : 90, 0});
        }
        double[] rigid = h.at(1000, 0);
        double[] smooth = h.at(1000, 0.4);
        assertEquals(90, rigid[3], 1e-9);
        assertEquals(20, smooth[0], 1e-9);
        assertEquals(10, smooth[3], 1e-6);
        assertEquals(0.5, smooth[1], 0.15);
    }

    @Test
    void sameMountNeedsSameEntityAndTurn() {
        UUID id = UUID.randomUUID();
        Attach a = new Attach(id, "", false, 0, null);
        assertEquals(true, a.sameMount(a.withSmoothing(0.7)));
        assertEquals(false, a.sameMount(a.withTurn(true)));
        assertEquals(false, a.sameMount(new Attach(UUID.randomUUID(), "", false, 0, null)));
    }

    @Test
    void shipTurnsAreKeptInAnAnchor() {
        for (double[] ypr : new double[][] {{0, 0, 0}, {123, 17, -25}, {-170, -60, 40}, {90, 5, 178}}) {
            Quaterniond turn = new Quaterniond().rotationYXZ(Math.toRadians(ypr[0]), Math.toRadians(ypr[1]), Math.toRadians(ypr[2]));
            double[] anchor = Attach.anchor(1, 2, 3, turn);
            // The same place on the ship ends up where the ship itself turns it.
            Vector3d at = turn.transform(new Vector3d(40, 7, -52)).add(1, 2, 3);
            double[] v = {40, 7, -52, 0, 0, 0};
            Attach.toWorld(anchor, true, v);
            assertEquals(at.x, v[0], 1e-9);
            assertEquals(at.y, v[1], 1e-9);
            assertEquals(at.z, v[2], 1e-9);
        }
    }

    @Test
    void cameraOnABankingShipBanksWithIt() {
        // A ship that flies the way it was built facing (south) and rolls 30 degrees to one side.
        double[] anchor = Attach.anchor(0, 100, 0, new Quaterniond().rotationZ(Math.toRadians(30)));
        double[] v = {0, 0, 0, 0, 0, 0};
        Attach.toWorld(anchor, true, v);
        assertEquals(0, PathEvaluator.wrapDegrees(v[3]), 1e-6);
        assertEquals(0, v[4], 1e-6);
        assertEquals(30, Math.abs(v[5]), 1e-6);
        // Looking out along the wing, the same roll is a look up or down.
        double[] w = {0, 0, 0, 90, 0, 0};
        Attach.toWorld(anchor, true, w);
        assertEquals(30, Math.abs(w[4]), 1e-6);
        // And back: a camera put there in the world is stored as it sits on the ship.
        CameraPose local = Attach.toLocal(anchor, true, new CameraPose(w[0], w[1], w[2], (float) w[3], (float) w[4], (float) w[5], 70));
        assertEquals(90, PathEvaluator.wrapDegrees(local.yaw()), 1e-3);
        assertEquals(0, local.pitch(), 1e-3);
        assertEquals(0, PathEvaluator.wrapDegrees(local.roll()), 1e-3);
    }

    @Test
    void shipBetweenTicksAndSteadied() {
        AnchorHistory h = new AnchorHistory();
        for (int t = 0; t <= 20; t++) {
            h.put(t, Attach.anchor(t, 10 * t, 0, new Quaterniond().rotationZ(Math.toRadians(t < 20 ? 0 : 20))));
        }
        double[] half = h.raw(975);
        assertEquals(19.5, half[0], 1e-9);
        assertEquals(10, Math.abs(half[5]), 1e-6);
        // Smoothing evens out the roll but leaves the camera at the ship's own height.
        double[] steady = h.at(1000, 0.4);
        assertEquals(200, steady[1], 1e-9);
        assertEquals(2.2, Math.abs(steady[5]), 0.3);
        // An older anchor without roll next to one with it is still read.
        h.put(21, new double[] {21, 210, 0, 0, 0});
        assertEquals(20.5, h.raw(1025)[0], 1e-9);
    }
}
