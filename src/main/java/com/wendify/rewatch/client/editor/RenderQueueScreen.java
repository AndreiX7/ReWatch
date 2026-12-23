package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Icons;
import com.wendify.rewatch.client.ui.StudioButton;
import com.wendify.rewatch.client.ui.StudioField;
import com.wendify.rewatch.client.ui.StudioMenu;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.render.RenderQueue;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.HiddenEdits;
import com.wendify.rewatch.timeline.Timeline;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The render queue, opened from the export window: one row per job (its file name, which tab, the range), reordered
 * with the arrows, and "Render queue", which renders them all one after another with the export window's settings.
 */
public final class RenderQueueScreen extends Screen {
    private static final int BAR = 20, ROW = 16, ROW_H = 20, FOOT = 28;

    private final ExportScreen parent;
    private final RenderQueue queue;
    private int px, py, pw, ph, listY, visible, scroll;
    /** The warning about queued tabs with hidden animation, wrapped to the window; empty when there is none. */
    private List<FormattedCharSequence> warning = List.of();
    @Nullable
    private StudioMenu menu;

    public RenderQueueScreen(ExportScreen parent, RenderQueue queue) {
        super(Component.translatable("rewatch.export.queue.title"));
        this.parent = parent;
        this.queue = queue;
    }

    private EditorState editor() {
        return parent.editor();
    }

    @Override
    protected void init() {
        menu = null;
        pw = Math.min(460, width - 16);
        Component hidden = hiddenWarning();
        warning = hidden == null ? List.of() : font.split(hidden, pw - 20);
        int warnH = warning.isEmpty() ? 0 : warning.size() * 10 + 4;
        int want = BAR + 20 + warnH + Math.max(1, queue.size()) * ROW_H + FOOT + 8;
        ph = Math.min(height - 16, Math.max(BAR + 20 + warnH + 3 * ROW_H + FOOT + 8, want));
        px = (width - pw) / 2;
        py = (height - ph) / 2;
        listY = py + BAR + 18 + warnH;
        visible = Math.max(1, (py + ph - FOOT - 4 - listY) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, queue.size() - visible));

        addRenderableWidget(new StudioButton(px + pw - 4 - 14, py + (BAR - 14) / 2, 14, 14, Component.empty(), "close",
                StudioButton.Style.NORMAL, b -> onClose()));

        int x = px + 10, w = pw - 20;
        int tabW = Math.min(90, w / 5), rangeW = font.width("00:00.000 → 00:00.000") + 6, btn = ROW;
        int nameW = w - tabW - rangeW - 3 * btn - 3 * 2 - 8;
        for (int i = scroll; i < Math.min(queue.size(), scroll + visible); i++) {
            final int index = i;
            RenderQueue.Job job = queue.get(i);
            int y = listY + (i - scroll) * ROW_H;
            StudioField name = new StudioField(font, x + 14, y, nameW - 14, ROW, Component.translatable("rewatch.export.file"));
            name.setMaxLength(120);
            name.setValue(job.name);
            name.setResponder(v -> {
                job.name = v;
                parent.saveQueue();
            });
            addRenderableWidget(name);
            int bx = x + nameW + 4;
            boolean missing = tabIndex(job) < 0;
            StudioButton tab = addRenderableWidget(new StudioButton(bx, y, tabW, ROW,
                    Component.literal(font.plainSubstrByWidth(job.timelineName, tabW - 16)), null, StudioButton.Style.NORMAL,
                    b -> openTabMenu(index, b.getX(), b.getY() + ROW + 1, b.getWidth())).dropdown());
            tab.setTooltip(Tooltip.create(Component.translatable(missing ? "rewatch.export.queue.no_tab" : "rewatch.export.queue.tab.tip",
                    job.timelineName)));
            bx += tabW + 4 + rangeW;
            StudioButton up = addRenderableWidget(new StudioButton(bx, y, btn, ROW, Component.literal("▲"), null,
                    StudioButton.Style.NORMAL, b -> move(index, -1)));
            up.active = i > 0;
            up.setTooltip(Tooltip.create(Component.translatable("rewatch.export.queue.up")));
            StudioButton down = addRenderableWidget(new StudioButton(bx + btn + 2, y, btn, ROW, Component.literal("▼"), null,
                    StudioButton.Style.NORMAL, b -> move(index, 1)));
            down.active = i < queue.size() - 1;
            down.setTooltip(Tooltip.create(Component.translatable("rewatch.export.queue.down")));
            StudioButton remove = addRenderableWidget(new StudioButton(bx + 2 * (btn + 2), y, btn, ROW, Component.empty(), "trash",
                    StudioButton.Style.DANGER, b -> {
                queue.remove(index);
                parent.saveQueue();
                rebuildWidgets();
            }));
            remove.setTooltip(Tooltip.create(Component.translatable("rewatch.export.queue.remove")));
        }

