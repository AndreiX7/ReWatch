package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MouthColorsTest {
    /** A 64x32 skin filled with one face colour, with optional painted mouth pixels on face row 6. */
    private static MouthColors.Pixels skin(int face, int mouth, int mouthPixels) {
        int[] px = new int[64 * 32];
        for (int y = 8; y < 16; y++) {
            for (int x = 8; x < 16; x++) {
                px[y * 64 + x] = face;
            }
        }
        for (int i = 0; i < mouthPixels; i++) {
            px[(8 + 6) * 64 + 8 + 2 + i] = mouth;
        }
        return new MouthColors.Pixels() {
            public int width() {
                return 64;
            }

            public int height() {
                return 32;
            }

            public int argb(int x, int y) {
                return px[y * 64 + x];
            }
        };
    }

    @Test
    void paintedMouthColourIsUsedForLips() {
        MouthColors.Palette p = MouthColors.fromImage(skin(0xFFBDBDBD, 0xFF4A4A4A, 4));
        assertEquals(0xFF4A4A4A, p.lip());
        assertTrue((p.inside() & 0xFF) < (p.lip() & 0xFF), "inside is darker than the lips");
    }

    @Test
    void withoutPaintedMouthLipsAreADarkerFace() {
        MouthColors.Palette p = MouthColors.fromImage(skin(0xFFC89070, 0, 0));
        int r = (p.lip() >> 16) & 0xFF, g = (p.lip() >> 8) & 0xFF, b = p.lip() & 0xFF;
        assertTrue(r < 0xC8 && g < 0x90 && b < 0x70, "darker than the face");
        assertTrue(r > g && g > b, "keeps the face's hue");
    }

    @Test
    void teethLeanTowardTheLightestFaceColour() {
        MouthColors.Palette grey = MouthColors.fromImage(skin(0xFF808080, 0, 0));
        int r = (grey.teeth() >> 16) & 0xFF, b = grey.teeth() & 0xFF;
        assertTrue(r < 0xEC, "pulled toward the grey face");
        assertTrue(Math.abs(r - b) < 20, "stays neutral for a neutral face");
    }

    @Test
    void longHairOverTheFaceDoesNotColourTheLips() {
        int h = 0xFF1E0B05, m = 0xFF4B1B0D, s = 0xFFFBD7BD, l = 0xFFFDE9D5, c = 0xFFC2A186, e = 0xFF000000;
        int[][] face = {{h, h, h, h, h, h, h, h}, {h, m, m, m, m, m, m, h}, {h, m, m, m, m, m, m, h}, {h, m, m, m, m, m, m, h},
                {m, m, e, m, m, e, m, m}, {m, m, h, s, m, h, h, m}, {m, l, c, s, s, c, l, m}, {h, m, l, l, l, l, m, h}};
        MouthColors.Palette p = MouthColors.fromImage(new MouthColors.Pixels() {
            public int width() {
                return 64;
            }

            public int height() {
                return 64;
            }

            public int argb(int x, int y) {
                return x >= 8 && x < 16 && y >= 8 && y < 16 ? face[y - 8][x - 8] : 0;
            }
        });
        int r = (p.lip() >> 16) & 0xFF, b = p.lip() & 0xFF;
        assertTrue(r > 0x80, "a shade of the skin, not of the hair: " + Integer.toHexString(p.lip()));
        assertTrue(r > b, "keeps the skin's hue");
    }

    /** A face of one colour with dark pixels at the given {x, row} places. */
    private static int[][] coverOf(int[]... dark) {
        int[][] face = new int[8][8];
        for (int[] row : face) {
            java.util.Arrays.fill(row, 0xFFE0B090);
        }
        for (int[] p : dark) {
            face[p[1]][p[0]] = 0xFF803838;
        }
        return MouthColors.cover(face);
    }

    private static int covered(int[][] cover) {
        int n = 0;
        for (int[] row : cover) {
            for (int c : row) {
                n += c != 0 ? 1 : 0;
            }
        }
        return n;
    }

    @Test
    void paintedMouthIsCoveredWithTheSkinBesideIt() {
        int[][] cover = coverOf(new int[] {3, 6}, new int[] {4, 6});
        assertEquals(2, covered(cover));
        assertEquals(0xFFE0B090, cover[0][3]);
        assertEquals(0xFFE0B090, cover[0][4]);
        assertEquals(4, covered(coverOf(new int[] {2, 6}, new int[] {5, 6}, new int[] {3, 6}, new int[] {4, 6})));
    }

    @Test
    void beardsAndShadowsStay() {
        // A goatee: two full rows of four.
        assertEquals(0, covered(coverOf(new int[] {2, 6}, new int[] {3, 6}, new int[] {4, 6}, new int[] {5, 6},
                new int[] {2, 7}, new int[] {3, 7}, new int[] {4, 7}, new int[] {5, 7})));
        // A shadow along the whole chin.
        int[][] chin = new int[8][];
        for (int x = 0; x < 8; x++) {
            chin[x] = new int[] {x, 7};
        }
        assertEquals(0, covered(coverOf(chin)));
        // A small beard round the mouth: a row of four and two below.
        assertEquals(0, covered(coverOf(new int[] {2, 6}, new int[] {3, 6}, new int[] {4, 6}, new int[] {5, 6},
                new int[] {3, 7}, new int[] {4, 7})));
        // The lower edge of a frame that runs up on both sides.
        assertEquals(0, covered(coverOf(new int[] {1, 5}, new int[] {6, 5}, new int[] {1, 6}, new int[] {2, 6},
                new int[] {3, 6}, new int[] {4, 6}, new int[] {5, 6}, new int[] {6, 6})));
        // A single dark pixel (a mole), and a patch at the side.
        assertEquals(0, covered(coverOf(new int[] {3, 6})));
        assertEquals(0, covered(coverOf(new int[] {0, 6}, new int[] {1, 6})));
    }

    @Test
    void transparentFaceFallsBack() {
        assertEquals(MouthColors.FALLBACK, MouthColors.fromImage(skin(0, 0, 0)));
    }
}
