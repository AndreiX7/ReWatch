package com.wendify.rewatch.timeline;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WavReaderTest {
    /** Builds a RIFF/WAVE file from a fmt body, data bytes and optional extra chunks placed before the data. */
    static byte[] wav(byte[] fmt, byte[] data, byte[]... extraChunks) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes("WAVE".getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(chunk("fmt ", fmt));
        for (byte[] c : extraChunks) {
            body.writeBytes(c);
        }
        body.writeBytes(chunk("data", data));
        byte[] b = body.toByteArray();
        ByteBuffer out = ByteBuffer.allocate(8 + b.length).order(ByteOrder.LITTLE_ENDIAN);
        out.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(b.length).put(b);
        return out.array();
    }

    static byte[] chunk(String id, byte[] body) {
        int pad = body.length & 1;
        ByteBuffer b = ByteBuffer.allocate(8 + body.length + pad).order(ByteOrder.LITTLE_ENDIAN);
        b.put(id.getBytes(StandardCharsets.US_ASCII)).putInt(body.length).put(body);
        return b.array();
    }

    static byte[] fmt(int tag, int channels, int rate, int bits) {
        int align = channels * bits / 8;
        return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putShort((short) tag)
                .putShort((short) channels).putInt(rate).putInt(rate * align).putShort((short) align)
                .putShort((short) bits).array();
    }

    static byte[] fmtExtensible(int subTag, int channels, int rate, int bits) {
        int align = channels * bits / 8;
        ByteBuffer b = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 0xFFFE)
                .putShort((short) channels).putInt(rate).putInt(rate * align).putShort((short) align)
                .putShort((short) bits).putShort((short) 22).putShort((short) bits).putInt(3);
        // SubFormat GUID: tag, then 00000000-0010-8000-00AA00389B71
        b.putShort((short) subTag).putShort((short) 0).putShort((short) 0x0010).put(new byte[] {
                (byte) 0x80, 0, 0, (byte) 0xAA, 0, 0x38, (byte) 0x9B, 0x71});
        return b.array();
    }

    /** A 16-bit PCM WAV of interleaved samples (-1..1), for other tests. */
    static byte[] pcm16(int channels, int rate, float[] interleaved) {
        ByteBuffer d = ByteBuffer.allocate(interleaved.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : interleaved) {
            d.putShort((short) Math.round(Math.max(-1, Math.min(1, v)) * 32767));
        }
        return wav(fmt(1, channels, rate, 16), d.array());
    }

    @Test
    void stereo16BitAveragesToMono() throws Exception {
        ByteBuffer d = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        d.putShort((short) 16384).putShort((short) 0); // frame 0: 0.5, 0
        d.putShort((short) -32768).putShort((short) -32768); // frame 1: -1, -1
        d.putShort((short) 0).putShort((short) 16384); // frame 2: 0, 0.5
        // An odd-sized unknown chunk before the data must be skipped including its pad byte.
        byte[] file = wav(fmt(1, 2, 44100, 16), d.array(), chunk("LIST", new byte[] {1, 2, 3}));
        WavReader.Audio a = WavReader.read(file);
        assertEquals(2, a.channels());
        assertEquals(44100, a.sampleRate());
        assertEquals(3, a.frames());
        assertArrayEquals(new float[] {0.25f, -1f, 0.25f}, a.mono(), 1e-6f);
        assertArrayEquals(new float[] {0.5f, 0f, -1f, -1f, 0f, 0.5f}, a.samples(), 1e-6f);
    }

    @Test
    void eightBitUnsigned() throws Exception {
        byte[] file = wav(fmt(1, 1, 8000, 8), new byte[] {(byte) 128, (byte) 255, 0});
        WavReader.Audio a = WavReader.read(file);
        assertEquals(8000, a.sampleRate());
        assertArrayEquals(new float[] {0f, 127 / 128f, -1f}, a.mono(), 1e-6f);
    }

    @Test
    void twentyFourAndThirtyTwoBit() throws Exception {
        byte[] d24 = {0, 0, 0x40, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF};
        assertArrayEquals(new float[] {0.5f, -1f / 8388608f}, WavReader.read(wav(fmt(1, 1, 48000, 24), d24)).mono(),
                1e-7f);
        ByteBuffer d32 = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(Integer.MIN_VALUE)
                .putInt(1 << 30);
        assertArrayEquals(new float[] {-1f, 0.5f}, WavReader.read(wav(fmt(1, 1, 48000, 32), d32.array())).mono(),
                1e-7f);
    }

    @Test
    void floatAndExtensible() throws Exception {
        ByteBuffer d = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.25f).putFloat(-0.75f)
                .putFloat(3f);
        WavReader.Audio a = WavReader.read(wav(fmt(3, 1, 22050, 32), d.array()));
        assertArrayEquals(new float[] {0.25f, -0.75f, 1f}, a.mono(), 1e-7f); // out-of-range float is clamped
        WavReader.Audio e = WavReader.read(wav(fmtExtensible(3, 1, 22050, 32), d.array()));
        assertArrayEquals(a.mono(), e.mono());
        ByteBuffer p = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 16384)
                .putShort((short) -16384);
        assertArrayEquals(new float[] {0f},
                WavReader.read(wav(fmtExtensible(1, 2, 16000, 16), p.array())).mono(), 1e-6f);
    }

    @Test
    void rejectsCompressedAndGarbage() {
        byte[] adpcm = wav(fmt(2, 1, 8000, 4), new byte[16]);
        WavReader.UnsupportedWavException ex = assertThrows(WavReader.UnsupportedWavException.class,
                () -> WavReader.read(adpcm));
        assertEquals(true, ex.getMessage().contains("0x2"));
        assertThrows(WavReader.UnsupportedWavException.class, () -> WavReader.read("hello world!".getBytes()));
    }
}
