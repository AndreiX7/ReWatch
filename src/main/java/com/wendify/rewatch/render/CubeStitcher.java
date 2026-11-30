package com.wendify.rewatch.render;

import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Turns six square views (a cube around the camera) into one equirectangular 360° image. Each view is rendered a little
 * wider than the 90° it covers (see {@link #VIEW_FOV}) and only its middle is used.
 *
 * <p>Views, in render order: front, right, back, left, up, down, all relative to the camera: front is where it looks,
 * right is a quarter turn to its right, up is towards the top of its view (so a tilted or rolled camera tilts or rolls
 * the whole sphere). Each pixel of the output looks up one pixel of
 * one view; the lookup table is worked out once per export. All images are RGBA with the bottom row first, as OpenGL
 * reads them back.
 */
public final class CubeStitcher {
    public static final int FACES = 6;
    /** Each view's turn from the camera: yaw to the right, then pitch (Minecraft pitch: negative looks up). */
    public static final float[] YAW = {0, 90, 180, -90, 0, 0};
    public static final float[] PITCH = {0, 0, 0, 0, -90, 90};

    private static final float RAD = (float) (Math.PI / 180);
    /**
     * How wide each view is rendered. Only its middle 90° is used; the border around it keeps effects that a shader
     * pack draws towards the screen edges (vignette, bloom, screen-space reflections) away from the seams.
     */
    public static final float VIEW_FOV = 110f;
    /** How far the view reaches, in units where the used middle reaches 1 (tan of half the view). */
    public static final double SPAN = Math.tan(VIEW_FOV / 2 * Math.PI / 180);

    /** A camera's orientation as Minecraft builds it: yaw, then pitch, then roll (see {@code Camera.setRotation}). */
    public static Quaternionf orientation(float yaw, float pitch, float roll) {
        return new Quaternionf().rotationYXZ((float) Math.PI - yaw * RAD, -pitch * RAD, -roll * RAD);
    }

    /**
     * Yaw, pitch and roll for one view of a camera with the given orientation: the orientation turned that view's
     * quarter turn, split back into Minecraft's three angles.
     */
    public static float[] viewAngles(float yaw, float pitch, float roll, int face) {
        Quaternionf view = orientation(yaw, pitch, roll)
                .mul(new Quaternionf().rotationYXZ(-YAW[face] * RAD, -PITCH[face] * RAD, 0));
        // The view is Ry(a) Rx(b) Rz(c); forward (0,0,-1) ignores c, so a and b come from where it looks, then c from
        // where its top points. Straight up or down, a is free: it is chosen so that c is 0 (no gimbal-lock flips).
        Vector3f f = view.transform(new Vector3f(0, 0, -1));
        Vector3f u = view.transform(new Vector3f(0, 1, 0));
        double b = Math.asin(Math.max(-1, Math.min(1, f.y)));
        double a;
        if (Math.cos(b) > 1e-4) {
            a = Math.atan2(-f.x, -f.z);
        } else if (f.y > 0) {
            a = Math.atan2(u.x, u.z);
        } else {
            a = Math.atan2(-u.x, -u.z);
        }
        Quaternionf level = new Quaternionf().rotationYXZ((float) a, (float) b, 0);
        Vector3f r0 = level.transform(new Vector3f(1, 0, 0));
        Vector3f u0 = level.transform(new Vector3f(0, 1, 0));
        double c = Math.atan2(-u.dot(r0), u.dot(u0));
        return new float[] {wrap((float) ((Math.PI - a) / RAD)), (float) (-b / RAD), wrap((float) (-c / RAD))};
    }

    private static float wrap(float degrees) {
        float d = degrees % 360;
        return d >= 180 ? d - 360 : d < -180 ? d + 360 : d;
    }

    private final int width, height, face;
    private final int[] map;

    public CubeStitcher(int width, int height, int face) {
        this.width = width;
        this.height = height;
        this.face = face;
        this.map = new int[width * height];
        for (int row = 0; row < height; row++) {
            double lat = ((row + 0.5) / height - 0.5) * Math.PI;  // row 0 is the bottom: looking straight down
            double cosLat = Math.cos(lat), y = Math.sin(lat);
            for (int col = 0; col < width; col++) {
                double lon = ((col + 0.5) / width - 0.5) * 2 * Math.PI; // middle column: straight ahead
                double x = cosLat * Math.sin(lon), z = cosLat * Math.cos(lon);
                map[row * width + col] = lookup(x, y, z);
            }
        }
    }

    /** Where direction (x right, y up, z ahead) lands: a byte offset into the six stacked views. */
    private int lookup(double x, double y, double z) {
        double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        int f;
        double sx, sy;
        if (az >= ax && az >= ay) {
            if (z > 0) {
                f = 0;
                sx = x / z;
                sy = y / z;
            } else {
                f = 2;
                sx = x / z;   // looking back, right is -x: (-x) / (-z)
                sy = y / -z;
            }
        } else if (ax >= ay) {
            if (x > 0) {
                f = 1;
                sx = -z / x;  // looking right, right is -z
                sy = y / x;
            } else {
                f = 3;
                sx = z / -x;  // looking left, right is +z
                sy = y / -x;
            }
        } else if (y > 0) {
            f = 4;
            sx = x / y;       // looking up, the top of the view is behind (-z)
            sy = -z / y;
        } else {
            f = 5;
            sx = x / -y;      // looking down, the top of the view is ahead (+z)
            sy = z / -y;
        }
        int col = clamp((int) ((sx / SPAN + 1) * 0.5 * face), face);
        int row = clamp((int) ((sy / SPAN + 1) * 0.5 * face), face);
        return ((f * face + row) * face + col) * 4;
    }

    private static int clamp(int v, int size) {
        return v < 0 ? 0 : v >= size ? size - 1 : v;
    }

    /** Bytes of one view. */
    public int faceBytes() {
        return face * face * 4;
    }

    /** Fills {@code out} (width × height RGBA) from {@code faces} (six views stacked, front first). */
    public void stitch(byte[] faces, byte[] out) {
        int[] m = map;
        for (int i = 0, o = 0; i < m.length; i++, o += 4) {
            int s = m[i];
            out[o] = faces[s];
            out[o + 1] = faces[s + 1];
            out[o + 2] = faces[s + 2];
            out[o + 3] = (byte) 0xFF;
        }
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }
}
