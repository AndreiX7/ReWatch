package com.wendify.rewatch.render;

/**
 * Turns six square 90° views (a cube around the camera) into one equirectangular 360° image.
 *
 * <p>Views, in render order: front, right, back, left, up, down. Front is the camera's heading; right is the heading
 * turned 90° clockwise seen from above (Minecraft's yaw grows that way). Each pixel of the output looks up one pixel of
 * one view; the lookup table is worked out once per export. All images are RGBA with the bottom row first, as OpenGL
 * reads them back.
 */
public final class CubeStitcher {
    public static final int FACES = 6;
    /** Yaw added to the heading, and the pitch, of each view (Minecraft pitch: negative looks up). */
    public static final float[] YAW = {0, 90, 180, -90, 0, 0};
    public static final float[] PITCH = {0, 0, 0, 0, -90, 90};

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
        int col = clamp((int) ((sx + 1) * 0.5 * face), face);
        int row = clamp((int) ((sy + 1) * 0.5 * face), face);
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
