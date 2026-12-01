package com.wendify.rewatch.timeline;

import java.util.Arrays;
import org.jetbrains.annotations.Nullable;

/**
 * One camera keyframe on the replay's time axis. The easing, path shape and speed mode describe the segment that
 * starts here and ends at the next keyframe.
 */
public final class Keyframe {
    /** How positions are joined from this keyframe to the next. */
    public enum PathShape {
        /** A curve that passes through every keyframe with continuous speed (cubic Hermite with time-aware tangents). */
        SMOOTH,
        /** A straight line. */
        LINEAR
    }

    public int id;
    public long timeMs;
    public CameraPose pose;
    public Easing easing = Easing.SMOOTH;
    /** Control values (x1, y1, x2, y2) for {@link Easing#CUSTOM}. */
    public double[] curve = {0.42, 0.0, 0.58, 1.0};
    public PathShape shape = PathShape.SMOOTH;
    /** Moves at the same speed along the whole segment instead of following the timing of the keyframes around it. */
    public boolean constantSpeed;
    /** When set, the camera keeps looking at this target during the segment instead of using the stored rotation. */
    @Nullable
    public Target lookAt;
    /**
     * When set, the camera is stuck to an entity: {@link #pose}'s position is an offset from it (a chase or tracking
     * shot), and with {@link Attach#turn()} its rotation is relative to the entity's heading too (a mounted camera).
     */
    @Nullable
    public Attach attach;
    /**
     * Dolly zoom into this keyframe: on the way from the keyframe before, the zoom follows the distance to the subject
     * (the look-at target, else the focus point) so the subject's size on screen stays put while the background
     * stretches or squeezes.
     */
    public boolean keepSubject;
    /** Optional label shown on the timeline. */
    @Nullable
    public String label;

    public Keyframe(int id, long timeMs, CameraPose pose) {
        this.id = id;
        this.timeMs = timeMs;
        this.pose = pose;
    }

    public Keyframe copy() {
        Keyframe k = new Keyframe(id, timeMs, pose);
        k.easing = easing;
        k.curve = Arrays.copyOf(curve, 4);
        k.shape = shape;
        k.constantSpeed = constantSpeed;
        k.lookAt = lookAt;
        k.attach = attach;
        k.keepSubject = keepSubject;
        k.label = label;
        return k;
    }

    /** A point or an entity the camera can look at. */
    public record Target(@Nullable java.util.UUID entity, double x, double y, double z) {
        public static Target point(double x, double y, double z) {
            return new Target(null, x, y, z);
        }

        /** An entity, with the point as a fallback when the entity cannot be found at that moment. */
        public static Target entity(java.util.UUID entity, double fallbackX, double fallbackY, double fallbackZ) {
            return new Target(entity, fallbackX, fallbackY, fallbackZ);
        }
    }
}
