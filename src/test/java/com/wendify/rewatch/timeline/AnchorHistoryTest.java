package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class AnchorHistoryTest {
    /** A cart that speeds up and slows down from tick to tick, as carts do when the server's updates come unevenly. */
    private static final double[] X = {0, 0.4, 0.8, 1.1, 1.4, 1.85, 2.3, 2.7, 3.0};

    /** What the game draws: from the last tick's place to this tick's, over a tick that ends at the replay's clock. */
    private static double drawn(double timeMs, double firstTickMs) {
        double k = (timeMs - firstTickMs) / AnchorHistory.TICK_MS;
        int i = (int) Math.floor(k);
        return X[i] + (X[i + 1] - X[i]) * (k - i);
    }

    @Test
    void attachedCameraStaysOnWhatIsDrawnWhereverTheReplayStarted() {
        for (double offset : new double[] {0, 7.3, 18, 24.9, 25.1, 32, 49}) {
            double firstTickMs = 3000 + offset;
            AnchorHistory history = new AnchorHistory();
            for (int i = 0; i < X.length; i++) {
                history.put(Math.round((firstTickMs + i * 50) / 50), new double[] {X[i], 0, 0, 0, 0});
            }
            for (double t = 60; t < 390; t += 16.667) {
                double timeMs = firstTickMs + t;
                double clockMs = firstTickMs + Math.ceil(t / 50) * 50;
                assertEquals(drawn(timeMs, firstTickMs), history.raw(AnchorHistory.onTicks(timeMs, clockMs))[0], 1e-6,
                        "offset " + offset + " at " + t);
            }
        }
    }

    @Test
    void timeIsUnchangedWhenTheReplayRunsOnWholeTicks() {
        assertEquals(1234.5, AnchorHistory.onTicks(1234.5, 1250), 1e-9);
        assertEquals(1216.5, AnchorHistory.onTicks(1234.5, 1268), 1e-9);
    }
}
