package com.wendify.rewatch.actor;

import com.wendify.rewatch.render.FfmpegLocator;
import com.wendify.rewatch.timeline.WavReader;
import com.wendify.rewatch.timeline.WavWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * Turns a sound file into WAV bytes for a voice line. WAV is read as it is; OGG Vorbis with the decoder the game
 * already ships (stb_vorbis); anything else (MP3, M4A, FLAC, OPUS, ...) through FFmpeg, when it is installed.
 */
public final class AudioDecoder {
    /** File types the import dialog offers. */
    public static final String[] PATTERNS = {"*.wav", "*.ogg", "*.mp3", "*.m4a", "*.aac", "*.flac", "*.opus", "*.wma",
            "*.aiff", "*.aif", "*.webm", "*.mp4"};

    private AudioDecoder() {
    }

    /** No FFmpeg for a format only FFmpeg reads; the screen offers where to get it. */
    public static final class NeedsFfmpegException extends IOException {
        public NeedsFfmpegException(String ext) {
            super(ext);
        }
    }

    public record Decoded(byte[] wav, WavReader.Audio audio) {
    }

    public static Decoded decode(Path src) throws IOException {
        String name = src.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".wav")) {
            byte[] bytes = Files.readAllBytes(src);
            try {
                return new Decoded(bytes, WavReader.read(bytes));
            } catch (WavReader.UnsupportedWavException e) {
                // A WAV holding ADPCM, mu-law, MP3...: FFmpeg can still read it.
                if (FfmpegLocator.find() == null) {
                    throw e;
                }
                return viaFfmpeg(src);
            }
        }
        if (name.endsWith(".ogg") || name.endsWith(".oga")) {
            try {
                return ogg(Files.readAllBytes(src));
            } catch (IOException e) {
                // Opus or FLAC in an Ogg box: stb_vorbis only reads Vorbis.
                if (FfmpegLocator.find() == null) {
                    throw e;
                }
                return viaFfmpeg(src);
            }
        }
        return viaFfmpeg(src);
    }

    static Decoded ogg(byte[] file) throws IOException {
        ByteBuffer in = MemoryUtil.memAlloc(file.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            in.put(file).flip();
            IntBuffer channels = stack.mallocInt(1);
            IntBuffer rate = stack.mallocInt(1);
            ShortBuffer pcm = STBVorbis.stb_vorbis_decode_memory(in, channels, rate);
            if (pcm == null) {
                throw new IOException("Not an Ogg Vorbis file");
            }
            try {
                float[] samples = new float[pcm.remaining()];
                for (int i = 0; i < samples.length; i++) {
                    samples[i] = pcm.get(i) / 32768F;
                }
                WavReader.Audio audio = new WavReader.Audio(samples, Math.max(1, channels.get(0)), rate.get(0));
                return new Decoded(WavWriter.pcm16(samples, audio.channels(), audio.sampleRate()), audio);
            } finally {
                MemoryUtil.memFree(pcm);
            }
        } finally {
            MemoryUtil.memFree(in);
        }
    }

    static Decoded viaFfmpeg(Path src) throws IOException {
        Path exe = FfmpegLocator.find();
        if (exe == null) {
            String n = src.getFileName().toString();
            int dot = n.lastIndexOf('.');
            throw new NeedsFfmpegException(dot < 0 ? n : n.substring(dot + 1).toUpperCase(Locale.ROOT));
        }
        Process p = new ProcessBuilder(exe.toString(), "-hide_banner", "-loglevel", "error", "-i", src.toString(),
                "-vn", "-acodec", "pcm_s16le", "-ar", "48000", "-f", "wav", "-").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] bytes;
        try (InputStream out = p.getInputStream(); ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            out.transferTo(buf);
            bytes = buf.toByteArray();
        }
        try {
            if (!p.waitFor(60, TimeUnit.SECONDS) || p.exitValue() != 0 || bytes.length <= 44) {
                p.destroyForcibly();
                throw new IOException("FFmpeg could not read this file");
            }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        }
        // Piped WAV has unknown sizes in its header (0xFFFFFFFF); fix them so the reader takes the whole data chunk.
        fixPipedSizes(bytes);
        return new Decoded(bytes, WavReader.read(bytes));
    }

    /** Writes the real RIFF and data chunk sizes into a WAV FFmpeg streamed to a pipe. */
    static void fixPipedSizes(byte[] b) {
        ByteBuffer w = ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        w.putInt(4, b.length - 8);
        int pos = 12;
        while (pos + 8 <= b.length) {
            int id = w.getInt(pos);
            long size = w.getInt(pos + 4) & 0xFFFFFFFFL;
            if (id == 0x61746164) { // "data"
                w.putInt(pos + 4, b.length - pos - 8);
                return;
            }
            pos += 8 + (int) Math.min(size + (size & 1), b.length);
        }
    }
}
