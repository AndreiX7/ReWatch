package com.wendify.rewatch.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class SoundMixTest {
    /** A camera standing at the origin looking south (+Z) for the whole video, at 20 fps. */
    private static SoundMix.Listener still(double seconds) {
        SoundMix.Listener l = new SoundMix.Listener(20);
        for (int i = 0; i <= seconds * 20; i++) {
            l.add(0, 0, 0, 0, 0, 1, 0, 1, 0);
        }
        return l;
    }

    /** One second of a steady tone level (DC) at 48 kHz, mono: easy to measure. */
    private static SoundMix.Clip steady(double seconds) {
        float[] s = new float[(int) (seconds * SoundMix.RATE)];
        Arrays.fill(s, 0.5F);
        return new SoundMix.Clip(s, 1, SoundMix.RATE);
    }

    private static float[] mix(SoundMix.Voice v, double speed, double seconds) {
        // Replay starts at 1000 ms; the video plays it at a steady speed.
        return SoundMix.mix(List.of(v), still(seconds), video -> 1000 + video * speed, replay -> (replay - 1000) / speed,
                seconds * 1000);
    }

    private static int firstSound(float[] stereo) {
        for (int i = 0; i < stereo.length; i += 2) {
            if (Math.abs(stereo[i]) + Math.abs(stereo[i + 1]) > 1e-4) {
                return i / 2;
            }
        }
        return -1;
    }

    private static int lastSound(float[] stereo) {
        for (int i = stereo.length - 2; i >= 0; i -= 2) {
            if (Math.abs(stereo[i]) + Math.abs(stereo[i + 1]) > 1e-4) {
                return i / 2;
            }
        }
        return -1;
    }

    @Test
    void startsWhenItPlayedAndIsCentredInFront() {
        SoundMix.Voice v = new SoundMix.Voice(steady(0.2), false, 0, true, false, 16).key(1500, 0, 0, 4, 1, 1);
        float[] out = mix(v, 1, 1);
        assertEquals(SoundMix.RATE / 2, firstSound(out), 2);
        int s = SoundMix.RATE / 2 + 100;
        // Straight ahead: the same in both ears, about 0.7 of it; 4 of 16 blocks away keeps 3/4.
        assertEquals(out[s * 2], out[s * 2 + 1], 1e-4);
        assertEquals(0.5 * 0.75 * Math.sqrt(0.5), out[s * 2], 1e-3);
        assertEquals(SoundMix.RATE / 2 + SoundMix.RATE / 5, lastSound(out), 3);
    }

    @Test
    void tooFarAwayIsSilentAndUnattenuatedIsNot() {
        SoundMix.Voice far = new SoundMix.Voice(steady(0.2), false, 0, true, false, 16).key(1000, 0, 0, 20, 1, 1);
        assertTrue(SoundMix.isSilent(mix(far, 1, 1)));
        SoundMix.Voice everywhere = new SoundMix.Voice(steady(0.2), false, 0, false, false, 16).key(1000, 0, 0, 20, 1, 1);
        assertTrue(!SoundMix.isSilent(mix(everywhere, 1, 1)));
    }

    @Test
    void soundsToTheRightAreHeardOnTheRight() {
        // Looking south (+Z), west (-X) is on the right.
        SoundMix.Voice west = new SoundMix.Voice(steady(0.2), false, 0, true, false, 16).key(1000, -3, 0, 0, 1, 1);
        float[] out = mix(west, 1, 1);
        int s = 200;
        assertTrue(out[s * 2 + 1] > 0.1 && Math.abs(out[s * 2]) < 1e-4, out[s * 2] + " / " + out[s * 2 + 1]);
    }

    @Test
    void slowMotionStretchesAndHigherPitchShortens() {
        SoundMix.Voice v = new SoundMix.Voice(steady(0.2), false, 0, false, false, 16).key(1000, 0, 0, 0, 1, 1);
        float[] slow = mix(v, 0.5, 1);
        assertEquals(SoundMix.RATE * 2 / 5, lastSound(slow) - firstSound(slow), 4);
        SoundMix.Voice high = new SoundMix.Voice(steady(0.2), false, 0, false, false, 16).key(1000, 0, 0, 0, 1, 2);
        float[] fast = mix(high, 1, 1);
        assertEquals(SoundMix.RATE / 10, lastSound(fast) - firstSound(fast), 4);
    }

    @Test
    void loopsUntilStopped() {
        SoundMix.Voice v = new SoundMix.Voice(steady(0.1), true, 0, false, false, 16).key(1000, 0, 0, 0, 1, 1).end(1600);
        float[] out = mix(v, 1, 1);
        assertEquals(SoundMix.RATE * 6 / 10, lastSound(out), 20);
    }

    @Test
    void loudnessIsKeptBelowClipping() {
        float[] samples = {0.5F, 0.9F, 3F, -3F};
        SoundMix.limit(samples);
        assertEquals(0.5F, samples[0], 1e-6);
        assertTrue(samples[1] > 0.8F && samples[1] < 0.9F);
        assertTrue(samples[2] <= 1F && samples[3] >= -1F);
    }
}
