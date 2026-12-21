package com.wendify.rewatch.timeline;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Writes float samples (-1..1, interleaved) as a plain 16-bit PCM WAV file. The reverse of {@link WavReader}. */
public final class WavWriter {
    private WavWriter() {
    }

    public static byte[] pcm16(float[] samples, int channels, int sampleRate) {
        int data = samples.length * 2;
        ByteBuffer b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[] {'R', 'I', 'F', 'F'}).putInt(36 + data).put(new byte[] {'W', 'A', 'V', 'E'});
        b.put(new byte[] {'f', 'm', 't', ' '}).putInt(16).putShort((short) 1).putShort((short) channels)
                .putInt(sampleRate).putInt(sampleRate * channels * 2).putShort((short) (channels * 2)).putShort((short) 16);
        b.put(new byte[] {'d', 'a', 't', 'a'}).putInt(data);
        for (float s : samples) {
            float c = Math.max(-1F, Math.min(1F, s));
            b.putShort((short) Math.round(c * 32767F));
        }
        return b.array();
    }
}
