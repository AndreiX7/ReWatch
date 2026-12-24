package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class LipSyncTest {
    private static final int RATE = 16000;

    /** Appends {@code ms} of a sine (amp 0 = silence) to the buffer at {@code atMs}. */
    private static void tone(float[] buf, int atMs, int ms, double hz, double amp) {
        int a = atMs * RATE / 1000, n = ms * RATE / 1000;
        for (int i = 0; i < n && a + i < buf.length; i++) {
            buf[a + i] += (float) (amp * Math.sin(2 * Math.PI * hz * i / RATE));
        }
    }

    private static float[] buffer(int ms) {
        return new float[ms * RATE / 1000];
    }

    private static void assertWellFormed(List<LipSync.Key> keys, int minHold) {
        assertEquals(MouthShape.CLOSED, keys.get(keys.size() - 1).shape(), "ends closed");
        for (int i = 1; i < keys.size(); i++) {
            assertTrue(keys.get(i).timeMs() > keys.get(i - 1).timeMs(), "time order " + keys);
            assertTrue(keys.get(i).shape() != keys.get(i - 1).shape(), "merged " + keys);
            if (i < keys.size() - 1 && i > 0) {
                assertTrue(keys.get(i + 1).timeMs() - keys.get(i).timeMs() >= minHold, "min hold " + keys);
            }
        }
    }

    @Test
    void silenceGivesNoOpenMouth() {
        assertTrue(LipSync.analyse(buffer(2000), RATE, LipSync.Settings.DEFAULT).isEmpty());
        float[] dither = buffer(2000);
        for (int i = 0; i < dither.length; i++) {
            dither[i] = (i % 2 == 0 ? 1 : -1) * 2e-5f;
        }
        assertTrue(LipSync.analyse(dither, RATE).stream().allMatch(k -> k.shape() == MouthShape.CLOSED));
        assertTrue(LipSync.analyse(new float[0], RATE).isEmpty());
    }

    @Test
    void toneBurstOpensThenCloses() {
        float[] buf = buffer(3000);
        tone(buf, 1000, 1000, 220, 0.5);
        List<LipSync.Key> keys = LipSync.analyse(buf, RATE, LipSync.Settings.DEFAULT);
        assertWellFormed(keys, 50);
        assertEquals(new LipSync.Key(0, MouthShape.CLOSED), keys.get(0));
        assertEquals(MouthShape.CLOSED, LipSync.shapeAt(keys, 900));
        assertEquals(MouthShape.OPEN, LipSync.shapeAt(keys, 1500));
        assertEquals(MouthShape.CLOSED, LipSync.shapeAt(keys, 2500));
        long opens = keys.stream().filter(k -> k.shape() != MouthShape.CLOSED).findFirst().orElseThrow().timeMs();
        assertTrue(opens >= 950 && opens <= 1100, "opens near 1 s: " + keys);
        long closes = keys.get(keys.size() - 1).timeMs();
        assertTrue(closes >= 2000 && closes <= 2300, "closes soon after 2 s: " + keys);
        // Deterministic.
        assertEquals(keys, LipSync.analyse(buf.clone(), RATE, LipSync.Settings.DEFAULT));
    }

    @Test
    void mouthFollowsSpeechWithinOneWindow() {
        // Speech that starts in the second window, at rates where 50 ms is and is not a whole number of samples.
        for (int rate : new int[] {11025, 16000, 22050, 44100, 48000}) {
            float[] buf = new float[2 * rate];
            for (int i = rate / 20; i < rate; i++) {
                buf[i] = (float) (0.5 * Math.sin(2 * Math.PI * 220 * i / rate));
            }
            List<LipSync.Key> keys = LipSync.analyse(buf, rate);
            assertEquals(MouthShape.CLOSED, keys.get(0).shape(), "rate " + rate);
            assertTrue(keys.get(1).timeMs() <= 50, "opens with the sound at rate " + rate + ": " + keys);
            // A 50 ms gap in the speech is seen for 50 ms, not for 100.
            LipSync.Settings sharp = new LipSync.Settings(50, 50, 0.5, 0.12, 0.07, 0, 0, 0.45, 0, 50);
            java.util.Arrays.fill(buf, rate / 2, rate / 2 + rate / 20, 0f);
            List<LipSync.Key> gap = LipSync.analyse(buf, rate, sharp);
            assertTrue(LipSync.shapeAt(gap, 525) != MouthShape.OPEN, "rate " + rate + ": " + gap);
            assertEquals(MouthShape.OPEN, LipSync.shapeAt(gap, 575), "rate " + rate + ": " + gap);
        }
    }

    @Test
    void soundRunningToTheEndStillEndsClosed() {
        float[] buf = buffer(1000);
        tone(buf, 0, 1000, 300, 0.4);
        List<LipSync.Key> keys = LipSync.analyse(buf, RATE);
        assertEquals(MouthShape.CLOSED, keys.get(keys.size() - 1).shape());
        assertEquals(1000, keys.get(keys.size() - 1).timeMs());
    }

    @Test
    void quietLevelGivesHalfAndLoudGivesOpen() {
        float[] buf = buffer(3000);
        tone(buf, 500, 1000, 220, 0.6);
        tone(buf, 1500, 1000, 220, 0.18); // 30 % of the loud level
        List<LipSync.Key> keys = LipSync.analyse(buf, RATE);
        assertEquals(MouthShape.OPEN, LipSync.shapeAt(keys, 1000));
        assertEquals(MouthShape.HALF, LipSync.shapeAt(keys, 2000));
    }

    @Test
    void minHoldSuppressesFlicker() {
        // 40 ms bursts with 40 ms gaps: shorter than the minimum hold.
        float[] buf = buffer(2000);
        for (int t = 200; t < 1800; t += 80) {
            tone(buf, t, 40, 220, 0.5);
        }
        LipSync.Settings coarse = new LipSync.Settings(20, 20, 0.5, 0.12, 0.07, 0, 0, 0.45, 0, 60);
        List<LipSync.Key> held = LipSync.analyse(buf, RATE, coarse);
        assertWellFormed(held, 60);
        List<LipSync.Key> raw = LipSync.analyse(buf, RATE, coarse.withMinHoldMs(0));
        assertTrue(raw.size() > held.size() + 10, "no hold flickers: " + raw.size() + " vs " + held.size());
        assertWellFormed(LipSync.analyse(buf, RATE, coarse.withMinHoldMs(150)), 150);
    }

    @Test
    void gateKeepsBackgroundNoiseShut() {
        float[] buf = buffer(3000);
        tone(buf, 0, 3000, 180, 0.02); // constant hum, 4 % of the voice level
        tone(buf, 1000, 1000, 220, 0.5);
        for (double sens : new double[] {0, 0.5, 1}) {
            List<LipSync.Key> keys = LipSync.analyse(buf, RATE, LipSync.Settings.DEFAULT.withSensitivity(sens));
            assertEquals(MouthShape.CLOSED, LipSync.shapeAt(keys, 500), "sens " + sens);
            assertEquals(MouthShape.CLOSED, LipSync.shapeAt(keys, 2600), "sens " + sens);
            assertTrue(LipSync.shapeAt(keys, 1500) != MouthShape.CLOSED, "sens " + sens);
        }
        // Higher sensitivity opens for quieter speech.
        float[] soft = buffer(3000);
        tone(soft, 0, 3000, 220, 0.5);
        tone(soft, 1000, 1000, 220, -0.45); // dips to 10 % of the level for a second
        assertEquals(MouthShape.CLOSED,
                LipSync.shapeAt(LipSync.analyse(soft, RATE, LipSync.Settings.DEFAULT.withSensitivity(0)), 1500));
        assertTrue(LipSync.shapeAt(LipSync.analyse(soft, RATE, LipSync.Settings.DEFAULT.withSensitivity(1)), 1500)
                != MouthShape.CLOSED);
    }

    @Test
    void darkSustainedVowelBecomesRound() {
        float[] buf = buffer(2600);
        tone(buf, 200, 1000, 2500, 0.5); // bright: high zero-crossing rate
        tone(buf, 1300, 1000, 150, 0.5); // dark: low zero-crossing rate
        List<LipSync.Key> keys = LipSync.analyse(buf, RATE);
        assertEquals(MouthShape.OPEN, LipSync.shapeAt(keys, 700));
        assertEquals(MouthShape.ROUND, LipSync.shapeAt(keys, 1800));
        List<LipSync.Key> noRound = LipSync.analyse(buf, RATE, LipSync.Settings.DEFAULT.withRoundAmount(0));
        assertTrue(noRound.stream().noneMatch(k -> k.shape() == MouthShape.ROUND));
        assertTrue(keys.stream().noneMatch(k -> k.shape() == MouthShape.SMILE));
    }

    @Test
    void readsAndAnalysesASyntheticWav() throws Exception {
        float[] stereo = new float[2 * RATE];
        for (int i = RATE / 4; i < 3 * RATE / 4; i++) {
            float v = (float) (0.5 * Math.sin(2 * Math.PI * 200 * i / RATE));
            stereo[2 * i] = v;
            stereo[2 * i + 1] = v;
        }
        WavReader.Audio a = WavReader.read(WavReaderTest.pcm16(2, RATE, stereo));
        List<LipSync.Key> keys = LipSync.analyse(a.mono(), a.sampleRate());
        assertEquals(MouthShape.OPEN, LipSync.shapeAt(keys, 500));
        assertEquals(MouthShape.CLOSED, LipSync.shapeAt(keys, 950));
    }
}
