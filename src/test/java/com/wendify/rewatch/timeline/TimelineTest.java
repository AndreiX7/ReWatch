package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class TimelineTest {
    private static CameraPose pose(double x, float yaw) {
        return new CameraPose(x, 64, 0, yaw, 0, 0, 70);
    }

    @Test
    void easingsStartAtZeroAndEndAtOne() {
        for (Easing e : Easing.values()) {
            if (e == Easing.HOLD) {
                continue;
            }
            assertEquals(0, e.apply(0, new double[] {0.25, 0.1, 0.25, 1}), 1e-9, e.name());
            assertEquals(1, e.apply(1, new double[] {0.25, 0.1, 0.25, 1}), 1e-9, e.name());
        }
        assertEquals(0.5, Easing.EASE_IN_OUT.apply(0.5, null), 1e-9);
        assertTrue(Easing.EASE_IN.apply(0.2, null) < 0.2);
        assertTrue(Easing.EASE_OUT.apply(0.2, null) > 0.2);
    }

    @Test
    void cubicBezierMatchesLinearForDiagonalHandles() {
        for (double t = 0; t <= 1; t += 0.05) {
            assertEquals(t, Easing.cubicBezier(t, 0.25, 0.25, 0.75, 0.75), 1e-5);
        }
        // CSS "ease-in-out" is symmetric around the middle.
        assertEquals(0.5, Easing.cubicBezier(0.5, 0.42, 0, 0.58, 1), 1e-5);
    }

    @Test
    void pathPassesThroughKeyframes() {
        Timeline t = new Timeline();
        t.addKeyframe(0, pose(0, 0));
        t.addKeyframe(1000, pose(10, 90));
        t.addKeyframe(3000, pose(50, 180));
        t.addKeyframe(4000, pose(20, 0));
        PathEvaluator ev = new PathEvaluator(t);
        assertEquals(0, ev.evaluate(0, null).x(), 1e-9);
        assertEquals(10, ev.evaluate(1000, null).x(), 1e-9);
        assertEquals(50, ev.evaluate(3000, null).x(), 1e-9);
        assertEquals(20, ev.evaluate(4000, null).x(), 1e-9);
        assertEquals(20, ev.evaluate(9000, null).x(), 1e-9);
    }

    @Test
    void smoothPathHasContinuousSpeedAcrossUnevenKeyframes() {
        Timeline t = new Timeline();
        t.addKeyframe(0, pose(0, 0));
        t.addKeyframe(500, pose(5, 0));
        t.addKeyframe(3000, pose(40, 0));
        PathEvaluator ev = new PathEvaluator(t);
        double h = 0.5;
        double before = (ev.evaluate(500, null).x() - ev.evaluate(500 - h, null).x()) / h;
        double after = (ev.evaluate(500 + h, null).x() - ev.evaluate(500, null).x()) / h;
        assertEquals(before, after, 1e-3);
    }

    @Test
    void easeInOutStopsAtBothEnds() {
        Timeline t = new Timeline();
        Keyframe a = t.addKeyframe(0, pose(0, 0));
        t.addKeyframe(1000, pose(10, 0));
        a.easing = Easing.EASE_IN_OUT;
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        double startSpeed = ev.evaluate(1, null).x() - ev.evaluate(0, null).x();
        double midSpeed = ev.evaluate(501, null).x() - ev.evaluate(500, null).x();
        assertTrue(startSpeed < midSpeed / 50, "start " + startSpeed + " mid " + midSpeed);
    }

    @Test
    void yawTurnsTheShortWayRound() {
        Timeline t = new Timeline();
        t.addKeyframe(0, pose(0, 170));
        Keyframe b = t.addKeyframe(1000, pose(0, -170));
        t.keyframes().getFirst().shape = Keyframe.PathShape.LINEAR;
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        float mid = ev.evaluate(500, null).yaw();
        assertEquals(180, Math.abs(mid), 1e-3);
        assertNotNull(b);
    }

    @Test
    void holdCutsAtTheNextKeyframe() {
        Timeline t = new Timeline();
        Keyframe a = t.addKeyframe(0, pose(0, 0));
        t.addKeyframe(1000, pose(10, 0));
        a.easing = Easing.HOLD;
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        assertEquals(0, ev.evaluate(999, null).x(), 1e-9);
        assertEquals(10, ev.evaluate(1000, null).x(), 1e-9);
    }

    @Test
    void constantSpeedMovesEvenly() {
        Timeline t = new Timeline();
        Keyframe a = t.addKeyframe(0, pose(0, 0));
        t.addKeyframe(200, pose(1, 0));
        t.addKeyframe(1200, pose(30, 0));
        t.addKeyframe(1400, pose(31, 0));
        Keyframe mid = t.keyframes().get(1);
        mid.constantSpeed = true;
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        double q1 = ev.evaluate(450, null).x() - ev.evaluate(200, null).x();
        double q2 = ev.evaluate(700, null).x() - ev.evaluate(450, null).x();
        assertEquals(q1, q2, 0.05);
        assertNotNull(a);
    }

    @Test
    void attachAddsEntityPosition() {
        Timeline t = new Timeline();
        UUID pig = UUID.randomUUID();
        Keyframe a = t.addKeyframe(0, new CameraPose(0, 2, -3, 0, 0, 0, 70));
        Keyframe b = t.addKeyframe(1000, new CameraPose(0, 2, -3, 0, 0, 0, 70));
        a.attach = new Attach(pig, "Pig", false, 0, null);
        b.attach = new Attach(pig, "Pig", false, 0, null);
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        CameraPose p = ev.evaluate(500, id -> id.equals(pig) ? new double[] {100, 60, 100} : null);
        assertEquals(100, p.x(), 1e-9);
        assertEquals(62, p.y(), 1e-9);
        assertEquals(97, p.z(), 1e-9);
    }

    /** A locator for an entity moving along +x at 10 blocks a second, known at every time. */
    private static PathEvaluator.EntityLocator movingAlongX(UUID who, double nowMs) {
        return new PathEvaluator.EntityLocator() {
            @Override
            public double[] locate(UUID entity) {
                return entity.equals(who) ? new double[] {nowMs / 100, 60, 0} : null;
            }

            @Override
            public double[] anchor(UUID entity, double timeMs, double smoothing) {
                return entity.equals(who) ? new double[] {timeMs / 100, 60, 0, 0, 0} : null;
            }
        };
    }

    @Test
    void attachedCameraIsStillOutsideItsKeyframes() {
        Timeline t = new Timeline();
        UUID arrow = UUID.randomUUID();
        Keyframe k = t.addKeyframe(2000, new CameraPose(0, 1, 0, 0, 0, 0, 70));
        k.attach = new Attach(arrow, "Arrow", false, 0, new double[] {-5, 0, 0, 0, 0});
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        // One keyframe: wherever the cursor is, the camera is where the arrow was at the keyframe (x = 20).
        for (double now : new double[] {0, 1000, 2000, 5000}) {
            assertEquals(20, ev.evaluate(now, movingAlongX(arrow, now)).x(), 1e-9);
        }
        // Not seen at the keyframe's time yet: where it was when attached.
        PathEvaluator.EntityLocator unseen = new PathEvaluator.EntityLocator() {
            @Override
            public double[] locate(UUID entity) {
                return new double[] {3, 60, 0};
            }

            @Override
            public double[] anchorSeen(UUID entity, double timeMs, double smoothing) {
                return null;
            }
        };
        assertEquals(-5, ev.evaluate(500, unseen).x(), 1e-9);
    }

    @Test
    void attachedCameraMovesOnlyBetweenKeyframesAndHolds() {
        Timeline t = new Timeline();
        UUID cart = UUID.randomUUID();
        Keyframe a = t.addKeyframe(1000, new CameraPose(0, 1, 0, 0, 0, 0, 70));
        Keyframe b = t.addKeyframe(3000, new CameraPose(0, 1, 0, 0, 0, 0, 70));
        Keyframe c = t.addKeyframe(5000, new CameraPose(0, 1, 0, 0, 0, 0, 70));
        a.attach = new Attach(cart, "Cart", false, 0, null);
        b.attach = new Attach(cart, "Cart", false, 0, null);
        c.attach = new Attach(cart, "Cart", false, 0, null);
        b.easing = Easing.HOLD;
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        assertEquals(10, ev.evaluate(0, movingAlongX(cart, 0)).x(), 1e-9);
        assertEquals(20, ev.evaluate(2000, movingAlongX(cart, 2000)).x(), 1e-9);
        assertEquals(30, ev.evaluate(4000, movingAlongX(cart, 4000)).x(), 1e-9);
        assertEquals(50, ev.evaluate(8000, movingAlongX(cart, 8000)).x(), 1e-9);
    }

    @Test
    void aimIsStillOutsideKeyframes() {
        Timeline t = new Timeline();
        UUID pig = UUID.randomUUID();
        Keyframe k = t.addKeyframe(1000, new CameraPose(0, 60, -10, 0, 0, 0, 70));
        k.lookAt = Keyframe.Target.entity(pig, 0, 60, 0);
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        // At the keyframe the pig is at x = 10; later it has walked on, but the view stays as it was.
        float yaw = ev.evaluate(1000, movingAlongX(pig, 1000)).yaw();
        assertEquals(yaw, ev.evaluate(4000, movingAlongX(pig, 4000)).yaw(), 1e-4);
        assertEquals(yaw, ev.evaluate(0, movingAlongX(pig, 0)).yaw(), 1e-4);
    }

    @Test
    void lookAtPointsTheCamera() {
        float[] rot = PathEvaluator.lookRotation(new double[] {0, 0, 0}, new double[] {0, 0, 10});
        assertEquals(0, rot[0], 1e-4);
        assertEquals(0, rot[1], 1e-4);
        rot = PathEvaluator.lookRotation(new double[] {0, 0, 0}, new double[] {-10, 0, 0});
        assertEquals(90, rot[0], 1e-4);
        rot = PathEvaluator.lookRotation(new double[] {0, 10, 0}, new double[] {0, 0, 0.0001});
        assertEquals(90, rot[1], 0.01);
    }

    @Test
    void speedTrackStretchesVideo() {
        Timeline t = new Timeline();
        assertEquals(1.0, t.speedAt(123), 1e-9);
        TimeMap plain = new TimeMap(t, 0, 10000);
        assertEquals(10000, plain.videoDurationMs(), 1);
        t.setSpeedKey(0, 0.5);
        TimeMap slow = new TimeMap(t, 0, 10000);
        assertEquals(20000, slow.videoDurationMs(), 5);
        assertEquals(5000, slow.replayTimeAt(10000), 2);
        assertEquals(10000, slow.videoTimeAt(5000), 5);
    }

    @Test
    void jsonRoundTripKeepsEverything() {
        Timeline t = new Timeline();
        t.name = "Cut A";
        Keyframe a = t.addKeyframe(100, new CameraPose(1.5, 2.5, 3.5, 45, -10, 5, 60));
        a.easing = Easing.CUSTOM;
        a.curve = new double[] {0.1, 0.2, 0.3, 0.4};
        a.shape = Keyframe.PathShape.LINEAR;
        a.constantSpeed = true;
        a.lookAt = Keyframe.Target.entity(UUID.randomUUID(), 1, 2, 3);
        a.attach = new Attach(UUID.randomUUID(), "Cart", true, 0.35, new double[] {1, 2, 3, 90, 0});
        a.label = "intro";
        t.addKeyframe(900, pose(9, 9));
        t.setSpeedKey(100, 0.25);
        t.addMarker(new Marker(500, "boom"));
        t.inMs = 50L;
        t.outMs = 950L;
        String json = TimelineJson.write(new TimelineJson.Project(java.util.List.of(t), 0));
        Timeline back = TimelineJson.read(json).current();
        assertEquals("Cut A", back.name);
        assertEquals(2, back.keyframes().size());
        Keyframe k = back.keyframes().getFirst();
        assertEquals(Easing.CUSTOM, k.easing);
        assertEquals(0.3, k.curve[2], 1e-9);
        assertEquals(Keyframe.PathShape.LINEAR, k.shape);
        assertTrue(k.constantSpeed);
        assertEquals(a.lookAt, k.lookAt);
        assertEquals(a.attach.entity(), k.attach.entity());
        assertEquals("Cart", k.attach.name());
        assertTrue(k.attach.turn());
        assertEquals(0.35, k.attach.smoothing(), 1e-9);
        assertEquals(90, k.attach.fallback()[3], 1e-9);
        assertEquals("intro", k.label);
        assertEquals(60, k.pose.fov(), 1e-6);
        assertEquals(0.25, back.speedKeys().getFirst().speed(), 1e-9);
        assertEquals("boom", back.markers().getFirst().name());
        assertEquals(50L, back.inMs);
        assertEquals(950L, back.outMs);
    }

    @Test
    void undoAndRedo() {
        Timeline t = new Timeline();
        UndoStack undo = new UndoStack();
        undo.push(t, "add");
        t.addKeyframe(0, pose(0, 0));
        Timeline before = undo.undo(t);
        assertNotNull(before);
        assertTrue(before.keyframes().isEmpty());
        assertTrue(before.version() > t.version());
        Timeline after = undo.redo(before);
        assertNotNull(after);
        assertEquals(1, after.keyframes().size());
        assertNull(undo.redo(after));
    }

    @Test
    void retimeNeverStacksKeyframes() {
        Timeline t = new Timeline();
        Keyframe a = t.addKeyframe(0, pose(0, 0));
        t.addKeyframe(1000, pose(1, 0));
        t.retime(a, 1000);
        assertEquals(999, a.timeMs);
    }
}
