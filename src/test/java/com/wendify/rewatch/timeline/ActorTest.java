package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActorTest {
    private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static Pose lying() {
        return new Pose(Pose.onBack(0.6), Map.of("head", new Pose.Bone(10, 20, 0, Pose.Mode.ADDITIVE, 0.5)),
                new Pose.Pin(1.5, 64, -3, 90), true);
    }

    @Test
    void roundTripsActorsAndKeepsFormatOneWithout() {
        Timeline plain = new Timeline();
        String json1 = TimelineJson.write(new TimelineJson.Project(java.util.List.of(plain), 0));
        assertTrue(json1.contains("\"format\": 1"), json1);
        assertFalse(json1.contains("actors"));

        Timeline t = new Timeline();
        Actor a = t.addActor(ID, Actor.Kind.RECORDED, "Zombie");
        a.visible = false;
        a.pose().set(1000, lying());
        a.pose().set(3000, null).easing = Easing.HOLD;
        a.hidden().set(5000, true);
        String json = TimelineJson.write(new TimelineJson.Project(java.util.List.of(t), 0));
        assertTrue(json.contains("\"format\": 2"), json);

        Timeline back = TimelineJson.read(json).current();
        Actor b = back.actors().getFirst();
        assertEquals(a.id, b.id);
        assertEquals(ID, b.entity);
        assertEquals("Zombie", b.name);
        assertFalse(b.visible);
        assertEquals(lying(), b.pose().keys().get(0).value);
        assertNull(b.pose().keys().get(1).value);
        assertEquals(Easing.HOLD, b.pose().keys().get(1).easing);
        assertTrue(b.hiddenAt(6000));
        assertFalse(b.hiddenAt(4000));
        // New ids never collide with loaded ones.
        assertTrue(back.newId() > b.pose().keys().get(1).id);
    }

    @Test
    void copyIsDeep() {
        Timeline t = new Timeline();
        Actor a = t.addActor(ID, Actor.Kind.RECORDED, "Zombie");
        a.pose().set(0, lying());
        Timeline c = t.copy();
        c.actors().getFirst().pose().set(500, Pose.NEUTRAL);
        assertEquals(1, a.pose().keys().size());
        assertEquals(2, c.actors().getFirst().pose().keys().size());
    }

    @Test
    void blendsIntoAndOutOfPoses() {
        Timeline t = new Timeline();
        Actor a = t.addActor(ID, Actor.Kind.RECORDED, "Zombie");
        assertNull(PoseBlend.at(a.pose().keys(), 0));
        a.pose().set(1000, null).easing = Easing.LINEAR;
        a.pose().set(2000, lying()).easing = Easing.LINEAR;
        a.pose().set(4000, null);
        assertNull(PoseBlend.at(a.pose().keys(), 500), "before the first key: as recorded");
        PoseBlend.Frame mid = PoseBlend.at(a.pose().keys(), 1500);
        assertNotNull(mid);
        assertEquals(45, mid.root().pitch(), 1e-6);
        assertEquals(0.25, mid.bones().get("head").weight(), 1e-6, "a part named on one side fades in");
        assertNull(mid.pinFrom());
        assertEquals(0.5, mid.pinU(), 1e-6);
        PoseBlend.Frame held = PoseBlend.at(a.pose().keys(), 2500);
        assertEquals(67.5, held.root().pitch(), 1e-6, "blends out towards the no-pose key");
        assertTrue(held.freeze());
        assertNull(PoseBlend.at(a.pose().keys(), 5000), "after a no-pose key: as recorded");
    }

    @Test
    void pinGlidesFromOwnPlace() {
        PoseBlend.Frame f = PoseBlend.blend(null, lying(), 0.5);
        double[] at = PoseBlend.pinPlace(f, 0.5, 64, -1, 80);
        assertEquals(1.0, at[0], 1e-6);
        assertEquals(-2.0, at[2], 1e-6);
        assertEquals(85, at[3], 1e-6);
    }

    @Test
    void namesActorsWithHiddenEdits() {
        Timeline t = new Timeline();
        Actor shown = t.addActor(ID, Actor.Kind.RECORDED, "Shown");
        shown.pose().set(0, lying());
        Actor empty = t.addActor(new UUID(0, 1), Actor.Kind.RECORDED, "Nothing to hide");
        empty.visible = false;
        assertEquals(java.util.List.of(), HiddenEdits.names(t));
        Actor hidden = t.addActor(new UUID(0, 2), Actor.Kind.RECORDED, "Zombie");
        hidden.visible = false;
        hidden.mouth().set(0, MouthShape.OPEN);
        assertEquals(java.util.List.of("Zombie"), HiddenEdits.names(t));
        assertEquals("a, b, c", HiddenEdits.list(java.util.List.of("a", "b", "c")));
        assertEquals("a, b, c +2", HiddenEdits.list(java.util.List.of("a", "b", "c", "d", "e")));
    }

    private static boolean leavesItsBox(Pose.Root root, Pose.Pin pin) {
        return PoseBlend.whole(new Pose(root, Map.of(), pin, false)).leavesItsBox();
    }

    @Test
    void aBodyDrawnOutsideItsBoxIsNotCulledByTheBox() {
        assertTrue(leavesItsBox(new Pose.Root(0, 0, 0, 0, 0, 0, 8), null), "giant");
        assertTrue(leavesItsBox(new Pose.Root(0, 0, 0, 0, 3, 0, 1), null), "lifted");
        assertTrue(leavesItsBox(new Pose.Root(0, 0, 0, -2, 0, 0, 1), null), "moved aside");
        assertTrue(leavesItsBox(new Pose.Root(0, 0, 0, 0, 0, 2, 0.5), null), "small but moved");
        assertTrue(leavesItsBox(new Pose.Root(90, 0, 0, 0, 0, 0, 1), null), "lying");
        assertTrue(leavesItsBox(new Pose.Root(0, 0, -80, 0, 0, 0, 1), null), "leaning sideways");
        assertTrue(leavesItsBox(Pose.Root.IDENTITY, new Pose.Pin(1, 2, 3, 0)), "pinned");
    }

    @Test
    void aBodyInsideItsBoxIsCulledAsBefore() {
        assertFalse(leavesItsBox(Pose.Root.IDENTITY, null), "limbs only");
        assertFalse(leavesItsBox(new Pose.Root(0, 135, 0, 0, 0, 0, 1), null), "turned on the spot");
        assertFalse(leavesItsBox(new Pose.Root(0, 0, 0, 0, 0, 0, 0.5), null), "smaller");
    }

    @Test
    void aGrowingBodyLeavesItsBoxFromTheStart() {
        Pose giant = new Pose(new Pose.Root(0, 0, 0, 0, 0, 0, 8), Map.of(), null, false);
        assertFalse(PoseBlend.blend(null, giant, 0).leavesItsBox());
        assertTrue(PoseBlend.blend(null, giant, 0.05).leavesItsBox());
        assertTrue(PoseBlend.blend(giant, null, 0.95).leavesItsBox());
    }
}
