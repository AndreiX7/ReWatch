package com.wendify.rewatch.timeline;

import org.jetbrains.annotations.Nullable;

/**
 * A recorded or imported voice line on the Audio lane: a WAV file in the recording's asset folder, played from a
 * replay time at its natural speed and pitch (slow motion does not stretch voices), optionally spoken by an actor.
 */
public final class VoiceLine {
    public final int id;
    /** File name inside {@code <recording>.assets/voices/}. */
    public String file;
    public String name;
    /** Replay time the line starts at. */
    public long startMs;
    /** Played length (ms) and where in the file it starts (ms); filled from the file on import. */
    public long lengthMs;
    public long trimStartMs;
    /** The actor who says it (lip sync, and where the sound comes from), or -1. */
    public int actorId = -1;
    /** Volume, 0..2. */
    public double gain = 1;
    /** Heard from the speaker's place (louder when the camera is near), rather than flat. */
    public boolean positional;
    /** Lip-sync settings for this line (see {@link LipSync.Settings}). */
    public double lipSensitivity = 0.5;
    public double lipOpen = 0.12;
    public double lipRound = 0.5;
    public int lipHoldMs = LipSync.Settings.DEFAULT.minHoldMs();
    /** Listen only to the speech band when lip syncing, so music and rumble move the mouth less. */
    public boolean voiceFilter = true;
    /** Lip sync has been run for this line: changing its settings redoes the mouth keys at once. */
    public boolean lipSynced;

    public VoiceLine(int id, String file, String name, long startMs, long lengthMs) {
        this.id = id;
        this.file = file;
        this.name = name;
        this.startMs = startMs;
        this.lengthMs = lengthMs;
    }

    public long endMs() {
        return startMs + lengthMs;
    }

    /** This line's lip-sync settings. */
    public LipSync.Settings lipSettings() {
        LipSync.Settings d = LipSync.Settings.DEFAULT;
        double open = Math.max(0.02, Math.min(0.6, lipOpen));
        return new LipSync.Settings(d.windowMs(), d.hopMs(), lipSensitivity, open, open * 0.6, d.attackMs(),
                d.releaseMs(), d.openLevel(), lipRound, Math.max(0, lipHoldMs));
    }

    @Nullable
    public Actor speaker(Timeline t) {
        return actorId < 0 ? null : t.actor(actorId);
    }

    VoiceLine copy() {
        VoiceLine v = new VoiceLine(id, file, name, startMs, lengthMs);
        v.trimStartMs = trimStartMs;
        v.actorId = actorId;
        v.gain = gain;
        v.positional = positional;
        v.lipSensitivity = lipSensitivity;
        v.lipOpen = lipOpen;
        v.lipRound = lipRound;
        v.lipHoldMs = lipHoldMs;
        v.voiceFilter = voiceFilter;
        v.lipSynced = lipSynced;
        return v;
    }
}
