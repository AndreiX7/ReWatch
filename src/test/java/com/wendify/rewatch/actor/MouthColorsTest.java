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
    void transparentFaceFallsBack() {
        assertEquals(MouthColors.FALLBACK, MouthColors.fromImage(skin(0, 0, 0)));
    }
}
