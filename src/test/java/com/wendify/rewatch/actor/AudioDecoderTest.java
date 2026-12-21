package com.wendify.rewatch.actor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.wendify.rewatch.timeline.WavReader;
import com.wendify.rewatch.timeline.WavWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class AudioDecoderTest {
    @Test
    void pipedWavSizesAreFixed() throws Exception {
        float[] s = new float[480];
        s[10] = 0.5F;
        byte[] b = WavWriter.pcm16(s, 1, 48000);
        // As FFmpeg writes to a pipe: sizes unknown.
        ByteBuffer w = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        w.putInt(4, -1);
        w.putInt(40, -1);
        AudioDecoder.fixPipedSizes(b);
        WavReader.Audio a = WavReader.read(b);
        assertEquals(480, a.frames());
        assertEquals(0.5F, a.samples()[10], 1e-3);
    }

    @Test
    void peaksAreScaledToTheLoudest() {
        float[] m = new float[4800];
        m[100] = 0.25F;
        m[2000] = -0.5F;
        float[] p = VoiceAssets.peaksOf(m, 48000);
        assertEquals(10, p.length);
        assertEquals(0.5F, p[0], 1e-6);
        assertEquals(1F, p[4], 1e-6);
    }
}
