package com.wendify.rewatch.compat;

import com.google.common.collect.MapMaker;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.replay.ServerClock;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Map;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * Lets the trains of a replay roll evenly. The server tells where the wheels of a train car are every three ticks, and
 * Create rolls them there in three ticks. When a message arrives a tick late, the car rolls too far and then slows down,
 * and speeds up again when the next one is early. The server's own clock tells when each place was really reached, so
 * here the wheels follow that, except around a lag of the server.
 */
public final class CreateTrainPace {
    /** Create reaches a place two ticks after the message with it; so do we, or trains would run ahead of the rest. */
    private static final double BEHIND = 2;
    /** How many ticks a wheel rolls on past the last known place: a server that freezes for a moment sends nothing. */
    private static final double MAX_AHEAD = 20;
    /** How far back a wheel goes that Create put on its new place. */
    private static final double MAX_BACK = 6;
    /** After a longer time without a place, the speed is not known. */
    private static final double MAX_GAP = 20;
    /** Places less than this many ticks apart are the same one. */
    private static final double SAME = 0.5;
    /** How much of the difference between a place's arrival and its even step counts. */
    private static final double FOLLOW = 0.02;
    /** The same for the first places, when it is not known yet how late they usually come. */
    private static final double FOLLOW_FIRST = 0.25;
    private static final int WHEELS = 4;
    private static final String[] PLACE_PARTS = {"node1", "node2", "edge", "position"};

    /** What is known about the wheels of one car. */
    static final class Pace {
        /** The server tick of the last known place, or NaN. */
        double tick = Double.NaN;
        /** Whether the speed is known. Until then the wheels roll the way Create does it. */
        boolean even;
        /** Its train, and the last round of messages of that this car has had. */
        @Nullable
        Rounds train;
        int round;
        /** How far it still is to that place, by wheel. */
        final double[] left = new double[WHEELS];
        /** How far a wheel rolled per tick before that place. */
        final double[] speed = new double[WHEELS];
        final Object[] goals = new Object[WHEELS];
        /** What Create knows about the car, with its wheels. */
        private WeakReference<Object> carriage = new WeakReference<>(null);

        /** @return how far the wheel has to roll to be where it was at that tick */
        double step(int wheel, double atTick) {
            double step = left[wheel] + speed[wheel] * Math.max(-MAX_BACK, Math.min(atTick - tick, MAX_AHEAD));
            // Never back and forth: a wheel that is a little too far waits.
            return speed[wheel] != 0 && step * speed[wheel] < 0 && Math.abs(step) < 1 ? 0 : step;
        }

        /** @return how many ticks the wheel would have needed to its new place at its speed, or NaN if that is not known */
        double rolled(int wheel, double distance) {
            return even && Math.abs(speed[wheel]) > 0.05 ? (distance - left[wheel]) / speed[wheel] : Double.NaN;
        }

        /** The time of a new place, before {@link #reached} tells it for each wheel. */
        double begin(double newTick) {
            double ticks = newTick - tick;
            // The same place told twice says nothing new about the speed.
            even = ticks > 0 && ticks <= MAX_GAP || even && ticks > -SAME;
            tick = newTick;
            return ticks;
        }

        /**
         * @param distance how far the wheel is from its new place
         * @param ticks    the ticks since the place before
         * @param put      whether Create found no way there and put the wheel on the place
         */
        void reached(int wheel, double distance, double ticks, boolean put) {
            if (!even) {
                speed[wheel] = 0;
            } else if (!put && ticks >= SAME) {
                speed[wheel] = (distance - left[wheel]) / ticks;
            }
            left[wheel] = put ? 0 : distance;
        }

        /** The new place is on track that is not there (any more): roll on towards the last one. */
        void missed(int wheel, double ticks) {
            left[wheel] += even ? speed[wheel] * ticks : 0;
        }
    }

    /** The latest messages of one train. All its cars are told together; one shared tick keeps their distance. */
    static final class Rounds {
        private double tick = Double.NaN;
        private double arrived = Double.NaN;
        private int round;
        /** How many places there have been since the train was new or had not been seen for a while. */
        private int places;
        /** How many of the next places may come at other steps: a train that was uncoupled has its own rhythm. */
        private int unsure;

