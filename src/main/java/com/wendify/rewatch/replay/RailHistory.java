package com.wendify.rewatch.replay;

import com.wendify.rewatch.format.PacketRecord;
import java.util.ArrayList;
import java.util.List;

/**
 * The recorded messages about Create's rails and trains, in order, so a jump back can tell Create all of them again up
 * to the moment it goes to (see {@link com.wendify.rewatch.compat.CreateRails}).
 */
final class RailHistory {
    private record Entry(long number, PacketRecord record) {
    }

    private final List<Entry> entries = new ArrayList<>();

    /** @param number how many records had been read with this one; parts that are played again are not noted twice */
    void note(long number, PacketRecord record) {
        if (entries.isEmpty() || number > entries.getLast().number()) {
            entries.add(new Entry(number, record));
        }
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    /** The messages among the first {@code recordsRead} records. */
    List<PacketRecord> upTo(long recordsRead) {
        return entries.stream().filter(e -> e.number() <= recordsRead).map(Entry::record).toList();
    }
}
