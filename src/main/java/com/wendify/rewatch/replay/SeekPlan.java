package com.wendify.rewatch.replay;

/**
 * How a jump to another replay time is carried out. Everything up to a little before the target is skipped through
 * quickly; the last stretch is played for real, tick by tick, without drawing or sound. The game only moves carts, mobs and
 * boats, prepares displays and ages particles in its ticks, so after that stretch the world is as playing would have
 * left it, also when the replay is paused.
 */
final class SeekPlan {
    /** The length of the stretch that is played: most smoke and sparks are gone after that long. */
    static final double REBUILD_MS = 2000;

    private SeekPlan() {
    }

    /** Where the played stretch before a target begins. */
    static double rebuildFrom(double target) {
        return Math.max(0, target - REBUILD_MS);
    }

    /**
     * Game ticks between two replay times. Counted on a fixed grid, so many tiny steps (dragging the playhead slowly)
     * add up to the same number of ticks as one long step.
     */
    static int ticks(double from, double to) {
        return (int) Math.max(0, Math.round(to / ReplaySession.TICK_MS) - Math.round(from / ReplaySession.TICK_MS));
    }

    /** The replay times the ticks between two times end at, in order; the last one is always {@code to}. */
    static double[] steps(double from, double to) {
        int n = ticks(from, to);
        double[] times = new double[n];
        for (int i = 0; i < n; i++) {
            times[i] = Math.max(from, to - (n - 1 - i) * ReplaySession.TICK_MS);
        }
        return times;
    }
}