        double tickFor(Pace car, double arriving, int interval, double rolled) {
            double late = arriving - arrived;
            if (car.train != this) {
                // A car that was uncoupled goes on from where it was.
                car.train = this;
                car.round = Double.isNaN(tick) ? round : round - 1;
                if (Math.abs(late) > interval / 2.0) {
                    // Nobody knows which rounds it has had: this is nearer to the next one than to the last.
                    car.round = round;
                }
                if (Double.isNaN(tick) && !Double.isNaN(car.tick)) {
                    tick = car.tick;
                    places = (int) (1 / FOLLOW);
                    unsure = 2;
                }
            }
            if (car.round >= round || !(Math.abs(late) < interval)) {
                if (unsure > 0) {
                    unsure--;
                    // How far it rolled tells how many ticks it was.
                    double ticks = Math.rint(rolled);
                    if (ticks >= 0 && ticks <= 2 * interval && Math.abs(arriving - tick - ticks) <= interval) {
                        tick += ticks - interval;
                    } else if (unsure == 0) {
                        // It stands: find the rhythm anew before it rolls.
                        places = Math.min(places, 4);
                    }
                }
                boolean goesOn = Math.abs(arriving - tick - interval) <= 2 * interval;
                double next = tickOf(arriving, tick, interval, rolled, Math.max(FOLLOW, Math.min(FOLLOW_FIRST, 1.0 / places)));
                // After a jump the first place is the one from the snapshot, told up to three ticks before: the next one counts.
                tick = goesOn && places == 1 ? arriving : next;
                places = goesOn || next != arriving ? places + 1 : 1;
                arrived = arriving;
                round++;
            }
            car.round = round;
            if (places == 2 && !Double.isNaN(car.tick)) {
                car.tick = tick - interval;
            }
            return tick;
        }
    }

    /**
     * By the car's entity: that stays the same when the car is uncoupled. After a jump it is another one that equals the
     * old one; in a WeakHashMap it would share the old one's place and lose it as soon as that is cleared from memory.
     */
    private static final Map<Object, Pace> PACES = new MapMaker().weakKeys().makeMap();
    private static final Map<Object, Rounds> TRAINS = new MapMaker().weakKeys().makeMap();
    /** Where the wheels of the car being told its new place stood: the track and the place on it. */
    private static final Object[] TRACK = new Object[WHEELS];
    private static final double[] PLACE = new double[WHEELS];
    private static boolean failed;

    private CreateTrainPace() {
    }

    static Pace paceOf(Object entity) {
        return PACES.computeIfAbsent(entity, e -> new Pace());
    }

