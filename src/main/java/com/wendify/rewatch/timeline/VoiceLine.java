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
        return v;
    }
}
