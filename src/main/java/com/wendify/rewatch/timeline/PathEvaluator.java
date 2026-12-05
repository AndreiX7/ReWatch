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
 * Nothing moves without keyframes, as in a video editor: before the first keyframe, after the last and through a hold,
 * the camera is frozen at its keyframe as it is at that keyframe's time, even when the keyframe rides an entity or
 * looks at one that keeps moving.
 * <p>
 * Not thread-safe; caches are rebuilt when {@link Timeline#version()} changes.
 */
public final class PathEvaluator {
    /** Finds where an entity is right now (in the replay being shown), or null if it is not there. */
    @FunctionalInterface
    public interface EntityLocator {
        @Nullable
        double[] locate(UUID entity);

        /**
         * The entity's anchor {x, y, z, yaw, pitch} at a replay time, with its turning smoothed over that many seconds,
         * or null if it was never seen. By default: where it is now, facing south.
         */
        @Nullable
        default double[] anchor(UUID entity, double timeMs, double smoothing) {
            double[] p = locate(entity);
            return p == null ? null : new double[] {p[0], p[1], p[2], 0, 0};
        }

        /**
         * Like {@link #anchor}, but only when the entity was actually seen at that time; null when it is not known
         * (yet), rather than wherever it is now. By default: {@link #anchor}.
         */
        @Nullable
        default double[] anchorSeen(UUID entity, double timeMs, double smoothing) {
            return anchor(entity, timeMs, smoothing);
        }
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
            return toPose(held(keys.getFirst(), values[0], times[0], locator));
        }
        if (timeMs >= times[n - 1]) {
            return toPose(held(keys.get(n - 1), values[n - 1], times[n - 1], locator));
        }
        int i = segmentAt(timeMs);
        Keyframe a = keys.get(i), b = keys.get(i + 1);
        if (a.easing == Easing.HOLD) {
            return toPose(held(a, values[i], times[i], locator));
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
        // Stuck to an entity. Both ends on the same mount: the path is worked out in the entity's frame, then placed
        // where the entity is. Otherwise (getting on or off): blend between the two ends' places in the world.
        if (a.attach != null && a.attach.sameMount(b.attach)) {
            double[] anchor = anchorFor(a.attach, timeMs, locator);
            if (anchor != null) {
                Attach.toWorld(anchor, a.attach.turn(), v);
            }
        } else if (a.attach != null || b.attach != null) {
            double[] from = world(values[i], a, timeMs, locator);
            double[] to = world(values[i + 1], b, timeMs, locator);
            to[YAW] = from[YAW] + wrapDegrees(to[YAW] - from[YAW]);
            for (int c = X; c <= PITCH; c++) {
                v[c] = from[c] + (to[c] - from[c]) * e;
            }
        }
        applyLookAt(v, a, b, e, locator);
        if (b.keepSubject) {
            double[] from = held(a, values[i], times[i], locator);
            double[] to = held(b, values[i + 1], times[i + 1], locator);
            double[] subject = subject(a, b, from, locator);
            double ka = size(from, subject), kb = size(to, subject), d = distance(v, subject);
            if (ka > 0 && kb > 0 && d > 1e-3) {
                // Dolly zoom: the zoom follows the distance so the subject's size on screen moves smoothly from the
                // first keyframe's to the second's (the same size when the second was matched to the first).
                double k = ka + (kb - ka) * e;
                v[FOV] = Math.toDegrees(2 * Math.atan(k / d));
            }
        }
        return toPose(v);
    }

    /**
     * The field of view a keyframe needs so its subject is the size it was at the keyframe before (for turning on
     * "keep subject size"); its own field of view when there is no keyframe before.
     */
    public double matchedFov(Keyframe b, @Nullable EntityLocator locator) {
        refresh();
        List<Keyframe> keys = timeline.keyframes();
        int j = keys.indexOf(b);
        if (j <= 0) {
            return b.pose.fov();
        }
        Keyframe a = keys.get(j - 1);
        double[] from = held(a, values[j - 1], times[j - 1], locator);
        double[] to = held(b, values[j], times[j], locator);
        double[] subject = subject(a, b, from, locator);
        double ka = size(from, subject), d = distance(to, subject);
        if (ka <= 0 || d < 1e-3) {
            return b.pose.fov();
        }
        return FocalLength.clampFov(Math.toDegrees(2 * Math.atan(ka / d)));
    }

    /**
     * What a dolly zoom keeps the size of: the point looked at (the second keyframe's target, else the first's), else
     * the point the first keyframe is focused on, straight ahead of it.
     */
    private double[] subject(Keyframe a, Keyframe b, double[] from, @Nullable EntityLocator locator) {
        Keyframe.Target target = b.lookAt != null ? b.lookAt : a.lookAt;
        if (target != null) {
            return targetPosition(target, locator);
        }
        TrackKey<Focus> focus = timeline.lens().before(a.timeMs);
        double dist = focus != null && focus.value.distance() > 0.1 ? focus.value.distance() : DEFAULT_SUBJECT_DISTANCE;
        double yaw = Math.toRadians(from[YAW]), pitch = Math.toRadians(from[PITCH]);
        return new double[] {
                from[X] - Math.sin(yaw) * Math.cos(pitch) * dist,
                from[Y] - Math.sin(pitch) * dist,
                from[Z] + Math.cos(yaw) * Math.cos(pitch) * dist};
    }

    private static final double DEFAULT_SUBJECT_DISTANCE = 8;

    /** Half the height the frame covers at the subject's distance: the subject's size on screen goes as 1 / this. */
    private static double size(double[] v, double[] subject) {
        return distance(v, subject) * Math.tan(Math.toRadians(v[FOV]) / 2);
    }

    private static double distance(double[] v, double[] p) {
        double dx = p[0] - v[X], dy = p[1] - v[Y], dz = p[2] - v[Z];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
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

    /** Where an attached keyframe's entity is at a time: found by the locator, else where it was when attached. */
    @Nullable
    public static double[] anchorFor(Attach attach, double timeMs, @Nullable EntityLocator locator) {
        double[] anchor = locator == null ? null : locator.anchor(attach.entity(), timeMs, attach.smoothing());
        return anchor != null ? anchor : attach.fallback();
    }

    /**
     * Where an attached keyframe's entity is at the keyframe's own time: as seen then, else where it was when attached
     * (never where it is now, so a keyframe ahead of the cursor stays put).
     */
    @Nullable
    public static double[] heldAnchor(Attach attach, double keyMs, @Nullable EntityLocator locator) {
        double[] anchor = locator == null ? null : locator.anchorSeen(attach.entity(), keyMs, attach.smoothing());
        return anchor != null ? anchor : attach.fallback();
    }

    /** A keyframe's channels in the world at a time (attached keyframes placed where their entity is then). */
    private static double[] world(double[] v, Keyframe k, double timeMs, @Nullable EntityLocator locator) {
        double[] out = v.clone();
        if (k.attach != null) {
            double[] anchor = anchorFor(k.attach, timeMs, locator);
            if (anchor != null) {
                Attach.toWorld(anchor, k.attach.turn(), out);
            }
        }
        return out;
    }

    /** Whether two keyframes' poses are in the same frame (both free, or on the same mount), so a curve can join them. */
    private static boolean sameFrame(Keyframe a, Keyframe b) {
        return a.attach == null ? b.attach == null : a.attach.sameMount(b.attach);
    }

    /**
     * A keyframe's channels in the world as they are at its own time, turned towards its target when it has one: where
     * its entity and target were then if that is known, else where they were when attached or picked.
     */
    private static double[] held(Keyframe k, double[] v, double keyMs, @Nullable EntityLocator locator) {
        double[] out = v.clone();
        if (k.attach != null) {
            double[] anchor = heldAnchor(k.attach, keyMs, locator);
            if (anchor != null) {
                Attach.toWorld(anchor, k.attach.turn(), out);
            }
        }
        if (k.lookAt != null) {
            double[] target = null;
            if (k.lookAt.entity() != null && locator != null) {
                target = locator.anchorSeen(k.lookAt.entity(), keyMs, 0);
            }
            if (target == null) {
                target = new double[] {k.lookAt.x(), k.lookAt.y(), k.lookAt.z()};
            }
            float[] rot = lookRotation(out, target);
            out[YAW] = rot[0];
            out[PITCH] = rot[1];
        }
        return out;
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
                // (A keyframe on another mount has its yaw in another frame: it is only wrapped.)
                values[i][YAW] = sameFrame(keys.get(i - 1), k)
                        ? values[i - 1][YAW] + wrapDegrees(values[i][YAW] - values[i - 1][YAW]) : wrapDegrees(values[i][YAW]);
                values[i][ROLL] = values[i - 1][ROLL] + wrapDegrees(values[i][ROLL] - values[i - 1][ROLL]);
            }
        }
        for (int i = 0; i < n; i++) {
            boolean usePrev = i > 0 && keys.get(i - 1).easing != Easing.HOLD && times[i] > times[i - 1]
                    && sameFrame(keys.get(i - 1), keys.get(i));
            boolean useNext = i < n - 1 && keys.get(i).easing != Easing.HOLD && times[i + 1] > times[i]
                    && sameFrame(keys.get(i), keys.get(i + 1));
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
