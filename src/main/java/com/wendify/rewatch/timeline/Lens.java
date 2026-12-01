package com.wendify.rewatch.timeline;

import java.util.List;
import java.util.function.ToDoubleFunction;
import org.jetbrains.annotations.Nullable;

/**
 * The lens settings for one frame, in the form depth of field needs and that blends cleanly between keyframes.
 *
 * <p>Focus is kept as an inverse distance (dioptres, 1 / blocks): a lens focuses by moving along that scale, so a
 * focus pull between keyframes looks like one done on a real camera, and "infinitely far" is simply 0. Autofocus on
 * the middle of the picture is only known while drawing, so it is carried as a weight: the focus used is
 * {@code fixedInverse + centreWeight / distance at the centre}.
 *
 * @param aperture     1 / f-number; 0 means no blur at all
 * @param fixedInverse the part of the focus known ahead (1 / blocks)
 * @param centreWeight how much of the focus comes from what is in the middle of the picture (0 to 1)
 */
public record Lens(double aperture, double fixedInverse, double centreWeight) {
    public static final Lens SHARP = new Lens(0, 0, 0);
    /** Sensor height in metres (a full-frame camera), which sets how a field of view maps to a focal length. */
    public static final double SENSOR_HEIGHT = 0.024;

    public boolean sharp() {
        return aperture <= 0;
    }

    /**
     * One keyframe's lens.
     *
     * @param targetDistance the distance to the focus target right now, or NaN when it cannot be found (the stored
     *                       distance is used then)
     */
    public static Lens of(@Nullable Focus focus, double targetDistance) {
        if (focus == null) {
            return SHARP;
        }
        double aperture = 1.0 / focus.fStop();
        return switch (focus.mode()) {
            case MANUAL -> new Lens(aperture, 1.0 / focus.distance(), 0);
            case TARGET -> new Lens(aperture, 1.0 / (Double.isFinite(targetDistance) && targetDistance > 0
                    ? Math.max(Focus.MIN_DISTANCE, targetDistance) : focus.distance()), 0);
            case CENTER -> new Lens(aperture, 0, 1);
        };
    }

    /**
     * Between two lenses. A sharp lens has no focus of its own, so blending into or out of one keeps the other's focus
     * and only opens or closes the aperture: the blur fades in or out without a focus pull.
     */
    public static Lens blend(Lens a, Lens b, double t) {
        double aperture = a.aperture + (b.aperture - a.aperture) * t;
        if (a.sharp()) {
            return new Lens(aperture, b.fixedInverse, b.centreWeight);
        }
        if (b.sharp()) {
            return new Lens(aperture, a.fixedInverse, a.centreWeight);
        }
        return new Lens(aperture, a.fixedInverse + (b.fixedInverse - a.fixedInverse) * t,
                a.centreWeight + (b.centreWeight - a.centreWeight) * t);
    }

    /**
     * Blur diameter in pixels per unit of focus error (dioptres), for a picture of this height and vertical field of
     * view: a thin lens of the focal length that gives that field of view on a full-frame sensor.
     */
    public double blurScale(double fovDegrees, int screenHeight) {
        double focal = SENSOR_HEIGHT / 2 / Math.tan(Math.toRadians(Math.max(1, Math.min(170, fovDegrees))) / 2);
        return aperture * focal * focal / SENSOR_HEIGHT * screenHeight;
    }

    /** The focal length (in millimetres, full-frame) that gives this vertical field of view. */
    public static double focalLengthMm(double fovDegrees) {
        return SENSOR_HEIGHT * 1000 / 2 / Math.tan(Math.toRadians(fovDegrees) / 2);
    }

    /**
     * The lens along a timeline at a replay time, eased like the camera path (a hold keeps the start's lens).
     *
     * @param targetDistance distance to a keyframe's focus target at this moment, or NaN
     */
    public static Lens along(List<Keyframe> keys, double timeMs, ToDoubleFunction<Keyframe> targetDistance) {
        int n = keys.size();
        if (n == 0) {
            return SHARP;
        }
        Keyframe first = keys.getFirst(), last = keys.get(n - 1);
        if (n == 1 || timeMs <= first.timeMs) {
            return of(first.focus, targetDistance.applyAsDouble(first));
        }
        if (timeMs >= last.timeMs) {
            return of(last.focus, targetDistance.applyAsDouble(last));
        }
        int i = 0;
        while (i < n - 2 && keys.get(i + 1).timeMs <= timeMs) {
            i++;
        }
        Keyframe a = keys.get(i), b = keys.get(i + 1);
        Lens la = of(a.focus, targetDistance.applyAsDouble(a));
        if (a.easing == Easing.HOLD || b.timeMs <= a.timeMs) {
            return la;
        }
        double u = (timeMs - a.timeMs) / (double) (b.timeMs - a.timeMs);
        return blend(la, of(b.focus, targetDistance.applyAsDouble(b)), a.easing.apply(u, a.curve));
    }
}
