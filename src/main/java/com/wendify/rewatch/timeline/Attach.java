package com.wendify.rewatch.timeline;

import java.util.UUID;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * A keyframe stuck to an entity (a player, mob, minecart, boat or arrow) or to a flying ship. The keyframe's position is then an offset from
 * the entity. With {@link #turn} the offset (and the camera's direction) turns with the entity too, like a camera
 * mounted on it; without, the camera only moves with it and keeps its own direction.
 * <p>
 * An entity's pose here is an "anchor": {x, y, z, yaw, pitch}, its middle and its heading in Minecraft degrees.
 * A ship's has a sixth value, its roll: it banks, and a camera mounted on it banks along.
 *
 * @param entity    the entity, or the ship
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
        double[] w = rotate(anchor, v[0], v[1], v[2]);
        v[0] = anchor[0] + w[0];
        v[1] = anchor[1] + w[1];
        v[2] = anchor[2] + w[2];
        // The camera's direction turns with the entity as one rotation, so a camera looking back or to the side of a
        // diving arrow tilts the right way (adding the pitches only works for a camera looking forward).
        double roll = v.length > 5 ? v[5] : 0;
        double[] ypr = angles(frame(anchor).mul(camera(v[3], v[4], roll)));
        // Keep the yaw near the stored one plus the entity's heading, so blends between keys do not spin around.
        v[3] = v[3] + anchor[3] + PathEvaluator.wrapDegrees(ypr[0] - (v[3] + anchor[3]));
        v[4] = ypr[1];
        if (v.length > 5) {
            v[5] = ypr[2];
        }
    }

    /** Minecraft's camera rotation for a yaw, pitch and roll (see {@code Camera.setRotation}). */
    static Quaterniond camera(double yaw, double pitch, double roll) {
        return new Quaterniond().rotationYXZ(Math.PI - Math.toRadians(yaw), -Math.toRadians(pitch), -Math.toRadians(roll));
    }

    /** The entity's frame (as {@link #rotate} turns offsets): a camera at its yaw and pitch, turned to face forward. */
    static Quaterniond frame(double yaw, double pitch) {
        return camera(yaw, pitch, 0).rotateY(Math.PI);
    }

    /** The frame of an anchor, with its roll if it has one. */
    static Quaterniond frame(double[] anchor) {
        return camera(anchor[3], anchor[4], anchor.length > 5 ? anchor[5] : 0).rotateY(Math.PI);
    }

    /** An anchor for something turned this way from facing south and level: the opposite of {@link #frame(double[])}. */
    public static double[] anchor(double x, double y, double z, Quaterniondc turn) {
        double[] ypr = angles(new Quaterniond(turn).rotateY(-Math.PI));
        return new double[] {x, y, z, ypr[0], ypr[1], ypr[2]};
    }

    /** A camera rotation back to Minecraft's yaw, pitch and roll, in degrees. */
    static double[] angles(Quaterniond q) {
        Vector3d f = q.transform(new Vector3d(0, 0, -1));
        Vector3d up = q.transform(new Vector3d(0, 1, 0));
        double yaw = Math.toDegrees(Math.atan2(-f.x, f.z));
        double pitch = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, -f.y))));
        Quaterniond level = camera(yaw, pitch, 0);
        Vector3d up0 = level.transform(new Vector3d(0, 1, 0));
        Vector3d right0 = level.transform(new Vector3d(1, 0, 0));
        double roll = Math.toDegrees(Math.atan2(up.dot(right0), up.dot(up0)));
        return new double[] {yaw, pitch, roll};
    }

    /** The opposite of {@link #toWorld}: a world camera pose as an offset from the anchor. */
    public static CameraPose toLocal(double[] anchor, boolean turn, CameraPose world) {
        double dx = world.x() - anchor[0], dy = world.y() - anchor[1], dz = world.z() - anchor[2];
        if (!turn) {
            return new CameraPose(dx, dy, dz, world.yaw(), world.pitch(), world.roll(), world.fov());
        }
        double[] l = unrotate(anchor, dx, dy, dz);
        double[] ypr = angles(frame(anchor).conjugate().mul(camera(world.yaw(), world.pitch(), world.roll())));
        return new CameraPose(l[0], l[1], l[2], (float) PathEvaluator.wrapDegrees(ypr[0]), (float) ypr[1], (float) ypr[2],
                world.fov());
    }

    private static double[] rotate(double[] anchor, double x, double y, double z) {
        if (anchor.length <= 5) {
            return rotate(anchor[3], anchor[4], x, y, z);
        }
        Vector3d v = frame(anchor).transform(new Vector3d(x, y, z));
        return new double[] {v.x, v.y, v.z};
    }

    private static double[] unrotate(double[] anchor, double x, double y, double z) {
        if (anchor.length <= 5) {
            return unrotate(anchor[3], anchor[4], x, y, z);
        }
        Vector3d v = frame(anchor).transformInverse(new Vector3d(x, y, z));
        return new double[] {v.x, v.y, v.z};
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
