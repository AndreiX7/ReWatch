package com.wendify.rewatch.timeline;

import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * A keyframe stuck to an entity: a player, mob, minecart, boat or arrow. The keyframe's position is then an offset from
 * the entity. With {@link #turn} the offset (and the camera's direction) turns with the entity too, like a camera
 * mounted on it; without, the camera only moves with it and keeps its own direction.
 * <p>
 * An entity's pose here is an "anchor": {x, y, z, yaw, pitch}, its middle and its heading in Minecraft degrees.
 *
 * @param entity    the entity
 * @param name      its name when attached, shown when it is not in the world
 * @param turn      the offset and direction turn with the entity
 * @param smoothing seconds of the entity's turning and bobbing that are averaged out (0 = rigid)
 * @param fallback  the entity's anchor when attached, used when it cannot be found at all
 */
public record Attach(UUID entity, String name, boolean turn, double smoothing, @Nullable double[] fallback) {
    /** The smoothing choices offered: off, low, medium, high. */
    public static final double[] SMOOTHING = {0, 0.15, 0.35, 0.7};
    public static final double DEFAULT_SMOOTHING = 0.15;
    public static final double MAX_SMOOTHING = 2;

    public Attach {
        smoothing = Math.max(0, Math.min(MAX_SMOOTHING, smoothing));
        name = name == null ? "" : name;
    }

    public Attach withTurn(boolean turn) {
        return new Attach(entity, name, turn, smoothing, fallback);
    }

    public Attach withSmoothing(double smoothing) {
        return new Attach(entity, name, turn, smoothing, fallback);
    }

    public Attach withFallback(@Nullable double[] fallback) {
        return new Attach(entity, name, turn, smoothing, fallback);
    }

    public boolean sameMount(@Nullable Attach other) {
        return other != null && other.entity.equals(entity) && other.turn == turn;
    }

    /**
     * Turns a keyframe's stored channels (x, y, z, yaw, pitch, ...) into world ones, in place: adds the anchor, turned
     * by its heading when the attachment turns.
     */
    public static void toWorld(double[] anchor, boolean turn, double[] v) {
        if (!turn) {
            v[0] += anchor[0];
            v[1] += anchor[1];
            v[2] += anchor[2];
            return;
        }
        double[] w = rotate(anchor[3], anchor[4], v[0], v[1], v[2]);
        v[0] = anchor[0] + w[0];
        v[1] = anchor[1] + w[1];
        v[2] = anchor[2] + w[2];
        v[3] += anchor[3];
        v[4] = Math.max(-90, Math.min(90, v[4] + anchor[4]));
    }

    /** The opposite of {@link #toWorld}: a world camera pose as an offset from the anchor. */
    public static CameraPose toLocal(double[] anchor, boolean turn, CameraPose world) {
        double dx = world.x() - anchor[0], dy = world.y() - anchor[1], dz = world.z() - anchor[2];
        if (!turn) {
            return new CameraPose(dx, dy, dz, world.yaw(), world.pitch(), world.roll(), world.fov());
        }
        double[] l = unrotate(anchor[3], anchor[4], dx, dy, dz);
        return new CameraPose(l[0], l[1], l[2], (float) PathEvaluator.wrapDegrees(world.yaw() - anchor[3]),
                (float) (world.pitch() - anchor[4]), world.roll(), world.fov());
    }

    /**
     * Turns an offset from the entity's frame (forward +Z, up +Y, left +X when it faces south, as Minecraft's yaw 0) to
     * the world: pitch about the left axis, then yaw about the vertical.
     */
    static double[] rotate(double yawDeg, double pitchDeg, double x, double y, double z) {
        double p = Math.toRadians(pitchDeg), yaw = Math.toRadians(yawDeg);
        double cp = Math.cos(p), sp = Math.sin(p), cy = Math.cos(yaw), sy = Math.sin(yaw);
        double y1 = y * cp - z * sp, z1 = y * sp + z * cp;
        return new double[] {x * cy - z1 * sy, y1, x * sy + z1 * cy};
    }

    static double[] unrotate(double yawDeg, double pitchDeg, double x, double y, double z) {
        double p = Math.toRadians(pitchDeg), yaw = Math.toRadians(yawDeg);
        double cp = Math.cos(p), sp = Math.sin(p), cy = Math.cos(yaw), sy = Math.sin(yaw);
        double x1 = x * cy + z * sy, z1 = -x * sy + z * cy;
        return new double[] {x1, y * cp + z1 * sp, -y * sp + z1 * cp};
    }
}
