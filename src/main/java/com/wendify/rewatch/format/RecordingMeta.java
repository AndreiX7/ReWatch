package com.wendify.rewatch.format;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/** The {@code meta.json} of a recording. Plain fields so Gson can read and write it. */
public final class RecordingMeta {
    public static final int FORMAT_VERSION = 1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public int formatVersion = FORMAT_VERSION;
    public String name = "";
    public String minecraftVersion = "";
    public String neoforgeVersion = "";
    public String rewatchVersion = "";
    /** Mod id to version for every mod loaded while recording. */
    public Map<String, String> mods = new LinkedHashMap<>();
    /** World name in singleplayer, server address in multiplayer. */
    public String world = "";
    public boolean singleplayer;
    /** Wall-clock start, epoch milliseconds. */
    public long startedAt;
    public long durationMs;
    public long packetCount;
    /** Packets the recorder could not encode and left out. */
    public long skippedPackets;
    @Nullable
    public String recorderUuid;
    public String recorderName = "";
    /** The recording player's entity id in the recorded world, so playback can show them as another player. */
    public int recorderEntityId;
    /** True when recording started mid-session and the opening world state was rebuilt from the client's view. */
    public boolean startedMidSession;
    /** Singleplayer only: the save's folder name, so playback can find data other mods keep in the save. */
    @Nullable
    public String saveFolder;
    public List<MarkerEntry> markers = new ArrayList<>();

    public static final class MarkerEntry {
        public long timeMs;
        public String name = "";

        public MarkerEntry() {
        }

        public MarkerEntry(long timeMs, String name) {
            this.timeMs = timeMs;
            this.name = name;
        }
    }

    public String toJson() {
        return GSON.toJson(this);
    }

    public static RecordingMeta fromJson(String json) {
        RecordingMeta meta = GSON.fromJson(json, RecordingMeta.class);
        if (meta.mods == null) {
            meta.mods = new LinkedHashMap<>();
        }
        if (meta.markers == null) {
            meta.markers = new ArrayList<>();
        }
        return meta;
    }
}
