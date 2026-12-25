package com.wendify.rewatch.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class CreateWheelsTest {
    private static Vec3 at(double z) {
        return new Vec3(5, 70, z);
    }

    @Test
    void aWheelKeepsItsPlaceOnAShorterPieceOfTrack() {
        assertEquals(12, CreateWheels.positionOn(at(100), at(0), 40, at(72), at(0), false), 1e-9);
    }

    @Test
    void trackThatEndsBeforeTheWheelOrRunsAnotherWayIsNotTaken() {
        assertEquals(-1, CreateWheels.positionOn(at(100), at(0), 40, at(50), at(0), false));
        assertEquals(-1, CreateWheels.positionOn(at(100), at(0), 40, at(0), at(72), false));
        assertEquals(-1, CreateWheels.positionOn(at(100), at(0), 40, new Vec3(9, 70, 72), new Vec3(9, 70, 0), false));
    }

    @Test
    void aCurveIsOnlyReplacedByTheSameCurve() {
        assertEquals(7, CreateWheels.positionOn(at(20), at(0), 7, at(20), at(0), true));
        assertEquals(-1, CreateWheels.positionOn(at(20), at(0), 7, at(18), at(0), true));
    }
}
