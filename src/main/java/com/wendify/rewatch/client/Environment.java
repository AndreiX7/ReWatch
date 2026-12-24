package com.wendify.rewatch.client;

import com.wendify.rewatch.mixin.LevelWeatherAccessor;
import com.wendify.rewatch.timeline.Timeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.GameRules;
import org.jetbrains.annotations.Nullable;

/**
 * Shows a timeline's time of day and weather instead of the recorded ones. Applied every frame, so the recording's
 * own time and weather packets never get a frame to show through; taken away again when the override is cleared.
 */
public final class Environment {
    /** What the recording itself says, while the timeline's own time or weather stands in for it. */
    @Nullable
    private static ClientLevel shownIn;
    private static boolean dayShown, weatherShown;
    private static long recordedDay, shownDay;
    private static float recordedRain, recordedThunder, shownRain, shownThunder;

    private Environment() {
    }

    /** The replay closed: forget its world, so it can leave memory. */
    public static void clear() {
        shownIn = null;
        dayShown = weatherShown = false;
    }

    /** Every frame: shows the timeline's time and weather, or the recorded ones where it has none. */
    public static void apply(Timeline t) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        takeAway(level);
        dayShown = t.dayTime != null;
        weatherShown = t.weather != null;
        if (dayShown) {
            shownDay = t.dayTime;
        }
        if (weatherShown) {
            shownRain = t.weather.equals("clear") ? 0F : 1F;
            shownThunder = t.weather.equals("thunder") ? 1F : 0F;
        }
        show(level);
    }

    /**
     * Runs something that changes or keeps the world's own time and weather (a recorded packet, a snapshot) with the
     * recorded ones in place, so that the timeline's never end up in a snapshot and are never put back as recorded.
     */
    public static void withRecorded(Runnable action) {
        ClientLevel level = Minecraft.getInstance().level;
        boolean shown = level != null && level == shownIn;
        if (shown) {
            takeAway(level);
        }
        try {
            action.run();
        } finally {
            // A packet can bring a new world: that one gets the timeline's time and weather with the next frame.
            if (shown && Minecraft.getInstance().level == level) {
                show(level);
            }
        }
    }

    private static void show(ClientLevel level) {
        shownIn = dayShown || weatherShown ? level : null;
        if (dayShown) {
            // Keep the recorded day count; only the time within the day changes.
            recordedDay = level.getDayTime();
            setDay(level, Math.floorDiv(recordedDay, 24000L) * 24000L + shownDay);
        }
        if (weatherShown) {
            recordedRain = level.getRainLevel(1F);
            recordedThunder = ((LevelWeatherAccessor) level).rewatch$thunderLevel();
            level.setRainLevel(shownRain);
            level.setThunderLevel(shownThunder);
        }
    }

    private static void takeAway(ClientLevel level) {
        if (level == shownIn) {
            if (dayShown) {
                // The time that has passed since then has passed in the recording too.
                long written = Math.floorDiv(recordedDay, 24000L) * 24000L + shownDay;
                setDay(level, recordedDay + level.getDayTime() - written);
            }
            if (weatherShown) {
                level.setRainLevel(recordedRain);
                level.setThunderLevel(recordedThunder);
            }
        }
        shownIn = null;
    }

    /** Sets the time without starting a day cycle the recording has stopped (a negative time means it stands still). */
    private static void setDay(ClientLevel level, long day) {
        level.setDayTime(level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT) || day <= 0 ? day : -day);
    }
}
