package com.wendify.rewatch.render;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class SphericalTest {
    /** Each view filled with its own index, so the stitched image shows which view every pixel came from. */
    private static int[] sourceFaces(int width, int height, int face) {
        CubeStitcher st = new CubeStitcher(width, height, face);
        byte[] faces = new byte[st.faceBytes() * CubeStitcher.FACES];
        for (int f = 0; f < CubeStitcher.FACES; f++) {
            for (int i = 0; i < st.faceBytes(); i += 4) {
                faces[f * st.faceBytes() + i] = (byte) f;
            }
        }
        byte[] out = new byte[width * height * 4];
        st.stitch(faces, out);
        int[] which = new int[width * height];
        for (int i = 0; i < which.length; i++) {
            which[i] = out[i * 4];
        }
        return which;
    }

    @Test
    void viewsLandWhereExpected() {
        int w = 400, h = 200;
        int[] f = sourceFaces(w, h, 64);
        int mid = h / 2;
        assertEquals(0, f[mid * w + w / 2], "middle is the front view");
        assertEquals(1, f[mid * w + w * 3 / 4], "a quarter turn right is the right view");
        assertEquals(2, f[mid * w + 2], "the left edge is behind");
        assertEquals(2, f[mid * w + w - 3], "the right edge is behind");
        assertEquals(3, f[mid * w + w / 4], "a quarter turn left is the left view");
        assertEquals(4, f[(h - 1) * w + w / 2], "the top row (stored last) looks up");
        assertEquals(5, f[w / 2], "the bottom row (stored first) looks down");
    }

    @Test
    void frontViewIsNotMirrored() {
        // A view whose pixels hold their own column: left of centre in the video must come from the left of the view.
        int w = 400, h = 200, n = 64;
        CubeStitcher st = new CubeStitcher(w, h, n);
        byte[] faces = new byte[st.faceBytes() * CubeStitcher.FACES];
        for (int row = 0; row < n; row++) {
            for (int col = 0; col < n; col++) {
                faces[(row * n + col) * 4] = (byte) col;
                faces[(row * n + col) * 4 + 1] = (byte) row;
            }
        }
        byte[] out = new byte[w * h * 4];
        st.stitch(faces, out);
        int mid = h / 2;
        assertTrue(out[(mid * w + w / 2 - 20) * 4] < out[(mid * w + w / 2 + 20) * 4], "columns run left to right");
        assertTrue(out[((mid - 20) * w + w / 2) * 4 + 1] < out[((mid + 20) * w + w / 2) * 4 + 1], "rows run bottom to top");
    }

    @Test
    void onlyTheMiddleOfEachViewIsUsed() {
        // Every pixel of the views' outer border is marked; the stitched image must not contain any of them, and it
        // must reach the edge of the used middle (so the views still meet without gaps).
        int w = 800, h = 400, n = 200;
        CubeStitcher st = new CubeStitcher(w, h, n);
        double used = n / CubeStitcher.SPAN;
        int lo = (int) Math.floor((n - used) / 2), hi = (int) Math.ceil((n + used) / 2);
        byte[] faces = new byte[st.faceBytes() * CubeStitcher.FACES];
        for (int f = 0; f < CubeStitcher.FACES; f++) {
            for (int row = 0; row < n; row++) {
                for (int col = 0; col < n; col++) {
                    boolean border = col < lo || col >= hi || row < lo || row >= hi;
                    int i = f * st.faceBytes() + (row * n + col) * 4;
                    faces[i] = (byte) (border ? 1 : 0);
                    faces[i + 1] = (byte) col;
                }
            }
        }
        byte[] out = new byte[w * h * 4];
        st.stitch(faces, out);
        int minCol = n, maxCol = 0;
        for (int i = 0; i < w * h; i++) {
            assertEquals(0, out[i * 4], "pixel " + i + " came from a view's unused border");
            int col = out[i * 4 + 1] & 0xFF;
            minCol = Math.min(minCol, col);
            maxCol = Math.max(maxCol, col);
        }
        assertTrue(minCol <= lo + 1 && maxCol >= hi - 2, "the used middle reaches its edges: " + minCol + ".." + maxCol);
    }

    private static void assertNear(Vector3f want, Vector3f got, String what) {
        assertTrue(want.distance(got) < 1e-3, what + ": expected " + want + " but was " + got);
    }

    @Test
    void viewsFollowTiltAndRoll() {
        // Each view, rebuilt from its three angles, must look where the tilted, rolled camera turned a quarter turn
        // looks, with the same "up": then the six views tile the sphere around the keyframed orientation.
        Random random = new Random(7);
        for (int i = 0; i < 200; i++) {
            float yaw = random.nextFloat() * 360 - 180, pitch = random.nextFloat() * 170 - 85, roll = random.nextFloat() * 360 - 180;
            if (i == 0) {
                yaw = 30;
                pitch = 0;
                roll = 0;
            }
            Quaternionf camera = CubeStitcher.orientation(yaw, pitch, roll);
            for (int f = 0; f < CubeStitcher.FACES; f++) {
                Quaternionf expected = new Quaternionf(camera).mul(new Quaternionf().rotationYXZ(
                        (float) Math.toRadians(-CubeStitcher.YAW[f]), (float) Math.toRadians(-CubeStitcher.PITCH[f]), 0));
                float[] a = CubeStitcher.viewAngles(yaw, pitch, roll, f);
                Quaternionf rebuilt = CubeStitcher.orientation(a[0], a[1], a[2]);
                assertNear(expected.transform(new Vector3f(0, 0, -1)), rebuilt.transform(new Vector3f(0, 0, -1)), "forward, view " + f);
                assertNear(expected.transform(new Vector3f(0, 1, 0)), rebuilt.transform(new Vector3f(0, 1, 0)), "up, view " + f);
                assertTrue(a[1] >= -90.001 && a[1] <= 90.001, "pitch in range");
            }
        }
        // A level camera: the right view is the heading turned 90° clockwise, level, with no roll.
        float[] right = CubeStitcher.viewAngles(30, 0, 0, 1);
        assertEquals(120, right[0], 1e-3);
        assertEquals(0, right[1], 1e-3);
        assertEquals(0, right[2], 1e-3);
    }

    private static byte[] box(String type, byte[]... children) {
        int size = 8;
        for (byte[] c : children) {
            size += c.length;
        }
        ByteBuffer b = ByteBuffer.allocate(size).putInt(size).put(type.getBytes(StandardCharsets.US_ASCII));
        for (byte[] c : children) {
            b.put(c);
        }
        return b.array();
    }

    @Test
    void tagsTheVideoTrack() throws Exception {
        byte[] hdlr = ByteBuffer.allocate(24).putInt(24).put("hdlr".getBytes(StandardCharsets.US_ASCII))
                .putInt(0).putInt(0).put("vide".getBytes(StandardCharsets.US_ASCII)).array();
        byte[] trak = box("trak", box("tkhd"), box("mdia", box("mdhd"), hdlr));
        byte[] moov = box("moov", box("mvhd"), trak);
        byte[] patched = SphericalMetadata.patchMoov(moov);
        ByteBuffer b = ByteBuffer.wrap(patched);
        assertEquals(patched.length, b.getInt(0));
        int trakAt = 8 + 8;
        assertEquals(trak.length + (patched.length - moov.length), b.getInt(trakAt), "the track grew by the new box");
        String text = new String(patched, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("<GSpherical:ProjectionType>equirectangular"));
        assertArrayEquals(patched, SphericalMetadata.patchMoov(patched), "tagging twice changes nothing");
    }
}
