package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LensTest {
    private static TrackKey<Focus> key(long t, Focus focus) {
        TrackKey<Focus> k = new TrackKey<>((int) t, t, focus);
        k.easing = Easing.LINEAR;
        return k;
    }

    @Test
    void noFocusIsSharp() {
        assertTrue(Lens.of(null, Double.NaN).sharp());
        assertTrue(Lens.along(List.of(), 0, k -> Double.NaN).sharp());
    }

    @Test
    void focusPullMovesInDioptres() {
        // 2 blocks to 8 blocks: half way is 1/2 and 1/8 averaged (3.2 blocks), as a real focus ring moves.
        List<TrackKey<Focus>> keys = List.of(key(0, Focus.manual(2)), key(1000, Focus.manual(8)));
        Lens mid = Lens.along(keys, 500, k -> Double.NaN);
        assertEquals((0.5 + 0.125) / 2, mid.fixedInverse(), 1e-9);
        assertEquals(1 / Focus.DEFAULT_F_STOP, mid.aperture(), 1e-6);
    }

    @Test
    void blurFadesInWithoutFocusPull() {
        // From sharp to focused at 4 blocks: the focus stays at 4 blocks while the aperture opens.
        List<TrackKey<Focus>> keys = List.of(key(0, null), key(1000, Focus.manual(4).withFStop(2)));
        Lens quarter = Lens.along(keys, 250, k -> Double.NaN);
        assertEquals(0.25, quarter.fixedInverse(), 1e-9);
        assertEquals(0.25 * 0.5, quarter.aperture(), 1e-9);
    }

    @Test
    void holdKeepsTheStartLens() {
        TrackKey<Focus> a = key(0, Focus.manual(2));
        a.easing = Easing.HOLD;
        Lens l = Lens.along(List.of(a, key(1000, Focus.manual(8))), 900, k -> Double.NaN);
        assertEquals(0.5, l.fixedInverse(), 1e-9);
    }

    @Test
    void targetUsesItsDistanceAndFallsBack() {
        Focus target = new Focus(Focus.Mode.TARGET, 6, 2.8F, UUID.randomUUID());
        assertEquals(0.1, Lens.of(target, 10).fixedInverse(), 1e-9);
        assertEquals(1 / 6.0, Lens.of(target, Double.NaN).fixedInverse(), 1e-9);
    }

    @Test
    void autofocusBlendsAsAWeight() {
        Focus auto = Focus.manual(5).withMode(Focus.Mode.CENTER);
        List<TrackKey<Focus>> keys = List.of(key(0, Focus.manual(5)), key(1000, auto));
        Lens mid = Lens.along(keys, 500, k -> Double.NaN);
        assertEquals(0.5, mid.centreWeight(), 1e-9);
        assertEquals(0.5 * 0.2, mid.fixedInverse(), 1e-9);
    }

    @Test
    void blurMatchesARealLens() {
        // A 50 mm lens at f/2 focused at 5 m, background far away, on a 1000 px tall full-frame picture:
        // blur = f^2 / N / (s - f) = 0.05^2 / 2 / 4.95 m = 0.25 mm on a 24 mm sensor, about 10.5 px.
        double fov = Math.toDegrees(2 * Math.atan(0.012 / 0.05));
        Lens lens = Lens.of(Focus.manual(5).withFStop(2), Double.NaN);
        double px = lens.blurScale(fov, 1000) * Math.abs(lens.fixedInverse() - 0);
        assertEquals(0.05 * 0.05 / 2 / 5 / 0.024 * 1000, px, 1e-6);
        assertEquals(50, Lens.focalLengthMm(fov), 1e-6);
    }

    @Test
    void valuesStayInRange() {
        Focus f = new Focus(Focus.Mode.MANUAL, -3, 1000, null);
        assertEquals(Focus.MIN_DISTANCE, f.distance());
        assertEquals(Focus.MAX_F_STOP, f.fStop());
    }

    @Test
    void focusSurvivesSaving() {
        Timeline t = new Timeline();
        UUID id = UUID.randomUUID();
        TrackKey<Focus> k = t.lens().set(100, new Focus(Focus.Mode.TARGET, 7.5, 1.4F, id));
        k.easing = Easing.HOLD;
        t.lens().set(900, null);
        Timeline back = TimelineJson.readOne(TimelineJson.writeOne(t));
        assertEquals(k.value, back.lens().keys().getFirst().value);
        assertEquals(Easing.HOLD, back.lens().keys().getFirst().easing);
        assertEquals(null, back.lens().keys().get(1).value);
    }

    @Test
    void smoothEasesInAndOut() {
        TrackKey<Focus> a = key(0, Focus.manual(2));
        a.easing = Easing.SMOOTH;
        Lens quarter = Lens.along(List.of(a, key(1000, Focus.manual(8))), 250, k -> Double.NaN);
        double e = 0.25 * 0.25 * (3 - 2 * 0.25);
        assertEquals(0.5 + (0.125 - 0.5) * e, quarter.fixedInverse(), 1e-9);
    }

    @Test
    void olderTimelinesMoveFocusAndShakeToTheirTracks() {
        String old = "{\"name\":\"Main\",\"keyframes\":["
                + "{\"id\":1,\"t\":0,\"pos\":[0,0,0],\"yaw\":0,\"pitch\":0,\"easing\":\"smooth\","
                + "\"focus\":{\"mode\":\"manual\",\"distance\":3,\"fStop\":2},\"shake\":{\"style\":\"walking\",\"amount\":1}},"
                + "{\"id\":2,\"t\":1000,\"pos\":[1,0,0],\"yaw\":0,\"pitch\":0,\"easing\":\"smooth\","
                + "\"focus\":{\"mode\":\"manual\",\"distance\":20,\"fStop\":2}}]}";
        Timeline t = TimelineJson.readOne(old);
        assertEquals(2, t.keyframes().size());
        assertEquals(2, t.lens().keys().size());
        assertEquals(20, t.lens().keys().get(1).value.distance(), 1e-9);
        assertEquals(2, t.shake().keys().size());
        assertEquals(Shake.Style.WALKING, t.shake().keys().getFirst().value.style());
        assertEquals(null, t.shake().keys().get(1).value);
        // Ids stay unique across the timeline.
        assertTrue(t.lens().keys().stream().allMatch(k -> t.keyframe(k.id) == null));
    }
}
