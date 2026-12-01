package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FocalLengthTest {
    @Test
    void millimetresAndFieldOfView() {
        assertEquals(17.14, FocalLength.fromFov(70), 0.01);
        assertEquals(26.99, FocalLength.toFov(50), 0.01);
        for (double fov : new double[] {5, 30, 70, 110, 160}) {
            assertEquals(fov, FocalLength.toFov(FocalLength.fromFov(fov)), 1e-9);
        }
        assertEquals(FocalLength.MAX_FOV, FocalLength.toFov(0.01), 1e-9);
    }

    @Test
    void dollyZoomKeepsSubjectSize() {
        Timeline t = new Timeline();
        Keyframe.Target subject = Keyframe.Target.point(0, 0, 20);
        Keyframe a = t.addKeyframe(0, new CameraPose(0, 0, 0, 0, 0, 0, 30));
        Keyframe b = t.addKeyframe(1000, new CameraPose(0, 0, 15, 0, 0, 0, 30));
        a.lookAt = subject;
        b.lookAt = subject;
        a.easing = Easing.LINEAR;
        b.keepSubject = true;
        t.touch();
        PathEvaluator ev = new PathEvaluator(t);
        b.pose = b.pose.withPosition(0, 0, 15);
        double fov = ev.matchedFov(b, null);
        // 20 blocks away at 30°, then 5 blocks away: the view must widen so the subject stays the same size.
        double want = 20 * Math.tan(Math.toRadians(15));
        assertEquals(want, 5 * Math.tan(Math.toRadians(fov / 2)), 1e-6);
        b.pose = new CameraPose(0, 0, 15, 0, 0, 0, (float) fov);
        t.touch();
        for (int ms = 0; ms <= 1000; ms += 125) {
            CameraPose p = ev.evaluate(ms, null);
            double d = 20 - p.z();
            assertEquals(want, d * Math.tan(Math.toRadians(p.fov() / 2)), 2e-3, "at " + ms);
        }
    }
}
