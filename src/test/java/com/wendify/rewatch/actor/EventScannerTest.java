package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wendify.rewatch.actor.EventScanner.Event;
import com.wendify.rewatch.actor.EventScanner.Kind;
import com.wendify.rewatch.actor.EventScannerCore.Damage;
import com.wendify.rewatch.actor.EventScannerCore.EntityEvent;
import com.wendify.rewatch.actor.EventScannerCore.Explode;
import com.wendify.rewatch.actor.EventScannerCore.HurtAnimation;
import com.wendify.rewatch.actor.EventScannerCore.Killed;
import com.wendify.rewatch.actor.EventScannerCore.Motion;
import com.wendify.rewatch.actor.EventScannerCore.Move;
import com.wendify.rewatch.actor.EventScannerCore.Pickup;
import com.wendify.rewatch.actor.EventScannerCore.Remove;
import com.wendify.rewatch.actor.EventScannerCore.Reset;
import com.wendify.rewatch.actor.EventScannerCore.Signal;
import com.wendify.rewatch.actor.EventScannerCore.Spawn;
import com.wendify.rewatch.actor.EventScannerCore.Swing;
import com.wendify.rewatch.actor.EventScannerCore.Teleport;
import com.wendify.rewatch.actor.EventScannerCore.Timed;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventScannerTest {
    private static final UUID STEVE = new UUID(1, 1);
    private static final UUID SKELLY = new UUID(2, 2);
    private static final UUID ARROW = new UUID(3, 3);

    /** A tiny builder for a time-ordered signal sequence. */
    private static final class Stream {
        final List<Timed> list = new ArrayList<>();

        Stream at(long t, Signal s) {
            list.add(new Timed(t, s));
            return this;
        }

        Stream copy(Stream other) {
            list.addAll(other.list);
            return this;
        }

        List<Event> run() {
            return EventScannerCore.analyse(list);
        }
    }

    private static Spawn player(int id, double x, double y, double z) {
        return new Spawn(id, STEVE, "minecraft:player", true, 0, x, y, z, 0, 0, 0);
    }

    private static Spawn skeleton(int id, double x, double y, double z) {
        return new Spawn(id, SKELLY, "minecraft:skeleton", true, 0, x, y, z, 0, 0, 0);
    }

    private static List<Event> only(List<Event> events, Kind kind) {
        return events.stream().filter(e -> e.kind() == kind).toList();
    }

    @Test
    void arrowHitHasShooterAndDirectionFromArrowFlight() {
        // Skeleton at +X shoots towards -X; the arrow flies along -X, so the hit comes from +X (yaw 270).
        List<Event> events = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(0, skeleton(2, 10, 64, 0))
                .at(100, new Spawn(3, ARROW, "minecraft:arrow", false, 2, 9, 65, 0, -2.0, 0.05, 0))
                .at(500, new Damage(1, "minecraft:arrow", 2, 3))
                .at(520, new Motion(1, -0.4, 0.36, 0))
                .at(550, new Remove(new int[] {3}))
                .run();
        List<Event> hits = only(events, Kind.ARROW_HIT);
        assertEquals(1, hits.size(), "the removal must not add a second, probable hit: " + events);
        Event hit = hits.get(0);
        assertEquals(500, hit.timeMs());
        assertEquals(1, hit.entityId());
        assertEquals(STEVE, hit.entityUuid());
        assertEquals(SKELLY, hit.sourceUuid());
        assertEquals("minecraft:player", hit.entityType());
        assertEquals(270f, hit.yaw(), 0.01f);
        assertTrue(hit.detail().contains("skeleton"), hit.detail());

        List<Event> knock = only(events, Kind.KNOCKBACK);
        assertEquals(1, knock.size());
        assertEquals(90f, knock.get(0).yaw(), 0.01f, "pushed towards -X");
    }

    @Test
    void meleeHurtDirectionFromAttackerPosition() {
        List<Event> events = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(0, new Spawn(5, new UUID(5, 5), "minecraft:zombie", true, 0, 0, 64, 2, 0, 0, 0))
                .at(1000, new Swing(5, false))
                .at(1010, new Damage(1, "minecraft:mob_attack", 5, 5))
                .at(1020, new HurtAnimation(1, 0f))
                .run();
        List<Event> hurts = only(events, Kind.HURT);
        assertEquals(1, hurts.size(), "the hurt animation is the same hit: " + events);
        assertEquals(0f, hurts.get(0).yaw(), 0.01f, "zombie is at +Z");
        assertEquals(1, only(events, Kind.SWING).size());
    }

    @Test
    void hurtAnimationAloneIsAHurtAndIsReplacedByALateDamageEvent() {
        List<Event> alone = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(100, new HurtAnimation(1, 45f))
                .run();
        assertEquals(1, only(alone, Kind.HURT).size());

        List<Event> merged = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(100, new HurtAnimation(1, 45f))
                .at(150, new Damage(1, "minecraft:cactus", -1, -1))
                .run();
        List<Event> hurts = only(merged, Kind.HURT);
        assertEquals(1, hurts.size(), merged.toString());
        assertTrue(hurts.get(0).detail().startsWith("cactus"));
    }

    @Test
    void fallHeightIsMeasuredFromThePeakToTheLanding() {
        // Jumps off a 4-block ledge after rising a bit: peak 70.5, lands at 64 -> 6.5 blocks.
        List<Event> events = new Stream()
                .at(0, player(1, 0, 70, 0))
                .at(50, new Move(1, 0, 0.5, 0, false))
                .at(100, new Move(1, 0.2, -2, 0, false))
                .at(150, new Move(1, 0.2, -3, 0, false))
                // The damage arrives before the landing position, as servers send it.
                .at(200, new Damage(1, "minecraft:fall", -1, -1))
                .at(200, new Move(1, 0.1, -1.5, 0, true))
                .run();
        List<Event> falls = only(events, Kind.FALL);
        assertEquals(1, falls.size(), events.toString());
        assertEquals("fell 6.5 blocks", falls.get(0).detail());
        assertTrue(only(events, Kind.BIG_FALL).isEmpty());
    }

    @Test
    void landingBeforeTheDamageCountsToo() {
        List<Event> events = new Stream()
                .at(0, new Spawn(1, STEVE, "minecraft:player", true, 0, 0, 90, 0, 0, 0, 0))
                .at(50, new Teleport(1, 0, 85, 0, false))
                .at(300, new Teleport(1, 0, 75, 0, false))
                .at(500, new Teleport(1, 0, 64, 0, true))
                .at(550, new Damage(1, "minecraft:fall", -1, -1))
                .run();
        List<Event> big = only(events, Kind.BIG_FALL);
        assertEquals(1, big.size(), events.toString());
        assertEquals("fell 26.0 blocks", big.get(0).detail());
    }

    @Test
    void deadlyFallIsBigAndDeathNamesTheCause() {
        List<Event> events = new Stream()
                .at(0, player(1, 0, 68, 0))
                .at(50, new Move(1, 0, -2, 0, false))
                .at(100, new Damage(1, "minecraft:fall", -1, -1))
                .at(100, new EntityEvent(1, (byte) 3))
                .at(120, new Move(1, 0, -2, 0, true))
                .at(150, new Killed(1))
                .run();
        List<Event> big = only(events, Kind.BIG_FALL);
        assertEquals(1, big.size(), events.toString());
        assertTrue(big.get(0).detail().startsWith("deadly fall"), big.get(0).detail());
        assertTrue(big.get(0).detail().contains("4.0 blocks"), big.get(0).detail());
        List<Event> deaths = only(events, Kind.DEATH);
        assertEquals(1, deaths.size(), "entity event and combat kill are one death");
        assertEquals("died (fall)", deaths.get(0).detail());
    }

    @Test
    void fallWithoutLandingSettlesAfterATimeout() {
        List<Event> events = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(100, new Damage(1, "minecraft:fall", -1, -1))
                .at(5000, new Swing(1, false))
                .run();
        List<Event> falls = only(events, Kind.FALL);
        assertEquals(1, falls.size());
        assertEquals("fall damage", falls.get(0).detail());
        assertEquals(100, falls.get(0).timeMs());
    }

    @Test
    void removalRightAfterAHitIsAProbableDeathButNotLater() {
        List<Event> soon = new Stream()
                .at(0, skeleton(2, 0, 64, 0))
                .at(100, new Damage(2, "minecraft:player_attack", -1, -1))
                .at(200, new Remove(new int[] {2}))
                .run();
        List<Event> deaths = only(soon, Kind.DEATH);
        assertEquals(1, deaths.size());
        assertTrue(deaths.get(0).detail().startsWith("probably"));
        assertEquals(SKELLY, deaths.get(0).entityUuid());

        List<Event> late = new Stream()
                .at(0, skeleton(2, 0, 64, 0))
                .at(100, new Damage(2, "minecraft:player_attack", -1, -1))
                .at(5000, new Remove(new int[] {2}))
                .run();
        assertTrue(only(late, Kind.DEATH).isEmpty());
    }

    @Test
    void arrowVanishingNextToSomeoneIsAProbableHitUnlessPickedUp() {
        Stream base = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(0, skeleton(2, 10, 64, 0))
                .at(100, new Spawn(3, ARROW, "minecraft:arrow", false, 2, 9, 65, 0, -2.0, 0, 0))
                .at(300, new Teleport(3, 0.4, 65, 0, false));
        List<Event> vanished = new Stream().copy(base).at(320, new Remove(new int[] {3})).run();
        List<Event> hits = only(vanished, Kind.ARROW_HIT);
        assertEquals(1, hits.size(), vanished.toString());
        assertEquals(STEVE, hits.get(0).entityUuid());
        assertEquals(SKELLY, hits.get(0).sourceUuid());
        assertTrue(hits.get(0).detail().startsWith("probable"));

        List<Event> picked = new Stream().copy(base)
                .at(320, new Pickup(3, 1))
                .at(320, new Remove(new int[] {3}))
                .run();
        assertTrue(only(picked, Kind.ARROW_HIT).isEmpty());

        List<Event> stuckLongAgo = new Stream().copy(base).at(5000, new Remove(new int[] {3})).run();
        assertTrue(only(stuckLongAgo, Kind.ARROW_HIT).isEmpty());
    }

    @Test
    void swingsAreDedupedAndExplosionsAreWorldEvents() {
        List<Event> events = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(100, new Swing(1, false))
                .at(150, new Swing(1, false))
                .at(400, new Swing(1, true))
                .at(500, new Explode(1, 2, 3, 4f))
                .run();
        List<Event> swings = only(events, Kind.SWING);
        assertEquals(2, swings.size());
        assertEquals("off hand", swings.get(1).detail());
        Event boom = only(events, Kind.EXPLOSION).get(0);
        assertEquals(-1, boom.entityId());
        assertNull(boom.entityUuid());
        assertFalse(boom.hasDirection());
        assertEquals("power 4.0 at 1.0 2.0 3.0", boom.detail());
    }

    @Test
    void resetForgetsIdsSoAReusedIdGetsItsNewUuid() {
        UUID other = new UUID(9, 9);
        List<Event> events = new Stream()
                .at(0, player(1, 0, 64, 0))
                .at(100, new EntityEvent(1, (byte) 3))
                .at(200, new Reset())
                .at(200, new Spawn(1, other, "minecraft:cow", true, 0, 0, 64, 0, 0, 0, 0))
                .at(300, new EntityEvent(1, (byte) 3))
                .run();
        List<Event> deaths = only(events, Kind.DEATH);
        assertEquals(2, deaths.size());
        assertEquals(STEVE, deaths.get(0).entityUuid());
        assertEquals(other, deaths.get(1).entityUuid());
    }

    @Test
    void unknownEntitiesStillProduceEventsWithoutUuid() {
        List<Event> events = new Stream().at(10, new Damage(42, "minecraft:generic", -1, -1)).run();
        assertEquals(1, events.size());
        assertNull(events.get(0).entityUuid());
        assertEquals(42, events.get(0).entityId());
        assertFalse(events.get(0).hasDirection());
    }

    @Test
    void yawConvention() {
        assertEquals(0f, EventScannerCore.yawOf(0, 1), 1e-4f);
        assertEquals(90f, EventScannerCore.yawOf(-1, 0), 1e-4f);
        assertEquals(180f, EventScannerCore.yawOf(0, -1), 1e-4f);
        assertEquals(270f, EventScannerCore.yawOf(1, 0), 1e-4f);
        assertTrue(Float.isNaN(EventScannerCore.yawOf(0, 0)));
    }

    @Test
    void varIntReading() {
        int[] pos = {0};
        byte[] data = {(byte) 0xAC, 0x02, 0x05};
        assertEquals(300, EventScannerPackets.readVarInt(data, pos));
        assertEquals(2, pos[0]);
        assertEquals(5, EventScannerPackets.readVarInt(data, pos));
        assertEquals(-1, EventScannerPackets.readVarInt(new byte[] {(byte) 0x80}, new int[] {0}));
    }

    @Test
    void aSnowballPuffIsNotADeath() {
        java.util.List<EventScannerCore.Timed> s = java.util.List.of(
                new EventScannerCore.Timed(0, new EventScannerCore.Spawn(7, java.util.UUID.randomUUID(), "minecraft:snowball", false, 0,
                        0, 64, 0, 0, 0, 0)),
                new EventScannerCore.Timed(500, new EventScannerCore.EntityEvent(7, (byte) 3)));
        org.junit.jupiter.api.Assertions.assertTrue(EventScannerCore.analyse(s).isEmpty());
    }
}
