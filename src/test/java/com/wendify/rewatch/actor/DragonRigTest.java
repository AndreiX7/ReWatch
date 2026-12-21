package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wendify.rewatch.timeline.Pose;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DragonRigTest {
    @Test
    void bonesAreCompleteAndUnique() {
        List<String> b = DragonRig.bones();
        assertEquals(1 + 5 + 2 + 12 + 4 + 12, b.size());
        assertEquals(b.size(), new HashSet<>(b).size());
        assertTrue(b.contains("neck_5"));
        assertTrue(b.contains("tail_12"));
        assertTrue(b.contains("right_hind_foot"));
        assertTrue(b.contains("left_wing_tip"));
        assertFalse(b.contains("neck_6"));
    }

    @Test
    void posesAnyIgnoresOtherRigsBones() {
        assertFalse(DragonRig.posesAny(Map.of("left_arm", Pose.Bone.of(1, 0, 0))));
        assertTrue(DragonRig.posesAny(Map.of("left_arm", Pose.Bone.of(1, 0, 0), "jaw", Pose.Bone.of(20, 0, 0))));
    }

    @Test
    void unkeyedBoneKeepsTheGameAngles() {
        assertArrayEquals(new float[] {0.3F, -0.25F, 1.1F}, DragonRig.pose(null, 0.3F, -0.25F, 1.1F));
    }

    @Test
    void overrideAndAdditive() {
        float[] o = DragonRig.pose(Pose.Bone.of(90, 0, 0), 0.3F, 0.2F, 0.1F);
        assertEquals(Math.PI / 2, o[0], 1e-6);
        assertEquals(0, o[1], 1e-6);
        float[] half = DragonRig.pose(new Pose.Bone(0, 0, 0, Pose.Mode.OVERRIDE, 0.5), 0.4F, 0, 0);
        assertEquals(0.2, half[0], 1e-6);
        float[] add = DragonRig.pose(new Pose.Bone(0, 0, 90, Pose.Mode.ADDITIVE, 1), 0.3F, 0.2F, 0.1F);
        assertEquals(0.3, add[0], 1e-6);
        assertEquals(0.1 + Math.PI / 2, add[2], 1e-6);
    }

    @Test
    void spreadChainEndsAtTheTotal() {
        Map<String, Pose.Bone> m = DragonRig.spreadChain("neck", 5, new Pose.Bone(0, 50, -10, Pose.Mode.ADDITIVE, 0.8));
        assertEquals(5, m.size());
        assertEquals(10, m.get("neck_1").y(), 1e-9);
        assertEquals(30, m.get("neck_3").y(), 1e-9);
        assertEquals(50, m.get("neck_5").y(), 1e-9);
        assertEquals(-10, m.get("neck_5").z(), 1e-9);
        assertEquals(Pose.Mode.ADDITIVE, m.get("neck_2").mode());
        assertEquals(0.8, m.get("neck_2").weight(), 1e-9);

        Map<String, Pose.Bone> curl = DragonRig.spreadChain("tail", 12, Pose.Bone.of(120, 0, 0), 2);
        assertEquals(120, curl.get("tail_12").x(), 1e-9);
        assertEquals(30, curl.get("tail_6").x(), 1e-9);
        assertTrue(DragonRig.bones().containsAll(curl.keySet()));
    }
}
