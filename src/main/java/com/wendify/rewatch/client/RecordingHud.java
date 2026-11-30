package com.wendify.rewatch.client;

import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.record.Recorder;
import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.Util;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** The small red "recording" badge with its timer, top left. */
public final class RecordingHud {
    private RecordingHud() {
    }

    public static void render(GuiGraphics g, DeltaTracker delta) {
        Recorder r = Recorder.active();
        Minecraft mc = Minecraft.getInstance();
        if (r == null || !Recorder.isRecording() || mc.options.hideGui || !ReWatchConfig.SHOW_RECORDING_HUD.get()
                || ReplaySession.isActive()) {
            return;
        }
        Font font = mc.font;
        String time = ReplaySession.formatTime(r.timeMs()).replaceAll("\\.\\d+$", "");
        String text = "REC  " + time;
        boolean paused = mc.isPaused();
        int w = font.width(text) + 18;
        int x = 4, y = 4;
        g.fill(x, y, x + w, y + 14, 0xA0000000);
        boolean blink = paused || (Util.getMillis() / 500) % 2 == 0;
        int dot = paused ? Theme.TEXT_DIM : Theme.RECORD;
        if (blink) {
            g.fill(x + 4, y + 4, x + 10, y + 10, dot);
        }
        g.drawString(font, text, x + 14, y + 3, paused ? Theme.TEXT_DIM : 0xFFFFFFFF, false);
        if (r.markerCount() > 0) {
            g.drawString(font, "⚑ " + r.markerCount(), x + w + 4, y + 3, Theme.MARKER, true);
        }
    }
}
