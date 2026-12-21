package com.wendify.rewatch.actor;

import com.wendify.rewatch.render.SoundMix;
import com.wendify.rewatch.timeline.TimeMap;
import com.wendify.rewatch.timeline.VoiceLine;
import com.wendify.rewatch.timeline.WavReader;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * Turns voice lines into {@link SoundMix.Voice}s for the export soundtrack (pure: no game state). A line starts at the
 * video moment the replay reaches its start and then runs at its natural speed ({@link SoundMix.Voice#fixedRate()}),
 * so slow motion neither slows nor lowers speech.
 */
public final class VoiceMix {
    /** How far a positional line can be heard, in blocks at gain 1 (the game's default for a sound). */
    public static final double RANGE = 16;

    private VoiceMix() {
    }

    /**
     * Where a line sounds in the video, {videoStartMs, videoEndMs}, or null if it is not heard in the export range:
     * from where the replay reaches its start (or the range start, if it began before) for the rest of its length in
     * real time.
     */
    @Nullable
    public static double[] videoSpan(VoiceLine v, TimeMap map) {
        long skipped = Math.max(0, map.startMs() - v.startMs);
        long remaining = v.lengthMs - skipped;
        if (remaining <= 0 || v.startMs >= map.endMs()) {
            return null;
        }
        double start = map.videoTimeAt(Math.max(v.startMs, map.startMs()));
        return new double[] {start, start + remaining};
    }

    /**
     * The voice for a line, or null when nothing of it is heard in the range.
     *
     * @param rangeStartMs the replay time the export starts at (a line already under way is joined part way)
     * @param places       for positional lines: the speaker's place {replayMs, x, y, z} over time, in time order; a
     *                     positional line with no places plays flat
     */
    @Nullable
    public static SoundMix.Voice voice(VoiceLine v, WavReader.Audio audio, long rangeStartMs, @Nullable List<double[]> places) {
        long skipped = Math.max(0, rangeStartMs - v.startMs);
        long fromMs = Math.max(0, v.trimStartMs) + skipped;
        long lengthMs = v.lengthMs - skipped;
        int rate = audio.sampleRate();
        int ch = audio.channels();
        int firstFrame = (int) Math.min(audio.frames(), fromMs * rate / 1000);
        int endFrame = (int) Math.min(audio.frames(), (fromMs + Math.max(0, lengthMs)) * rate / 1000);
        int n = endFrame - firstFrame;
        if (lengthMs <= 0 || n <= 0 || v.gain <= 0) {
            return null;
        }
        boolean positional = v.positional && places != null && !places.isEmpty();
        double startMs = Math.max(v.startMs, rangeStartMs);
        SoundMix.Voice voice;
        if (positional) {
            // Placed sounds are mono (as the game places them): channels averaged.
            float[] mono = new float[n];
            for (int f = 0; f < n; f++) {
                float sum = 0;
                int i = (firstFrame + f) * ch;
                for (int c = 0; c < ch; c++) {
                    sum += audio.samples()[i + c];
                }
                mono[f] = sum / ch;
            }
            voice = new SoundMix.Voice(new SoundMix.Clip(mono, 1, rate), false, 0, true, false, RANGE * Math.max(1, v.gain));
            double[] first = placeAt(places, startMs);
            voice.key(startMs, first[1], first[2], first[3], v.gain, 1);
            for (double[] p : places) {
                if (p[0] > startMs) {
                    voice.key(p[0], p[1], p[2], p[3], v.gain, 1);
                }
            }
        } else {
            // Flat: at full level in both ears (a mono file is doubled rather than panned, which would lose 3 dB).
            float[] stereo = new float[n * 2];
            for (int f = 0; f < n; f++) {
                int i = (firstFrame + f) * ch;
                float l = audio.samples()[i];
                float r = ch > 1 ? audio.samples()[i + 1] : l;
                stereo[f * 2] = l;
                stereo[f * 2 + 1] = r;
            }
            voice = new SoundMix.Voice(new SoundMix.Clip(stereo, 2, rate), false, 0, false, true, RANGE);
            voice.key(startMs, 0, 0, 0, v.gain, 1);
        }
        return voice.fixedRate();
    }

    /** The last place at or before a time (the first one if all are later). */
    private static double[] placeAt(List<double[]> places, double timeMs) {
        double[] best = places.getFirst();
        for (double[] p : places) {
            if (p[0] <= timeMs) {
                best = p;
            } else {
                break;
            }
        }
        return best;
    }
}
