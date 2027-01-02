package com.wendify.rewatch.replay;

import com.wendify.rewatch.format.PacketRecord;
import com.wendify.rewatch.format.PacketStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.PriorityQueue;
import org.jetbrains.annotations.Nullable;

/**
 * Reads a recording with the movement of flying ships (Sable) put back to when it happened. If the game hung for half a
 * second while recording, half a second of movement is written down for the moment it went on: a ship would stand still
 * and then jump. But each message tells its tick, and no tick is later than the ones after it allow. Everything else
 * keeps its time and order.
 */
final class EvenShips implements Closeable {
    /** How far ahead is looked, and how much earlier a movement can be put, in ms. */
    static final int AHEAD = 3000;
    private static final double TICK_MS = 50;
    private static final byte[] MOVEMENT = "sable:snapshot_packet".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] TIME = "sable:snapshot_info_packet".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANY = "sable:".getBytes(StandardCharsets.US_ASCII);

    interface Source extends Closeable {
        @Nullable
        PacketRecord next() throws IOException;
    }

    /** @param tick the tick a movement is of, or -1 for another message */
    private record Read(PacketRecord record, int tick) {
    }

    private record Ready(PacketRecord record, double time, long number) {
    }

    private final Source in;
    private final boolean even;
    private final ArrayDeque<Read> ahead = new ArrayDeque<>();
    /** The movements of the last moments, as they arrived. */
    private final ArrayDeque<Read> before = new ArrayDeque<>();
    private final PriorityQueue<Ready> ready = new PriorityQueue<>(Comparator.comparingDouble(Ready::time).thenComparingLong(Ready::number));
    private boolean ended;
    private long number;
    /** The time of the latest message of the others, and the one before which no movement can go. */
    private double newest, floor;

    EvenShips(PacketStream.Reader in, boolean even) {
        this(new Source() {
            @Override
            public PacketRecord next() throws IOException {
                return in.next();
            }

            @Override
            public void close() throws IOException {
                in.close();
            }
        }, even);
    }

    /** @param even false to give back everything as it is, when there are no ships to care about */
    EvenShips(Source in, boolean even) {
        this.in = in;
        this.even = even;
    }

    /** The next message, or null at the end. */
    @Nullable
    PacketRecord next() throws IOException {
        if (!even) {
            return in.next();
        }
        while (true) {
            while (!ended && (ahead.isEmpty() || ahead.getLast().record.timeMs() <= ahead.getFirst().record.timeMs() + AHEAD)) {
                PacketRecord record = in.next();
                if (record == null) {
                    ended = true;
                } else {
                    ahead.add(new Read(record, tickOf(record)));
                }
            }
            // A movement still to come can go before this one, but not by more than that.
            if (!ready.isEmpty() && (ahead.isEmpty() || ready.peek().time < ahead.getFirst().record.timeMs() - AHEAD)) {
                return ready.poll().record;
            }
            if (ahead.isEmpty()) {
                return null;
            }
            place(ahead.removeFirst());
        }
    }

    private void place(Read read) {
        PacketRecord record = read.record;
        if (read.tick < 0) {
            newest = Math.max(newest, record.timeMs());
            if (record.timeMs() == 0 || record.phase() != PacketRecord.PHASE_PLAY || startsWith(record.data(), ANY, false)) {
                // A ship has to be there before it moves.
                floor = newest;
            }
            ready.add(new Ready(record, newest, number++));
            return;
        }
        if (!before.isEmpty() && read.tick < before.getLast().tick) {
            // Another world, which counts by itself.
            before.clear();
            floor = Math.max(newest, floor);
        }
        double time = Math.max(floor, happened(read));
        floor = time;
        before.add(read);
        while (before.getFirst().record.timeMs() < record.timeMs() - AHEAD) {
            before.removeFirst();
        }
        ready.add(new Ready(new PacketRecord((int) Math.round(time), record.phase(), record.data()), time, number++));
    }

    /** When a movement happened at the latest, going by those that came after it. */
    private double happened(Read read) {
        Read first = before.isEmpty() ? read : before.getFirst(), last = read;
        for (Read later : ahead) {
            if (later.tick >= 0) {
                if (later.tick < last.tick) {
                    break;
                }
                last = later;
            }
        }
        // A server can be set to run faster than usual.
        double span = last.record.timeMs() - first.record.timeMs(), each = span / Math.max(1, last.tick - first.tick);
        double tickMs = span < 1000 || each > 0.8 * TICK_MS ? TICK_MS : each;
        double time = read.record.timeMs();
        int tick = read.tick;
        for (Read later : ahead) {
            if (later.tick >= 0) {
                if (later.tick < tick) {
                    break;
                }
                tick = later.tick;
                time = Math.min(time, later.record.timeMs() - tickMs * (tick - read.tick));
            }
        }
        return Math.max(time, read.record.timeMs() - AHEAD);
    }

    private static int tickOf(PacketRecord record) {
        byte[] data = record.data();
        if (record.phase() != PacketRecord.PHASE_PLAY || record.timeMs() == 0) {
            return -1;
        }
        int at = startsWith(data, MOVEMENT, true) ? 2 + MOVEMENT.length : startsWith(data, TIME, true) ? 2 + TIME.length + Integer.BYTES : -1;
        return at < 0 || at + Integer.BYTES > data.length ? -1 : Math.max(-1, ByteBuffer.wrap(data).getInt(at));
    }

    /** Whether it is a mod's message with that name: one byte tells the kind of message, one how long the name is. */
    private static boolean startsWith(byte[] data, byte[] name, boolean whole) {
        return data.length >= 2 + name.length && (!whole || data[1] == name.length)
                && Arrays.equals(data, 2, 2 + name.length, name, 0, name.length);
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
