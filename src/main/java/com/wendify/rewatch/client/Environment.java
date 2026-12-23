package com.wendify.rewatch.client;

import com.wendify.rewatch.timeline.Timeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.jetbrains.annotations.Nullable;

/**
 * Shows a timeline's time of day and weather instead of the recorded ones. Applied every frame, so the recording's
 * own time and weather packets never get a frame to show through; taken away again when the override is cleared.
 */
public final class Environment {
    @Nullable
    private static ClientLevel savedFor;
    private static float savedRain, savedThunder;
    private static boolean weatherOverridden;

    private Environment() {
    }

    /** The replay closed: forget its world, so it can leave memory. */
    public static void clear() {
        savedFor = null;
        weatherOverridden = false;
    }

    public static void apply(Timeline t) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        if (t.dayTime != null) {
            // Keep the recorded day count; only the time within the day changes.
            long day = Math.floorDiv(level.getDayTime(), 24000L);
            level.setDayTime(day * 24000L + t.dayTime);
        }
        if (t.weather != null) {
            if (!weatherOverridden || savedFor != level) {
                savedFor = level;
                savedRain = level.getRainLevel(1F);
                savedThunder = level.getThunderLevel(1F);
                weatherOverridden = true;
            }
            float rain = t.weather.equals("clear") ? 0F : 1F;
            float thunder = t.weather.equals("thunder") ? 1F : 0F;
            level.setRainLevel(rain);
            level.setThunderLevel(thunder);
        } else if (weatherOverridden) {
            weatherOverridden = false;
            if (savedFor == level) {
                level.setRainLevel(savedRain);
                level.setThunderLevel(savedThunder);
            }
        }
    }
}
