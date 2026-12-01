package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ShakeTest {
    private static Keyframe key(long t, Shake shake) {
        Keyframe k = new Keyframe((int) t, t, new CameraPose(0, 0, 0, 0, 0, 0, 70));
        k.easing = Easing.LINEAR;
        k.shake = shake;
        return k;
    }

    private static double size(Shake.Offset o) {
        return Math.abs(o.yaw()) + Math.abs(o.pitch()) + Math.abs(o.roll());
    }

    @Test
    void noShakeIsSteady() {
        assertTrue(Shake.along(List.of(), 500).none());
        assertTrue(Shake.along(List.of(key(0, null), key(1000, null)), 500).none());
    }

    @Test
    void sameTimeSameShake() {
        List<Keyframe> keys = List.of(key(0, Shake.handheld()));
        assertEquals(Shake.along(keys, 1234.5), Shake.along(keys, 1234.5));
    }

    @Test
    void handheldIsSmallAndSmooth() {
        List<Keyframe> keys = List.of(key(0, Shake.handheld()));
        double biggest = 0, biggestStep = 0;
        Shake.Offset previous = Shake.along(keys, 0);
        for (int ms = 1; ms < 60_000; ms += 1) {
            Shake.Offset o = Shake.along(keys, ms);
            biggest = Math.max(biggest, Math.max(Math.abs(o.yaw()), Math.max(Math.abs(o.pitch()), Math.abs(o.roll()))));
            biggestStep = Math.max(biggestStep, Math.abs(o.yaw() - previous.yaw()));
            previous = o;
        }
        assertTrue(biggest > 0.2 && biggest < 2, "about a degree: " + biggest);
        assertTrue(biggestStep < 0.01, "no jumps between milliseconds: " + biggestStep);
        // Rotation only unless moving is turned on.
        assertEquals(0, Shake.along(keys, 777).right());
        assertTrue(Shake.along(List.of(key(0, Shake.handheld().withMove(true))), 777).right() != 0);
    }

    @Test
    void strengthScales() {
        Shake.Offset one = Shake.along(List.of(key(0, Shake.handheld())), 2500);
        Shake.Offset two = Shake.along(List.of(key(0, Shake.handheld().withAmount(2))), 2500);
        assertEquals(one.pitch() * 2, two.pitch(), 1e-9);
    }

    @Test
    void shakeFadesInBetweenKeyframes() {
        List<Keyframe> keys = List.of(key(0, null), key(1000, Shake.handheld()));
        Shake.Offset full = Shake.along(List.of(key(0, Shake.handheld())), 250);
        assertEquals(full.roll() * 0.25, Shake.along(keys, 250).roll(), 1e-9);
    }

    @Test
    void impactStartsAtItsKeyframeAndDiesAway() {
        Shake bang = new Shake(Shake.Style.IMPACT, 1, false);
        List<Keyframe> keys = List.of(key(0, null), key(1000, bang), key(1100, null));
        assertTrue(Shake.along(keys, 999).none());
        double early = 0, late = 0;
        for (int ms = 1010; ms < 1150; ms++) {
            early = Math.max(early, size(Shake.along(keys, ms)));
        }
        for (int ms = 2500; ms < 2640; ms++) {
            late = Math.max(late, size(Shake.along(keys, ms)));
        }
        assertTrue(early > 1, "a real jolt: " + early);
        assertTrue(late < early / 20, "dies away: " + late);
        assertTrue(Shake.along(keys, 5000).none());
    }

    @Test
    void impactDoesNotInterruptHandheld() {
        Shake bang = new Shake(Shake.Style.IMPACT, 1, false);
        List<Keyframe> steady = List.of(key(0, Shake.handheld()), key(2000, Shake.handheld()));
        List<Keyframe> withBang = List.of(key(0, Shake.handheld()), key(1000, bang), key(2000, Shake.handheld()));
        // Before the jolt the shake is exactly the same.
        assertEquals(Shake.along(steady, 900), Shake.along(withBang, 900));
    }

    @Test
    void offsetMovesRelativeToTheCamera() {
        CameraPose facingSouth = new CameraPose(0, 0, 0, 0, 0, 0, 70);
        CameraPose moved = new Shake.Offset(1, -2, 3, 1, 1, 1).apply(facingSouth);
        assertEquals(-1, moved.x(), 1e-9);   // right of south is west
        assertEquals(1, moved.y(), 1e-9);    // up
        assertEquals(1, moved.z(), 1e-9);    // forward is south
        assertEquals(1, moved.yaw(), 1e-6);
        assertEquals(-2, moved.pitch(), 1e-6);
        assertEquals(3, moved.roll(), 1e-6);
        CameraPose lookingDown = new CameraPose(0, 0, 0, 0, 90, 0, 70);
        CameraPose down = new Shake.Offset(0, 5, 0, 0, 1, 0).apply(lookingDown);
        assertEquals(90, down.pitch(), 1e-6);
        assertEquals(1, down.z(), 1e-9);     // looking straight down, "up" on screen is south
    }

    @Test
    void shakeSurvivesSaving() {
        Timeline t = new Timeline();
        Keyframe k = t.addKeyframe(100, new CameraPose(1, 2, 3, 4, 5, 6, 50));
        k.shake = new Shake(Shake.Style.WALKING, 1.5, true);
        assertEquals(k.shake, TimelineJson.readOne(TimelineJson.writeOne(t)).keyframes().getFirst().shake);
        assertFalse(new Shake(Shake.Style.IMPACT, 99, false).amount() > Shake.MAX_AMOUNT);
    }
}
