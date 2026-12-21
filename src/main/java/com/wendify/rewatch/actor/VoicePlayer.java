package com.wendify.rewatch.actor;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.MoveBlend;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.VoiceLine;
import com.wendify.rewatch.timeline.WavReader;
import com.wendify.rewatch.timeline.Xform;
import java.nio.ShortBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;
import org.lwjgl.system.MemoryUtil;

/**
 * Plays voice lines in the editor while the replay plays, through OpenAL on the game's own audio context (render
 * thread only). A line sounds from where the replay is in it, at its natural speed and pitch whatever the replay speed
 * (in slow motion it runs ahead of the picture; that is accepted). It stops on pause, on a seek, when the replay
 * leaves the line, and when the line goes away. Positional lines sound from their speaker, with the game's listener
 * (the camera, set by the game's sound engine every frame); the game's master volume applies through that listener.
 */
public final class VoicePlayer {
    /** A jump in replay time this much larger than expected is a seek: lines restart from the new place. */
    private static final double SEEK_SLACK_MS = 250;

    private static final Map<Integer, Playing> PLAYING = new HashMap<>();
    /** OpenAL buffers per file (and "|mono" for the copy positional lines need). */
    private static final Map<String, Integer> BUFFERS = new HashMap<>();
    private static long context;
    private static double lastReplayMs = Double.NaN;
    private static long lastNanos;
    private static boolean broken;

    private static final class Playing {
        final int source;
        final String file;
        final long startMs, trimStartMs, lengthMs;
        final boolean positional;

        Playing(int source, VoiceLine v) {
            this.source = source;
            this.file = v.file;
            this.startMs = v.startMs;
            this.trimStartMs = v.trimStartMs;
            this.lengthMs = v.lengthMs;
            this.positional = v.positional;
        }

        /** The line was moved, trimmed or re-pointed since it started: play it again from the right place. */
        boolean stale(VoiceLine v) {
            return !file.equals(v.file) || startMs != v.startMs || trimStartMs != v.trimStartMs || lengthMs != v.lengthMs
                    || positional != v.positional;
        }
    }

    private VoicePlayer() {
    }

    /**
     * Every frame on the render thread, while a replay is open.
     *
     * @param timeline    the timeline being edited, or null (all lines stop)
     * @param replayMs    the replay time being shown
     * @param playing     true while the replay plays forward (not paused, not scrubbing)
     * @param replaySpeed how fast the replay runs (1 = real time), used to tell playback from seeks
     */
    public static void update(@Nullable Timeline timeline, double replayMs, boolean playing, double replaySpeed) {
        if (broken) {
            return;
        }
        try {
            if (!checkContext()) {
                return;
            }
            long now = System.nanoTime();
            boolean seeked = false;
            if (!Double.isNaN(lastReplayMs)) {
                double expected = (now - lastNanos) / 1e6 * Math.max(0, replaySpeed);
                double moved = replayMs - lastReplayMs;
                seeked = moved < -1 || Math.abs(moved - expected) > SEEK_SLACK_MS + expected * 0.5;
            }
            lastReplayMs = replayMs;
            lastNanos = now;
            ReplaySession session = ReplaySession.current();
            boolean quiet = timeline == null || !playing || ExportJob.isRunning() || session == null
                    || session.isSeeking() || session.isFastForwarding();
            if (quiet || seeked) {
                stopAll();
                if (quiet) {
                    return;
                }
            }
            Set<Integer> seen = new HashSet<>();
            for (VoiceLine v : timeline.voices()) {
                seen.add(v.id);
                Playing p = PLAYING.get(v.id);
                boolean inside = replayMs >= v.startMs && replayMs < v.endMs();
                if (p != null && (!inside || p.stale(v))) {
                    stop(v.id);
                    p = null;
                    if (!inside) {
                        continue;
                    }
                }
                if (!inside) {
                    continue;
                }
                if (p == null) {
                    p = start(v, replayMs);
                    if (p == null) {
                        continue;
                    }
                }
                // A line that has finished (it runs ahead in slow motion) keeps its entry, so it is not started again
                // until the replay leaves it.
                place(timeline, v, p);
            }
            for (Iterator<Integer> it = PLAYING.keySet().iterator(); it.hasNext(); ) {
                int id = it.next();
                if (!seen.contains(id)) {
                    AL10.alSourceStop(PLAYING.get(id).source);
                    AL10.alDeleteSources(PLAYING.get(id).source);
                    it.remove();
                }
            }
        } catch (Throwable t) {
            broken = true;
            ReWatch.LOGGER.warn("Voice line preview stopped working", t);
        }
    }

    /** Stops every line and frees the sound buffers (replay closed, or the files changed). */
    public static void clear() {
        try {
            if (context != 0 && ALC10.alcGetCurrentContext() == context) {
                stopAll();
                for (int buffer : BUFFERS.values()) {
                    AL10.alDeleteBuffers(buffer);
                }
            }
        } catch (Throwable t) {
            ReWatch.LOGGER.debug("Could not free voice line sounds", t);
        }
        PLAYING.clear();
        BUFFERS.clear();
        lastReplayMs = Double.NaN;
        broken = false;
    }

    /** The game's audio context; when it changed (sound device reloaded) the old sources and buffers are gone. */
    private static boolean checkContext() {
        long current = ALC10.alcGetCurrentContext();
        if (current == 0) {
            PLAYING.clear();
            BUFFERS.clear();
            context = 0;
            return false;
        }
        if (current != context) {
            PLAYING.clear();
            BUFFERS.clear();
            context = current;
        }
        return true;
    }

