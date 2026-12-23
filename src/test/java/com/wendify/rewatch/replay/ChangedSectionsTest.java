package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.Test;

class ChangedSectionsTest {
    @Test
    void aBlockInTheMiddleTouchesOnlyItsOwnSection() {
        ChangedSections c = new ChangedSections();
        c.add(new BlockPos(-22280, 152, -6168));
        assertEquals(1, c.all().size());
        assertTrue(c.all().contains(SectionPos.asLong(new BlockPos(-22280, 152, -6168))));
    }

    @Test
    void aBlockOnTheEdgeTouchesTheSectionNextToIt() {
        ChangedSections c = new ChangedSections();
        c.add(new BlockPos(-22280, 152, -6160)); // the first block south of a section border
        assertEquals(2, c.all().size());
        assertTrue(c.all().contains(SectionPos.asLong(new BlockPos(-22280, 152, -6161))));
    }

    @Test
    void aCornerBlockTouchesEightAndRepeatsCountOnce() {
        ChangedSections c = new ChangedSections();
        c.add(new BlockPos(0, 64, 0));
        c.add(new BlockPos(0, 64, 0));
        assertEquals(8, c.all().size());
        c.clear();
        assertTrue(c.all().isEmpty());
    }
}
