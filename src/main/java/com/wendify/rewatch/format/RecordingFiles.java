package com.wendify.rewatch.format;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Names, listing, packing, renaming and crash recovery of recording files. */
public final class RecordingFiles {
    private static final Logger LOGGER = LoggerFactory.getLogger("ReWatch/Files");
    public static final String EXTENSION = ".rwr";
    public static final String TMP_SUFFIX = ".tmp";
    public static final String META = "meta.json";
    public static final String PACKETS = "packets.z";
    public static final String THUMBNAIL = "thumb.png";
    public static final String TIMELINE_SUFFIX = ".timeline.json";
    /** The recording's render queue (see render/RenderQueue), beside its timeline file. */
    public static final String QUEUE_SUFFIX = ".queue.json";
    /** Folder with the recording's voice lines and skin files, beside its timeline file. */
    public static final String ASSETS_SUFFIX = ".assets";
    /** The timeline as ReWatch 0.1 left it, kept when 0.2 first adds characters or voices to it. */
    public static final String TIMELINE_BACKUP_SUFFIX = TIMELINE_SUFFIX + ".bak";
    /** Everything that belongs to a recording and carries its name. */
    private static final List<String> COMPANIONS = List.of(TIMELINE_SUFFIX, TIMELINE_BACKUP_SUFFIX, QUEUE_SUFFIX, ASSETS_SUFFIX);

    private RecordingFiles() {
    }

    /** A recording on disk with its metadata, for the browser. */
    public record Entry(Path path, RecordingMeta meta, long sizeBytes, long modified) {
        public String baseName() {
            return RecordingFiles.baseName(path);
        }
    }

    public static String baseName(Path rwr) {
        String file = rwr.getFileName().toString();
        return file.endsWith(EXTENSION) ? file.substring(0, file.length() - EXTENSION.length()) : file;
    }

    /** Characters that Windows (and others) refuse in file names are replaced. */
    public static String sanitize(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty()) {
            s = "recording";
        }
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    /**
     * A free base name in the folder, adding " (2)", " (3)" ... when needed. Files left behind by another recording
     * take their name too, so a recording never picks up a timeline or voices that are not its own.
     */
    public static String uniqueName(Path dir, String wanted) {
        String base = sanitize(wanted);
        String name = base;
        for (int i = 2; exists(dir, name); i++) {
            name = base + " (" + i + ")";
        }
        return name;
    }

    private static boolean exists(Path dir, String base) {
        return Files.exists(dir.resolve(base + EXTENSION)) || Files.exists(dir.resolve(base + EXTENSION + TMP_SUFFIX))
                || COMPANIONS.stream().anyMatch(suffix -> Files.exists(dir.resolve(base + suffix)));
    }

    public static Path timelineFile(Path rwr) {
        return rwr.resolveSibling(baseName(rwr) + TIMELINE_SUFFIX);
    }

    public static Path queueFile(Path rwr) {
        return rwr.resolveSibling(baseName(rwr) + QUEUE_SUFFIX);
    }

