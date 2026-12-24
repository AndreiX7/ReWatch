package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import java.util.List;
import org.junit.jupiter.api.Test;

class SnapshotStoreTest {
    /** Each snapshot keeps the body directions of its own moment, also after the store has thinned itself out. */
    @Test
    void bodyDirectionsStayWithTheirMoment() {
        SnapshotStore store = new SnapshotStore();
        for (int i = 0; i < 40; i++) {
            Int2FloatMap yaws = Int2FloatMaps.singleton(7, i);
            store.add(SnapshotStore.encode(null, List.of(), yaws, i * 1000, i, i == 0));
        }
        for (int t = 0; t < 40_000; t += 700) {
            SnapshotStore.Snapshot s = store.latestAtOrBefore(t);
            assertEquals(s.timeMs() / 1000, s.bodyYaws().get(7));
        }
        assertEquals(39, store.latestAtOrBefore(39_000).bodyYaws().get(7));
        assertEquals(0, store.latestAtOrBefore(0).bodyYaws().get(7));
    }
}
