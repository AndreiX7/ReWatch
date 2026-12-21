package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.TrackKey;
import com.wendify.rewatch.timeline.Xform;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PuppetPlacesTest {
    private static final UUID PUPPET = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID RECORDED = UUID.fromString("66666666-2222-3333-4444-555555555555");
    private static final double EPS = 1e-9;

    private static TrackKey<Xform> key(long t, double x, double y, double z, float yaw) {
        return new TrackKey<>(0, t, new Xform(x, y, z, yaw, yaw, 0));
    }

    @Test
    void findsOnlyPuppetActors() {
        Timeline t = new Timeline();
        Actor p = t.addActor(PUPPET, Actor.Kind.PUPPET, "Steve");
        t.addActor(RECORDED, Actor.Kind.RECORDED, "Zombie");
        assertSame(p, PuppetPlaces.puppet(t, PUPPET));
        assertNull(PuppetPlaces.puppet(t, RECORDED));
        assertNull(PuppetPlaces.puppet(t, UUID.randomUUID()));
        assertNull(PuppetPlaces.puppet(null, PUPPET));
        assertNull(PuppetPlaces.puppet(t, null));
    }

    @Test
    void emptyLaneHasNoPlace() {
        assertNull(PuppetPlaces.locate(List.of(), 0, 0.9));
        assertNull(PuppetPlaces.anchor(List.of(), 0, 0, 0.9));
        assertNull(PuppetPlaces.anchor(List.of(), 0, 1, 0.9));
    }

    @Test
    void locatesAtHalfHeightAndHoldsOutsideTheKeys() {
        List<TrackKey<Xform>> keys = List.of(key(1000, 0, 64, 0, 0), key(3000, 10, 64, 0, 90));
        // Before the first key (the puppet entity may not exist yet): held at the first key.
        assertArrayEquals(new double[] {0, 64.9, 0}, PuppetPlaces.locate(keys, 0, 0.9), EPS);
        assertArrayEquals(new double[] {10, 64.9, 0}, PuppetPlaces.locate(keys, 9000, 0.9), EPS);
        double[] mid = PuppetPlaces.locate(keys, 2000, 0.9);
        assertEquals(5, mid[0], EPS);
        assertEquals(64.9, mid[1], EPS);
    }

    @Test
    void anchorIsBodyYawWithLevelPitch() {
        List<TrackKey<Xform>> keys = List.of(key(0, 1, 70, 2, 45));
        TrackKey<Xform> k = keys.getFirst();
        k.value = new Xform(1, 70, 2, 45, 120, -30);
        assertArrayEquals(new double[] {1, 71, 2, 45, 0}, PuppetPlaces.anchor(keys, 500, 0, 1), EPS);
    }

    @Test
    void anchorMatchesMoveBlendExactlyWithoutSmoothing() {
        TrackKey<Xform> a = key(0, 0, 64, 0, 0);
        a.easing = Easing.LINEAR;
        List<TrackKey<Xform>> keys = List.of(a, key(1000, 4, 66, 0, 90));
        double[] at = PuppetPlaces.anchor(keys, 500, 0, 0.5);
        var x = com.wendify.rewatch.timeline.MoveBlend.at(keys, 500);
        assertArrayEquals(new double[] {x.x(), x.y() + 0.5, x.z(), x.yaw(), 0}, at, EPS);
    }

    @Test
    void smoothingAveragesHeightAndHeadingButNotHorizontalPlace() {
        TrackKey<Xform> a = key(0, 0, 64, 0, 0);
        a.easing = Easing.HOLD;
        // Holds at the first key, then jumps at 1000 ms.
        List<TrackKey<Xform>> keys = List.of(a, key(1000, 8, 72, 0, 80));
        double[] raw = PuppetPlaces.anchor(keys, 1000, 0, 0);
        double[] smooth = PuppetPlaces.anchor(keys, 1000, 1, 0);
        assertEquals(raw[0], smooth[0], EPS);
        assertEquals(raw[2], smooth[2], EPS);
        // One of nine samples (the one at 1000 ms) sees the new place; the rest see the old.
        assertEquals((72 + 8 * 64) / 9.0, smooth[1], EPS);
        assertEquals(80 / 9.0, smooth[3], EPS);
        assertEquals(0, smooth[4], EPS);
    }

    @Test
    void smoothedHeadingTakesTheShortWayRound() {
        TrackKey<Xform> a = key(0, 0, 64, 0, 170);
        a.easing = Easing.HOLD;
        List<TrackKey<Xform>> keys = List.of(a, key(1000, 0, 64, 0, -170));
        double[] smooth = PuppetPlaces.anchor(keys, 1000, 1, 0);
        // Around -170 (the latest heading), pulled towards 170 = -190 by eight of the nine samples.
        assertEquals(-170 + (-20.0 * 8 / 9), smooth[3], 1e-6);
    }
}
