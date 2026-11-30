package com.wendify.rewatch.format;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jetbrains.annotations.Nullable;

/** Opens a {@code .rwr} file: its metadata, thumbnail and (any number of times) its packet stream from the start. */
public final class RecordingReader implements Closeable {
    private final Path path;
    private final ZipFile zip;
    private final RecordingMeta meta;

    public RecordingReader(Path path) throws IOException {
        this.path = path;
        this.zip = new ZipFile(path.toFile());
        ZipEntry metaEntry = zip.getEntry(RecordingFiles.META);
        if (metaEntry == null) {
            zip.close();
            throw new IOException("Not a ReWatch recording (no meta.json)");
        }
        try (InputStream in = zip.getInputStream(metaEntry)) {
            this.meta = RecordingMeta.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    public Path path() {
        return path;
    }

    public RecordingMeta meta() {
        return meta;
    }

    @Nullable
    public byte[] thumbnail() throws IOException {
        ZipEntry e = zip.getEntry(RecordingFiles.THUMBNAIL);
        if (e == null) {
            return null;
        }
        try (InputStream in = zip.getInputStream(e)) {
            return in.readAllBytes();
        }
    }

    /** A fresh reader positioned at the first packet. Close it when done. */
    public PacketStream.Reader openPackets() throws IOException {
        ZipEntry e = zip.getEntry(RecordingFiles.PACKETS);
        if (e == null) {
            throw new IOException("Recording has no packets");
        }
        return new PacketStream.Reader(new BufferedInputStream(new InflaterInputStream(zip.getInputStream(e), new java.util.zip.Inflater(), 1 << 16), 1 << 16));
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }
}
