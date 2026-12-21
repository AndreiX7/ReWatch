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

    /** A sound file decoded and saved as WAV in the voice folder, ready to become a voice line. */
    public record Prepared(String file, String name, long lengthMs) {
    }

    /**
     * Decodes any supported sound file ({@link AudioDecoder}) and saves it as WAV in the open recording's voice folder
     * (an identical file already there is reused, a different one with the same name gets " (2)" ...). Slow for big
     * files and FFmpeg formats: call it off the render thread, then {@link #add}. Throws (with a message fit to show)
     * if the file cannot be read.
     */
    public static Prepared prepare(Path src) throws IOException {
        return prepare(src, voicesDir());
    }

    public static Prepared prepare(Path src, Path voicesDir) throws IOException {
        AudioDecoder.Decoded d = AudioDecoder.decode(src);
        WavReader.Audio audio = d.audio();
        if (audio.frames() == 0) {
            throw new IOException("The sound file is empty");
        }
        String fileName = src.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String safe = RecordingFiles.sanitize(base);
        Files.createDirectories(voicesDir);
        Path target = free(voicesDir, safe, d.wav());
        if (!Files.exists(target)) {
            Files.write(target, d.wav());
        }
        CACHE.put(target.toAbsolutePath().normalize(), new SoftReference<>(audio));
        FAILED.remove(target.toAbsolutePath().normalize());
        PEAKS.remove(target.toAbsolutePath().normalize());
        return new Prepared(target.getFileName().toString(), base, Math.max(1, audio.durationMs()));
    }

    /** Adds the prepared sound as a voice line at {@code startMs}. The caller wraps this in an undo step. */
    public static VoiceLine add(Timeline t, Prepared p, long startMs) {
        return t.addVoice(p.file(), p.name(), startMs, p.lengthMs());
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

    /** Milliseconds per waveform peak. */
    public static final int PEAK_MS = 10;
    private static final Map<Path, float[]> PEAKS = new ConcurrentHashMap<>();

    /**
     * The line's file as loudness peaks, one per {@link #PEAK_MS} ms (0..1, scaled so the loudest is 1), for drawing
     * its waveform; null when it cannot be read.
     */
    @Nullable
    public static float[] peaks(VoiceLine v) {
        Path dir;
        try {
            dir = voicesDir();
        } catch (IllegalStateException e) {
            return null;
        }
        if (v.file == null || v.file.isEmpty()) {
            return null;
        }
        Path file = dir.resolve(v.file).toAbsolutePath().normalize();
        float[] p = PEAKS.get(file);
        if (p != null) {
            return p;
        }
        WavReader.Audio audio = load(dir, v);
        if (audio == null) {
            return null;
        }
        p = peaksOf(audio.mono(), audio.sampleRate());
        PEAKS.put(file, p);
        return p;
    }

    static float[] peaksOf(float[] mono, int rate) {
        int per = Math.max(1, rate * PEAK_MS / 1000);
        float[] out = new float[(mono.length + per - 1) / per];
        float max = 1e-6F;
        for (int i = 0; i < out.length; i++) {
            float m = 0;
            for (int j = i * per, e = Math.min(mono.length, j + per); j < e; j++) {
                m = Math.max(m, Math.abs(mono[j]));
            }
            out[i] = m;
            max = Math.max(max, m);
        }
        for (int i = 0; i < out.length; i++) {
            out[i] /= max;
        }
        return out;
    }

    /** Forgets every decoded file (replay closed). */
    public static void clear() {
        CACHE.clear();
        FAILED.clear();
        PEAKS.clear();
    }
}
