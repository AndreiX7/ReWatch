package com.wendify.rewatch.render;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * Mixes the sounds heard during an export into the video's stereo soundtrack, as the camera would have heard them.
 * <p>
 * Each sound is placed where it played in the replay, fades with distance from the camera the way the game's own
 * sound engine does it (linear, out to the sound's range), and is panned left or right by where it is relative to the
 * way the camera looks. Time follows the video: where the timeline slows the replay down, a sound is played slower and
 * lower in the same proportion, and faster and higher where it speeds up. Voices marked {@link Voice#fixedRate()}
 * (spoken voice lines) are the exception: they start where the replay reaches them and then run at their natural
 * speed in video time. Nothing here touches the game.
 */
public final class SoundMix {
    public static final int RATE = 48_000;
    /** Replay times are worked out every this many samples and filled in between. */
    private static final int BLOCK = 16;

    private SoundMix() {
    }

    /** A decoded sound file: samples (interleaved when stereo) from -1 to 1. */
    public record Clip(float[] samples, int channels, int rate) {
        public int frames() {
            return samples.length / channels;
        }

        double sample(double at, int channel) {
            int i = (int) at;
            double f = at - i;
            int n = frames();
            if (i < 0 || i >= n) {
                return 0;
            }
            double a = samples[i * channels + channel];
            double b = i + 1 < n ? samples[(i + 1) * channels + channel] : 0;
            return a + (b - a) * f;
        }
    }

    /**
     * One sound played: where it was, how loud and at what pitch, over replay time. A sound that does not change has
     * one key; one that moves or changes (a minecart rolling, a bee buzzing about) has a key per game tick.
     */
    public static final class Voice {
        final Clip clip;
        /** Starts over when it ends, until {@link #endMs}; with this many milliseconds of silence in between. */
        final boolean looping;
        final double gapMs;
        /** Heard the same everywhere (and not panned) when false: music discs far away, the ambience around the camera. */
        final boolean attenuated;
        /** Placed relative to the camera instead of in the world. */
        final boolean relative;
        /** How far away it can be heard, in blocks. */
        final double range;
        private final List<double[]> keys = new ArrayList<>();
        double endMs = Double.POSITIVE_INFINITY;
        /** Runs at its natural speed in video time from its start (speed ramps do not stretch or pitch it). */
        boolean fixedRate;

        public Voice(Clip clip, boolean looping, double gapMs, boolean attenuated, boolean relative, double range) {
            this.clip = clip;
            this.looping = looping;
            this.gapMs = Math.max(0, gapMs);
            this.attenuated = attenuated;
            this.relative = relative;
            this.range = Math.max(1e-3, range);
        }

        /** Where the sound is at a replay time; keys must come in time order. Gain is 0 to 1; pitch 0.5 to 2. */
        public Voice key(double replayMs, double x, double y, double z, double gain, double pitch) {
            keys.add(new double[] {replayMs, x, y, z, gain, pitch});
            return this;
        }

        /** It stops at this replay time (a looping sound switched off, or one whose source went away). */
        public Voice end(double replayMs) {
            endMs = replayMs;
            return this;
        }

        /**
         * Plays at its natural speed in video time from the video moment of its start, so slow motion neither slows
         * nor lowers it (voice lines). Its keys still place it over replay time; pitch keys still apply.
         */
        public Voice fixedRate() {
            fixedRate = true;
            return this;
        }

        double startMs() {
            return keys.get(0)[0];
        }
    }

    /**
     * Where the camera was at each video frame: frame i is at video time i * 1000 / fps. Positions in blocks; the look
     * and up directions are unit vectors.
     */
    public static final class Listener {
        private final double fps;
        private final List<double[]> frames = new ArrayList<>();

        public Listener(double fps) {
            this.fps = fps;
        }

        public void add(double x, double y, double z, double lookX, double lookY, double lookZ, double upX, double upY, double upZ) {
            frames.add(new double[] {x, y, z, lookX, lookY, lookZ, upX, upY, upZ});
        }

        public boolean isEmpty() {
            return frames.isEmpty();
        }

        /** The camera at a video time, filled in between frames. */
        double[] at(double videoMs, double[] out) {
            double pos = videoMs * fps / 1000.0;
            int i = (int) Math.floor(pos);
            if (i < 0) {
                i = 0;
                pos = 0;
            }
            if (i >= frames.size() - 1) {
                System.arraycopy(frames.get(frames.size() - 1), 0, out, 0, 9);
                return out;
            }
            double f = pos - i;
            double[] a = frames.get(i), b = frames.get(i + 1);
            for (int k = 0; k < 9; k++) {
                out[k] = a[k] + (b[k] - a[k]) * f;
            }
            return out;
        }
    }

    /**
     * Mixes the voices into interleaved stereo samples at {@link #RATE}.
     *
     * @param replayAt   the replay time (ms) shown at a video time (ms)
     * @param videoAt    the video time (ms) at which a replay time (ms) is shown
     * @param durationMs the length of the video
     */
    public static float[] mix(List<Voice> voices, Listener listener, DoubleUnaryOperator replayAt, DoubleUnaryOperator videoAt,
            double durationMs) {
        return mixOnto(null, voices, listener, replayAt, videoAt, durationMs);
    }

    /**
     * As {@link #mix}, adding the voices on top of an existing mix (one {@link #mix} made, of the same length) and
     * limiting the sum; {@code base} may be null. Used to add voice lines to the captured game sounds.
     */
    public static float[] mixOnto(float[] base, List<Voice> voices, Listener listener, DoubleUnaryOperator replayAt,
            DoubleUnaryOperator videoAt, double durationMs) {
        int total = (int) Math.ceil(durationMs * RATE / 1000.0);
        float[] out = new float[total * 2];
        if (base != null) {
            System.arraycopy(base, 0, out, 0, Math.min(base.length, out.length));
        }
        if (total == 0 || listener.isEmpty()) {
            return out;
        }
        // Replay time at every BLOCK-th sample, shared by all the voices.
        double[] replay = new double[total / BLOCK + 2];
        for (int b = 0; b < replay.length; b++) {
            replay[b] = replayAt.applyAsDouble(b * BLOCK * 1000.0 / RATE);
        }
        double[] cam = new double[9];
        for (Voice voice : voices) {
            if (voice.keys.isEmpty() || voice.clip.frames() == 0) {
                continue;
            }
            double startVideo = videoAt.applyAsDouble(voice.startMs());
            int first = (int) Math.ceil(startVideo * RATE / 1000.0);
            Clip clip = voice.clip;
            int frames = clip.frames();
            double gapFrames = voice.gapMs / 1000.0 * clip.rate();
            double period = frames + gapFrames;
            double position = 0;
            double previousReplay = voice.startMs();
            int key = 0;
            double gain = 0, left = 0, right = 0;
            boolean fresh = true;
            if (voice.fixedRate) {
                // Natural speed: the clip's own frames per output sample, from the exact moment it starts.
                position = Math.max(0, first - startVideo * RATE / 1000.0) * clip.rate() / (double) RATE;
            }
            for (int s = Math.max(0, first); s < total; s++) {
                int b = s / BLOCK;
                double r = replay[b] + (replay[b + 1] - replay[b]) * ((s % BLOCK) / (double) BLOCK);
                if (r >= voice.endMs) {
                    break;
                }
                while (key + 1 < voice.keys.size() && voice.keys.get(key + 1)[0] <= r) {
                    key++;
                }
                double[] k = voice.keys.get(key);
                double[] kn = key + 1 < voice.keys.size() ? voice.keys.get(key + 1) : k;
                double f = kn[0] > k[0] ? Math.max(0, Math.min(1, (r - k[0]) / (kn[0] - k[0]))) : 0;
                double pitch = k[5] + (kn[5] - k[5]) * f;
                // Loudness and panning change slowly: worked out once per block.
                if (fresh || s % BLOCK == 0) {
                    fresh = false;
                    double x = k[1] + (kn[1] - k[1]) * f, y = k[2] + (kn[2] - k[2]) * f, z = k[3] + (kn[3] - k[3]) * f;
                    gain = k[4] + (kn[4] - k[4]) * f;
                    double pan = 0;
                    if (clip.channels() == 1) {
                        listener.at(s * 1000.0 / RATE, cam);
                        double dx, dy, dz;
                        if (voice.relative) {
                            dx = x;
                            dy = y;
                            dz = z;
                            pan = Math.sqrt(dx * dx + dy * dy + dz * dz) > 1e-6 ? dx / Math.sqrt(dx * dx + dy * dy + dz * dz) : 0;
                        } else {
                            dx = x - cam[0];
                            dy = y - cam[1];
                            dz = z - cam[2];
                            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                            if (voice.attenuated) {
                                gain *= Math.max(0, 1 - distance / voice.range);
                            }
                            pan = distance > 1e-6 ? pan(dx / distance, dy / distance, dz / distance, cam) : 0;
                        }
                        // Constant power: as loud wherever it is, about 0.7 in each ear when straight ahead.
                        double angle = (pan + 1) * Math.PI / 4;
                        left = Math.cos(angle);
                        right = Math.sin(angle);
                    } else {
                        // Stereo files are played as they are (the game does not place them either).
                        left = 1;
                        right = 1;
                    }
                }
                if (voice.fixedRate) {
                    if (s > first) {
                        position += pitch * clip.rate() / (double) RATE;
                    }
                } else {
                    position += pitch * Math.max(0, r - previousReplay) / 1000.0 * clip.rate();
                }
                previousReplay = r;
                double at = position;
                if (at >= frames) {
                    if (!voice.looping) {
                        break;
                    }
                    at %= period;
                    if (at >= frames) {
                        continue; // the pause between repeats
                    }
                }
                if (gain <= 0) {
                    continue;
                }
                if (clip.channels() == 1) {
                    double v = clip.sample(at, 0) * gain;
                    out[s * 2] += (float) (v * left);
                    out[s * 2 + 1] += (float) (v * right);
                } else {
                    out[s * 2] += (float) (clip.sample(at, 0) * gain * left);
                    out[s * 2 + 1] += (float) (clip.sample(at, 1) * gain * right);
                }
            }
        }
        limit(out);
        return out;
    }

    /** How far right (+1) or left (-1) a direction is, seen from the camera. */
    static double pan(double dx, double dy, double dz, double[] cam) {
        // right = look x up
        double lx = cam[3], ly = cam[4], lz = cam[5], ux = cam[6], uy = cam[7], uz = cam[8];
        double rx = ly * uz - lz * uy, ry = lz * ux - lx * uz, rz = lx * uy - ly * ux;
        double len = Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (len < 1e-9) {
            return 0;
        }
        return Math.max(-1, Math.min(1, (dx * rx + dy * ry + dz * rz) / len));
    }

    /** Keeps loud moments from clipping: untouched up to 0.8, then rounded off towards 1. */
    static void limit(float[] samples) {
        for (int i = 0; i < samples.length; i++) {
            float v = samples[i];
            float a = Math.abs(v);
            if (a > 0.8F) {
                samples[i] = Math.copySign((float) (0.8 + 0.2 * Math.tanh((a - 0.8) / 0.2)), v);
            }
        }
    }

    /** True if every sample is silent. */
    public static boolean isSilent(float[] samples) {
        for (float v : samples) {
            if (Math.abs(v) > 1e-5F) {
                return false;
            }
        }
        return true;
    }

    /** Writes interleaved stereo samples as a 16-bit WAV file. */
    public static void writeWav(Path file, float[] stereo) throws IOException {
        int dataBytes = stereo.length * 2;
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file), 1 << 16)) {
            ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes()).putInt(36 + dataBytes).put("WAVE".getBytes());
            header.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 2).putInt(RATE)
                    .putInt(RATE * 4).putShort((short) 4).putShort((short) 16);
            header.put("data".getBytes()).putInt(dataBytes);
            out.write(header.array());
            ByteBuffer chunk = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN);
            for (float v : stereo) {
                if (!chunk.hasRemaining()) {
                    out.write(chunk.array(), 0, chunk.position());
                    chunk.clear();
                }
                chunk.putShort((short) Math.round(Math.max(-1, Math.min(1, v)) * 32767));
            }
            out.write(chunk.array(), 0, chunk.position());
        }
    }
}
