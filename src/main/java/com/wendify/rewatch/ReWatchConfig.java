package com.wendify.rewatch;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Client settings, editable in-game from the mod list (Mods > ReWatch > Config) or in config/rewatch-client.toml. */
public final class ReWatchConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue AUTO_RECORD_SINGLEPLAYER;
    public static final ModConfigSpec.BooleanValue AUTO_RECORD_MULTIPLAYER;
    public static final ModConfigSpec.BooleanValue RECORD_CHAT;
    public static final ModConfigSpec.BooleanValue PAUSE_WITH_GAME;
    public static final ModConfigSpec.BooleanValue SHOW_RECORDING_HUD;
    public static final ModConfigSpec.ConfigValue<String> FFMPEG_PATH;
    public static final ModConfigSpec.BooleanValue FIRST_RUN_TIPS;
    public static final ModConfigSpec.DoubleValue CAMERA_SPEED;
    public static final ModConfigSpec.DoubleValue CAMERA_SMOOTHING;
    public static final ModConfigSpec.BooleanValue CAMERA_INSTANT_STOP;
    public static final ModConfigSpec.IntValue SNAPSHOT_INTERVAL_SECONDS;
    public static final ModConfigSpec.BooleanValue DOF_PREVIEW;
    public static final ModConfigSpec.BooleanValue GRADE_PREVIEW;
    public static final ModConfigSpec.ConfigValue<String> FOLDED_SECTIONS;
    public static final ModConfigSpec.BooleanValue ADVANCED_POSING;
    public static final ModConfigSpec.DoubleValue EXPORT_MS_PER_MEGAPIXEL;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("recording");
        AUTO_RECORD_SINGLEPLAYER = b.comment("Start recording automatically whenever you join a singleplayer world.")
                .define("autoRecordSingleplayer", false);
        AUTO_RECORD_MULTIPLAYER = b.comment("Start recording automatically whenever you join a server.")
                .define("autoRecordMultiplayer", false);
        RECORD_CHAT = b.comment("Record chat messages (they can still be hidden when exporting).")
                .define("recordChat", true);
        PAUSE_WITH_GAME = b.comment("In singleplayer, leave out the time the game is paused.")
                .define("pauseWithGame", true);
        SHOW_RECORDING_HUD = b.comment("Show the red recording indicator and timer.")
                .define("showRecordingHud", true);
        b.pop();
        b.push("replay");
        CAMERA_SPEED = b.comment("Free camera flying speed multiplier.")
                .defineInRange("cameraSpeed", 1.0, 0.05, 20.0);
        CAMERA_SMOOTHING = b.comment("Smooth (cinematic) free camera movement: 0 is direct, 0.9 is very smooth.")
                .defineInRange("cameraSmoothing", 0.0, 0.0, 0.95);
        CAMERA_INSTANT_STOP = b.comment("The free camera flies at full speed while a key is held and stops the moment it is let go (off: it speeds up and drifts to a halt, like creative flight).")
                .define("cameraInstantStop", true);
        SNAPSHOT_INTERVAL_SECONDS = b.comment("How often playback keeps a world snapshot for fast seeking backwards (seconds; 0 turns it off).")
                .defineInRange("snapshotIntervalSeconds", 30, 0, 600);
        DOF_PREVIEW = b.comment("Show depth of field (focus blur) while editing. Exported videos always have it.")
                .define("depthOfFieldPreview", true);
        GRADE_PREVIEW = b.comment("Show the colour grade while editing. Previews and exported videos always have it.")
                .define("gradePreview", true);
        FOLDED_SECTIONS = b.comment("Editor panel sections that are folded (comma-separated ids).")
                .define("foldedSections", "");
        ADVANCED_POSING = b.comment("Show the advanced posing controls (easing, replace / add, amount, degrees, pin) instead of the simple ones.")
                .define("advancedPosing", false);
        FIRST_RUN_TIPS = b.comment("Show the quick tips the first time the editor opens.")
                .define("firstRunTips", true);
        b.pop();
        b.push("export");
        FFMPEG_PATH = b.comment("Full path to ffmpeg(.exe). Leave empty to look in rewatch/ffmpeg and on the PATH.")
                .define("ffmpegPath", "");
        EXPORT_MS_PER_MEGAPIXEL = b.comment("How fast the last exports rendered (milliseconds per megapixel image), for the time estimate. Set by ReWatch.")
                .defineInRange("msPerMegapixel", 0.0, 0.0, 1_000_000.0);
        b.pop();
        SPEC = b.build();
    }

    private ReWatchConfig() {
    }
}