    /**
     * When a car is uncoupled, Create gets a new record of it whose wheels are nowhere. The car would stand still until
     * the next place is told and then jump there. This puts the new wheels where the old ones are, so it rolls on.
     *
     * @param entity the car, after Create has looked up its record
     */
    public static void keepWheels(Object entity) {
        Pace pace = PACES.get(entity);
        Object old = pace == null ? null : pace.carriage.get();
        if (failed || old == null) {
            return;
        }
        try {
            Object carriage = CreateWheels.get(entity, "carriage");
            if (carriage == null || carriage == old) {
                return;
            }
            pace.carriage = new WeakReference<>(carriage);
            Level level = ((Entity) entity).level();
            Object here = carriage.getClass().getMethod("getDimensional", Level.class).invoke(carriage, level);
            if ((boolean) CreateWheels.get(here, "pointsInitialised")) {
                return;
            }
            Object[] from = new Object[WHEELS];
            Object[] to = new Object[WHEELS];
            for (int i = 0; i < WHEELS; i++) {
                from[i] = wheel(old, i);
                to[i] = wheel(carriage, i);
                if ((from[i] == null) != (to[i] == null) || from[i] != null && CreateWheels.get(from[i], "edge") == null) {
                    return;
                }
            }
            for (int i = 0; i < WHEELS; i++) {
                if (from[i] != null) {
                    for (String part : PLACE_PARTS) {
                        CreateWheels.set(to[i], part, CreateWheels.get(from[i], part));
                    }
                }
            }
            CreateWheels.set(here, "pointsInitialised", true);
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    /** Before Create takes over a new place. */
    public static void beforeNewGoal(Object carriage, Object motion) {
        if (failed) {
            return;
        }
        try {
            Arrays.fill((float[]) CreateWheels.get(motion, "pointDistanceSnapshot"), Float.NaN);
            for (int i = 0; i < WHEELS; i++) {
                Object wheel = wheel(carriage, i);
                TRACK[i] = wheel == null ? null : CreateWheels.get(wheel, "edge");
                PLACE[i] = wheel == null ? 0 : (double) CreateWheels.get(wheel, "position");
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    /**
     * After Create has taken over a new place.
     *
     * @param interval every how many ticks the server tells a place
     */
    public static void afterNewGoal(Object entity, Object carriage, Object motion, int interval, @Nullable ServerClock clock, double timeMs) {
        if (failed) {
            return;
        }
        try {
            float[] distances = (float[]) CreateWheels.get(motion, "pointDistanceSnapshot");
            Object[] goals = (Object[]) CreateWheels.get(motion, "pointsToApproach");
            Pace pace = paceOf(entity);
            if (pace.carriage.get() != carriage) {
                pace.carriage = new WeakReference<>(carriage);
            }
            boolean[] put = new boolean[WHEELS];
            double rolled = Double.NaN;
            for (int i = 0; i < WHEELS; i++) {
                Object wheel = wheel(carriage, i);
                put[i] = wheel != null && (CreateWheels.get(wheel, "edge") != TRACK[i]
                        || Math.abs((double) CreateWheels.get(wheel, "position") - PLACE[i]) > 0.01);
                if (put[i] && Float.isNaN(distances[i])) {
                    // The car is new to Create, which has only placed its wheels so far.
                    distances[i] = 0;
                    for (String part : PLACE_PARTS) {
                        CreateWheels.set(goals[i], part, CreateWheels.get(wheel, part));
                    }
                } else if (!put[i] && Double.isNaN(rolled)) {
                    rolled = pace.rolled(i, distances[i]);
                }
            }
            // While the server lagged nobody knows which tick a place is from: then the wheels roll the way Create does it.
            double tick = clock == null || !clock.isSteady(timeMs) ? Double.NaN : TRAINS.computeIfAbsent(CreateWheels.get(carriage, "train"), t -> new Rounds())
                    .tickFor(pace, clock.arriving(timeMs), interval, rolled);
            double ticks = pace.begin(tick);
            for (int i = 0; i < WHEELS; i++) {
                if (Float.isNaN(distances[i])) {
                    distances[i] = 0;
                    if (pace.goals[i] != null) {
                        goals[i] = pace.goals[i];
                        pace.missed(i, ticks);
                    }
                    continue;
                }
                pace.reached(i, distances[i], ticks, put[i]);
                pace.goals[i] = goals[i];
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            fail(e);
        }
    }

    /** @return the wheel with that number in Create's lists, or null if the car has no second bogey */
    @Nullable
    private static Object wheel(Object carriage, int number) throws ReflectiveOperationException {
        Object bogey = CreateWheels.get(CreateWheels.get(carriage, "bogeys"), number / 2 == 0 ? "first" : "second");
        return bogey == null ? null : CreateWheels.get(CreateWheels.get(bogey, "points"), number % 2 == 0 ? "first" : "second");
    }

    /** Before Create rolls the wheels for one tick: makes it roll them exactly as far as they have to go. */
    public static void beforeRolling(Object entity, Object motion, float part, @Nullable ServerClock clock, double timeMs) {
        Pace pace = PACES.get(entity);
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
            if (!pace.even) {
                for (int i = 0; i < WHEELS; i++) {
                    pace.left[i] -= distances[i] * scale;
                }
                return;
            }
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
     * @param rolled   how many ticks the train needs to roll there from the place before, or NaN
     * @param follow   how much of the difference between its arrival and its even step counts
     */
    static double tickOf(double arriving, double last, int interval, double rolled, double follow) {
        double next = last + interval;
        double off = arriving - next;
        if (Math.abs(off) <= 2 * interval) {
            // The places are told at even steps, whenever they arrive; the first one may have come late, so follow slowly.
            return next + follow * off;
        }
        // A long silence: either the server froze and this place is an old one, or there were none in between.
        double steps = Math.max(1, Math.rint(rolled / interval));
        return off > 0 && last + steps * interval <= arriving + interval ? last + steps * interval : arriving;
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
