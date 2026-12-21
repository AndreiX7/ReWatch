package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Icons;
import com.wendify.rewatch.client.ui.StudioButton;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.render.RenderQueue;
import com.wendify.rewatch.replay.ReplaySession;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Shown when the render queue has finished: each job's file, how long it took, and whether it worked. */
public final class QueueSummaryScreen extends Screen {
    private static final int BAR = 20, ROW = 22, FOOT = 28;

    private final RenderQueue.Run run;
    private final Path folder;
    private int px, py, pw, ph, listY, visible;
    private int scroll;

    public QueueSummaryScreen(RenderQueue.Run run, Path folder) {
        super(Component.translatable("rewatch.export.queue.summary.title"));
        this.run = run;
        this.folder = folder;
    }

    @Override
    protected void init() {
        pw = Math.min(420, width - 16);
        int want = BAR + 22 + run.size() * ROW + FOOT + 6;
        ph = Math.min(height - 16, want);
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        listY = py + BAR + 20;
        visible = Math.max(1, (py + ph - FOOT - 4 - listY) / ROW);
        scroll = Math.max(0, Math.min(scroll, run.size() - visible));
        addRenderableWidget(new StudioButton(px + pw - 4 - 14, py + (BAR - 14) / 2, 14, 14, Component.empty(), "close",
                StudioButton.Style.NORMAL, b -> onClose()));
        int fy = py + ph - FOOT + 6;
        Component open = Component.translatable("rewatch.export.open_folder");
        int ow = font.width(open) + 30;
        addRenderableWidget(new StudioButton(px + 10, fy, ow, 16, open, "folder", StudioButton.Style.NORMAL, b -> {
            try {
                Files.createDirectories(folder);
            } catch (Exception ignored) {
            }
            Util.getPlatform().openFile(folder.toFile());
        }));
        Component done = Component.translatable("gui.done");
        int dw = font.width(done) + 30;
        addRenderableWidget(new StudioButton(px + pw - 10 - dw, fy, dw, 16, done, "check", StudioButton.Style.ACCENT,
                b -> onClose()));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        int max = Math.max(0, run.size() - visible);
        scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(dy)));
        return true;
    }

    private static int color(RenderQueue.Status s) {
        return switch (s) {
            case DONE -> Theme.SHAKE;
            case FAILED -> Theme.DANGER;
            case CANCELLED -> Theme.WARNING;
            default -> Theme.TEXT_FAINT;
        };
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        Icons.draw(g, "list", px + 10, py + (BAR - 12) / 2, 12, Theme.ACCENT_WARM);
        g.drawString(font, title, px + 26, py + (BAR - 8) / 2, Theme.TEXT, false);
        Component counts = Component.translatable("rewatch.export.queue.summary.counts", run.count(RenderQueue.Status.DONE),
                run.size(), ExportJob.formatDuration(run.totalMs()));
        g.drawString(font, counts, px + 10, py + BAR + 6, Theme.TEXT_DIM, false);
        int x = px + 10, w = pw - 20;
        for (int i = scroll; i < Math.min(run.size(), scroll + visible); i++) {
            RenderQueue.Result r = run.results().get(i);
            int y = listY + (i - scroll) * ROW;
            Theme.roundedBox(g, x, y, w, ROW - 2, Theme.PANEL_LIGHT | 0xFF000000, Theme.PANEL_BORDER);
            int c = color(r.status);
            Theme.circle(g, x + 7, y + 6, 2, c);
            String file = r.output == null ? r.job.name : r.output;
            g.drawString(font, font.plainSubstrByWidth((i + 1) + ". " + file, w - 110), x + 14, y + 2,
                    r.status == RenderQueue.Status.DONE ? Theme.TEXT : Theme.TEXT_DIM, false);
            Component state = Component.translatable("rewatch.export.queue.status." + r.status.name().toLowerCase(java.util.Locale.ROOT));
            String right = state.getString() + (r.tookMs > 0 ? " · " + ExportJob.formatDuration(r.tookMs) : "");
            g.drawString(font, right, x + w - 4 - font.width(right), y + 2, c, false);
            String detail = r.job.timelineName + " · " + ReplaySession.formatTime(r.job.inMs) + " → "
                    + ReplaySession.formatTime(r.job.outMs) + (r.message != null ? " · " + r.message : "");
            g.drawString(font, font.plainSubstrByWidth(detail, w - 18), x + 14, y + 11,
                    r.message != null && r.status == RenderQueue.Status.FAILED ? Theme.DANGER : Theme.TEXT_FAINT, false);
        }
        if (run.size() > visible) {
            String more = (scroll + 1) + "–" + Math.min(run.size(), scroll + visible) + " / " + run.size();
            g.drawString(font, more, px + pw - 10 - font.width(more), py + BAR + 6, Theme.TEXT_FAINT, false);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0x90000000);
        Theme.roundedBox(g, px, py, pw, ph, Theme.PANEL | 0xFF000000, Theme.PANEL_BORDER);
        g.fill(px + 1, py + 1, px + pw - 1, py + BAR, Theme.PANEL_LIGHT | 0xFF000000);
        g.fill(px + 1, py + BAR, px + pw - 1, py + BAR + 1, Theme.PANEL_BORDER);
        g.fill(px + 1, py + ph - FOOT, px + pw - 1, py + ph - FOOT + 1, Theme.PANEL_BORDER);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(ReplaySession.isActive() ? new EditorScreen() : null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
