package com.wendify.rewatch.timeline;

import java.util.List;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Turns a timeline's keyframes into a camera pose at any replay time.
 * <p>
 * Positions, rotations, roll and field of view are each a "channel". On {@link Keyframe.PathShape#SMOOTH} segments a
 * channel follows a cubic Hermite curve whose tangents are central differences <em>in time</em>, so the camera passes
 * through every keyframe with a continuous speed even when keyframes are spaced unevenly. Linear segments are straight
 * lines. A segment's easing remaps its progress before the curve is read; a hold segment keeps its start pose.
 * Yaw (and roll) are unwrapped first so the camera always turns the short way round.
 * <p>
 * Not thread-safe; caches are rebuilt when {@link Timeline#version()} changes.
 */
public final class PathEvaluator {
    /** Finds where an entity is right now (in the replay being shown), or null if it is not there. */
    @FunctionalInterface
    public interface EntityLocator {
        @Nullable
        double[] locate(UUID entity);
    }

    private static final int CHANNELS = 7;
    private static final int X = 0, Y = 1, Z = 2, YAW = 3, PITCH = 4, ROLL = 5, FOV = 6;
    private static final int ARC_SAMPLES = 48;

    private final Timeline timeline;
    private int cachedVersion = -1;
    private long[] times = new long[0];
    private double[][] values = new double[0][];
    private double[][] tangents = new double[0][];
    private double[][] arcTables = new double[0][];

    public PathEvaluator(Timeline timeline) {
        this.timeline = timeline;
    }

    public Timeline timeline() {
        return timeline;
    }

    /** The camera pose at a replay time, or null when the timeline has no keyframes. */
    @Nullable
    public CameraPose evaluate(double timeMs, @Nullable EntityLocator locator) {
        refresh();
        List<Keyframe> keys = timeline.keyframes();
        int n = keys.size();
        if (n == 0) {
            return null;
        }
        if (n == 1 || timeMs <= times[0]) {
            return resolve(keys.getFirst(), values[0], locator);
        }
        if (timeMs >= times[n - 1]) {
            return resolve(keys.get(n - 1), values[n - 1], locator);
        }
        int i = segmentAt(timeMs);
        Keyframe a = keys.get(i), b = keys.get(i + 1);
        if (a.easing == Easing.HOLD) {
            return resolve(a, values[i], locator);
        }
        double u = (timeMs - times[i]) / (double) (times[i + 1] - times[i]);
        double e = a.easing.apply(u, a.curve);
        if (a.constantSpeed) {
            e = arcParameter(i, e);
        }
        double[] v = new double[CHANNELS];
        for (int c = 0; c < CHANNELS; c++) {
            v[c] = channel(i, c, e, a.shape);
        }
        // Following an entity: positions are offsets from it. The end keyframe's offset counts only if it follows the
        // same entity; otherwise the start offset is held until the next keyframe.
        if (a.follow != null) {
            double[] from = values[i];
            double[] to = a.follow.equals(b.follow) ? values[i + 1] : values[i];
            for (int c = X; c <= Z; c++) {
                v[c] = from[c] + (to[c] - from[c]) * e;
            }
            double[] anchor = locator == null ? null : locator.locate(a.follow);
            if (anchor != null) {
                v[X] += anchor[0];
                v[Y] += anchor[1];
                v[Z] += anchor[2];
            }
        }
        applyLookAt(v, a, b, e, locator);
        return toPose(v);
    }

    /** Positions along the path from one time to another, for drawing it; one sample per step. */
    public double[][] samplePositions(long fromMs, long toMs, long stepMs, @Nullable EntityLocator locator) {
        int count = (int) Math.max(0, Math.min(20000, (toMs - fromMs) / Math.max(1, stepMs) + 1));
        double[][] out = new double[count][];
        for (int s = 0; s < count; s++) {
            CameraPose p = evaluate(fromMs + s * stepMs, locator);
            out[s] = p == null ? null : new double[] {p.x(), p.y(), p.z()};
        }
        return out;
    }

    // ------------------------------------------------------------------ internals

    private int segmentAt(double timeMs) {
        int lo = 0, hi = times.length - 2;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (times[mid] <= timeMs) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }

    private double channel(int i, int c, double e, Keyframe.PathShape shape) {
        double v0 = values[i][c], v1 = values[i + 1][c];
        if (shape == Keyframe.PathShape.LINEAR) {
            return v0 + (v1 - v0) * e;
        }
        double h = times[i + 1] - times[i];
        double e2 = e * e, e3 = e2 * e;
        double h00 = 2 * e3 - 3 * e2 + 1;
        double h10 = e3 - 2 * e2 + e;
        double h01 = -2 * e3 + 3 * e2;
        double h11 = e3 - e2;
        return h00 * v0 + h10 * h * tangents[i][c] + h01 * v1 + h11 * h * tangents[i + 1][c];
    }

    /** Maps a fraction of the segment's length to the curve parameter that reaches it. */
    private double arcParameter(int i, double fraction) {
        double[] table = arcTables[i];
        if (table == null) {
            table = buildArcTable(i);
            arcTables[i] = table;
        }
        double total = table[ARC_SAMPLES];
        if (total < 1e-9) {
            return fraction;
        }
        double target = Math.max(0, Math.min(1, fraction)) * total;
        int lo = 0, hi = ARC_SAMPLES;
        while (lo < hi - 1) {
            int mid = (lo + hi) >>> 1;
            if (table[mid] < target) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double span = table[hi] - table[lo];
        double local = span < 1e-12 ? 0 : (target - table[lo]) / span;
        return (lo + local) / ARC_SAMPLES;
    }

    private double[] buildArcTable(int i) {
        Keyframe.PathShape shape = timeline.keyframes().get(i).shape;
        double[] table = new double[ARC_SAMPLES + 1];
        double px = channel(i, X, 0, shape), py = channel(i, Y, 0, shape), pz = channel(i, Z, 0, shape);
        for (int s = 1; s <= ARC_SAMPLES; s++) {
            double e = s / (double) ARC_SAMPLES;
            double x = channel(i, X, e, shape), y = channel(i, Y, e, shape), z = channel(i, Z, e, shape);
            table[s] = table[s - 1] + Math.sqrt((x - px) * (x - px) + (y - py) * (y - py) + (z - pz) * (z - pz));
            px = x;
            py = y;
            pz = z;
        }
        return table;
    }

    private void applyLookAt(double[] v, Keyframe a, Keyframe b, double e, @Nullable EntityLocator locator) {
        double[] fromTarget = a.lookAt == null ? null : targetPosition(a.lookAt, locator);
        double[] toTarget = b.lookAt == null ? null : targetPosition(b.lookAt, locator);
        if (fromTarget == null && toTarget == null) {
            return;
        }
        if (fromTarget != null && toTarget != null) {
            double[] t = {
                    fromTarget[0] + (toTarget[0] - fromTarget[0]) * e,
                    fromTarget[1] + (toTarget[1] - fromTarget[1]) * e,
                    fromTarget[2] + (toTarget[2] - fromTarget[2]) * e};
            float[] rot = lookRotation(v, t);
            v[YAW] = rot[0];
            v[PITCH] = rot[1];
            return;
        }
        // One end looks at a target and the other uses its stored rotation: blend between the two.
        float[] look = lookRotation(v, fromTarget != null ? fromTarget : toTarget);
        double w = fromTarget != null ? e : 1 - e;
        double free = fromTarget != null ? b.pose.yaw() : a.pose.yaw();
        double freePitch = fromTarget != null ? b.pose.pitch() : a.pose.pitch();
        v[YAW] = look[0] + wrapDegrees(free - look[0]) * w;
        v[PITCH] = look[1] + (freePitch - look[1]) * w;
    }

    @Nullable
    private static double[] targetPosition(Keyframe.Target target, @Nullable EntityLocator locator) {
        if (target.entity() != null && locator != null) {
            double[] pos = locator.locate(target.entity());
            if (pos != null) {
                return pos;
            }
        }
        return new double[] {target.x(), target.y(), target.z()};
    }

    /** Minecraft yaw and pitch that look from {@code from} towards {@code to}. */
    public static float[] lookRotation(double[] from, double[] to) {
        double dx = to[0] - from[X], dy = to[1] - from[Y], dz = to[2] - from[Z];
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        return new float[] {yaw, pitch};
    }

    private CameraPose resolve(Keyframe k, double[] v, @Nullable EntityLocator locator) {
        double[] out = v.clone();
        if (k.follow != null && locator != null) {
            double[] anchor = locator.locate(k.follow);
            if (anchor != null) {
                out[X] += anchor[0];
                out[Y] += anchor[1];
                out[Z] += anchor[2];
            }
        }
        if (k.lookAt != null) {
            float[] rot = lookRotation(out, targetPosition(k.lookAt, locator));
            out[YAW] = rot[0];
            out[PITCH] = rot[1];
        }
        return toPose(out);
    }

    private static CameraPose toPose(double[] v) {
        return new CameraPose(v[X], v[Y], v[Z], (float) wrapDegrees(v[YAW]),
                (float) Math.max(-90, Math.min(90, v[PITCH])), (float) v[ROLL], (float) Math.max(1, Math.min(170, v[FOV])));
    }

    public static double wrapDegrees(double degrees) {
        double d = degrees % 360.0;
        if (d >= 180.0) {
            d -= 360.0;
        }
        if (d < -180.0) {
            d += 360.0;
        }
        return d;
    }

    private void refresh() {
        if (cachedVersion == timeline.version()) {
            return;
        }
        cachedVersion = timeline.version();
        List<Keyframe> keys = timeline.keyframes();
        int n = keys.size();
        times = new long[n];
        values = new double[n][CHANNELS];
        tangents = new double[n][CHANNELS];
        arcTables = new double[Math.max(0, n - 1)][];
        for (int i = 0; i < n; i++) {
            Keyframe k = keys.get(i);
            CameraPose p = k.pose;
            times[i] = k.timeMs;
            values[i] = new double[] {p.x(), p.y(), p.z(), p.yaw(), p.pitch(), p.roll(), p.fov()};
            if (i > 0) {
                // Unwrap yaw and roll so each keyframe is the nearest equivalent angle to the one before it.
                values[i][YAW] = values[i - 1][YAW] + wrapDegrees(values[i][YAW] - values[i - 1][YAW]);
                values[i][ROLL] = values[i - 1][ROLL] + wrapDegrees(values[i][ROLL] - values[i - 1][ROLL]);
            }
        }
        for (int i = 0; i < n; i++) {
            boolean usePrev = i > 0 && keys.get(i - 1).easing != Easing.HOLD && times[i] > times[i - 1];
            boolean useNext = i < n - 1 && keys.get(i).easing != Easing.HOLD && times[i + 1] > times[i];
            for (int c = 0; c < CHANNELS; c++) {
                double m;
                if (usePrev && useNext) {
                    m = (values[i + 1][c] - values[i - 1][c]) / (double) (times[i + 1] - times[i - 1]);
                } else if (useNext) {
                    m = (values[i + 1][c] - values[i][c]) / (double) (times[i + 1] - times[i]);
                } else if (usePrev) {
                    m = (values[i][c] - values[i - 1][c]) / (double) (times[i] - times[i - 1]);
                } else {
                    m = 0;
                }
                tangents[i][c] = m;
            }
        }
    }
}
