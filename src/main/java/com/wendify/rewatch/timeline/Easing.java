package com.wendify.rewatch.timeline;

/**
 * How a segment between two keyframes moves through time. Every easing maps progress {@code t} in [0, 1] to eased
 * progress, with {@code f(0) = 0} and {@code f(1) = 1}; some (back, elastic) briefly leave [0, 1] on purpose.
 * <p>
 * {@link #SMOOTH} is the default: no easing at all, so the camera flows through keyframes at a speed that is continuous
 * across them. The "ease" family makes the camera start or stop gently and is meant for the first and last move of a
 * shot. {@link #HOLD} keeps the pose until the next keyframe and then jumps there: a hard cut.
 */
public enum Easing {
    SMOOTH("smooth", "Smooth (flow through)"),
    LINEAR("linear", "Linear"),
    EASE_IN("ease_in", "Ease in"),
    EASE_OUT("ease_out", "Ease out"),
    EASE_IN_OUT("ease_in_out", "Ease in-out"),
    EASE_IN_QUAD("ease_in_quad", "Ease in (quad)"),
    EASE_OUT_QUAD("ease_out_quad", "Ease out (quad)"),
    EASE_IN_OUT_QUAD("ease_in_out_quad", "Ease in-out (quad)"),
    EASE_IN_CUBIC("ease_in_cubic", "Ease in (cubic)"),
    EASE_OUT_CUBIC("ease_out_cubic", "Ease out (cubic)"),
    EASE_IN_OUT_CUBIC("ease_in_out_cubic", "Ease in-out (cubic)"),
    EASE_IN_EXPO("ease_in_expo", "Ease in (expo)"),
    EASE_OUT_EXPO("ease_out_expo", "Ease out (expo)"),
    EASE_IN_OUT_EXPO("ease_in_out_expo", "Ease in-out (expo)"),
    BACK_IN("back_in", "Back in (anticipate)"),
    BACK_OUT("back_out", "Back out (overshoot)"),
    ELASTIC_OUT("elastic_out", "Elastic out"),
    BOUNCE_OUT("bounce_out", "Bounce out"),
    CUSTOM("custom", "Custom curve"),
    HOLD("hold", "Hold (cut)");

    private final String id;
    private final String label;

    Easing(String id, String label) {
        this.id = id;
        this.label = label;
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public static Easing byId(String id) {
        for (Easing easing : values()) {
            if (easing.id.equals(id)) {
                return easing;
            }
        }
        return SMOOTH;
    }

    /** True when this easing brings the camera to a stop at the segment's start. */
    public boolean easesIn() {
        return switch (this) {
            case EASE_IN, EASE_IN_OUT, EASE_IN_QUAD, EASE_IN_OUT_QUAD, EASE_IN_CUBIC, EASE_IN_OUT_CUBIC, EASE_IN_EXPO,
                 EASE_IN_OUT_EXPO, BACK_IN -> true;
            default -> false;
        };
    }

    /**
     * Applies the easing. {@code curve} holds the four control values (x1, y1, x2, y2) of a CSS-style cubic bezier and
     * is only read for {@link #CUSTOM}; it may be null otherwise.
     */
    public double apply(double t, double[] curve) {
        if (t <= 0) {
            return 0;
        }
        if (t >= 1) {
            return 1;
        }
        return switch (this) {
            case SMOOTH, LINEAR -> t;
            case EASE_IN -> 1 - Math.cos(t * Math.PI / 2);
            case EASE_OUT -> Math.sin(t * Math.PI / 2);
            case EASE_IN_OUT -> -(Math.cos(Math.PI * t) - 1) / 2;
            case EASE_IN_QUAD -> t * t;
            case EASE_OUT_QUAD -> 1 - (1 - t) * (1 - t);
            case EASE_IN_OUT_QUAD -> t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
            case EASE_IN_CUBIC -> t * t * t;
            case EASE_OUT_CUBIC -> 1 - Math.pow(1 - t, 3);
            case EASE_IN_OUT_CUBIC -> t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
            case EASE_IN_EXPO -> Math.pow(2, 10 * t - 10);
            case EASE_OUT_EXPO -> 1 - Math.pow(2, -10 * t);
            case EASE_IN_OUT_EXPO -> t < 0.5 ? Math.pow(2, 20 * t - 10) / 2 : (2 - Math.pow(2, -20 * t + 10)) / 2;
            case BACK_IN -> {
                double c1 = 1.70158, c3 = c1 + 1;
                yield c3 * t * t * t - c1 * t * t;
            }
            case BACK_OUT -> {
                double c1 = 1.70158, c3 = c1 + 1;
                yield 1 + c3 * Math.pow(t - 1, 3) + c1 * Math.pow(t - 1, 2);
            }
            case ELASTIC_OUT -> {
                double c4 = (2 * Math.PI) / 3;
                yield Math.pow(2, -10 * t) * Math.sin((t * 10 - 0.75) * c4) + 1;
            }
            case BOUNCE_OUT -> bounceOut(t);
            case CUSTOM -> curve == null || curve.length < 4 ? t : cubicBezier(t, curve[0], curve[1], curve[2], curve[3]);
            case HOLD -> 0;
        };
    }

    private static double bounceOut(double t) {
        double n1 = 7.5625, d1 = 2.75;
        if (t < 1 / d1) {
            return n1 * t * t;
        } else if (t < 2 / d1) {
            t -= 1.5 / d1;
            return n1 * t * t + 0.75;
        } else if (t < 2.5 / d1) {
            t -= 2.25 / d1;
            return n1 * t * t + 0.9375;
        } else {
            t -= 2.625 / d1;
            return n1 * t * t + 0.984375;
        }
    }

    /**
     * A CSS-style timing curve through (0,0), (x1,y1), (x2,y2), (1,1): solves x(s) = t for s by Newton's method with a
     * bisection fallback, then returns y(s).
     */
    public static double cubicBezier(double t, double x1, double y1, double x2, double y2) {
        x1 = Math.max(0, Math.min(1, x1));
        x2 = Math.max(0, Math.min(1, x2));
        double s = t;
        for (int i = 0; i < 8; i++) {
            double x = bezier(s, x1, x2) - t;
            double dx = bezierDerivative(s, x1, x2);
            if (Math.abs(x) < 1e-7) {
                return bezier(s, y1, y2);
            }
            if (Math.abs(dx) < 1e-6) {
                break;
            }
            s -= x / dx;
        }
        double lo = 0, hi = 1;
        s = t;
        for (int i = 0; i < 40; i++) {
            double x = bezier(s, x1, x2);
            if (Math.abs(x - t) < 1e-7) {
                break;
            }
            if (x < t) {
                lo = s;
            } else {
                hi = s;
            }
            s = (lo + hi) / 2;
        }
        return bezier(s, y1, y2);
    }

    private static double bezier(double s, double p1, double p2) {
        double inv = 1 - s;
        return 3 * inv * inv * s * p1 + 3 * inv * s * s * p2 + s * s * s;
    }

    private static double bezierDerivative(double s, double p1, double p2) {
        double inv = 1 - s;
        return 3 * inv * inv * p1 + 6 * inv * s * (p2 - p1) + 3 * s * s * (1 - p2);
    }
}
