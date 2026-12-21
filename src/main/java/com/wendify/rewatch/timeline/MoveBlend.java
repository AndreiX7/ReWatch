package com.wendify.rewatch.timeline;

import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * A puppet's place along its Move lane: a smooth curve through the keys (Catmull-Rom, as the camera path), timed by
 * each key's easing; holds before the first key and after the last. Also the speed along it, for the walk cycle.
 */
public final class MoveBlend {
    private MoveBlend() {
    }

    /** The place at a time, or null when the lane is empty. */
    @Nullable
    public static Xform at(List<TrackKey<Xform>> keys, double timeMs) {
        if (keys.isEmpty()) {
            return null;
        }
        if (timeMs <= keys.getFirst().timeMs) {
            return keys.getFirst().value;
        }
        int i = 0;
        while (i + 1 < keys.size() && keys.get(i + 1).timeMs <= timeMs) {
            i++;
        }
        TrackKey<Xform> a = keys.get(i);
        if (i + 1 >= keys.size()) {
            return a.value;
        }
        TrackKey<Xform> b = keys.get(i + 1);
        if (a.easing == Easing.HOLD || a.value == null || b.value == null) {
            return a.value;
        }
        double u = a.blend(timeMs, b.timeMs);
        Xform p0 = i > 0 && keys.get(i - 1).value != null ? keys.get(i - 1).value : a.value;
        Xform p3 = i + 2 < keys.size() && keys.get(i + 2).value != null ? keys.get(i + 2).value : b.value;
        Xform pa = a.value, pb = b.value;
        return new Xform(cr(p0.x(), pa.x(), pb.x(), p3.x(), u), cr(p0.y(), pa.y(), pb.y(), p3.y(), u),
                cr(p0.z(), pa.z(), pb.z(), p3.z(), u), angle(pa.yaw(), pb.yaw(), u), angle(pa.headYaw(), pb.headYaw(), u),
                (float) (pa.pitch() + (pb.pitch() - pa.pitch()) * u));
    }

    /** Ground speed in blocks per second at a time (0 when standing). */
    public static double speedAt(List<TrackKey<Xform>> keys, double timeMs) {
        Xform a = at(keys, timeMs - 25), b = at(keys, timeMs + 25);
        if (a == null || b == null) {
            return 0;
        }
        double dx = b.x() - a.x(), dz = b.z() - a.z();
        return Math.sqrt(dx * dx + dz * dz) / 0.05;
    }

    private static double cr(double p0, double p1, double p2, double p3, double u) {
        double u2 = u * u, u3 = u2 * u;
        return 0.5 * (2 * p1 + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u2 + (-p0 + 3 * p1 - 3 * p2 + p3) * u3);
    }

    private static float angle(float a, float b, double u) {
        return (float) (a + PathEvaluator.wrapDegrees(b - a) * u);
    }
}
