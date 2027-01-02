package com.wendify.rewatch.render;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.mixin.SoundEngineAccessor;
import com.wendify.rewatch.mixin.SoundManagerAccessor;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.TimeMap;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Writes down every sound the game plays while a video is exported (instead of playing it), with the replay time,
 * where it was and how loud; and where the camera was at every frame. Once the video is done, {@link SoundMix} turns
 * that into the soundtrack. Sounds keep the game's own volume sliders (blocks, hostile creatures, weather...);
 * music is left out.
 */
public final class SoundCapture {
    @Nullable
    private static SoundCapture active;

    private final Minecraft mc = Minecraft.getInstance();
    private final SoundMix.Listener listener;
    private final List<Played> played = new ArrayList<>();
    private final List<Played> ticking = new ArrayList<>();
    private final Map<ResourceLocation, CompletableFuture<SoundMix.Clip>> clips = new HashMap<>();
    /** Sounds are only kept while frames are being rendered; before that (seeking, warming up) they are dropped. */
    private boolean listening;

    private static final class Played {
        final SoundInstance instance;
        final ResourceLocation file;
        final boolean looping, attenuated, relative;
        final double gapMs, range, startMs;
        final List<double[]> keys = new ArrayList<>();
        double endMs = Double.POSITIVE_INFINITY;

        Played(SoundInstance instance, ResourceLocation file, boolean looping, double gapMs, boolean attenuated, boolean relative,
                double range, double startMs) {
            this.instance = instance;
            this.file = file;
            this.looping = looping;
            this.gapMs = gapMs;
            this.attenuated = attenuated;
            this.relative = relative;
            this.range = range;
            this.startMs = startMs;
        }
    }

    private SoundCapture(int fps) {
        this.listener = new SoundMix.Listener(fps);
    }

    /** Starts listening for an export at this frame rate. */
    static SoundCapture start(int fps) {
        active = new SoundCapture(fps);
        return active;
    }

    /** Sounds play normally again. What was written down stays with this capture. */
    void stop() {
        if (active == this) {
            active = null;
        }
        listening = false;
        ticking.clear();
    }

    /** While true, the game plays no sounds: they all come here. */
    public static boolean isActive() {
        return active != null;
    }

    void setListening(boolean listening) {
        if (listening && !this.listening) {
            this.listening = true;
            takeLoops();
        }
        this.listening = listening;
    }

    /** What already hums along when the video begins (an engine, a minecart) is not started again, so it is taken now. */
    private void takeLoops() {
        try {
            SoundEngine engine = ((SoundManagerAccessor) mc.getSoundManager()).rewatch$soundEngine();
            for (SoundInstance sound : List.copyOf(((SoundEngineAccessor) engine).rewatch$playing().keySet())) {
                if (sound.isLooping() && !(sound instanceof TickableSoundInstance t && t.isStopped())) {
                    write(mc.getSoundManager(), sound);
                }
            }
        } catch (RuntimeException e) {
            ReWatch.LOGGER.debug("Could not take the sounds already playing for the video", e);
        }
    }

    /** Whether a sound of this video is still going on. */
    public static boolean isPlaying(SoundInstance sound) {
        SoundCapture capture = active;
        if (capture == null) {
            return false;
        }
        double now = now();
        for (int i = capture.played.size() - 1; i >= 0; i--) {
            Played p = capture.played.get(i);
            if (p.instance == sound) {
                if (p.endMs <= now || p.looping) {
                    return p.endMs > now;
                }
                CompletableFuture<SoundMix.Clip> clip = capture.clips.get(p.file);
                if (clip == null || !clip.isDone() || clip.isCompletedExceptionally()) {
                    return clip != null && !clip.isDone();
                }
                SoundMix.Clip c = clip.join();
                return (now - p.startMs) / 1000.0 * pitch(sound) < c.frames() / (double) c.rate();
            }
        }
        return false;
    }

    private static double now() {
        ReplaySession session = ReplaySession.current();
        return session == null ? 0 : session.timeMs();
    }

    /** The game wants to play a sound (from {@code SoundEngineMixin}). */
    public static void onPlay(SoundEngine engine, SoundManager manager, SoundInstance sound) {
        SoundCapture capture = active;
        if (capture == null || !capture.listening) {
            return;
        }
        try {
            capture.take(engine, manager, sound);
        } catch (Throwable t) {
            ReWatch.LOGGER.debug("Could not take a sound for the video", t);
        }
    }

    private void take(SoundEngine engine, SoundManager manager, SoundInstance instance) {
        // Mods get to change or cancel the sound, as when it plays.
        instance = net.neoforged.neoforge.client.ClientHooks.playSound(engine, instance);
        write(manager, instance);
    }