    private static void stopAll() {
        for (Playing p : PLAYING.values()) {
            AL10.alSourceStop(p.source);
            AL10.alDeleteSources(p.source);
        }
        PLAYING.clear();
    }

    private static void stop(int id) {
        Playing p = PLAYING.remove(id);
        if (p != null) {
            AL10.alSourceStop(p.source);
            AL10.alDeleteSources(p.source);
        }
    }

    @Nullable
    private static Playing start(VoiceLine v, double replayMs) {
        int buffer = buffer(v, v.positional);
        if (buffer == 0) {
            return null;
        }
        AL10.alGetError(); // errors are sticky: start from none, so the checks below see only ours
        int source = AL10.alGenSources();
        if (AL10.alGetError() != AL10.AL_NO_ERROR || source == 0) {
            return null; // out of sources: the game's own sounds have them all
        }
        AL10.alSourcei(source, AL10.AL_BUFFER, buffer);
        AL10.alSourcei(source, AL10.AL_LOOPING, AL10.AL_FALSE);
        AL10.alSourcef(source, AL10.AL_PITCH, 1f);
        AL10.alSourcef(source, AL10.AL_MAX_GAIN, 2f);
        if (v.positional) {
            // As the game places its sounds: linear fall-off out to the range.
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
            AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 1f);
            AL10.alSourcef(source, AL10.AL_REFERENCE_DISTANCE, 0f);
            AL10.alSourcef(source, AL10.AL_MAX_DISTANCE, (float) (VoiceMix.RANGE * Math.max(1, v.gain)));
        } else {
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
            AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f);
            AL10.alSource3f(source, AL10.AL_POSITION, 0f, 0f, 0f);
        }
        double offsetMs = replayMs - v.startMs + Math.max(0, v.trimStartMs);
        AL10.alSourcef(source, AL11.AL_SEC_OFFSET, (float) (Math.max(0, offsetMs) / 1000.0));
        Playing p = new Playing(source, v);
        PLAYING.put(v.id, p);
        Minecraft mc = Minecraft.getInstance();
        place(null, v, p);
        AL10.alSourcef(source, AL10.AL_GAIN, gain(mc, v));
        AL10.alSourcePlay(source);
        AL10.alGetError(); // nothing of ours is left for the game's own error checks to report
        return p;
    }

    private static float gain(Minecraft mc, VoiceLine v) {
        // The master volume is the listener's gain (the game sets it); the Voice slider applies here.
        return (float) Math.max(0, Math.min(2, v.gain * mc.options.getSoundSourceVolume(SoundSource.VOICE)));
    }

    /** Volume and, for positional lines, where the speaker is now. */
    private static void place(@Nullable Timeline timeline, VoiceLine v, Playing p) {
        Minecraft mc = Minecraft.getInstance();
        AL10.alSourcef(p.source, AL10.AL_GAIN, gain(mc, v));
        if (!v.positional || timeline == null) {
            return;
        }
        double[] at = speakerPlace(mc, timeline, v);
        if (at != null) {
            AL10.alSource3f(p.source, AL10.AL_POSITION, (float) at[0], (float) at[1], (float) at[2]);
        } else {
            // Nobody to hear it from (no speaker, or not in the world): from the camera, so it is still heard.
            Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
            AL10.alSource3f(p.source, AL10.AL_POSITION, (float) cam.x, (float) cam.y, (float) cam.z);
        }
    }

    @Nullable
    private static double[] speakerPlace(Minecraft mc, Timeline timeline, VoiceLine v) {
        Actor a = v.speaker(timeline);
        if (a == null || a.entity == null || mc.level == null) {
            return null;
        }
        Entity e = mc.level.getEntities().get(a.entity);
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        if (e != null && !e.isRemoved()) {
            Vec3 eye = e.getEyePosition(partial);
            return new double[] {eye.x, eye.y, eye.z};
        }
        if (a.kind == Actor.Kind.PUPPET && !Double.isNaN(lastReplayMs)) {
            Xform x = MoveBlend.at(a.move().keys(), lastReplayMs);
            if (x != null) {
                return new double[] {x.x(), x.y() + 1.62, x.z()};
            }
        }
        return null;
    }

    /** The line's file as an OpenAL buffer of 16-bit samples (mono for positional lines), made once per file. */
    private static int buffer(VoiceLine v, boolean mono) {
        String key = v.file + (mono ? "|mono" : "");
        Integer known = BUFFERS.get(key);
        if (known != null) {
            return known;
        }
        WavReader.Audio audio = VoiceAssets.load(v);
        if (audio == null || audio.frames() == 0) {
            return 0;
        }
        float[] samples;
        int channels;
        if (mono || audio.channels() > 2) {
            samples = audio.mono();
            channels = 1;
        } else {
            samples = audio.samples();
            channels = audio.channels();
        }
        AL10.alGetError();
        int buffer = AL10.alGenBuffers();
        ShortBuffer data = MemoryUtil.memAllocShort(samples.length);
        try {
            for (float s : samples) {
                data.put((short) Math.round(Math.max(-1f, Math.min(1f, s)) * 32767f));
            }
            data.flip();
            AL10.alBufferData(buffer, channels == 1 ? AL10.AL_FORMAT_MONO16 : AL10.AL_FORMAT_STEREO16, data, audio.sampleRate());
        } finally {
            MemoryUtil.memFree(data);
        }
        if (AL10.alGetError() != AL10.AL_NO_ERROR) {
            AL10.alDeleteBuffers(buffer);
            return 0;
        }
        BUFFERS.put(key, buffer);
        return buffer;
    }
}
