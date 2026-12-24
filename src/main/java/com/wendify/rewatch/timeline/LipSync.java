package com.wendify.rewatch.timeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns a voice line into mouth keys. Pure and deterministic: the same samples and settings always give the same keys.
 * Mirrors the web POC ({@code docs/mockups/talking-mouth-poc.html}):
 * <ol>
 * <li>RMS and zero-crossing rate per window (50 ms windows every 50 ms by default, i.e. one key per game tick).</li>
 * <li>Level = RMS relative to the line's 95th-percentile window level (ignoring near-silence), times a gain from
 * {@link Settings#sensitivity()}, clamped to 0..1.</li>
 * <li>Smoothed with a fast attack and a slower release.</li>
 * <li>Gate with hysteresis: the mouth opens once the level reaches {@code gateOpen} and shuts below
 * {@code gateClose}.</li>
 * <li>Quantised: HALF below {@code openLevel}, else OPEN; ROUND instead of OPEN when the zero-crossing rate stays
 * clearly below the line's median for two windows (dark "oo/oh" vowels). SMILE is never produced.</li>
 * <li>Hold: a shape stays for at least {@code minHoldMs} before the mouth follows the signal again (so blips and short
 * gaps are swallowed); the shut mouth before the first sound is not held; only changes become keys; the last key is
 * always CLOSED.</li>
 * </ol>
 * Keys are hold-style: each shape lasts until the next key.
 */
public final class LipSync {
    private LipSync() {
    }

    /** One mouth key: the shape that starts at {@code timeMs} (relative to the start of the line) and holds. */
    public record Key(long timeMs, MouthShape shape) {
    }

    /**
     * @param windowMs    RMS window length
     * @param hopMs       step between windows (the key resolution); 50 ms = one key per tick
     * @param sensitivity 0..1; 0.5 = neutral gain, higher opens the mouth for quieter sounds (gain 0.5 + sensitivity)
     * @param gateOpen    level (0..1) at which a closed mouth opens
     * @param gateClose   level below which an open mouth closes (less than gateOpen)
     * @param attackMs    smoothing time constant when the level rises
     * @param releaseMs   smoothing time constant when the level falls
     * @param openLevel   level from which the shape is OPEN instead of HALF
     * @param roundAmount 0..1, how readily low-ZCR sustained vowels become ROUND (0 = never)
     * @param minHoldMs   shortest time a shape is held; shapes change on windows, so this rounds up to whole hops
     */
    public record Settings(int windowMs, int hopMs, double sensitivity, double gateOpen, double gateClose,
            double attackMs, double releaseMs, double openLevel, double roundAmount, int minHoldMs) {
        public static final Settings DEFAULT = new Settings(50, 50, 0.5, 0.12, 0.07, 30, 80, 0.45, 0.5, 50);

        public Settings {
            windowMs = Math.max(1, windowMs);
            hopMs = Math.max(1, hopMs);
            sensitivity = clamp01(sensitivity);
            gateOpen = clamp01(gateOpen);
            gateClose = Math.min(clamp01(gateClose), gateOpen);
            attackMs = Math.max(0, attackMs);
            releaseMs = Math.max(0, releaseMs);
            roundAmount = clamp01(roundAmount);
            minHoldMs = Math.max(0, minHoldMs);
        }

        public Settings withSensitivity(double s) {
            return new Settings(windowMs, hopMs, s, gateOpen, gateClose, attackMs, releaseMs, openLevel, roundAmount,
                    minHoldMs);
        }

        public Settings withMinHoldMs(int ms) {
            return new Settings(windowMs, hopMs, sensitivity, gateOpen, gateClose, attackMs, releaseMs, openLevel,
                    roundAmount, ms);
        }

        public Settings withRoundAmount(double r) {
            return new Settings(windowMs, hopMs, sensitivity, gateOpen, gateClose, attackMs, releaseMs, openLevel, r,
                    minHoldMs);
        }
    }

    /**
     * The speech band of a sound (about 300 to 3400 Hz, two-pole high-pass then low-pass), so music bass, rumble and
     * hiss move the mouth less. Returns a new array.
     */
    public static float[] voiceBand(float[] mono, int sampleRate) {
        float[] out = biquad(mono, sampleRate, 300, true);
        double top = Math.min(3400, sampleRate * 0.45);
        return biquad(out, sampleRate, top, false);
    }

    /** One RBJ cookbook biquad, Q = 1/sqrt 2 (Butterworth). */
    private static float[] biquad(float[] x, int rate, double freq, boolean highPass) {
        double w = 2 * Math.PI * freq / rate, cos = Math.cos(w), alpha = Math.sin(w) / (2 * Math.sqrt(0.5));
        double b0 = highPass ? (1 + cos) / 2 : (1 - cos) / 2, b1 = highPass ? -(1 + cos) : 1 - cos, b2 = b0;
        double a0 = 1 + alpha, a1 = -2 * cos, a2 = 1 - alpha;
        b0 /= a0;
        b1 /= a0;
        b2 /= a0;
        a1 /= a0;
        a2 /= a0;
        float[] y = new float[x.length];
        double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
        for (int i = 0; i < x.length; i++) {
            double v = b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1;
            x1 = x[i];
            y2 = y1;
            y1 = v;
            y[i] = (float) v;
        }
        return y;
    }

    /** Peak RMS below this (about -80 dBFS) counts as digital silence: no keys at all. */
    private static final double SILENCE = 1e-4;

    public static List<Key> analyse(float[] mono, int sampleRate) {
        return analyse(mono, sampleRate, Settings.DEFAULT);
    }

    /**
     * @return keys in time order, the first at 0 (normally CLOSED) and the last CLOSED; empty if the line is silent (or
     *         never gets past the gate)
     */
    public static List<Key> analyse(float[] mono, int sampleRate, Settings s) {
        if (mono == null || mono.length == 0 || sampleRate <= 0) {
            return List.of();
        }
        int win = Math.max(1, (int) ((long) sampleRate * s.windowMs() / 1000));
        int hop = Math.max(1, (int) ((long) sampleRate * s.hopMs() / 1000));
        int n = mono.length <= win ? 1 : 1 + (mono.length - win + hop - 1) / hop;

        double[] rms = new double[n];
        double[] zcr = new double[n];
        double peak = 0;
        for (int i = 0; i < n; i++) {
            int a = i * hop, b = Math.min(mono.length, a + win);
            double sum = 0;
            int z = 0;
            for (int j = a; j < b; j++) {
                sum += (double) mono[j] * mono[j];
                if (j > a && (mono[j] >= 0) != (mono[j - 1] >= 0)) {
                    z++;
                }
            }
            int len = Math.max(1, b - a);
            rms[i] = Math.sqrt(sum / len);
            zcr[i] = (double) z / len;
            peak = Math.max(peak, rms[i]);
        }
        if (peak < SILENCE) {
            return List.of();
        }

        // Reference level: 95th percentile of the windows that are not near-silent, so long pauses don't drag it down.
        double ref = percentile(rms, peak * 0.01, 0.95);
        if (ref <= 0) {
            ref = peak;
        }
        // Median ZCR of the loud windows, the baseline the ROUND cue compares against.
        double medZ = medianWhere(zcr, rms, ref * 0.3);

        double gain = 0.5 + s.sensitivity();
        double hopMs = (double) hop * 1000 / sampleRate;
        double up = s.attackMs() <= 0 ? 1 : 1 - Math.exp(-hopMs / s.attackMs());
        double down = s.releaseMs() <= 0 ? 1 : 1 - Math.exp(-hopMs / s.releaseMs());
        double roundBelow = medZ * (1 - 0.6 * s.roundAmount());

        MouthShape[] raw = new MouthShape[n];
        double env = 0;
        boolean open = false;
        boolean prevLowZ = false;
        for (int i = 0; i < n; i++) {
            double v = Math.min(1, rms[i] / ref * gain);
            env += (v - env) * (v > env ? up : down);
            open = open ? env >= s.gateClose() : env >= s.gateOpen();
            boolean lowZ = s.roundAmount() > 0 && medZ > 0 && zcr[i] < roundBelow;
            if (!open) {
                raw[i] = MouthShape.CLOSED;
            } else if (env < s.openLevel()) {
                raw[i] = MouthShape.HALF;
            } else {
                raw[i] = lowZ && prevLowZ ? MouthShape.ROUND : MouthShape.OPEN;
            }
            prevLowZ = open && lowZ;
        }

        // Hold-style keys: a shape, once shown, stays for at least minHoldMs; after that the mouth follows the
        // current window again (as the POC does), so short gaps and blips are swallowed without losing speech.
        long endMs = (long) mono.length * 1000 / sampleRate;
        List<Key> merged = new ArrayList<>();
        MouthShape cur = raw[0];
        // Counted in windows: a hop is not a whole number of ms at every sample rate, and a hold a hair over one hop
        // must not cost a second one.
        int hold = Math.max(1, (int) Math.ceil(s.minHoldMs() / hopMs - 0.05));
        int curStart = cur == MouthShape.CLOSED ? -hold : 0; // the resting mouth may open with the very first sound
        merged.add(new Key(0, cur));
        for (int i = 1; i < n; i++) {
            if (raw[i] != cur && i - curStart >= hold) {
                cur = raw[i];
                curStart = i;
                merged.add(new Key(timeMs(i, hop, sampleRate), cur));
            }
        }
        if (merged.stream().allMatch(k -> k.shape() == MouthShape.CLOSED)) {
            return List.of();
        }
        Key tail = merged.get(merged.size() - 1);
        if (tail.shape() != MouthShape.CLOSED) {
            // Sound ran to the end of the file: shut the mouth at the end, but not before the last shape's hold.
            merged.add(new Key(Math.max(endMs, tail.timeMs() + s.minHoldMs()), MouthShape.CLOSED));
        }
        return List.copyOf(merged);
    }

    /** The shape at {@code timeMs} for hold-style keys (CLOSED before the first key and after the last). */
    public static MouthShape shapeAt(List<Key> keys, long timeMs) {
        MouthShape shape = MouthShape.CLOSED;
        for (Key k : keys) {
            if (k.timeMs() > timeMs) {
                break;
            }
            shape = k.shape();
        }
        return shape;
    }

    private static long timeMs(int window, int hop, int sampleRate) {
        return (long) window * hop * 1000 / sampleRate;
    }

    private static double percentile(double[] values, double above, double p) {
        double[] v = Arrays.stream(values).filter(x -> x > above).sorted().toArray();
        if (v.length == 0) {
            return 0;
        }
        return v[Math.min(v.length - 1, (int) Math.floor(v.length * p))];
    }

    private static double medianWhere(double[] values, double[] level, double minLevel) {
        int c = 0;
        double[] v = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            if (level[i] > minLevel) {
                v[c++] = values[i];
            }
        }
        if (c == 0) {
            return 0;
        }
        Arrays.sort(v, 0, c);
        return v[c / 2];
    }

    private static double clamp01(double v) {
        return Double.isNaN(v) ? 0 : Math.max(0, Math.min(1, v));
    }
}
