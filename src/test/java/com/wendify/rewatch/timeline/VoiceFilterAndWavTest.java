package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class VoiceFilterAndWavTest {
    private static final int RATE = 48000;

    private static float[] sine(double hz, int ms) {
        float[] b = new float[ms * RATE / 1000];
        for (int i = 0; i < b.length; i++) {
            b[i] = (float) (0.5 * Math.sin(2 * Math.PI * hz * i / RATE));
        }
        return b;
    }

    private static double rms(float[] b) {
        double s = 0;
        for (int i = b.length / 4; i < b.length; i++) {
            s += b[i] * b[i];
        }
        return Math.sqrt(s / (b.length - b.length / 4));
    }

    @Test
    void voiceBandKeepsSpeechAndCutsBassAndHiss() {
        double speech = rms(LipSync.voiceBand(sine(1000, 500), RATE)) / rms(sine(1000, 500));
        double bass = rms(LipSync.voiceBand(sine(60, 500), RATE)) / rms(sine(60, 500));
        double hiss = rms(LipSync.voiceBand(sine(12000, 500), RATE)) / rms(sine(12000, 500));
        assertTrue(speech > 0.85, "speech kept: " + speech);
        assertTrue(bass < 0.1, "bass cut: " + bass);
        assertTrue(hiss < 0.15, "hiss cut: " + hiss);
    }

    @Test
    void wavWriterRoundTrips() throws Exception {
        float[] st = {0F, 0.5F, -0.5F, 1F, -1F, 0.25F};
        WavReader.Audio a = WavReader.read(WavWriter.pcm16(st, 2, 22050));
        assertEquals(2, a.channels());
        assertEquals(22050, a.sampleRate());
        assertEquals(3, a.frames());
        for (int i = 0; i < st.length; i++) {
            assertEquals(st[i], a.samples()[i], 1e-3);
        }
    }

    @Test
    void lineSettingsReachTheAnalysis() {
        VoiceLine v = new VoiceLine(1, "a.wav", "a", 0, 1000);
        v.lipSensitivity = 0.9;
        v.lipOpen = 0.3;
        v.lipHoldMs = 120;
        LipSync.Settings s = v.lipSettings();
        assertEquals(0.9, s.sensitivity(), 1e-9);
        assertEquals(0.3, s.gateOpen(), 1e-9);
        assertTrue(s.gateClose() < s.gateOpen());
        assertEquals(120, s.minHoldMs());
    }
}
