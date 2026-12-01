package com.wendify.rewatch.timeline;

/**
 * Zoom as a real camera's focal length, on a full-frame (36 × 24 mm) sensor. Minecraft's field of view is the vertical
 * angle, so the sensor's 24 mm height is what it is measured against: 70° is about 17 mm, 50 mm is about 27°.
 */
public final class FocalLength {
    public static final double SENSOR_HEIGHT_MM = 24;
    /** The lens buttons offered in the editor. */
    public static final int[] PRESETS = {14, 24, 35, 50, 85, 135};
    public static final double MIN_FOV = 1, MAX_FOV = 170;

    private FocalLength() {
    }

    public static double fromFov(double fovDegrees) {
        return SENSOR_HEIGHT_MM / 2 / Math.tan(Math.toRadians(clampFov(fovDegrees)) / 2);
    }

    public static double toFov(double mm) {
        return clampFov(Math.toDegrees(2 * Math.atan(SENSOR_HEIGHT_MM / 2 / Math.max(0.1, mm))));
    }

    public static double clampFov(double fov) {
        return Math.max(MIN_FOV, Math.min(MAX_FOV, fov));
    }
}