    private void write(SoundManager manager, @Nullable SoundInstance instance) {
        if (instance == null || !instance.canPlaySound()) {
            return;
        }
        WeighedSoundEvents events = instance.resolve(manager);
        Sound sound = instance.getSound();
        if (events == null || sound == null || sound == SoundManager.EMPTY_SOUND || sound == SoundManager.INTENTIONALLY_EMPTY_SOUND) {
            return;
        }
        SoundSource source = instance.getSource();
        // Music belongs to the person watching, not to the recording; menu clicks are not part of the world.
        if (source == SoundSource.MUSIC || source == SoundSource.MASTER && instance.isRelative()) {
            return;
        }
        float volume = instance.getVolume();
        float gain = gain(volume, source);
        if (gain <= 0 && !instance.canStartSilent()) {
            return;
        }
        double range = Math.max(volume, 1.0F) * sound.getAttenuationDistance();
        boolean attenuated = instance.getAttenuation() == SoundInstance.Attenuation.LINEAR;
        Played p = new Played(instance, sound.getPath(), instance.isLooping(), instance.getDelay() * 50.0, attenuated,
                instance.isRelative(), range, now());
        p.keys.add(new double[] {p.startMs, instance.getX(), instance.getY(), instance.getZ(), gain, pitch(instance)});
        played.add(p);
        clip(sound.getPath());
        if (instance instanceof TickableSoundInstance) {
            ticking.add(p);
        }
    }

    private float gain(float volume, SoundSource source) {
        float category = source == SoundSource.MASTER ? 1F : mc.options.getSoundSourceVolume(source);
        return Mth.clamp(volume * category, 0F, 1F);
    }

    private static float pitch(SoundInstance instance) {
        return Mth.clamp(instance.getPitch(), 0.5F, 2.0F);
    }

    /** Every game tick while rendering: sounds that move or change (minecarts, bees, elytra wind) are followed. */
    void tick() {
        if (!listening) {
            return;
        }
        double now = now();
        for (Iterator<Played> it = ticking.iterator(); it.hasNext(); ) {
            Played p = it.next();
            TickableSoundInstance t = (TickableSoundInstance) p.instance;
            boolean stop = !t.canPlaySound();
            if (!stop) {
                t.tick();
                stop = t.isStopped();
            }
            if (stop) {
                p.endMs = now;
                it.remove();
                continue;
            }
            p.keys.add(new double[] {now, t.getX(), t.getY(), t.getZ(), gain(t.getVolume(), t.getSource()), pitch(t)});
            // A sound that plays once is over when its file is: stop following it then.
            CompletableFuture<SoundMix.Clip> clip = clips.get(p.file);
            if (!p.looping && clip != null && clip.isDone() && !clip.isCompletedExceptionally()) {
                SoundMix.Clip c = clip.join();
                if ((now - p.startMs) / 1000.0 * 0.5 > c.frames() / (double) c.rate()) {
                    it.remove();
                }
            }
        }
    }

    /** At each video frame: where the camera is and which way it looks. */
    void frame() {
        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 p = camera.getPosition();
        var look = camera.getLookVector();
        var up = camera.getUpVector();
        listener.add(p.x, p.y, p.z, look.x(), look.y(), look.z(), up.x(), up.y(), up.z());
    }

    public int soundCount() {
        return played.size();
    }

    /** Starts reading a sound file in the background (once per file). */
    private CompletableFuture<SoundMix.Clip> clip(ResourceLocation file) {
        return clips.computeIfAbsent(file, f -> CompletableFuture.supplyAsync(() -> decode(f), Util.nonCriticalIoPool()));
    }

    private SoundMix.Clip decode(ResourceLocation file) {
        try (InputStream in = mc.getResourceManager().open(file); JOrbisAudioStream ogg = new JOrbisAudioStream(in)) {
            FloatArrayList samples = new FloatArrayList();
            while (ogg.readChunk(samples::add)) {
                // reads the whole file
            }
            return new SoundMix.Clip(samples.toFloatArray(), Math.max(1, ogg.getFormat().getChannels()),
                    Math.round(ogg.getFormat().getSampleRate()));
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not read sound {} for the video: {}", file, e.toString());
            return new SoundMix.Clip(new float[0], 1, SoundMix.RATE);
        }
    }

    /** Mixes everything written down into the soundtrack (off the game thread). */
    float[] mix(TimeMap timeMap, double durationMs) {
        List<SoundMix.Voice> voices = new ArrayList<>(played.size());
        for (Played p : played) {
            SoundMix.Clip clip = clip(p.file).join();
            SoundMix.Voice v = new SoundMix.Voice(clip, p.looping, p.gapMs, p.attenuated, p.relative, p.range);
            for (double[] k : p.keys) {
                v.key(k[0], k[1], k[2], k[3], k[4], k[5]);
            }
            v.end(p.endMs);
            voices.add(v);
        }
        return SoundMix.mix(voices, listener, timeMap::replayTimeAt, timeMap::videoTimeAt, durationMs);
    }
}