    /** Zips a recording folder into its final file and deletes the folder. */
    static void pack(Path tmpDir, Path target) throws IOException {
        Path part = target.resolveSibling(target.getFileName() + ".part");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(part))) {
            zip.setComment("ReWatch recording");
            addDeflated(zip, META, Files.readAllBytes(tmpDir.resolve(META)));
            Path packets = tmpDir.resolve(PACKETS);
            if (Files.exists(packets)) {
                addStored(zip, PACKETS, packets);
            }
            Path thumb = tmpDir.resolve(THUMBNAIL);
            if (Files.exists(thumb)) {
                addStored(zip, THUMBNAIL, thumb);
            }
        }
        RecordingWriter.moveReplacing(part, target);
        deleteFolder(tmpDir);
    }

    private static void addDeflated(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    /** Already compressed data goes in uncompressed (STORED), which needs its size and CRC up front. */
    private static void addStored(ZipOutputStream zip, String name, Path file) throws IOException {
        CRC32 crc = new CRC32();
        long size = 0;
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                crc.update(buffer, 0, n);
                size += n;
            }
        }
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(size);
        entry.setCompressedSize(size);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        try (InputStream in = Files.newInputStream(file)) {
            in.transferTo(zip);
        }
        zip.closeEntry();
    }

    public static List<Entry> list(Path dir) {
        List<Entry> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*" + EXTENSION)) {
            for (Path p : files) {
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                try (RecordingReader reader = new RecordingReader(p)) {
                    out.add(new Entry(p, reader.meta(), Files.size(p), Files.getLastModifiedTime(p).toMillis()));
                } catch (Exception e) {
                    LOGGER.warn("Skipping unreadable recording {}: {}", p.getFileName(), e.toString());
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Could not list recordings in {}", dir, e);
        }
        out.sort(Comparator.comparingLong((Entry e) -> e.meta().startedAt).reversed());
        return out;
    }

    /** Folders left by a crash mid-recording. */
    public static List<Path> findUnfinished(Path dir) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*" + EXTENSION + TMP_SUFFIX)) {
            for (Path p : files) {
                if (Files.isDirectory(p) && Files.exists(p.resolve(PACKETS))) {
                    out.add(p);
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Could not look for unfinished recordings in {}", dir, e);
        }
        return out;
    }

    /**
     * Turns a crash-left folder into a normal recording: reads as many packets as survived to find the real length,
     * then packs it. Returns the new file, or null if nothing could be saved.
     */
    @Nullable
    public static Path recover(Path tmpDir) {
        try {
            Path metaFile = tmpDir.resolve(META);
            RecordingMeta meta = Files.exists(metaFile)
                    ? RecordingMeta.fromJson(Files.readString(metaFile, StandardCharsets.UTF_8))
                    : new RecordingMeta();
            long count = 0;
            int last = 0;
            try (PacketStream.Reader reader = new PacketStream.Reader(new BufferedInputStream(
                    new InflaterInputStream(Files.newInputStream(tmpDir.resolve(PACKETS))), 1 << 16))) {
                PacketRecord r;
                while ((r = reader.next()) != null) {
                    count++;
                    last = Math.max(last, r.timeMs());
                }
            } catch (IOException e) {
                LOGGER.warn("Recovered recording {} ends early: {}", tmpDir.getFileName(), e.toString());
            }
            if (count == 0) {
                return null;
            }
            meta.packetCount = count;
            meta.durationMs = last;
            Files.writeString(metaFile, meta.toJson(), StandardCharsets.UTF_8);
            String folder = tmpDir.getFileName().toString();
            String base = folder.substring(0, folder.length() - (EXTENSION + TMP_SUFFIX).length());
            Path target = tmpDir.resolveSibling(base + EXTENSION);
            if (Files.exists(target)) {
                target = tmpDir.resolveSibling(uniqueName(tmpDir.getParent(), base + " (recovered)") + EXTENSION);
            }
            pack(tmpDir, target);
            return target;
        } catch (IOException e) {
            LOGGER.error("Could not recover {}", tmpDir, e);
            return null;
        }
    }

    /** Renames a recording with everything that belongs to it; returns the new path. */
    public static Path rename(Path rwr, String newName) throws IOException {
        return moveAll(rwr, rwr.getParent(), newName);
    }

    /** Moves a recording with everything that belongs to it to a "trash" folder next to it, so a delete can be undone by hand. */
    public static void moveToTrash(Path rwr) throws IOException {
        Path trash = rwr.resolveSibling(".trash");
        Files.createDirectories(trash);
        moveAll(rwr, trash, baseName(rwr));
    }

    /**
     * Moves a recording, its timeline, render queue, voice lines and skins to a free name in a folder. They find each
     * other by name, so it is all or nothing: when one cannot be moved (a file still in use), the others go back.
     */
    private static Path moveAll(Path rwr, Path dir, String wanted) throws IOException {
        String from = baseName(rwr);
        String to = uniqueName(dir, wanted);
        List<Path[]> moved = new ArrayList<>();
        try {
            for (String suffix : COMPANIONS) {
                Path file = rwr.resolveSibling(from + suffix);
                if (Files.exists(file)) {
                    Path target = dir.resolve(to + suffix);
                    Files.move(file, target);
                    moved.add(new Path[] {file, target});
                }
            }
            Path target = dir.resolve(to + EXTENSION);
            Files.move(rwr, target);
            return target;
        } catch (IOException e) {
            for (int i = moved.size() - 1; i >= 0; i--) {
                try {
                    Files.move(moved.get(i)[1], moved.get(i)[0]);
                } catch (IOException back) {
                    LOGGER.error("Could not move {} back", moved.get(i)[1], back);
                    e.addSuppressed(back);
                }
            }
            throw e;
        }
    }

    static void deleteFolder(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        in.transferTo(out);
    }
}
