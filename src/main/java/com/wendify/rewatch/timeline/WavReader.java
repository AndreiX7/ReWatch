package com.wendify.rewatch.timeline;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A small RIFF/WAVE decoder with no dependencies. Reads PCM 8/16/24/32-bit integer and IEEE float 32/64-bit, mono or
 * any channel count, plain or {@code WAVE_FORMAT_EXTENSIBLE}, skipping chunks it does not know (LIST, fact, cue, ...)
 * and honouring the pad byte after odd-sized chunks. Samples come out as floats in -1..1.
 */
public final class WavReader {
    private static final int FORMAT_PCM = 1;
    private static final int FORMAT_FLOAT = 3;
    private static final int FORMAT_EXTENSIBLE = 0xFFFE;

    private WavReader() {
    }

    /** Thrown for files that are not WAV or use a format this reader does not decode (ADPCM, mu-law, MP3-in-WAV...). */
    public static final class UnsupportedWavException extends IOException {
        public UnsupportedWavException(String message) {
            super(message);
        }
    }

    /**
     * Decoded audio. {@code samples} are interleaved frames ({@code channels} values per frame), the same layout as
     * {@code SoundMix.Clip(samples, channels, rate)}.
     */
    public record Audio(float[] samples, int channels, int sampleRate) {
        public int frames() {
            return samples.length / channels;
        }

        public long durationMs() {
            return (long) frames() * 1000L / sampleRate;
        }

        /** The channels averaged into one; returns the samples array itself when already mono. */
        public float[] mono() {
            if (channels == 1) {
                return samples;
            }
            int n = frames();
            float[] out = new float[n];
            for (int f = 0, i = 0; f < n; f++) {
                float sum = 0f;
                for (int c = 0; c < channels; c++) {
                    sum += samples[i++];
                }
                out[f] = sum / channels;
            }
            return out;
        }
    }

    public static Audio read(Path file) throws IOException {
        return read(Files.readAllBytes(file));
    }

    public static Audio read(InputStream in) throws IOException {
        return read(in.readAllBytes());
    }

    public static Audio read(byte[] b) throws IOException {
        if (b.length < 12 || !tag(b, 0, "RIFF") || !tag(b, 8, "WAVE")) {
            throw new UnsupportedWavException("Not a WAV file (no RIFF/WAVE header)");
        }
        int pos = 12;
        int format = -1, channels = 0, rate = 0, bits = 0, blockAlign = 0;
        boolean haveFmt = false;
        int dataOff = -1, dataLen = 0;
        while (pos + 8 <= b.length) {
            String id = new String(b, pos, 4, java.nio.charset.StandardCharsets.US_ASCII);
            long size = u32(b, pos + 4);
            int body = pos + 8;
            long avail = b.length - body;
            if (id.equals("fmt ")) {
                if (size < 16 || size > avail) {
                    throw new UnsupportedWavException("Broken fmt chunk");
                }
                format = u16(b, body);
                channels = u16(b, body + 2);
                rate = (int) u32(b, body + 4);
                blockAlign = u16(b, body + 12);
                bits = u16(b, body + 14);
                if (format == FORMAT_EXTENSIBLE) {
                    if (size < 40) {
                        throw new UnsupportedWavException("Broken WAVE_FORMAT_EXTENSIBLE header");
                    }
                    // The container size (bits) governs decoding; wValidBitsPerSample only says the low bits are
                    // padding, which the integer scaling already handles.
                    format = u16(b, body + 24); // first two bytes of the SubFormat GUID
                }
                haveFmt = true;
            } else if (id.equals("data")) {
                dataOff = body;
                // Some writers leave the size as 0 or 0xFFFFFFFF when streaming; take what is there.
                dataLen = (int) Math.min(size == 0 || size == 0xFFFFFFFFL ? avail : size, avail);
                if (haveFmt) {
                    break;
                }
            }
            long next = body + size + (size & 1);
            if (next > b.length || size > Integer.MAX_VALUE) {
                break;
            }
            pos = (int) next;
        }
        if (!haveFmt) {
            throw new UnsupportedWavException("WAV has no fmt chunk");
        }
        if (dataOff < 0) {
            throw new UnsupportedWavException("WAV has no data chunk");
        }
        if (channels <= 0 || rate <= 0) {
            throw new UnsupportedWavException("WAV has " + channels + " channels at " + rate + " Hz");
        }
        boolean isFloat;
        if (format == FORMAT_PCM && (bits == 8 || bits == 16 || bits == 24 || bits == 32)) {
            isFloat = false;
        } else if (format == FORMAT_FLOAT && (bits == 32 || bits == 64)) {
            isFloat = true;
        } else {
            throw new UnsupportedWavException("Unsupported WAV encoding (format tag 0x" + Integer.toHexString(format)
                    + ", " + bits + "-bit); convert it to PCM or float WAV");
        }
        int bytesPer = bits / 8;
        int frameBytes = Math.max(blockAlign, bytesPer * channels);
        int frames = dataLen / frameBytes;
        float[] out = new float[frames * channels];
        int o = 0;
        for (int f = 0; f < frames; f++) {
            int p = dataOff + f * frameBytes;
            for (int c = 0; c < channels; c++, p += bytesPer) {
                out[o++] = isFloat ? floatSample(b, p, bits) : pcmSample(b, p, bits);
            }
        }
        return new Audio(out, channels, rate);
    }

    private static float pcmSample(byte[] b, int p, int bits) {
        return switch (bits) {
            case 8 -> ((b[p] & 0xFF) - 128) / 128f;
            case 16 -> (short) ((b[p] & 0xFF) | (b[p + 1] << 8)) / 32768f;
            case 24 -> ((b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8) | (b[p + 2] << 16)) / 8388608f;
            default -> (float) (((b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8) | ((b[p + 2] & 0xFF) << 16)
                    | (b[p + 3] << 24)) / 2147483648.0);
        };
    }

    private static float floatSample(byte[] b, int p, int bits) {
        float v;
        if (bits == 32) {
            v = Float.intBitsToFloat((int) u32(b, p));
        } else {
            long lo = u32(b, p), hi = u32(b, p + 4);
            v = (float) Double.longBitsToDouble(lo | (hi << 32));
        }
        if (Float.isNaN(v)) {
            return 0f;
        }
        return Math.max(-1f, Math.min(1f, v));
    }

    private static boolean tag(byte[] b, int p, String t) {
        for (int i = 0; i < 4; i++) {
            if (b[p + i] != t.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int u16(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int p) {
        return ((b[p] & 0xFFL)) | ((b[p + 1] & 0xFFL) << 8) | ((b[p + 2] & 0xFFL) << 16) | ((b[p + 3] & 0xFFL) << 24);
    }
}