        // Footer: add a tab on the left; back and render on the right.
        int fy = py + ph - FOOT + 6;
        Component addLabel = Component.translatable("rewatch.export.queue.add_tab");
        int aw = font.width(addLabel) + 34;
        StudioButton add = addRenderableWidget(new StudioButton(x, fy, aw, ROW, addLabel, "plus", StudioButton.Style.NORMAL,
                b -> openAddMenu(b.getX(), b.getY() - 2)).dropdown());
        add.setTooltip(Tooltip.create(Component.translatable("rewatch.export.queue.add_tab.tip")));
        Component go = Component.translatable("rewatch.export.queue.render", queue.size());
        int gw = font.width(go) + 34;
        StudioButton render = addRenderableWidget(new StudioButton(x + w - gw, fy, gw, ROW, go, "export", StudioButton.Style.ACCENT,
                b -> parent.startQueue()));
        render.active = parent.canRenderQueue();
        Component back = Component.translatable("gui.back");
        int bw = font.width(back) + 20;
        addRenderableWidget(new StudioButton(x + w - gw - 4 - bw, fy, bw, ROW, back, null, StudioButton.Style.NORMAL,
                b -> onClose()));
    }

    private int tabIndex(RenderQueue.Job job) {
        return RenderQueue.resolveTimeline(job, editor().timelines().stream().map(t -> t.name).toList());
    }

    /** Names the queued tabs whose animation is hidden, or null when none is. */
    @Nullable
    private Component hiddenWarning() {
        Set<String> tabs = new LinkedHashSet<>();
        for (int i = 0; i < queue.size(); i++) {
            int tab = tabIndex(queue.get(i));
            if (tab >= 0 && ExportScreen.hiddenWarning(editor().timelines().get(tab)) != null) {
                tabs.add(editor().timelines().get(tab).name);
            }
        }
        return tabs.isEmpty() ? null
                : Component.translatable("rewatch.export.warn.queue", HiddenEdits.list(List.copyOf(tabs)));
    }

    private void move(int index, int delta) {
        if (queue.move(index, delta)) {
            parent.saveQueue();
            rebuildWidgets();
        }
    }

    private long[] rangeOf(Timeline t) {
        return ExportJob.range(t, editor().session().durationMs());
    }

    /** Points a job at another tab, with that tab's range. */
    private void openTabMenu(int index, int x, int y, int w) {
        RenderQueue.Job job = queue.get(index);
        StudioMenu m = new StudioMenu(x, y).minWidth(w);
        List<Timeline> tabs = editor().timelines();
        int current = tabIndex(job);
        for (int i = 0; i < tabs.size(); i++) {
            final int tab = i;
            Timeline t = tabs.get(i);
            long[] r = rangeOf(t);
            m.add(Component.literal(t.name), () -> {
                job.timelineName = t.name;
                job.timelineIndex = tab;
                if (r[1] > r[0]) {
                    job.inMs = r[0];
                    job.outMs = r[1];
                }
                parent.saveQueue();
                rebuildWidgets();
            }).checked(i == current).enabled(r[1] > r[0]);
        }
        menu = m.fitTo(width, height);
    }

    /** Adds any tab with its current range; the list opens upwards from the footer. */
    private void openAddMenu(int x, int y) {
        int h = fillAddMenu(new StudioMenu(x, 0)).height();
        menu = fillAddMenu(new StudioMenu(x, y - h)).fitTo(width, height);
    }

    private StudioMenu fillAddMenu(StudioMenu m) {
        List<Timeline> tabs = editor().timelines();
        for (int i = 0; i < tabs.size(); i++) {
            final int tab = i;
            Timeline t = tabs.get(i);
            long[] r = rangeOf(t);
            m.add(Component.literal(t.name + "  " + ReplaySession.formatTime(r[0]) + " → " + ReplaySession.formatTime(r[1])), () -> {
                queue.add(new RenderQueue.Job(parent.defaultName(t), t.name, tab, r[0], r[1]));
                parent.saveQueue();
                scroll = Math.max(0, queue.size() - visible);
                rebuildWidgets();
            }).enabled(r[1] > r[0]);
        }
        return m;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (menu != null) {
            StudioMenu m = menu;
            menu = null;
            m.click(mx, my);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        int max = Math.max(0, queue.size() - visible);
        int next = Math.max(0, Math.min(max, scroll - (int) Math.signum(dy)));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (menu != null && key == GLFW.GLFW_KEY_ESCAPE) {
            menu = null;
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean menuOpen = menu != null;
        super.render(g, menuOpen ? -1 : mouseX, menuOpen ? -1 : mouseY, partialTick);
        Icons.draw(g, "list", px + 10, py + (BAR - 12) / 2, 12, Theme.ACCENT_WARM);
        g.drawString(font, title, px + 26, py + (BAR - 8) / 2, Theme.TEXT, false);
        // The settings every job shares.
        Component shared = Component.translatable("rewatch.export.queue.shared", parent.settingsSummary());
        g.drawString(font, font.substrByWidth(shared, pw - 20).getString(), px + 10, py + BAR + 5, Theme.TEXT_DIM, false);

        for (int i = 0; i < warning.size(); i++) {
            g.drawString(font, warning.get(i), px + 10, py + BAR + 17 + i * 10, Theme.WARNING, false);
        }

        int x = px + 10, w = pw - 20;
        int tabW = Math.min(90, w / 5), rangeW = font.width("00:00.000 → 00:00.000") + 6;
        int nameW = w - tabW - rangeW - 3 * ROW - 3 * 2 - 8;
        if (queue.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("rewatch.export.queue.empty"), px + pw / 2, listY + 6, Theme.TEXT_FAINT);
        }
        for (int i = scroll; i < Math.min(queue.size(), scroll + visible); i++) {
            RenderQueue.Job job = queue.get(i);
            int y = listY + (i - scroll) * ROW_H;
            g.drawString(font, Integer.toString(i + 1), x, y + 4, Theme.TEXT_FAINT, false);
            boolean missing = tabIndex(job) < 0;
            String range = ReplaySession.formatTime(job.inMs) + " → " + ReplaySession.formatTime(job.outMs);
            g.drawString(font, font.plainSubstrByWidth(range, rangeW - 4), x + nameW + 4 + tabW + 4, y + 4,
                    missing ? Theme.DANGER : Theme.TEXT_DIM, false);
        }
        if (queue.size() > visible) {
            String more = (scroll + 1) + "–" + Math.min(queue.size(), scroll + visible) + " / " + queue.size();
            g.drawString(font, more, px + pw - 10 - font.width(more), py + BAR + 5, Theme.TEXT_FAINT, false);
        }
        if (menu != null) {
            menu.render(g, mouseX, mouseY);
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
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
