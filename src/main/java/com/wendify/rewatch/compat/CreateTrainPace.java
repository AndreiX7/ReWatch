package com.wendify.rewatch.compat;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.replay.ServerClock;
import java.util.Map;
import java.util.WeakHashMap;
import org.jetbrains.annotations.Nullable;

/**
 * Lets the trains of a replay roll evenly. The server tells where the wheels of a train car are every three ticks, and
 * Create rolls them there in three ticks. When a message arrives a tick late, the car rolls too far and then slows down,
 * and speeds up again when the next one is early. The server's own clock tells when each place was really reached, so
 * here the wheels follow that.
 */
public final class CreateTrainPace {
    /** Create reaches a place two ticks after the message with it; so do we, or trains would run ahead of the rest. */
    private static final double BEHIND = 2;
    /** How far a wheel rolls on past the last known place. */
    private static final double MAX_AHEAD = 5;
    /** How much of the difference between a place's arrival and its even step counts. */
    private static final double FOLLOW = 0.02;
    private static final int WHEELS = 4;

    /** What is known about the wheels of one car. */
    static final class Pace {
        /** The server tick of the last known place, or NaN. */
        double tick = Double.NaN;
        /** How far it still is to that place, by wheel. */
        final double[] left = new double[WHEELS];
        /** How far a wheel rolled per tick before that place. */
        final double[] speed = new double[WHEELS];
        final Object[] goals = new Object[WHEELS];

        /** @return how far the wheel has to roll to be where it was at that tick */
        double step(int wheel, double atTick) {
            double step = left[wheel] + speed[wheel] * Math.min(atTick - tick, MAX_AHEAD);
            // Never back and forth: a wheel that is too far already waits.
            return speed[wheel] != 0 && step * speed[wheel] < 0 && Math.abs(step) < 1 ? 0 : step;
        }

        void reached(int wheel, double distance, double newTick, boolean known) {
            double ticks = newTick - tick;
            speed[wheel] = known && ticks > 0 && ticks <= 20 ? (distance - left[wheel]) / ticks : 0;
            left[wheel] = distance;
        }
    }

    private static final Map<Object, Pace> PACES = new WeakHashMap<>();
    /** The tick of the latest place, by train. */
    private static final Map<Object, double[]> TRAINS = new WeakHashMap<>();
    private static boolean failed;

    private CreateTrainPace() {
    }

    /** Before Create takes over a new place. */
    public static void beforeNewGoal(Object motion) {
        if (failed) {
            return;
        }
        try {
            java.util.Arrays.fill((float[]) CreateWheels.get(motion, "pointDistanceSnapshot"), Float.NaN);
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    /**
     * After Create has taken over a new place.
     *
     * @param interval every how many ticks the server tells a place
     */
    public static void afterNewGoal(Object carriage, Object motion, int interval, @Nullable ServerClock clock, double timeMs) {
        if (failed) {
            return;
        }
        try {
            float[] distances = (float[]) CreateWheels.get(motion, "pointDistanceSnapshot");
            Object[] goals = (Object[]) CreateWheels.get(motion, "pointsToApproach");
            Pace pace = PACES.computeIfAbsent(carriage, c -> new Pace());
            boolean known = !Double.isNaN(pace.tick);
            double tick = Double.NaN;
            if (clock != null) {
                // All cars of a train are told together; one shared tick keeps their distance.
                double[] latest = TRAINS.computeIfAbsent(CreateWheels.get(carriage, "train"), t -> new double[] {Double.NaN});
                double arriving = clock.arriving(timeMs);
                if (!(pace.tick < latest[0]) || Math.abs(latest[0] - arriving) > 2 * interval) {
                    latest[0] = tickOf(arriving, latest[0], interval);
                }
                tick = latest[0];
            }
            boolean any = false;
            for (int i = 0; i < WHEELS; i++) {
                if (Float.isNaN(distances[i])) {
                    // The place is on track that is not there (any more): roll on towards the last one.
                    distances[i] = 0;
                    if (pace.goals[i] != null && known) {
                        goals[i] = pace.goals[i];
                        pace.left[i] += pace.speed[i] * (tick - pace.tick);
                    }
                    continue;
                }
                any = true;
                pace.reached(i, distances[i], tick, known);
                pace.goals[i] = goals[i];
            }
            if (any || known) {
                pace.tick = tick;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    /** Before Create rolls the wheels for one tick: makes it roll them exactly as far as they have to go. */
    public static void beforeRolling(Object carriage, Object motion, float part, @Nullable ServerClock clock, double timeMs) {
        Pace pace = PACES.get(carriage);
        if (failed || clock == null || pace == null || Double.isNaN(pace.tick)) {
            return;
        }
        try {
            if (CreateWheels.get(motion, "fallbackLocations") != null) {
                pace.tick = Double.NaN;
                return;
            }
            double scale = part * serverSpeed(motion);
            if (!(scale > 0)) {
                return;
            }
            float[] distances = (float[]) CreateWheels.get(motion, "pointDistanceSnapshot");
            double tick = clock.at(timeMs) - BEHIND;
            for (int i = 0; i < WHEELS; i++) {
                double step = pace.step(i, tick);
                distances[i] = (float) (step / scale);
                pace.left[i] -= step;
            }
            CreateWheels.set(motion, "ticksSince", 0);
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    /**
     * The server tick a place belongs to.
     *
     * @param arriving about when it was, from its arrival
     * @param last     the tick of the place before, or NaN
     */
    static double tickOf(double arriving, double last, int interval) {
        double next = last + interval;
        double off = arriving - next;
        // The places are told at even steps, whenever they arrive; the first one may have come late, so follow slowly.
        return Math.abs(off) <= 2 * interval ? next + FOLLOW * off : arriving;
    }

    private static double serverSpeed(Object motion) throws ReflectiveOperationException {
        Class<?> provider = Class.forName("com.simibubi.create.foundation.utility.ServerSpeedProvider", true, motion.getClass().getClassLoader());
        return ((Number) provider.getMethod("get").invoke(null)).doubleValue();
    }

    private static void fail(Exception e) {
        failed = true;
        ReWatch.LOGGER.warn("Could not follow the pace of a Create train; it may not roll evenly", e);
    }
}
