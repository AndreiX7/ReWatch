package com.wendify.rewatch.timeline;

import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Camera shake at a keyframe, as if the camera were held by hand. With no shake set (null wherever a {@code Shake} is
 * optional), the camera is perfectly steady.
 *
 * <p>The motion is smooth noise, not random jitter, and depends only on the replay time, so every export of the same
 * timeline shakes the same way. It runs on replay time, so in slow motion the shake slows down too, as it does in
 * footage filmed at a high frame rate.
 *
 * @param style  what kind of shake
 * @param amount strength, 0 to {@link #MAX_AMOUNT} (1 is a normal handheld camera)
 * @param move   also move the camera a little, not only turn it. Off by default, so the camera never goes into walls
 */
public record Shake(Style style, double amount, boolean move) {
    public enum Style {
        /** A slow, gentle drift: someone holding a camera still. */
        HANDHELD("handheld"),
        /** A rhythmic bob and sway: someone walking with the camera. */
        WALKING("walking"),
        /** A short, sharp jolt that dies away, starting at this keyframe: an explosion, a landing, a hit. */
        IMPACT("impact");

        private final String id;

        Style(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static Style byId(String id) {
            for (Style s : values()) {
                if (s.id.equals(id)) {
                    return s;
                }
            }
            return HANDHELD;
        }
    }

    public static final double MAX_AMOUNT = 3;
    public static final double DEFAULT_AMOUNT = 1;
    /** How long an impact takes to die away to about a third, in seconds. */
    static final double IMPACT_DECAY = 0.35;

    public Shake {
        amount = Math.max(0, Math.min(MAX_AMOUNT, Double.isFinite(amount) ? amount : DEFAULT_AMOUNT));
    }

    public static Shake handheld() {
        return new Shake(Style.HANDHELD, DEFAULT_AMOUNT, false);
    }

    public Shake withStyle(Style style) {
        return new Shake(style, amount, move);
    }

    public Shake withAmount(double amount) {
        return new Shake(style, amount, move);
    }

    public Shake withMove(boolean move) {
        return new Shake(style, amount, move);
    }

    /**
     * How far the camera is pushed from its path at one moment: yaw, pitch and roll in degrees, and a move in blocks
     * relative to the camera (right, up, forward).
     */
    public record Offset(double yaw, double pitch, double roll, double right, double up, double forward) {
        public static final Offset NONE = new Offset(0, 0, 0, 0, 0, 0);

        public boolean none() {
            return yaw == 0 && pitch == 0 && roll == 0 && right == 0 && up == 0 && forward == 0;
        }

        Offset plus(Offset o, double scale) {
            return new Offset(yaw + o.yaw * scale, pitch + o.pitch * scale, roll + o.roll * scale,
                    right + o.right * scale, up + o.up * scale, forward + o.forward * scale);
        }

        /** Applies this offset to a pose. */
        public CameraPose apply(CameraPose pose) {
            if (none()) {
                return pose;
            }
            double yawRad = Math.toRadians(pose.yaw()), pitchRad = Math.toRadians(pose.pitch());
            // Minecraft: yaw 0 looks south (+z), positive pitch looks down.
            double fx = -Math.sin(yawRad) * Math.cos(pitchRad), fy = -Math.sin(pitchRad), fz = Math.cos(yawRad) * Math.cos(pitchRad);
            double rx = -Math.cos(yawRad), rz = -Math.sin(yawRad);
            // Up is forward tilted 90° upwards (pitch - 90°).
            double ux = -Math.sin(yawRad) * Math.sin(pitchRad), uy = Math.cos(pitchRad), uz = Math.cos(yawRad) * Math.sin(pitchRad);
            double x = pose.x() + rx * right + ux * up + fx * forward;
            double y = pose.y() + uy * up + fy * forward;
            double z = pose.z() + rz * right + uz * up + fz * forward;
            float pitch = (float) Math.max(-90, Math.min(90, pose.pitch() + pitch()));
            return new CameraPose(x, y, z, (float) (pose.yaw() + yaw), pitch, (float) (pose.roll() + roll), pose.fov());
        }
    }

    // ------------------------------------------------------------------ one style at full strength

    /** The offset of one style at strength 1, {@code seconds} into the replay (or, for an impact, since it started). */
    static Offset motion(Style style, double seconds, boolean move) {
        double t = seconds;
        return switch (style) {
            case HANDHELD -> new Offset(
                    1.0 * Noise.fbm(t * 0.35, 11), 0.8 * Noise.fbm(t * 0.35, 23), 0.6 * Noise.fbm(t * 0.3, 37),
                    move ? 0.035 * Noise.fbm(t * 0.3, 41) : 0, move ? 0.035 * Noise.fbm(t * 0.3, 53) : 0,
                    move ? 0.025 * Noise.fbm(t * 0.25, 67) : 0);
            case WALKING -> {
                // About two steps a second: the camera dips at every step and sways side to side once per stride.
                double step = 2 * Math.PI * 1.9 * t;
                double drift = 0.3;
                yield new Offset(
                        0.4 * Math.sin(step / 2 + 0.6) + drift * Noise.fbm(t * 0.35, 11),
                        0.6 * Math.cos(step) + drift * Noise.fbm(t * 0.35, 23),
                        0.9 * Math.sin(step / 2) + drift * Noise.fbm(t * 0.3, 37),
                        move ? 0.03 * Math.sin(step / 2) : 0, move ? 0.04 * Math.cos(step) : 0, 0);
            }
            case IMPACT -> {
                if (t < 0 || t > IMPACT_DECAY * 8) {
                    yield Offset.NONE;
                }
                // A quick rise (20 ms), then a fast shudder that dies away.
                double envelope = Math.exp(-t / IMPACT_DECAY) * Math.min(1, t / 0.02);
                yield new Offset(
                        2.0 * envelope * Noise.fbm(t * 9, 71), 3.0 * envelope * Noise.fbm(t * 9, 83),
                        1.5 * envelope * Noise.fbm(t * 8, 97),
                        move ? 0.08 * envelope * Noise.fbm(t * 9, 101) : 0, move ? 0.08 * envelope * Noise.fbm(t * 9, 113) : 0,
                        move ? 0.05 * envelope * Noise.fbm(t * 8, 127) : 0);
            }
        };
    }

    /** One keyframe's lasting shake (handheld or walking) at a moment; impacts are separate events. */
    private static Offset lasting(@Nullable Shake s, double seconds) {
        if (s == null || s.style == Style.IMPACT || s.amount <= 0) {
            return Offset.NONE;
        }
        return Offset.NONE.plus(motion(s.style, seconds, s.move), s.amount);
    }

    /**
     * The shake along the shake track at a replay time. Handheld and walking shake blend between keys (a hold keeps
     * the start's shake); impact keys are jolts that start at their own time and play out whatever comes after, and do
     * not interrupt the lasting shake around them.
     */
    public static Offset along(List<TrackKey<Shake>> keys, double timeMs) {
        double seconds = timeMs / 1000.0;
        Offset total = Offset.NONE;
        Lasting l = lastingAt(keys, timeMs);
        if (l.a != null) {
            total = total.plus(lasting(l.a, seconds), 1 - l.t);
        }
        if (l.b != null && l.t > 0) {
            total = total.plus(lasting(l.b, seconds), l.t);
        }
        for (TrackKey<Shake> k : keys) {
            if (k.timeMs > timeMs) {
                break;
            }
            if (k.value != null && k.value.style == Style.IMPACT && k.value.amount > 0) {
                total = total.plus(motion(Style.IMPACT, seconds - k.timeMs / 1000.0, k.value.move), k.value.amount);
            }
        }
        return total;
    }

    /** How strong the lasting (handheld or walking) shake is at a moment, for drawing the shake track. */
    public static double lastingAmount(List<TrackKey<Shake>> keys, double timeMs) {
        Lasting l = lastingAt(keys, timeMs);
        return amountOf(l.a) * (1 - l.t) + amountOf(l.b) * l.t;
    }

    /** How strong the impacts are at a moment (their envelope), for drawing the shake track. */
    public static double impactAmount(List<TrackKey<Shake>> keys, double timeMs) {
        double sum = 0;
        for (TrackKey<Shake> k : keys) {
            if (k.timeMs > timeMs) {
                break;
            }
            if (k.value != null && k.value.style == Style.IMPACT) {
                double dt = (timeMs - k.timeMs) / 1000.0;
                if (dt <= IMPACT_DECAY * 8) {
                    sum += k.value.amount * Math.exp(-dt / IMPACT_DECAY);
                }
            }
        }
        return sum;
    }

    private static double amountOf(@Nullable Shake s) {
        return s == null || s.style == Style.IMPACT ? 0 : s.amount;
    }

    /** The lasting shake around a moment: the key before, the key after, and how far between them (eased). */
    private record Lasting(@Nullable Shake a, @Nullable Shake b, double t) {
    }

    private static Lasting lastingAt(List<TrackKey<Shake>> all, double timeMs) {
        List<TrackKey<Shake>> keys = all.stream().filter(k -> k.value == null || k.value.style != Style.IMPACT).toList();
        int n = keys.size();
        if (n == 0) {
            return new Lasting(null, null, 0);
        }
        TrackKey<Shake> first = keys.getFirst(), last = keys.get(n - 1);
        if (n == 1 || timeMs <= first.timeMs) {
            return new Lasting(first.value, null, 0);
        }
        if (timeMs >= last.timeMs) {
            return new Lasting(last.value, null, 0);
        }
        int i = 0;
        while (i < n - 2 && keys.get(i + 1).timeMs <= timeMs) {
            i++;
        }
        TrackKey<Shake> a = keys.get(i), b = keys.get(i + 1);
        if (a.easing == Easing.HOLD || b.timeMs <= a.timeMs) {
            return new Lasting(a.value, null, 0);
        }
        return new Lasting(a.value, b.value, a.blend(timeMs, b.timeMs));
    }

    /** Smooth, repeatable 1D noise: gradient noise in a few octaves, roughly within -1 to 1. */
    static final class Noise {
        private Noise() {
        }

        static double fbm(double x, int seed) {
            return 0.68 * gradient(x, seed) + 0.25 * gradient(x * 2.13, seed + 1) + 0.12 * gradient(x * 4.37, seed + 2);
        }

        /** Perlin's gradient noise in one dimension: 0 at whole numbers, smooth in between, up to about ±0.5. */
        static double gradient(double x, int seed) {
            double floor = Math.floor(x);
            long i = (long) floor;
            double f = x - floor;
            double g0 = slope(i, seed), g1 = slope(i + 1, seed);
            double fade = f * f * f * (f * (f * 6 - 15) + 10);
            return 2 * (g0 * f + (g1 * (f - 1) - g0 * f) * fade);
        }

        private static double slope(long i, int seed) {
            long h = i * 0x9E3779B97F4A7C15L + seed * 0xC2B2AE3D27D4EB4FL;
            h ^= h >>> 31;
            h *= 0xBF58476D1CE4E5B9L;
            h ^= h >>> 29;
            return ((h >>> 11) * 0x1.0p-53) * 2 - 1;
        }
    }
}
