package com.wendify.rewatch.timeline;

/**
 * Where the camera is and how it looks: position in world blocks, yaw and pitch in Minecraft degrees (yaw 0 = south,
 * pitch 90 = straight down), roll in degrees (positive tilts the view clockwise), and vertical field of view in degrees.
 */
public record CameraPose(double x, double y, double z, float yaw, float pitch, float roll, float fov) {
    public static final float DEFAULT_FOV = 70.0F;

    public CameraPose withRotation(float yaw, float pitch) {
        return new CameraPose(x, y, z, yaw, pitch, roll, fov);
    }

    public CameraPose withPosition(double x, double y, double z) {
        return new CameraPose(x, y, z, yaw, pitch, roll, fov);
    }

    public double distanceTo(CameraPose other) {
        double dx = x - other.x, dy = y - other.y, dz = z - other.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
