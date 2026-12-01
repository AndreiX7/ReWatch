package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GradeTest {
    @Test
    void wheelsShiftColourWithoutBrightening() {
        for (double deg = 0; deg < 360; deg += 30) {
            double[] c = Grade.Wheel.hue(deg, 1, 0).rgb();
            assertEquals(0, c[0] + c[1] + c[2], 1e-9, "at " + deg);
        }
        double[] red = Grade.Wheel.hue(0, 1, 0).rgb();
        assertTrue(red[0] > 0 && red[1] < 0 && red[2] < 0);
        double[] blue = Grade.Wheel.hue(240, 1, 0).rgb();
        assertTrue(blue[2] > blue[0] && blue[2] > blue[1]);
        double[] lifted = new Grade.Wheel(0, 0, 0.5).rgb();
        assertEquals(0.5, lifted[0], 1e-9);
        assertEquals(0.5, lifted[2], 1e-9);
        // Pucks stay in the circle.
        Grade.Wheel far = new Grade.Wheel(3, 4, 7);
        assertEquals(1, Math.hypot(far.x(), far.y()), 1e-9);
        assertEquals(1, far.level(), 1e-9);
    }

    @Test
    void presetsAreDistinctAndOnlyNeutralIsNeutral() {
        for (Grade.Preset p : Grade.PRESETS) {
            assertEquals(p.id().equals("neutral"), p.grade().isNeutral(), p.id());
            assertSame(p, Grade.preset(p.id()));
        }
        assertNull(Grade.preset("nope"));
    }

    @Test
    void keysBlendAndHold() {
        Track<Grade> track = new Timeline().grade();
        Grade warm = Grade.NEUTRAL.withTemperature(1).withLut("film.cube", 1);
        TrackKey<Grade> a = track.set(1000, Grade.NEUTRAL);
        track.set(3000, warm);
        a.easing = Easing.LINEAR;

        assertTrue(Grade.along(track.keys(), 0).isNeutral(), "the first key holds before it");
        Grade.Frame mid = Grade.along(track.keys(), 2000);
        assertEquals(0.5, mid.grade().temperature(), 1e-9);
        // The LUT fades in with the blend.
        assertEquals("film.cube", mid.lutB());
        assertEquals(0.5, mid.weightB(), 1e-9);
        Grade.Frame end = Grade.along(track.keys(), 9000);
        assertEquals(1, end.grade().temperature(), 1e-9);
        assertEquals("film.cube", end.lutA());
        assertEquals(1, end.weightA(), 1e-9);
        assertTrue(Grade.along(java.util.List.of(), 500).isNeutral());
    }

    @Test
    void sameLutOnBothSidesStaysOne() {
        Track<Grade> track = new Timeline().grade();
        TrackKey<Grade> a = track.set(0, Grade.NEUTRAL.withLut("x.cube", 1));
        track.set(1000, Grade.NEUTRAL.withLut("x.cube", 0.5));
        a.easing = Easing.LINEAR;
        Grade.Frame f = Grade.along(track.keys(), 500);
        assertEquals("x.cube", f.lutA());
        assertNull(f.lutB());
        assertEquals(0.75, f.weightA(), 1e-9);
    }

    @Test
    void savedAndLoaded() {
        Timeline t = new Timeline();
        Grade g = Grade.preset("vintage").grade().withLut("film.cube", 0.6).withExposure(0.3);
        t.grade().set(1500, g);
        t.grade().set(4000, null);
        Timeline back = TimelineJson.readOne(TimelineJson.writeOne(t));
        assertEquals(2, back.grade().keys().size());
        assertEquals(g, back.grade().keys().get(0).value);
        assertNull(back.grade().keys().get(1).value);
        assertFalse(back.grade().keys().get(0).value.isNeutral());
    }
}
