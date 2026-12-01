package com.wendify.rewatch.timeline;

import java.util.Arrays;
import java.util.UUID;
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
     * When set, {@link #pose}'s position is an offset from this entity's position, so the camera follows it (a chase
     * or tracking shot). Rotation stays absolute unless {@link #lookAt} is set too.
     */
    @Nullable
    public UUID follow;
    /** Depth of field at this keyframe; null keeps everything sharp. */
    @Nullable
    public Focus focus;
    /** Camera shake from this keyframe on; null keeps the camera steady. */
    @Nullable
    public Shake shake;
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
        k.follow = follow;
        k.focus = focus;
        k.shake = shake;
        k.label = label;
        return k;
    }

    /** A point or an entity the camera can look at. */
    public record Target(@Nullable UUID entity, double x, double y, double z) {
        public static Target point(double x, double y, double z) {
            return new Target(null, x, y, z);
        }

        /** An entity, with the point as a fallback when the entity cannot be found at that moment. */
        public static Target entity(UUID entity, double fallbackX, double fallbackY, double fallbackZ) {
            return new Target(entity, fallbackX, fallbackY, fallbackZ);
        }
    }
}
