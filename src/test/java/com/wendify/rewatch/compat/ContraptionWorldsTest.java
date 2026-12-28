package com.wendify.rewatch.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ContraptionWorldsTest {
    static class World {
    }

    static class Inner extends World {
        protected final World level;

        Inner(World level) {
            this.level = level;
        }
    }

    static class Deeper extends Inner {
        Deeper(World level) {
            super(level);
        }
    }

    @Test
    void onlyWorldsInsideTheOneThatIsLeft() {
        World left = new World();
        World stays = new World();
        Inner train = new Inner(left);
        Deeper onTrain = new Deeper(train);
        Inner other = new Inner(stays);
        assertEquals(List.of(train, onTrain), ContraptionWorlds.within(List.of(left, stays, train, other, onTrain), left));
    }
}
