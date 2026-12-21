package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GaitCycleTest {
    /** Four evenly spaced keys on a straight line from t=1000, one step (dx, dy) per {@code ms}; steady in 2000..3000. */
    private static List<TrackKey<Xform>> line(double dx, double dy, long ms) {
        List<TrackKey<Xform>> keys = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            TrackKey<Xform> k = new TrackKey<>(i + 1, 1000 + i * ms, new Xform(dx * i, 64 + dy * i, 0, 0, 0, 0));
            k.easing = Easing.LINEAR;
            keys.add(k);
        }
        return keys;
    }

    @Test
    void groundSpeedIsHorizontalAndFadesOnSteepPaths() {
        assertEquals(4, GaitCycle.groundSpeed(line(4, 0, 1000), 2500), 1e-6);
        assertEquals(4, GaitCycle.groundSpeed(line(4, 4, 1000), 2500), 1e-6, "stairs still walk");
        assertEquals(2, GaitCycle.groundSpeed(line(4, 6, 1000), 2500), 1e-6, "steeper fades");
        assertEquals(0, GaitCycle.groundSpeed(line(1, 6, 1000), 2500), 1e-6, "climbing steeply does not");
        assertEquals(0, GaitCycle.groundSpeed(line(0, 10, 1000), 2500), 1e-6, "straight up does not");
        assertEquals(0, GaitCycle.groundSpeed(line(4, 0, 1000), 500), 1e-6, "before the first key");
    }

    @Test
    void walkMatchesTheGameAndRunMatchesSprint() {
        // The game's walk: 4 x blocks per tick.
        assertEquals(4 * 2.0 / 20, GaitCycle.rate(PuppetSpec.Gait.AUTO, 2.0), 1e-9);
        assertEquals(4 * 2.0 / 20, GaitCycle.amount(PuppetSpec.Gait.AUTO, 2.0), 1e-9);
        // Sprint speed runs with the game's capped sprint step.
        assertEquals(0.98, GaitCycle.rate(PuppetSpec.Gait.AUTO, 5.6), 1e-9);
        assertEquals(1, GaitCycle.amount(PuppetSpec.Gait.AUTO, 5.6), 1e-9);
        // Walk and run agree around the switch, so the blend has no jump in cadence.
        assertEquals(GaitCycle.rate(PuppetSpec.Gait.WALK, 4.3), GaitCycle.rate(PuppetSpec.Gait.RUN, 4.3), 0.01);
        assertEquals(0, GaitCycle.runBlend(PuppetSpec.Gait.AUTO, 3.0));
        assertEquals(1, GaitCycle.runBlend(PuppetSpec.Gait.AUTO, 6.0));
        assertEquals(0, GaitCycle.runBlend(PuppetSpec.Gait.WALK, 9.0));
        assertEquals(1, GaitCycle.runBlend(PuppetSpec.Gait.RUN, 1.0));
    }

    @Test
    void cadenceGrowsSmoothlyWithSpeed() {
        for (PuppetSpec.Gait g : List.of(PuppetSpec.Gait.AUTO, PuppetSpec.Gait.WALK, PuppetSpec.Gait.RUN)) {
            double prevRate = 0, prevAmount = 0;
            double prev = 0.5;
            prevRate = GaitCycle.rate(g, prev);
            prevAmount = GaitCycle.amount(g, prev);
            for (double v = 0.55; v < 12; v += 0.05) {
                double r = GaitCycle.rate(g, v), a = GaitCycle.amount(g, v);
                assertTrue(r >= prevRate - 1e-9, g + " rate at " + v);
                assertTrue(a >= prevAmount - 1e-9, g + " amount at " + v);
                assertTrue(r - prevRate < 0.06, g + " no jump at " + v);
                assertTrue(a <= 1);
                prevRate = r;
                prevAmount = a;
            }
        }
    }

    @Test
    void standingAndNoneAreStill() {
        for (PuppetSpec.Gait g : PuppetSpec.Gait.values()) {
            assertEquals(0, GaitCycle.rate(g, 0));
            assertEquals(0, GaitCycle.amount(g, 0));
            assertEquals(0, GaitCycle.runShow(g, 0));
        }
        assertEquals(0, GaitCycle.rate(PuppetSpec.Gait.NONE, 5));
        assertEquals(0, GaitCycle.amount(PuppetSpec.Gait.NONE, 5));
    }

    @Test
    void smoothedSpeedRampsAtTheStartAndStop() {
        List<TrackKey<Xform>> keys = line(4, 0, 1000);
        assertEquals(0, GaitCycle.smoothSpeed(keys, 800), 1e-9);
        double atStart = GaitCycle.smoothSpeed(keys, 1000);
        assertTrue(atStart > 0.2 && atStart < GaitCycle.groundSpeed(keys, 1100), "ramps in at the first key: " + atStart);
        assertEquals(4, GaitCycle.smoothSpeed(keys, 2500), 1e-6);
        double atEnd = GaitCycle.smoothSpeed(keys, 4000);
        assertTrue(atEnd > 0.2 && atEnd < GaitCycle.groundSpeed(keys, 3900), "ramps out at the last key: " + atEnd);
        assertEquals(0, GaitCycle.smoothSpeed(keys, 4200), 1e-9);
    }

    @Test
    void gaitSavesAndOldFilesLoadTheSame() {
        PuppetSpec base = new PuppetSpec(PuppetSpec.PLAYER, "minecraft:overworld", null, null, Map.of(), false, false, true);
        assertEquals(PuppetSpec.Gait.AUTO, base.gait());
        assertEquals(PuppetSpec.Gait.NONE,
                new PuppetSpec(PuppetSpec.PLAYER, "minecraft:overworld", null, null, Map.of(), false, false, false).gait());
        for (PuppetSpec.Gait g : PuppetSpec.Gait.values()) {
            PuppetSpec spec = base.withGait(g);
            assertEquals(g != PuppetSpec.Gait.NONE, spec.walkFromPath());
            assertEquals(spec, ActorExtras.readPuppet(ActorExtras.puppet(spec)), g.id());
        }
        // Old files: no key walks (AUTO), walkFromPath false slides.
        JsonObject old = new JsonObject();
        old.addProperty("type", PuppetSpec.PLAYER);
        assertEquals(PuppetSpec.Gait.AUTO, ActorExtras.readPuppet(old).gait());
        old.addProperty("walkFromPath", false);
        assertEquals(PuppetSpec.Gait.NONE, ActorExtras.readPuppet(old).gait());
        // New files still tell old readers whether it walks.
        assertFalse(ActorExtras.puppet(base.withGait(PuppetSpec.Gait.NONE)).get("walkFromPath").getAsBoolean());
        assertFalse(ActorExtras.puppet(base.withGait(PuppetSpec.Gait.RUN)).has("walkFromPath"));
        assertEquals("run", ActorExtras.puppet(base.withGait(PuppetSpec.Gait.RUN)).get("gait").getAsString());
        // The old toggle keeps a chosen gait when turned back on.
        assertEquals(PuppetSpec.Gait.RUN, base.withGait(PuppetSpec.Gait.RUN).withWalkFromPath(true).gait());
        assertEquals(PuppetSpec.Gait.AUTO, base.withGait(PuppetSpec.Gait.NONE).withWalkFromPath(true).gait());
        assertEquals(PuppetSpec.Gait.WALK, PuppetSpec.Gait.byId("walk"));
        assertEquals(PuppetSpec.Gait.AUTO, PuppetSpec.Gait.byId("moonwalk"));
    }
}
