package com.wendify.rewatch.actor;

import com.wendify.rewatch.render.SoundMix;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.MoveBlend;
import com.wendify.rewatch.timeline.TimeMap;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.VoiceLine;
import com.wendify.rewatch.timeline.WavReader;
import com.wendify.rewatch.timeline.Xform;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The voice lines of one export: follows where each positional line's speaker is while rendering (every game tick)
 * and where the camera is (every video frame), then mixes the lines into the soundtrack at their natural speed.
 */
public final class VoiceExport {
    private final Minecraft mc = Minecraft.getInstance();
    private final List<VoiceLine> lines = new ArrayList<>();
    private final Timeline timeline;
    private final long rangeStartMs, rangeEndMs;
    @Nullable
    private final Path voicesDir;
    private final SoundMix.Listener listener;
    /** Speaker places {replayMs, x, y, z} per positional line id. */
    private final Map<Integer, List<double[]>> places = new HashMap<>();

    /** @param timeline the export's own copy of the timeline (it must not change while exporting) */
    public VoiceExport(Timeline timeline, long rangeStartMs, long rangeEndMs, int fps) {
        this.timeline = timeline;
        this.rangeStartMs = rangeStartMs;
        this.rangeEndMs = rangeEndMs;
        this.listener = new SoundMix.Listener(fps);
        for (VoiceLine v : timeline.voices()) {
            if (v.endMs() > rangeStartMs && v.startMs < rangeEndMs && v.lengthMs > 0) {
                lines.add(v);
            }
        }
        ReplaySession session = ReplaySession.current();
        this.voicesDir = session == null ? null : VoiceAssets.voicesDir(session.file());
    }

    public boolean isEmpty() {
        return lines.isEmpty() || voicesDir == null;
    }

    /** Every game tick while frames are rendered: where each speaking actor is at this replay time. */
    public void tick(double replayMs) {
        for (VoiceLine v : lines) {
            if (!v.positional) {
                continue;
            }
            // From a tick before the line on, with no end: sped up, the line (natural speed in video time) is still
            // talking long after the replay passes its end. One small entry per tick, so this costs nothing.
            if (replayMs < v.startMs - 50) {
                continue;
            }
            double[] p = speakerPlace(v, replayMs);
            if (p != null) {
                places.computeIfAbsent(v.id, k -> new ArrayList<>()).add(new double[] {replayMs, p[0], p[1], p[2]});
            }
        }
    }

    /** Where a line's speaker's mouth is: puppets from their Move lane, recorded entities from the world. */
    @Nullable
    private double[] speakerPlace(VoiceLine v, double replayMs) {
        Actor a = v.speaker(timeline);
        if (a == null) {
            return null;
        }
        Entity e = mc.level == null || a.entity == null ? null : mc.level.getEntities().get(a.entity);
        if (a.kind == Actor.Kind.PUPPET) {
            Xform x = MoveBlend.at(a.move().keys(), replayMs);
            if (x != null) {
                double eye = e != null ? e.getEyeHeight() : 1.62;
                return new double[] {x.x(), x.y() + eye, x.z()};
            }
        }
        if (e == null || e.isRemoved()) {
            return null;
        }
        Vec3 eye = e.getEyePosition();
        return new double[] {eye.x, eye.y, eye.z};
    }

    /** At each video frame (with the other sounds' frame): where the camera is and which way it looks. */
    public void frame() {
        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 p = camera.getPosition();
        var look = camera.getLookVector();
        var up = camera.getUpVector();
        listener.add(p.x, p.y, p.z, look.x(), look.y(), look.z(), up.x(), up.y(), up.z());
    }

    /** Mixes the lines on top of the game sounds' mix ({@code base}, may be null); off the game thread is fine. */
    public float[] mixOnto(@Nullable float[] base, TimeMap map, double durationMs) {
        List<SoundMix.Voice> voices = new ArrayList<>();
        if (voicesDir != null) {
            for (VoiceLine v : lines) {
                WavReader.Audio audio = VoiceAssets.load(voicesDir, v);
                if (audio == null) {
                    continue;
                }
                SoundMix.Voice voice = VoiceMix.voice(v, audio, rangeStartMs, places.get(v.id));
                if (voice != null) {
                    voices.add(voice);
                }
            }
        }
        return SoundMix.mixOnto(base, voices, listener, map::replayTimeAt, map::videoTimeAt, durationMs);
    }
}
