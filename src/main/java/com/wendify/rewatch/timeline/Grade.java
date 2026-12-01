package com.wendify.rewatch.timeline;

import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.Nullable;

/**
 * A colour grade: the look of the picture. Basic corrections, three colour wheels (shadows, midtones, highlights) and
 * an optional LUT file. Keys on the grade track blend from one look to the next over time.
 *
 * @param exposure    brightness in stops (0 = unchanged)
 * @param contrast    1 = unchanged
 * @param saturation  1 = unchanged, 0 = black and white
 * @param temperature -1 cool (blue) to 1 warm (orange)
 * @param tint        -1 green to 1 magenta
 * @param vignette    0 to 1: darkening towards the corners
 * @param lift        the shadows wheel
 * @param gamma       the midtones wheel
 * @param gain        the highlights wheel
 * @param lut         a .cube file in the LUT folder, or null
 * @param lutStrength 0 to 1: how much of the LUT's look is used
 */
public record Grade(double exposure, double contrast, double saturation, double temperature, double tint, double vignette,
                    Wheel lift, Wheel gamma, Wheel gain, @Nullable String lut, double lutStrength) {

    /**
     * A colour wheel: the puck's place in the circle ({@code x}, {@code y}; its angle is the hue, its distance from the
     * middle how strong) and a brightness level for that range (0 = unchanged).
     */
    public record Wheel(double x, double y, double level) {
        public static final Wheel NEUTRAL = new Wheel(0, 0, 0);

        public Wheel {
            double r = Math.sqrt(x * x + y * y);
            if (r > 1) {
                x /= r;
                y /= r;
            }
            level = clamp(level, -1, 1);
        }

        public static Wheel hue(double degrees, double amount, double level) {
            double a = Math.toRadians(degrees);
            return new Wheel(Math.cos(a) * amount, Math.sin(a) * amount, level);
        }

        public boolean isNeutral() {
            return Math.abs(x) < 1e-6 && Math.abs(y) < 1e-6 && Math.abs(level) < 1e-6;
        }

        /**
         * The wheel as red, green and blue offsets: the hue at the puck's angle (red at 0°, green at 120°, blue at
         * 240°), made to average zero so the colour shifts without brightening, scaled by the puck's distance, plus the
         * level on all three.
         */
        public double[] rgb() {
            double[] c = new double[3];
            for (int i = 0; i < 3; i++) {
                double axis = Math.toRadians(120 * i);
                c[i] = (x * Math.cos(axis) + y * Math.sin(axis)) * (2.0 / 3.0) + level;
            }
            return c;
        }

        static Wheel lerp(Wheel a, Wheel b, double t) {
            return new Wheel(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.level + (b.level - a.level) * t);
        }
    }

    public static final Grade NEUTRAL = new Grade(0, 1, 1, 0, 0, 0, Wheel.NEUTRAL, Wheel.NEUTRAL, Wheel.NEUTRAL, null, 1);

    public Grade {
        exposure = clamp(exposure, -4, 4);
        contrast = clamp(contrast, 0, 3);
        saturation = clamp(saturation, 0, 3);
        temperature = clamp(temperature, -1, 1);
        tint = clamp(tint, -1, 1);
        vignette = clamp(vignette, 0, 1);
        lift = lift == null ? Wheel.NEUTRAL : lift;
        gamma = gamma == null ? Wheel.NEUTRAL : gamma;
        gain = gain == null ? Wheel.NEUTRAL : gain;
        lut = lut == null || lut.isBlank() ? null : lut;
        lutStrength = clamp(lutStrength, 0, 1);
    }

    static double clamp(double v, double lo, double hi) {
        return Double.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
    }

    public boolean isNeutral() {
        return Math.abs(exposure) < 1e-6 && Math.abs(contrast - 1) < 1e-6 && Math.abs(saturation - 1) < 1e-6
                && Math.abs(temperature) < 1e-6 && Math.abs(tint) < 1e-6 && vignette < 1e-6 && lift.isNeutral()
                && gamma.isNeutral() && gain.isNeutral() && (lut == null || lutStrength < 1e-6);
    }

    public Grade withExposure(double v) {
        return new Grade(v, contrast, saturation, temperature, tint, vignette, lift, gamma, gain, lut, lutStrength);
    }

    public Grade withContrast(double v) {
        return new Grade(exposure, v, saturation, temperature, tint, vignette, lift, gamma, gain, lut, lutStrength);
    }

    public Grade withSaturation(double v) {
        return new Grade(exposure, contrast, v, temperature, tint, vignette, lift, gamma, gain, lut, lutStrength);
    }

    public Grade withTemperature(double v) {
        return new Grade(exposure, contrast, saturation, v, tint, vignette, lift, gamma, gain, lut, lutStrength);
    }

    public Grade withTint(double v) {
        return new Grade(exposure, contrast, saturation, temperature, v, vignette, lift, gamma, gain, lut, lutStrength);
    }

    public Grade withVignette(double v) {
        return new Grade(exposure, contrast, saturation, temperature, tint, v, lift, gamma, gain, lut, lutStrength);
    }

    /** Sets wheel 0 (shadows), 1 (midtones) or 2 (highlights). */
    public Grade withWheel(int which, Wheel w) {
        return new Grade(exposure, contrast, saturation, temperature, tint, vignette, which == 0 ? w : lift,
                which == 1 ? w : gamma, which == 2 ? w : gain, lut, lutStrength);
    }

    public Wheel wheel(int which) {
        return which == 0 ? lift : which == 1 ? gamma : gain;
    }

    public Grade withLut(@Nullable String file, double strength) {
        return new Grade(exposure, contrast, saturation, temperature, tint, vignette, lift, gamma, gain, file, strength);
    }

    // ------------------------------------------------------------------ presets

    /** A ready-made look to start from. */
    public record Preset(String id, Grade grade) {
    }

    public static final List<Preset> PRESETS = List.of(
            new Preset("neutral", NEUTRAL),
            new Preset("cinematic", new Grade(0, 1.15, 1.05, 0.05, 0, 0.2,
                    Wheel.hue(195, 0.35, -0.03), Wheel.NEUTRAL, Wheel.hue(30, 0.3, 0.02), null, 1)),
            new Preset("warm", new Grade(0.1, 1.05, 1.1, 0.4, 0.05, 0.1,
                    Wheel.hue(20, 0.15, 0), Wheel.NEUTRAL, Wheel.hue(40, 0.2, 0), null, 1)),
            new Preset("night", new Grade(-0.7, 1.1, 0.65, -0.45, 0, 0.35,
                    Wheel.hue(230, 0.35, -0.02), Wheel.hue(220, 0.15, 0), Wheel.NEUTRAL, null, 1)),
            new Preset("mono", new Grade(0, 1.25, 0, 0, 0, 0.25, Wheel.NEUTRAL, Wheel.NEUTRAL, Wheel.NEUTRAL, null, 1)),
            new Preset("vintage", new Grade(0.05, 0.85, 0.7, 0.2, 0.05, 0.4,
                    Wheel.hue(40, 0.25, 0.06), Wheel.hue(60, 0.1, 0), Wheel.hue(30, 0.15, -0.05), null, 1)),
            new Preset("vivid", new Grade(0.05, 1.12, 1.4, 0.03, 0, 0.1, Wheel.NEUTRAL, Wheel.NEUTRAL, Wheel.NEUTRAL, null, 1)));

    @Nullable
    public static Preset preset(String id) {
        for (Preset p : PRESETS) {
            if (p.id.equals(id)) {
                return p;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ along the track

    /**
     * The grade of one frame: the sliders and wheels blended between keys, and up to two LUTs (the keys on either side,
     * each with its share) so one LUT can fade into another.
     */
    public record Frame(Grade grade, @Nullable String lutA, double weightA, @Nullable String lutB, double weightB) {
        public static final Frame NONE = new Frame(NEUTRAL, null, 0, null, 0);

        public boolean isNeutral() {
            return grade.isNeutral() && (lutA == null || weightA < 1e-6) && (lutB == null || weightB < 1e-6);
        }
    }

    /**
     * The grade at a replay time. The first key's look holds from the start and the last one's to the end, so a single
     * key grades the whole shot; a key without a value is the plain picture.
     */
    public static Frame along(List<TrackKey<Grade>> keys, double timeMs) {
        if (keys.isEmpty()) {
            return Frame.NONE;
        }
        int i = -1;
        for (int k = 0; k < keys.size(); k++) {
            if (keys.get(k).timeMs <= timeMs) {
                i = k;
            }
        }
        if (i < 0) {
            return single(keys.getFirst().value);
        }
        if (i == keys.size() - 1) {
            return single(keys.get(i).value);
        }
        TrackKey<Grade> a = keys.get(i), b = keys.get(i + 1);
        double t = a.blend(timeMs, b.timeMs);
        Grade ga = a.value == null ? NEUTRAL : a.value, gb = b.value == null ? NEUTRAL : b.value;
        Grade mixed = lerp(ga, gb, t);
        double wa = ga.lut == null ? 0 : ga.lutStrength * (1 - t);
        double wb = gb.lut == null ? 0 : gb.lutStrength * t;
        if (ga.lut != null && Objects.equals(ga.lut, gb.lut)) {
            return new Frame(mixed, ga.lut, wa + wb, null, 0);
        }
        return new Frame(mixed, ga.lut, wa, gb.lut, wb);
    }

    private static Frame single(@Nullable Grade g) {
        if (g == null) {
            return Frame.NONE;
        }
        return new Frame(g, g.lut, g.lut == null ? 0 : g.lutStrength, null, 0);
    }

    /** Blends the sliders and wheels (LUTs are blended by {@link #along}). */
    public static Grade lerp(Grade a, Grade b, double t) {
        return new Grade(
                a.exposure + (b.exposure - a.exposure) * t,
                a.contrast + (b.contrast - a.contrast) * t,
                a.saturation + (b.saturation - a.saturation) * t,
                a.temperature + (b.temperature - a.temperature) * t,
                a.tint + (b.tint - a.tint) * t,
                a.vignette + (b.vignette - a.vignette) * t,
                Wheel.lerp(a.lift, b.lift, t), Wheel.lerp(a.gamma, b.gamma, t), Wheel.lerp(a.gain, b.gain, t),
                null, 1);
    }
}
