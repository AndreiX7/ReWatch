package com.wendify.rewatch.format;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordingFormatTest {
    @TempDir
    Path dir;

    private static List<PacketRecord> sample(int count) {
        Random random = new Random(42);
        List<PacketRecord> out = new ArrayList<>();
        int t = 0;
        for (int i = 0; i < count; i++) {
            t += random.nextInt(60);
            byte[] data = new byte[random.nextInt(i % 50 == 0 ? 70000 : 300)];
            random.nextBytes(data);
            out.add(new PacketRecord(t, i < 10 ? PacketRecord.PHASE_CONFIGURATION : PacketRecord.PHASE_PLAY, data));
        }
        return out;
    }

    @Test
    void streamRoundTrip() throws Exception {
        List<PacketRecord> records = sample(500);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PacketStream.Writer w = new PacketStream.Writer(bytes)) {
            for (PacketRecord r : records) {
                w.write(r);
            }
        }
        try (PacketStream.Reader r = new PacketStream.Reader(new ByteArrayInputStream(bytes.toByteArray()))) {
            for (PacketRecord expected : records) {
                PacketRecord actual = r.next();
                assertNotNull(actual);
                assertEquals(expected.timeMs(), actual.timeMs());
                assertEquals(expected.phase(), actual.phase());
                assertArrayEquals(expected.data(), actual.data());
            }
            assertNull(r.next());
        }
    }

    @Test
    void truncatedDeflateStreamEndsEarlyWithoutError() throws Exception {
        List<PacketRecord> records = sample(300);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        OutputStream deflate = new DeflaterOutputStream(bytes, new Deflater(5), 1 << 16, true);
        PacketStream.Writer w = new PacketStream.Writer(deflate);
        for (int i = 0; i < records.size(); i++) {
            w.write(records.get(i));
            if (i == 150) {
                w.flush();
            }
        }
        // No close: the stream ends where a crash would leave it, after the last flush.
        byte[] cut = java.util.Arrays.copyOf(bytes.toByteArray(), bytes.size());
        int read = 0;
        try (PacketStream.Reader r = new PacketStream.Reader(new InflaterInputStream(new ByteArrayInputStream(cut)))) {
            while (r.next() != null) {
                read++;
            }
        }
        assertTrue(read >= 151, "kept the flushed packets, got " + read);
    }

    @Test
    void writerPacksRecordingAndReaderOpensIt() throws Exception {
        RecordingMeta meta = new RecordingMeta();
        meta.name = "My: test/world?";
        meta.world = "Test";
        RecordingWriter writer = new RecordingWriter(dir, meta);
        List<PacketRecord> records = sample(200);
        records.forEach(writer::write);
        CountDownLatch done = new CountDownLatch(1);
        Path[] result = new Path[1];
        writer.finish(records.getLast().timeMs(), new byte[] {1, 2, 3}, p -> {
            result[0] = p;
            done.countDown();
        });
        assertTrue(done.await(20, TimeUnit.SECONDS));
        assertTrue(Files.exists(result[0]));
        assertEquals("My_ test_world_" + RecordingFiles.EXTENSION, result[0].getFileName().toString());
        try (RecordingReader reader = new RecordingReader(result[0])) {
            assertEquals(200, reader.meta().packetCount);
            assertArrayEquals(new byte[] {1, 2, 3}, reader.thumbnail());
            int n = 0;
            try (PacketStream.Reader packets = reader.openPackets()) {
                while (packets.next() != null) {
                    n++;
                }
            }
            assertEquals(200, n);
        }
        assertEquals(1, RecordingFiles.list(dir).size());
        assertTrue(RecordingFiles.findUnfinished(dir).isEmpty());
    }

    @Test
    void uniqueNamesNeverCollide() throws Exception {
        Files.createFile(dir.resolve("a.rwr"));
        Files.createDirectory(dir.resolve("a (2).rwr.tmp"));
        assertEquals("a (3)", RecordingFiles.uniqueName(dir, "a"));
    }

    @Test
    void recoversCrashLeftFolder() throws Exception {
        Path tmp = dir.resolve("crashed.rwr.tmp");
        Files.createDirectories(tmp);
        Files.writeString(tmp.resolve(RecordingFiles.META), new RecordingMeta().toJson());
        try (OutputStream file = Files.newOutputStream(tmp.resolve(RecordingFiles.PACKETS))) {
            DeflaterOutputStream deflate = new DeflaterOutputStream(file, new Deflater(5), 1 << 16, true);
            PacketStream.Writer w = new PacketStream.Writer(deflate);
            for (PacketRecord r : sample(40)) {
                w.write(r);
            }
            w.flush();
        }
        Path recovered = RecordingFiles.recover(tmp);
        assertNotNull(recovered);
        try (RecordingReader reader = new RecordingReader(recovered)) {
            assertEquals(40, reader.meta().packetCount);
        }
    }
}
