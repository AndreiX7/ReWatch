package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wendify.rewatch.format.PacketRecord;
import java.util.List;
import org.junit.jupiter.api.Test;

class RailHistoryTest {
    private static PacketRecord at(int ms) {
        return new PacketRecord(ms, PacketRecord.PHASE_PLAY, new byte[0]);
    }

    @Test
    void givesEverythingUpToTheMoment() {
        RailHistory history = new RailHistory();
        assertTrue(history.isEmpty());
        PacketRecord a = at(0), b = at(50), c = at(50);
        history.note(3, a);
        history.note(10, b);
        history.note(11, c);
        assertEquals(List.of(), history.upTo(2));
        assertEquals(List.of(a), history.upTo(9));
        assertEquals(List.of(a, b), history.upTo(10));
        assertEquals(List.of(a, b, c), history.upTo(500));
    }

    /** After a jump back the same part of the recording is read again. */
    @Test
    void partsPlayedAgainCountOnce() {
        RailHistory history = new RailHistory();
        PacketRecord a = at(0), b = at(50), c = at(90);
        history.note(3, a);
        history.note(10, b);
        history.note(3, at(0));
        history.note(10, at(50));
        history.note(12, c);
        assertEquals(3, history.upTo(12).size());
        assertEquals(c, history.upTo(12).getLast());
    }
}
