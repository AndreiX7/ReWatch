package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class OnionKeysTest {
    private static final Pose A = Pose.NEUTRAL.withFreeze(true);

    private static TrackKey<Pose> key(int id, long t, Pose p) {
        return new TrackKey<>(id, t, p);
    }

    @Test
    void emptyOrMissingGivesNothing() {
        assertTrue(OnionKeys.around(List.<TrackKey<Pose>>of(), 100).isEmpty());
        assertTrue(OnionKeys.<Pose>around(null, 100).isEmpty());
    }

    @Test
    void picksNearestEitherSide() {
        TrackKey<Pose> k1 = key(1, 0, A), k2 = key(2, 1000, A), k3 = key(3, 2000, A), k4 = key(4, 3000, A);
        OnionKeys.Around<Pose> r = OnionKeys.around(List.of(k1, k2, k3, k4), 1500);
        assertSame(k2, r.before());
        assertSame(k3, r.after());
    }

    @Test
    void unsortedListStillWorks() {
        TrackKey<Pose> k1 = key(1, 0, A), k2 = key(2, 1000, A), k3 = key(3, 2000, A), k4 = key(4, 3000, A);
        OnionKeys.Around<Pose> r = OnionKeys.around(new ArrayList<>(List.of(k4, k1, k3, k2)), 1500);
        assertSame(k2, r.before());
        assertSame(k3, r.after());
    }

    @Test
    void keyAtThePlayheadIsSkippedBothWays() {
        TrackKey<Pose> k1 = key(1, 0, A), k2 = key(2, 1000, A), k3 = key(3, 2000, A);
        OnionKeys.Around<Pose> r = OnionKeys.around(List.of(k1, k2, k3), 1000.3);
        assertSame(k1, r.before());
        assertSame(k3, r.after());
        r = OnionKeys.around(List.of(k1, k2, k3), 999.6);
        assertSame(k1, r.before());
        assertSame(k3, r.after());
    }

    @Test
    void beforeFirstAndAfterLast() {
        TrackKey<Pose> k1 = key(1, 1000, A), k2 = key(2, 2000, A);
        OnionKeys.Around<Pose> r = OnionKeys.around(List.of(k1, k2), 500);
        assertNull(r.before());
        assertSame(k1, r.after());
        r = OnionKeys.around(List.of(k1, k2), 2500);
        assertSame(k2, r.before());
        assertNull(r.after());
        r = OnionKeys.around(List.of(k1), 1000);
        assertTrue(r.isEmpty());
    }

    @Test
    void noPoseKeysGiveNoGhostAndAreNotReachedPast() {
        TrackKey<Pose> k1 = key(1, 0, A), k2 = key(2, 1000, null), k3 = key(3, 2000, null), k4 = key(4, 3000, A);
        OnionKeys.Around<Pose> r = OnionKeys.around(List.of(k1, k2, k3, k4), 1500);
        assertNull(r.before());
        assertNull(r.after());
        r = OnionKeys.around(List.of(k1, k2, k3, k4), 2500);
        assertNull(r.before());
        assertSame(k4, r.after());
    }
}
