package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.wendify.rewatch.render.SoundMix;
import com.wendify.rewatch.timeline.TimeMap;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.VoiceLine;
import com.wendify.rewatch.timeline.WavReader;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class VoiceMixTest {
    private static final int RATE = SoundMix.RATE;

    private static SoundMix.Listener still(double seconds) {
        SoundMix.Listener l = new SoundMix.Listener(20);
        for (int i = 0; i <= seconds * 20; i++) {
            l.add(0, 0, 0, 0, 0, 1, 0, 1, 0);
        }
        return l;
    }

    private static WavReader.Audio steady(double seconds, float level) {
        float[] s = new float[(int) (seconds * RATE)];
        Arrays.fill(s, level);
        return new WavReader.Audio(s, 1, RATE);
    }

    /** Replay starts at 1000 ms and runs at a steady speed. */
    private static float[] mix(SoundMix.Voice v, double speed, double seconds) {
        return SoundMix.mix(List.of(v), still(seconds), video -> 1000 + video * speed, replay -> (replay - 1000) / speed,
                seconds * 1000);
    }

    private static int first(float[] st) {
        for (int i = 0; i < st.length; i += 2) {
            if (Math.abs(st[i]) + Math.abs(st[i + 1]) > 1e-4) {
                return i / 2;
            }
        }
        return -1;
    }

    private static int last(float[] st) {
        for (int i = st.length - 2; i >= 0; i -= 2) {
            if (Math.abs(st[i]) + Math.abs(st[i + 1]) > 1e-4) {
                return i / 2;
            }
        }
        return -1;
    }

    @Test
    void videoSpanStartsWhereTheReplayGetsThereAndLastsItsRealLength() {
        Timeline t = new Timeline();
        t.setSpeedKey(0, 0.5);
        VoiceLine v = new VoiceLine(1, "a.wav", "a", 2000, 1500);
        double[] span = VoiceMix.videoSpan(v, new TimeMap(t, 0, 10_000));
        // Half speed: replay 2000 ms is shown at video 4000 ms; the voice lasts 1500 ms of video, not 3000.
        assertEquals(4000, span[0], 1);
        assertEquals(5500, span[1], 1);
    }

    @Test
    void videoSpanOfALineAlreadyUnderWay() {
        Timeline t = new Timeline();
        VoiceLine v = new VoiceLine(1, "a.wav", "a", 2000, 2000);
        double[] span = VoiceMix.videoSpan(v, new TimeMap(t, 3000, 10_000));
        assertArrayEquals(new double[] {0, 1000}, span, 1);
        assertNull(VoiceMix.videoSpan(v, new TimeMap(t, 4000, 10_000)));
        assertNull(VoiceMix.videoSpan(v, new TimeMap(t, 0, 2000)));
    }

    @Test
    void slowMotionDoesNotStretchAVoiceLine() {
        VoiceLine line = new VoiceLine(1, "a.wav", "a", 1500, 200);
        SoundMix.Voice v = VoiceMix.voice(line, steady(0.2, 0.5F), 1000, null);
        float[] out = mix(v, 0.5, 2);
        // Starts at video 1000 ms (replay 1500 at half speed) and lasts 0.2 s of video, at full level in both ears.
        assertEquals(RATE, first(out), 2);
        assertEquals(RATE + RATE / 5, last(out), 3);
        int s = RATE + 100;
        assertEquals(0.5, out[s * 2], 1e-3);
        assertEquals(0.5, out[s * 2 + 1], 1e-3);
    }

    @Test
    void fastMotionDoesNotShortenIt() {
        VoiceLine line = new VoiceLine(1, "a.wav", "a", 1500, 400);
        SoundMix.Voice v = VoiceMix.voice(line, steady(0.4, 0.5F), 1000, null);
        float[] out = mix(v, 2, 2);
        assertEquals(RATE / 4, first(out), 2);
        assertEquals(RATE / 4 + RATE * 2 / 5, last(out), 3);
    }

    @Test
    void trimmedAndCutLinesPlayOnlyTheirPart() {
        // First half quiet, second half loud: trimmed to start 500 ms in and play 300 ms of the loud half.
        float[] s = new float[RATE];
        Arrays.fill(s, 0, RATE / 2, 0.25F);
        Arrays.fill(s, RATE / 2, RATE, 0.5F);
        VoiceLine line = new VoiceLine(1, "a.wav", "a", 1000, 300);
        line.trimStartMs = 500;
        SoundMix.Voice v = VoiceMix.voice(line, new WavReader.Audio(s, 1, RATE), 1000, null);
        float[] out = mix(v, 1, 1);
        assertEquals(0, first(out), 2);
        assertEquals(RATE * 3 / 10, last(out), 3);
        assertEquals(0.5, out[200], 1e-3);
    }

    @Test
    void anExportStartingMidLineJoinsItPartWay() {
        float[] s = new float[RATE];
        Arrays.fill(s, 0, RATE / 2, 0.25F);
        Arrays.fill(s, RATE / 2, RATE, 0.5F);
        VoiceLine line = new VoiceLine(1, "a.wav", "a", 400, 1000);
        // The export starts at 1000: the first 600 ms of the line (all the quiet half) are gone; 400 ms of loud remain.
        SoundMix.Voice v = VoiceMix.voice(line, new WavReader.Audio(s, 1, RATE), 1000, null);
        float[] out = mix(v, 1, 1);
        assertEquals(0, first(out), 2);
        assertEquals(RATE * 2 / 5, last(out), 3);
        assertEquals(0.5, out[200], 1e-3);
    }

    @Test
    void positionalLinesFadeWithDistanceFromTheSpeaker() {
        VoiceLine line = new VoiceLine(1, "a.wav", "a", 1500, 200);
        line.positional = true;
        List<double[]> places = List.of(new double[] {1450, 0, 0, 4}, new double[] {1500, 0, 0, 4}, new double[] {1550, 0, 0, 4});
        SoundMix.Voice v = VoiceMix.voice(line, steady(0.2, 0.5F), 1000, places);
        float[] out = mix(v, 0.5, 2);
        int s = RATE + 100;
        assertEquals(0.5 * 0.75 * Math.sqrt(0.5), out[s * 2], 1e-3);
        assertEquals(out[s * 2], out[s * 2 + 1], 1e-4);
        assertEquals(RATE + RATE / 5, last(out), 3);
    }

    @Test
    void mixOntoAddsToAnExistingMix() {
        VoiceLine line = new VoiceLine(1, "a.wav", "a", 1000, 100);
        SoundMix.Voice v = VoiceMix.voice(line, steady(0.1, 0.25F), 1000, null);
        float[] base = new float[RATE * 2];
        Arrays.fill(base, 0.25F);
        float[] out = SoundMix.mixOnto(base, List.of(v), still(1), video -> 1000 + video, replay -> replay - 1000, 1000);
        assertEquals(0.5, out[200], 1e-3);
        assertEquals(0.25, out[RATE], 1e-3);
    }

    @Test
    void silentOrEmptyLinesGiveNoVoice() {
        VoiceLine line = new VoiceLine(1, "a.wav", "a", 1000, 100);
        line.gain = 0;
        assertNull(VoiceMix.voice(line, steady(0.1, 0.5F), 1000, null));
        VoiceLine past = new VoiceLine(2, "a.wav", "a", 0, 100);
        assertNull(VoiceMix.voice(past, steady(0.1, 0.5F), 1000, null));
    }
}
