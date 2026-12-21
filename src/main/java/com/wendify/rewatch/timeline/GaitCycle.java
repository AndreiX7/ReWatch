package com.wendify.rewatch.timeline;

import java.util.List;

/**
 * The walk / run cycle of a puppet moving along its Move lane, as numbers the game's own walk animation takes: how
 * far the limb phase moves per tick (so the feet roughly keep to the ground) and how wide the limbs swing. All of it
 * is worked out from the path and the time alone, so it is the same after any seek.
 *
 * <p>The game's walk: phase moves {@code 4 x blocks per tick} per tick (one full stride is about 2.36 blocks), and the
 * swing is the same number capped at 1. A walk keeps that. A run takes longer strides as it goes faster (phase grows
 * with the square root of the speed), matching the walk at 4.3 blocks/s and the game's sprint at 5.6, and swings
 * fully. AUTO walks below {@link #RUN_FROM}, runs above {@link #RUN_TO}, and blends between.
 */
public final class GaitCycle {
    /** Ground speed (blocks/s) where AUTO starts to blend from a walk into a run. */
    public static final double RUN_FROM = 3.7;
    /** Ground speed (blocks/s) where AUTO is a full run. */
    public static final double RUN_TO = 4.9;
    /** Half the time window (ms) the swing, lean and arm boost are averaged over, so moves start and stop softly. */
    public static final double SMOOTH_MS = 125;
    /** Forward lean of a full run, degrees. */
    public static final double RUN_LEAN = 10;
    /** Extra arm swing of a full run (1 = the game's). */
    public static final double RUN_ARMS = 0.45;

    private static final int SMOOTH_SAMPLES = 6;

    private GaitCycle() {
    }

    /**
     * Ground speed in blocks per second at a time: the horizontal speed, faded out when the path climbs or drops
     * steeply (flying up, falling) so the legs do not pedal in the air. Stairs-steep (45 degrees) still walks fully;
     * at about 63 degrees and steeper the legs are still.
     */
    public static double groundSpeed(List<TrackKey<Xform>> keys, double timeMs) {
        Xform a = MoveBlend.at(keys, timeMs - 25), b = MoveBlend.at(keys, timeMs + 25);
        if (a == null || b == null) {
            return 0;
        }
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        double h = Math.sqrt(dx * dx + dz * dz) / 0.05;
        if (h < 1e-6) {
            return 0;
        }
        double steep = Math.abs(dy) / 0.05 / h;
        return h * clamp01(2 - steep);
    }

    /** {@link #groundSpeed} averaged over {@link #SMOOTH_MS} either side, for the swing size, lean and arms. */
    public static double smoothSpeed(List<TrackKey<Xform>> keys, double timeMs) {
        double sum = 0;
        for (int i = 0; i < SMOOTH_SAMPLES; i++) {
            double u = i / (double) (SMOOTH_SAMPLES - 1);
            sum += groundSpeed(keys, timeMs - SMOOTH_MS + 2 * SMOOTH_MS * u);
        }
        return sum / SMOOTH_SAMPLES;
    }

    /** How much of a run (0 walk, 1 run) a gait is at a ground speed. */
    public static double runBlend(PuppetSpec.Gait gait, double speed) {
        return switch (gait) {
            case RUN -> 1;
            case AUTO -> smoothstep(RUN_FROM, RUN_TO, speed);
            default -> 0;
        };
    }

    /** How far the limb phase moves in one tick at a ground speed (blocks/s): the game's walk position step. */
    public static double rate(PuppetSpec.Gait gait, double speed) {
        if (gait == PuppetSpec.Gait.NONE || speed <= 0) {
            return 0;
        }
        double walk = 4 * speed / 20;
        double run = 0.98 * Math.sqrt(speed / 5.6);
        double r = runBlend(gait, speed);
        return walk + (run - walk) * r;
    }

    /** How wide the limbs swing (the game's walk speed, 0 to 1) at a ground speed. */
    public static double amount(PuppetSpec.Gait gait, double speed) {
        if (gait == PuppetSpec.Gait.NONE || speed <= 0) {
            return 0;
        }
        double walk = Math.min(4 * speed / 20, 0.9);
        double run = Math.min(speed / 3.0, 1);
        double r = runBlend(gait, speed);
        return Math.min(1, walk + (run - walk) * r);
    }

    /** How much the run's lean and arm swing show (0 to 1): the run blend, faded in from a standstill. */
    public static double runShow(PuppetSpec.Gait gait, double speed) {
        if (gait == PuppetSpec.Gait.NONE || speed <= 0) {
            return 0;
        }
        return runBlend(gait, speed) * Math.min(1, speed / 3.0);
    }

    static double smoothstep(double from, double to, double v) {
        double u = clamp01((v - from) / (to - from));
        return u * u * (3 - 2 * u);
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : v > 1 ? 1 : v;
    }
}
