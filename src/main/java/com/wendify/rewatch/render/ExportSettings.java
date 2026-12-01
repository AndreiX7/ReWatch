package com.wendify.rewatch.render;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.wendify.rewatch.ReWatch;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;

/** What the export screen sets up: size, frame rate, quality, encoder and effects. Remembered between exports. */
public final class ExportSettings {
    public enum Encoder {
        AUTO("Auto (fastest available)"),
        X264("H.264 (CPU, x264)"),
        NVENC("H.264 (NVIDIA NVENC)"),
        AMF("H.264 (AMD AMF)"),
        QSV("H.264 (Intel Quick Sync)"),
        X265("H.265 / HEVC (CPU)"),
        PNG("PNG image sequence");

        public final String label;

        Encoder(String label) {
            this.label = label;
        }
    }

    public enum Quality {
        DRAFT("Draft", 28, 2),
        GOOD("Good", 22, 1),
        HIGH("High", 18, 0),
        MASTER("Master", 12, 0);

        public final String label;
        /** x264/x265 CRF, and roughly the CQ/QP of the hardware encoders. */
        public final int crf;
        /** Lower is slower and better: 0 = slow, 1 = medium, 2 = fast. */
        public final int speed;

        Quality(String label, int crf, int speed) {
            this.label = label;
            this.crf = crf;
            this.speed = speed;
        }
    }

    public int width = 1920;
    public int height = 1080;
    public int fps = 60;
    public Quality quality = Quality.HIGH;
    public Encoder encoder = Encoder.AUTO;
    /** Sub-frames blended into each frame (1 = off). */
    public int motionBlur = 1;
    /** How much of each frame's time the shutter is open, 0..1 (0.5 is the film-like 180°). */
    public float shutter = 0.5F;
    /** Keep chat, nametags and other HUD in the video. */
    public boolean includeHud;
    /** Hold each frame until the world around the camera has finished building. */
    public boolean waitForChunks = true;
    /** A 360° video: equirectangular, twice as wide as high, tagged so players let viewers look around. */
    public boolean spherical;
    /** Give the video the sounds of the replay, heard from the camera. */
    public boolean sound = true;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path file() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("rewatch").resolve("export.json");
    }

    public static ExportSettings load() {
        try {
            Path f = file();
            if (Files.exists(f)) {
                ExportSettings s = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), ExportSettings.class);
                if (s != null) {
                    s.sanitize();
                    return s;
                }
            }
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not read the export settings; using defaults", e);
        }
        return new ExportSettings();
    }

    public void save() {
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not save the export settings", e);
        }
    }

    public void sanitize() {
        // Video encoders want even sizes.
        width = Math.max(16, Math.min(7680, width)) & ~1;
        height = Math.max(16, Math.min(4320, height)) & ~1;
        if (spherical) {
            width = Math.max(64, width) & ~3;
            height = width / 2;
        }
        fps = Math.max(1, Math.min(240, fps));
        motionBlur = Math.max(1, Math.min(32, motionBlur));
        shutter = Math.max(0.05F, Math.min(1F, shutter));
        if (quality == null) {
            quality = Quality.HIGH;
        }
        if (encoder == null) {
            encoder = Encoder.AUTO;
        }
    }

    /**
     * The size of each of the six square views a 360° frame is stitched from. The 90° a view covers needs about
     * width / π pixels to match the video's detail; a little more keeps it sharp after resampling, and the view's
     * unused border (see {@link CubeStitcher#VIEW_FOV}) adds the rest.
     */
    public int faceSize() {
        return Math.min(4096, (int) Math.ceil(width / Math.PI * 1.2 * CubeStitcher.SPAN)) & ~1;
    }

    /** How many images are rendered for each frame of the video. */
    public int rendersPerFrame() {
        return motionBlur * (spherical ? 6 : 1);
    }

    public String extension() {
        return encoder == Encoder.PNG ? "" : ".mp4";
    }
}
