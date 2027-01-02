package com.wendify.rewatch.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.wendify.rewatch.format.PacketRecord;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvenShipsTest {
    private static PacketRecord named(int time, String name, int... numbers) {
        ByteBuffer data = ByteBuffer.allocate(2 + name.length() + 4 * numbers.length + 1);
        data.put((byte) 0x19).put((byte) name.length()).put(name.getBytes(StandardCharsets.US_ASCII));
        for (int number : numbers) {
            data.putInt(number);
        }
        return new PacketRecord(time, PacketRecord.PHASE_PLAY, data.array());
    }

    private static PacketRecord ship(int time, int tick) {
        return named(time, "sable:snapshot_info_packet", 50, tick);
    }

    private static PacketRecord other(int time) {
        return new PacketRecord(time, PacketRecord.PHASE_PLAY, new byte[] {1, 2, 3});
    }

    private static List<PacketRecord> read(List<PacketRecord> records) throws IOException {
        Iterator<PacketRecord> from = records.iterator();
        EvenShips ships = new EvenShips(new EvenShips.Source() {
            @Override
            public PacketRecord next() {
                return from.hasNext() ? from.next() : null;
            }

            @Override
            public void close() {
            }
        }, true);
        List<PacketRecord> out = new ArrayList<>();
        for (PacketRecord r; (r = ships.next()) != null; ) {
            out.add(r);
        }
        assertEquals(records.size(), out.size());
        for (int i = 1; i < out.size(); i++) {
            assertTrue(out.get(i).timeMs() >= out.get(i - 1).timeMs());
        }
        return out;
    }

    private static int tick(PacketRecord r) {
        return ByteBuffer.wrap(r.data()).getInt(2 + "sable:snapshot_info_packet".length() + 4);
    }

    @Test
    void aHangWhileRecordingIsSpreadOut() throws IOException {
        List<PacketRecord> in = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            int time = i * 50;
            in.add(ship(time > 5000 && time < 5500 ? 5500 : time, i));
        }
        for (PacketRecord r : read(in)) {
            assertEquals(tick(r) * 50, r.timeMs());
        }
    }

    @Test
    void runsEvenlyInTheReplayAfterAHang() throws IOException {
        List<PacketRecord> in = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            int time = i * 50 + i * 7919 % 40;
            in.add(ship(time > 5000 && time < 5500 ? 5500 : time, i));
        }
        List<PacketRecord> out = read(in);
        ShipClock clock = new ShipClock();
        double before = Double.NaN;
        int at = 0;
        for (double ms = 33; ms < 9000; ms += 100 / 3.0) {
            while (out.get(at).timeMs() <= ms) {
                clock.note(out.get(at).timeMs(), tick(out.get(at++)));
            }
            double now = clock.pointer(ms);
            if (ms > 2000) {
                assertEquals(2 / 3.0, now - before, 0.1, "at " + ms);
            }
            before = now;
        }
    }

    @Test
    void othersKeepTimeAndOrder() throws IOException {
        List<PacketRecord> in = List.of(other(0), ship(50, 1), other(60), other(70), ship(600, 2), ship(600, 3), ship(600, 4), other(600), ship(650, 5));
        List<PacketRecord> out = read(in);
        assertEquals(in.stream().filter(r -> r.data().length == 3).toList(), out.stream().filter(r -> r.data().length == 3).toList());
        assertEquals(List.of(50, 500, 550, 600, 650), out.stream().filter(r -> r.data().length > 3).map(PacketRecord::timeMs).toList());
    }

    @Test
    void notBeforeTheShipIsThere() throws IOException {
        PacketRecord start = named(580, "sable:start_tracking_sub_level", 9);
        List<PacketRecord> out = read(List.of(ship(50, 1), start, ship(600, 2), ship(600, 3), ship(600, 4)));
        assertEquals(1, out.indexOf(start));
        assertEquals(580, out.get(2).timeMs());
    }

    @Test
    void aSlowServerStaysSlowAndAFastOneFast() throws IOException {
        for (int each : new int[] {100, 20}) {
            List<PacketRecord> in = new ArrayList<>();
            for (int i = 1; i <= 300; i++) {
                in.add(ship(i * each, i));
            }
            List<PacketRecord> out = read(in);
            for (int i = 0; i < out.size(); i++) {
                assertEquals(in.get(i).timeMs(), out.get(i).timeMs(), 1);
            }
        }
    }

    @Test
    void anotherWorldCountsByItself() throws IOException {
        List<PacketRecord> out = read(List.of(ship(50, 100), ship(100, 101), ship(150, 3), ship(200, 4)));
        assertEquals(List.of(50, 100, 150, 200), out.stream().map(PacketRecord::timeMs).toList());
    }
}
