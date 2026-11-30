package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.Keybinds;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Marker;
import com.wendify.rewatch.timeline.Timeline;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

/**
 * What a replay shows while flying around: a slim progress bar with the keyframes, markers and export range, the time
 * and state, and the most useful keys. Hidden with F1, in the editor (which has the full timeline) and while exporting.
 */
public final class ReplayHud {
    private ReplayHud() {
    }

    /** How far chat moves up while the bar is shown, so the two do not overlap. */
    public static final int CHAT_LIFT = 18;

    public static boolean isShown() {
        Minecraft mc = Minecraft.getInstance();
        ReplaySession session = ReplaySession.current();
        return session != null && session.isLoaded() && !mc.options.hideGui && !ExportJob.isRunning()
                && !(mc.screen instanceof EditorScreen) && !(mc.screen instanceof ExportScreen);
    }

    public static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        ReplaySession session = ReplaySession.current();
        if (!isShown()) {
            return;
        }
        EditorState editor = EditorState.get();
        Timeline t = editor.timeline();
        Font font = mc.font;
        int w = g.guiWidth(), h = g.guiHeight();

        int barW = Math.min(420, w - 40);
        int x = (w - barW) / 2, y = h - 30;
        long duration = Math.max(1, session.durationMs());

        // State and time, above the bar.
        String state;
        int stateColor;
        if (editor.isPreviewing()) {
            state = Component.translatable("rewatch.hud.preview").getString();
            stateColor = Theme.PLAYHEAD;
        } else if (session.isFastForwarding()) {
            state = Component.translatable("rewatch.editor.seeking").getString();
            stateColor = Theme.WARNING;
        } else if (session.isPaused()) {
            state = "❚❚";
            stateColor = Theme.TEXT;
        } else {
            state = "▶";
            stateColor = Theme.SPEED;
        }
        String time = ReplaySession.formatTime(session.timeMs()) + " / " + ReplaySession.formatTime(duration);
        String speed = session.speed() == 1.0 ? "" : "  " + EditorScreen.formatSpeed(session.speed());
        g.fill(x - 4, y - 14, x + barW + 4, y + 10, Theme.withAlpha(0x0E1117, 0xA8));
        g.drawString(font, state, x, y - 11, stateColor, false);
        g.drawString(font, time + speed, x + font.width(state) + 6, y - 11, Theme.TEXT, false);
        Entity spectating = session.camera().spectating();
        if (spectating != null) {
            Component s = Component.translatable("rewatch.hud.spectating", spectating.getDisplayName());
            g.drawString(font, s, x + barW - font.width(s), y - 11, Theme.MARKER, false);
        } else if (t.keyframes().size() > 0) {
            Component s = Component.translatable("rewatch.hud.keyframes", t.keyframes().size(), t.name);
            g.drawString(font, s, x + barW - font.width(s), y - 11, Theme.TEXT_DIM, false);
        }

        // The bar.
        int by = y + 1;
        g.fill(x, by, x + barW, by + 4, Theme.TRACK);
        if (t.inMs != null || t.outMs != null) {
            int a = x + (int) (barW * t.rangeStart() / (double) duration);
            int b = x + (int) (barW * t.rangeEnd(duration) / (double) duration);
            g.fill(a, by - 1, b, by + 5, Theme.RANGE);
        }
        int px = x + (int) Math.round(barW * Math.min(1, session.timeMs() / duration));
        g.fill(x, by, px, by + 4, Theme.ACCENT_DARK);
        for (Marker m : t.markers()) {
            int mx = x + (int) (barW * m.timeMs() / (double) duration);
            g.fill(mx, by - 2, mx + 1, by + 6, Theme.MARKER);
        }
        for (Keyframe k : t.keyframes()) {
            int kx = x + (int) (barW * k.timeMs / (double) duration);
            Theme.diamond(g, kx, by + 2, 2, Theme.KEYFRAME);
        }
        g.fill(px, by - 2, px + 1, by + 6, Theme.PLAYHEAD);

        // Keys.
        String hints = hint(Keybinds.EDIT_MODE, "rewatch.hud.hint.editor") + "   " + hint(Keybinds.PLAY_PAUSE, "rewatch.hud.hint.play")
                + "   " + hint(Keybinds.ADD_KEYFRAME, "rewatch.hud.hint.keyframe") + "   " + hint(Keybinds.PREVIEW_PATH, "rewatch.hud.hint.preview")
                + "   " + hint(Keybinds.EXPORT, "rewatch.hud.hint.export");
        g.drawCenteredString(font, hints, w / 2, by + 7, Theme.TEXT_FAINT);

        // Roll and zoom, when changed.
        if (editor.isPreviewing()) {
            return;
        }
        float roll = session.camera().roll();
        float fov = session.camera().fovOrNaN();
        int iy = 6;
        if (Math.abs(roll) > 0.01) {
            g.drawString(font, Component.translatable("rewatch.hud.roll", String.format(java.util.Locale.ROOT, "%.1f°", roll)), 6, iy, Theme.TEXT_DIM, true);
            iy += 10;
        }
        if (!Float.isNaN(fov)) {
            g.drawString(font, Component.translatable("rewatch.hud.fov", String.format(java.util.Locale.ROOT, "%.0f", fov)), 6, iy, Theme.TEXT_DIM, true);
        }
    }

    private static String hint(KeyMapping key, String label) {
        return key.getTranslatedKeyMessage().getString() + " " + Component.translatable(label).getString();
    }
}
