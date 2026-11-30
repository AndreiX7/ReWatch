package com.wendify.rewatch.format;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes a recording while it happens, on its own thread, so the game never waits for the disk.
 * <p>
 * While recording, everything lives in a {@code <name>.rwr.tmp} folder: {@code packets.z} (deflate, flushed about once a
 * second so a crash loses at most a second) and {@code meta.json} (rewritten every few seconds). {@link #finish} packs
 * the folder into the single {@code <name>.rwr} file. A folder left behind by a crash is recovered by
 * {@link RecordingFiles#recover}.
 */
public final class RecordingWriter {
    private static final Logger LOGGER = LoggerFactory.getLogger("ReWatch/Writer");
    private static final Object FINISH = new Object();
    private static final long FLUSH_EVERY_MS = 1000;
    private static final long META_EVERY_MS = 5000;

    private final Path tmpDir;
    private final Path target;
    private final RecordingMeta meta;
    private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final Thread thread;
    private final AtomicLong bytesWritten = new AtomicLong();
    private volatile boolean failed;
    private volatile int lastTime;
    @Nullable
    private volatile byte[] thumbnail;
    @Nullable
    private volatile Consumer<Path> onFinished;

    public RecordingWriter(Path recordingsDir, RecordingMeta meta) throws IOException {
        Files.createDirectories(recordingsDir);
        this.meta = meta;
        String base = RecordingFiles.uniqueName(recordingsDir, meta.name);
        meta.name = base;
        this.target = recordingsDir.resolve(base + RecordingFiles.EXTENSION);
        this.tmpDir = recordingsDir.resolve(base + RecordingFiles.EXTENSION + RecordingFiles.TMP_SUFFIX);
        Files.createDirectories(tmpDir);
        Files.writeString(tmpDir.resolve(RecordingFiles.META), meta.toJson(), StandardCharsets.UTF_8);
        this.thread = new Thread(this::run, "ReWatch recording writer");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    public RecordingMeta meta() {
        return meta;
    }

    public String name() {
        return meta.name;
    }

    public long bytesWritten() {
        return bytesWritten.get();
    }

    public boolean failed() {
        return failed;
    }

    public int lastTimeMs() {
        return lastTime;
    }

    /** Queues a packet; callable from any thread. */
    public void write(PacketRecord record) {
        if (!failed) {
            lastTime = Math.max(lastTime, record.timeMs());
            queue.add(record);
        }
    }

    /** Ends the recording: writes everything queued, then packs the file. Returns at once; the work is in the background. */
    public void finish(long durationMs, @Nullable byte[] thumbnailPng, @Nullable Consumer<Path> whenDone) {
        meta.durationMs = durationMs;
        this.thumbnail = thumbnailPng;
        this.onFinished = whenDone;
        queue.add(FINISH);
    }

    private void run() {
        long lastFlush = System.currentTimeMillis();
        long lastMeta = lastFlush;
        Path packets = tmpDir.resolve(RecordingFiles.PACKETS);
        try (CountingStream counting = new CountingStream(Files.newOutputStream(packets));
             PacketStream.Writer out = new PacketStream.Writer(new BufferedOutputStream(
                     new DeflaterOutputStream(counting, new Deflater(5), 1 << 16, true), 1 << 16))) {
            while (true) {
                Object item = queue.poll(250, TimeUnit.MILLISECONDS);
                if (item == FINISH) {
                    break;
                }
                if (item instanceof PacketRecord record) {
                    out.write(record);
                    meta.packetCount++;
                }
                long now = System.currentTimeMillis();
                if (now - lastFlush >= FLUSH_EVERY_MS) {
                    out.flush();
                    lastFlush = now;
                }
                if (now - lastMeta >= META_EVERY_MS) {
                    meta.durationMs = lastTime;
                    Files.writeString(tmpDir.resolve(RecordingFiles.META), meta.toJson(), StandardCharsets.UTF_8);
                    lastMeta = now;
                }
            }
        } catch (Exception e) {
            failed = true;
            LOGGER.error("Writing recording {} failed", meta.name, e);
        }
        try {
            Files.writeString(tmpDir.resolve(RecordingFiles.META), meta.toJson(), StandardCharsets.UTF_8);
            byte[] thumb = thumbnail;
            if (thumb != null) {
                Files.write(tmpDir.resolve(RecordingFiles.THUMBNAIL), thumb);
            }
            RecordingFiles.pack(tmpDir, target);
            LOGGER.info("Saved recording {} ({} packets, {} ms)", target.getFileName(), meta.packetCount, meta.durationMs);
            Consumer<Path> done = onFinished;
            if (done != null) {
                done.accept(target);
            }
        } catch (IOException e) {
            LOGGER.error("Packing recording {} failed; the folder {} is kept for recovery", meta.name, tmpDir, e);
        }
    }

    private final class CountingStream extends OutputStream {
        private final OutputStream inner;

        CountingStream(OutputStream inner) {
            this.inner = inner;
        }

        @Override
        public void write(int b) throws IOException {
            inner.write(b);
            bytesWritten.incrementAndGet();
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            inner.write(b, off, len);
            bytesWritten.addAndGet(len);
        }

        @Override
        public void flush() throws IOException {
            inner.flush();
        }

        @Override
        public void close() throws IOException {
            inner.close();
        }
    }

    static void moveReplacing(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
