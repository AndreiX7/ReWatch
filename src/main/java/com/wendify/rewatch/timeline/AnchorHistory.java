package com.wendify.rewatch.timeline;

import java.util.Map;
import java.util.TreeMap;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;

/**
 * Where one entity was at each game tick of the replay, as anchors {x, y, z, yaw, pitch}, or for a flying ship
 * {x, y, z, yaw, pitch, roll}. Gives the anchor at any
 * moment (between ticks it blends, as the game does), smooths turning and bobbing over a window of replay time, and
 * keeps answering with the last place the entity was seen once it is gone (an arrow that hit, a mob that died).
 * <p>
 * Keyed by replay time, so preview and export see the same thing whatever their frame rate.
 */
public final class AnchorHistory {
    public static final double TICK_MS = 50;
    private static final int MAX_SAMPLES = 2400;
    private static final int SMOOTH_STEPS = 9;

    private final TreeMap<Long, double[]> samples = new TreeMap<>();

    public void put(long tick, double[] anchor) {
        samples.put(tick, anchor.clone());
        if (samples.size() > MAX_SAMPLES) {
            // Drop the end farthest from what was just recorded.
            long first = samples.firstKey(), last = samples.lastKey();
            samples.remove(tick - first > last - tick ? first : last);
        }
    }

    /** Forgets everything from this tick on (it was seen wrongly and will be seen again). */
    public void forgetFrom(long tick) {
        samples.tailMap(tick, true).clear();
    }

    public boolean has(long tick) {
        return samples.containsKey(tick);
    }

    public boolean isEmpty() {
        return samples.isEmpty();
    }

    /** Whether the entity was seen around this time: ticks on both sides of it, close together. */
    public boolean saw(double timeMs) {
        return blend(timeMs, true) != null;
    }

    /**
     * The time to look up here for a replay time. Samples sit on whole ticks (multiples of 50 ms), but the replay's own
     * ticks end wherever playing started ({@code clockMs}, say 20 ms past one). Without moving the time by that much the
     * camera is up to half a tick away from what is drawn, and shakes against an entity whose speed changes.
     */
    public static double onTicks(double timeMs, double clockMs) {
        return timeMs - (clockMs - Math.round(clockMs / TICK_MS) * TICK_MS);
    }

    /** The anchor at a replay time, with turning and height averaged over the last {@code smoothing} seconds. */
    @Nullable
    public double[] at(double timeMs, double smoothing) {
        double[] now = raw(timeMs);
        if (now == null || smoothing <= 0) {
            return now;
        }
        if (now.length > 5) {
            return steadied(now, timeMs, smoothing);
        }
        // Average height, heading and pitch over the window. Horizontal position is never averaged: a fast entity
        // would leave the camera behind.
        double y = 0, yaw = 0, pitch = 0;
        for (int i = 0; i < SMOOTH_STEPS; i++) {
            double t = timeMs - smoothing * 1000 * i / (SMOOTH_STEPS - 1);
            double[] s = blend(t, true);
            if (s == null) {
                s = now;
            }
            y += s[1];
            yaw += now[3] + PathEvaluator.wrapDegrees(s[3] - now[3]);
            pitch += s[4];
        }
        return new double[] {now[0], y / SMOOTH_STEPS, now[2], yaw / SMOOTH_STEPS, pitch / SMOOTH_STEPS};
    }

    /**
     * A ship: only its turning is averaged. It does not bob like a walking mob, and a height from a moment ago would
     * leave the camera below a plane that climbs.
     */
    private double[] steadied(double[] now, double timeMs, double smoothing) {
        Quaterniond here = Attach.frame(now), sum = new Quaterniond(0, 0, 0, 0);
        for (int i = 0; i < SMOOTH_STEPS; i++) {
            double[] s = blend(timeMs - smoothing * 1000 * i / (SMOOTH_STEPS - 1), true);
            Quaterniond q = s == null ? new Quaterniond(here) : Attach.frame(s);
            // Two opposite quaternions are the same turn.
            double sign = q.dot(here) < 0 ? -1 : 1;
            sum.set(sum.x + sign * q.x, sum.y + sign * q.y, sum.z + sign * q.z, sum.w + sign * q.w);
        }
        return Attach.anchor(now[0], now[1], now[2], sum.normalize());
    }

    /** The anchor at a time, blended between the ticks around it; held at the nearest end outside what was seen. */
    @Nullable
    public double[] raw(double timeMs) {
        return blend(timeMs, false);
    }

    /** With {@code strict}, only answers where ticks were seen close together (not across a jump in the replay). */
    @Nullable
    private double[] blend(double timeMs, boolean strict) {
        if (samples.isEmpty()) {
            return null;
        }
        double k = timeMs / TICK_MS;
        Map.Entry<Long, double[]> lo = samples.floorEntry((long) Math.floor(k));
        Map.Entry<Long, double[]> hi = samples.ceilingEntry((long) Math.ceil(k));
        if (lo == null || hi == null) {
            return strict ? null : (lo == null ? hi : lo).getValue().clone();
        }
        if (hi.getKey().equals(lo.getKey())) {
            return lo.getValue().clone();
        }
        if (strict && hi.getKey() - lo.getKey() > 2) {
            return null;
        }
        double f = (k - lo.getKey()) / (double) (hi.getKey() - lo.getKey());
        double[] a = lo.getValue(), b = hi.getValue();
        if (a.length > 5 && b.length > 5) {
            // As the game draws a ship between two ticks.
            return Attach.anchor(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f,
                    Attach.frame(a).slerp(Attach.frame(b), f));
        }
        return new double[] {
                a[0] + (b[0] - a[0]) * f,
                a[1] + (b[1] - a[1]) * f,
                a[2] + (b[2] - a[2]) * f,
                a[3] + PathEvaluator.wrapDegrees(b[3] - a[3]) * f,
                a[4] + (b[4] - a[4]) * f};
    }
}
