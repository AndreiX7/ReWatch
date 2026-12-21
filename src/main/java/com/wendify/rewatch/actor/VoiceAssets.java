package com.wendify.rewatch.actor;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.VoiceLine;
import com.wendify.rewatch.timeline.WavReader;
import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.Nullable;

/**
 * Voice line files: kept in {@code <recording>.assets/voices/} beside the .rwr, imported from anywhere, decoded once
 * and kept (softly, so memory pressure can drop them) until {@link #clear()}.
 */
public final class VoiceAssets {
    public static final String VOICES_DIR = "voices";
    private static final Map<Path, SoftReference<WavReader.Audio>> CACHE = new ConcurrentHashMap<>();
    /** Files that failed to load, so the log says so once, not every frame. */
    private static final Set<Path> FAILED = ConcurrentHashMap.newKeySet();

    private VoiceAssets() {
    }

    /** The open recording's voice folder (it may not exist yet). Throws when no replay is open. */
    public static Path voicesDir() {
        return SkinSources.assetsDir().resolve(VOICES_DIR);
    }

    public static Path voicesDir(Path rwr) {
        return SkinSources.assetsDir(rwr).resolve(VOICES_DIR);
    }

    /**
     * Copies a WAV file into the open recording's voice folder (an identical file already there is reused, a different
     * one with the same name gets " (2)" ...), and adds a voice line for it at {@code startMs}, as long as the file.
     * The caller wraps this in an undo step. Throws (with a message fit to show) if the file is not a readable WAV.
     */
    public static VoiceLine importWav(Timeline t, Path src, long startMs) throws IOException {
        return importWav(t, src, startMs, voicesDir());
    }

    public static VoiceLine importWav(Timeline t, Path src, long startMs, Path voicesDir) throws IOException {
        byte[] bytes = Files.readAllBytes(src);
        WavReader.Audio audio = WavReader.read(bytes);
        if (audio.frames() == 0) {
            throw new IOException("The sound file is empty");
        }
        String fileName = src.getFileName().toString();
        String base = fileName.toLowerCase(Locale.ROOT).endsWith(".wav") ? fileName.substring(0, fileName.length() - 4) : fileName;
        String safe = RecordingFiles.sanitize(base);
        Files.createDirectories(voicesDir);
        Path target = free(voicesDir, safe, bytes);
        if (!Files.exists(target)) {
            Files.write(target, bytes);
        }
        CACHE.put(target.toAbsolutePath().normalize(), new SoftReference<>(audio));
        FAILED.remove(target.toAbsolutePath().normalize());
        return t.addVoice(target.getFileName().toString(), base, startMs, Math.max(1, audio.durationMs()));
    }

    /** {@code base.wav}, or {@code base (2).wav} ... ; an existing file with the same bytes is reused. */
    static Path free(Path dir, String base, byte[] same) throws IOException {
        for (int i = 1; ; i++) {
            Path p = dir.resolve(i == 1 ? base + ".wav" : base + " (" + i + ").wav");
            if (!Files.exists(p)) {
                return p;
            }
            if (Files.size(p) == same.length && Arrays.equals(Files.readAllBytes(p), same)) {
                return p;
            }
        }
    }

    /** The line's decoded file in the open recording, or null if no replay is open or it cannot be read. */
    @Nullable
    public static WavReader.Audio load(VoiceLine v) {
        Path dir;
        try {
            dir = voicesDir();
        } catch (IllegalStateException e) {
            return null;
        }
        return load(dir, v);
    }

    /** The line's decoded file in this voice folder, or null if it cannot be read. Thread-safe. */
    @Nullable
    public static WavReader.Audio load(Path voicesDir, VoiceLine v) {
        if (v.file == null || v.file.isEmpty()) {
            return null;
        }
        Path file = voicesDir.resolve(v.file).toAbsolutePath().normalize();
        SoftReference<WavReader.Audio> ref = CACHE.get(file);
        WavReader.Audio audio = ref == null ? null : ref.get();
        if (audio != null) {
            return audio;
        }
        if (FAILED.contains(file)) {
            return null;
        }
        try {
            audio = WavReader.read(file);
            CACHE.put(file, new SoftReference<>(audio));
            return audio;
        } catch (IOException | RuntimeException e) {
            FAILED.add(file);
            ReWatch.LOGGER.warn("Could not read voice line {}: {}", file, e.toString());
            return null;
        }
    }

    /** Forgets every decoded file (replay closed). */
    public static void clear() {
        CACHE.clear();
        FAILED.clear();
    }
}
