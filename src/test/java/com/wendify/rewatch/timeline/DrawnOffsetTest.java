package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Where a posed body is drawn, which is where its light is measured. */
class DrawnOffsetTest {
    private static PoseBlend.Frame frame(Pose.Root root, Pose.Pin from, Pose.Pin to, double u) {
        return new PoseBlend.Frame(root, Map.of(), from, to, u, false);
    }

    private static Pose.Root moved(double x, double y, double z) {
        Pose.Root i = Pose.Root.IDENTITY;
        return new Pose.Root(i.pitch(), i.yaw(), i.roll(), x, y, z, i.scale());
    }

    @Test
    void unmovedBodyStaysAtItsPlace() {
        assertArrayEquals(new double[] {0, 0, 0},
                PoseBlend.drawnOffset(frame(Pose.Root.IDENTITY, null, null, 0), 5, 6, 7, 33), 1e-9);
    }

    @Test
    void pinMovesIt() {
        Pose.Pin pin = new Pose.Pin(11, 64, -6, 90);
        assertArrayEquals(new double[] {1, 0, -6},
                PoseBlend.drawnOffset(frame(Pose.Root.IDENTITY, pin, pin, 1), 10, 64, 0, 0), 1e-9);
        // Half way from its own place to the pin.
        assertArrayEquals(new double[] {0.5, 0, -3},
                PoseBlend.drawnOffset(frame(Pose.Root.IDENTITY, null, pin, 0.5), 10, 64, 0, 0), 1e-9);
    }

    @Test
    void rootShiftFollowsTheBodysHeading() {
        // Forward is where the body looks: +Z at yaw 0, -X at yaw 90.
        assertArrayEquals(new double[] {0, 0.5, 2}, PoseBlend.drawnOffset(frame(moved(0, 0.5, 2), null, null, 0), 0, 0, 0, 0), 1e-9);
        assertArrayEquals(new double[] {-2, 0, 0}, PoseBlend.drawnOffset(frame(moved(0, 0, 2), null, null, 0), 0, 0, 0, 90), 1e-9);
        // With a pin, the pin's heading counts.
        Pose.Pin pin = new Pose.Pin(10, 0, 0, 90);
        assertArrayEquals(new double[] {8, 0, 0}, PoseBlend.drawnOffset(frame(moved(0, 0, 2), pin, pin, 1), 0, 0, 0, 0), 1e-9);
    }
}
