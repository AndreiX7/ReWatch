package com.wendify.rewatch.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.format.RecordingMeta;
import com.wendify.rewatch.format.RecordingReader;
import com.wendify.rewatch.record.Recorder;
import com.wendify.rewatch.replay.ReplaySession;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** The list of recordings: watch, rename, delete, open the folder. Reached from the title screen. */
public final class ReplayBrowserScreen extends Screen {
    private static final int THUMB_W = 96;
    private static final int THUMB_H = 54;

    private static final int ROW_H = THUMB_H + 8;

    private final Screen parent;
    private StudioField search;
    private StudioButton watch;
    private StudioButton rename;
    private StudioButton delete;
    private List<RecordingFiles.Entry> all = List.of();
    private List<RecordingFiles.Entry> shown = List.of();
    @Nullable
    private Path selectedPath;
    private double scroll;
    /** True while the scroll bar thumb is held with the left mouse button. */
    private boolean draggingBar;
    /** Where on the thumb (pixels from its top) it was grabbed, so it doesn't jump while dragging. */
    private double barGrab;
    private long lastClick;
    @Nullable
    private Path lastClickPath;
    /** The row the Watch / Rename / Delete buttons sit on, or -1. */
    private int actionRow = -1;
    private final Map<Path, ResourceLocation> thumbnails = new HashMap<>();
    private boolean loading = true;
    @Nullable
    private Component status;
    private int px, py, pw, ph, listTop, listBottom;

    public ReplayBrowserScreen(Screen parent) {
        super(Component.translatable("rewatch.browser.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        pw = Math.min(520, width - 16);
        px = (width - pw) / 2;
        py = 8;
        ph = height - 16;
        String query = search == null ? "" : search.getValue();
        int sw = Math.min(170, pw / 2);
        search = new StudioField(font, px + pw - 10 - sw, py + 6, sw, 16, Component.translatable("rewatch.browser.search"));
        search.setHint(Component.translatable("rewatch.browser.search").withColor(Theme.TEXT_FAINT));
        search.setValue(query);
        search.setResponder(s -> refreshList());
        addRenderableWidget(search);
        listTop = py + 28;
        listBottom = py + ph - 28;

        // Row actions: placed on the hovered or selected row each frame.
        watch = addRenderableWidget(new StudioButton(0, 0, font.width(Component.translatable("rewatch.browser.watch")) + 28, 16,
                Component.translatable("rewatch.browser.watch"), "play", StudioButton.Style.ACCENT, b -> watchSelected()));
        rename = addRenderableWidget(new StudioButton(0, 0, 18, 16, Component.empty(), "edit", StudioButton.Style.NORMAL,
                b -> renameSelected()));
        rename.setTooltip(Tooltip.create(Component.translatable("rewatch.browser.rename")));
        delete = addRenderableWidget(new StudioButton(0, 0, 18, 16, Component.empty(), "trash", StudioButton.Style.DANGER,
                b -> deleteSelected()));
        delete.setTooltip(Tooltip.create(Component.translatable("rewatch.browser.delete")));

        int by = py + ph - 22;
        int fw = font.width(Component.translatable("rewatch.browser.folder")) + 30;
        addRenderableWidget(new StudioButton(px + 10, by, fw, 16, Component.translatable("rewatch.browser.folder"), "folder",
                StudioButton.Style.NORMAL, b -> openFolder()));
        int rw = font.width(Component.translatable("rewatch.browser.refresh")) + 30;
        addRenderableWidget(new StudioButton(px + 14 + fw, by, rw, 16, Component.translatable("rewatch.browser.refresh"), "refresh",
                StudioButton.Style.NORMAL, b -> reload()));
        int dw = Math.max(60, font.width(CommonComponents.GUI_DONE) + 20);
        addRenderableWidget(new StudioButton(px + pw - 10 - dw, by, dw, 16, CommonComponents.GUI_DONE, null,
                StudioButton.Style.NORMAL, b -> onClose()));
        if (all.isEmpty()) {
            reload();
        } else {
            refreshList();
        }
        placeActions(-1, -1);
    }

    private void reload() {
        loading = true;
        Path dir = Recorder.recordingsFolder();
        CompletableFuture.supplyAsync(() -> {
            int recovered = 0;
            for (Path tmp : RecordingFiles.findUnfinished(dir)) {
                if (tmp.getFileName().toString().startsWith(activeRecordingName())) {
                    continue;
                }
                if (RecordingFiles.recover(tmp) != null) {
                    recovered++;
                }
            }
            List<RecordingFiles.Entry> entries = RecordingFiles.list(dir);
            Map<Path, byte[]> thumbs = new HashMap<>();
            for (RecordingFiles.Entry e : entries) {
                try (RecordingReader reader = new RecordingReader(e.path())) {
                    byte[] t = reader.thumbnail();
                    if (t != null) {
                        thumbs.put(e.path(), t);
                    }
                } catch (Exception ignored) {
                }
            }
            return new Loaded(entries, thumbs, recovered);
        }, Util.ioPool()).thenAcceptAsync(this::loaded, Minecraft.getInstance()).exceptionally(ex -> {
            ReWatch.LOGGER.error("Could not load the recordings list", ex);
            Minecraft.getInstance().execute(() -> {
                loading = false;
                status = Component.translatable("rewatch.browser.open_failed", String.valueOf(ex.getCause() != null ? ex.getCause() : ex))
                        .withStyle(net.minecraft.ChatFormatting.RED);
            });
            return null;
        });
    }

    private static String activeRecordingName() {
        Recorder r = Recorder.active();
        return r == null ? "\u0000" : r.name();
    }

    private record Loaded(List<RecordingFiles.Entry> entries, Map<Path, byte[]> thumbs, int recovered) {
    }

    private void loaded(Loaded loaded) {
        releaseThumbnails();
        all = loaded.entries();
        for (Map.Entry<Path, byte[]> e : loaded.thumbs().entrySet()) {
            try {
                NativeImage image = NativeImage.read(new java.io.ByteArrayInputStream(e.getValue()));
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID,
                        "thumb/" + Integer.toHexString(e.getKey().toString().hashCode()));
                minecraft.getTextureManager().register(id, new DynamicTexture(image));
                thumbnails.put(e.getKey(), id);
            } catch (Exception ex) {
                ReWatch.LOGGER.debug("Bad thumbnail in {}", e.getKey());
            }
        }
        loading = false;
        status = loaded.recovered() > 0 ? Component.translatable("rewatch.browser.recovered", loaded.recovered()) : null;
        refreshList();
    }

    private void refreshList() {
        String q = search == null ? "" : search.getValue().toLowerCase(Locale.ROOT).trim();
        List<RecordingFiles.Entry> list = new ArrayList<>();
        for (RecordingFiles.Entry e : all) {
            if (q.isEmpty() || e.baseName().toLowerCase(Locale.ROOT).contains(q)
                    || e.meta().world.toLowerCase(Locale.ROOT).contains(q)) {
                list.add(e);
            }
        }
        shown = list;
        clampScroll();
    }

    private void releaseThumbnails() {
        for (ResourceLocation id : thumbnails.values()) {
            minecraft.getTextureManager().release(id);
        }
        thumbnails.clear();
    }

    @Nullable
    private RecordingFiles.Entry selected() {
        for (RecordingFiles.Entry e : shown) {
            if (e.path().equals(selectedPath)) {
                return e;
            }
        }
        return null;
    }

    private int selectedIndex() {
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).path().equals(selectedPath)) {
                return i;
            }
        }
        return -1;
    }

    private void clampScroll() {
        int max = Math.max(0, shown.size() * ROW_H - (listBottom - listTop));
        scroll = Math.max(0, Math.min(max, scroll));
    }

    /** Content taller than the list, so the scroll bar is shown. */
    private boolean hasScrollBar() {
        return !all.isEmpty() && shown.size() * ROW_H > listBottom - listTop;
    }

    private int barHeight() {
        int content = shown.size() * ROW_H, view = listBottom - listTop;
        return Math.max(12, view * view / content);
    }

    private int barTop() {
        int content = shown.size() * ROW_H, view = listBottom - listTop;
        return listTop + (int) ((view - barHeight()) * scroll / (content - view));
    }

    /** The scroll bar's clickable strip: right of the rows, a few pixels wider than the drawn thumb. */
    private boolean isOverScrollBar(double mx, double my) {
        return hasScrollBar() && mx >= px + pw - 6 && mx < px + pw - 1 && my >= listTop && my < listBottom;
    }

    private boolean isOverThumb(double mx, double my) {
        int by = barTop();
        return isOverScrollBar(mx, my) && my >= by && my < by + barHeight();
    }

    /** Scrolls so the thumb's top sits at {@code thumbTop} (screen y). */
    private void scrollThumbTo(double thumbTop) {
        int content = shown.size() * ROW_H, view = listBottom - listTop;
        int travel = view - barHeight();
        scroll = travel <= 0 ? 0 : (thumbTop - listTop) * (content - view) / (double) travel;
        clampScroll();
    }

    private int rowTop(int i) {
        return listTop + i * ROW_H - (int) scroll;
    }

    private int rowAt(double mx, double my) {
        if (mx < px + 6 || mx >= px + pw - 6 || my < listTop || my >= listBottom) {
            return -1;
        }
        int i = (int) Math.floor((my - listTop + scroll) / ROW_H);
        return i >= 0 && i < shown.size() ? i : -1;
    }

    private boolean isOverAction(double mx, double my) {
        for (StudioButton b : List.of(watch, rename, delete)) {
            if (b.visible && b.isMouseOver(mx, my)) {
                return true;
            }
        }
        return false;
    }

    /** Puts Watch / Rename / Delete on the row under the mouse, else on the selected row, else hides them. */
    private void placeActions(int mouseX, int mouseY) {
        int row;
        if (isOverAction(mouseX, mouseY) && actionRow >= 0) {
            row = actionRow;
        } else {
            row = rowAt(mouseX, mouseY);
            if (row < 0) {
                row = selectedIndex();
            }
        }
        actionRow = row;
        boolean show = row >= 0;
        int top = show ? rowTop(row) : 0;
        if (show && (top + ROW_H / 2 - 8 < listTop || top + ROW_H / 2 + 8 > listBottom)) {
            show = false;
        }
        for (StudioButton b : List.of(watch, rename, delete)) {
            b.visible = show;
        }
        if (!show) {
            return;
        }
        int y = top + (ROW_H - 16) / 2;
        int x = px + pw - 12 - delete.getWidth();
        delete.setPosition(x, y);
        x -= rename.getWidth() + 3;
        rename.setPosition(x, y);
        x -= watch.getWidth() + 3;
        watch.setPosition(x, y);
        watch.active = !ReplaySession.isActive();
    }

    /** Acting on a row's buttons acts on that row. */
    private void selectActionRow() {
        if (actionRow >= 0 && actionRow < shown.size()) {
            selectedPath = shown.get(actionRow).path();
        }
    }

    private void watchSelected() {
        selectActionRow();
        RecordingFiles.Entry e = selected();
        if (e == null) {
            return;
        }
        List<String> differences = modDifferences(e.meta());
        if (!differences.isEmpty()) {
            minecraft.setScreen(new ConfirmPromptScreen(Component.translatable("rewatch.browser.mods_differ"),
                    Component.translatable("rewatch.browser.mods_differ.body", String.join(", ", differences.subList(0, Math.min(8, differences.size())))),
                    Component.translatable("rewatch.browser.watch"), false, yes -> {
                if (yes) {
                    open(e.path());
                } else {
                    minecraft.setScreen(this);
                }
            }));
            return;
        }
        open(e.path());
    }

    private void open(Path path) {
        try {
            ReplaySession.open(minecraft, path);
        } catch (Exception ex) {
            ReWatch.LOGGER.error("Could not open replay {}", path, ex);
            status = Component.translatable("rewatch.browser.open_failed", ex.getMessage()).withStyle(ChatFormatting.RED);
            minecraft.setScreen(this);
        }
    }

    /** Mods that are missing or at another version than when the recording was made. */
    public static List<String> modDifferences(RecordingMeta meta) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> mod : meta.mods.entrySet()) {
            String id = mod.getKey();
            if (id.equals("minecraft") || id.equals("neoforge") || id.equals(ReWatch.MOD_ID)) {
                continue;
            }
            var installed = ModList.get().getModContainerById(id);
            if (installed.isEmpty()) {
                out.add(id + " (missing)");
            } else if (!installed.get().getModInfo().getVersion().toString().equals(mod.getValue())) {
                out.add(id + " " + mod.getValue() + " → " + installed.get().getModInfo().getVersion());
            }
        }
        return out;
    }

    private void renameSelected() {
        selectActionRow();
        RecordingFiles.Entry e = selected();
        if (e == null) {
            return;
        }
        minecraft.setScreen(new TextPromptScreen(this, Component.translatable("rewatch.browser.rename.title"), e.baseName(), name -> {
            try {
                RecordingFiles.rename(e.path(), name);
                all = List.of();
            } catch (Exception ex) {
                status = Component.translatable("rewatch.browser.rename_failed", ex.getMessage()).withStyle(ChatFormatting.RED);
            }
            minecraft.setScreen(this);
        }));
    }

    private void deleteSelected() {
        selectActionRow();
        RecordingFiles.Entry e = selected();
        if (e == null) {
            return;
        }
        minecraft.setScreen(new ConfirmPromptScreen(Component.translatable("rewatch.browser.delete.title"),
                Component.translatable("rewatch.browser.delete.body", e.baseName()), Component.translatable("rewatch.browser.delete"),
                true, yes -> {
            if (yes) {
                try {
                    RecordingFiles.moveToTrash(e.path());
                    all = List.of();
                } catch (Exception ex) {
                    status = Component.translatable("rewatch.browser.delete_failed", ex.getMessage()).withStyle(ChatFormatting.RED);
                }
            }
            minecraft.setScreen(this);
        }));
    }

    private void openFolder() {
        Path dir = Recorder.recordingsFolder();
        try {
            Files.createDirectories(dir);
        } catch (Exception ignored) {
        }
        Util.getPlatform().openFile(dir.toFile());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        placeActions(mouseX, mouseY);
        super.render(g, mouseX, mouseY, partialTick);
        if (status != null) {
            g.drawCenteredString(font, status, width / 2, listBottom - 11, Theme.WARNING);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        Theme.roundedBox(g, px, py, pw, ph, Theme.PANEL | 0xFF000000, Theme.PANEL_BORDER);
        Icons.draw(g, "camera", px + 9, py + 8, 12, Theme.ACCENT_WARM);
        g.drawString(font, title, px + 25, py + 10, Theme.TEXT, false);
        g.fill(px + 1, listTop - 3, px + pw - 1, listTop - 2, Theme.PANEL_BORDER);
        g.fill(px + 1, listBottom + 2, px + pw - 1, listBottom + 3, Theme.PANEL_BORDER);

        int cx = px + pw / 2, cy = (listTop + listBottom) / 2;
        if (loading && all.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("rewatch.browser.loading"), cx, cy - 4, Theme.TEXT_DIM);
            return;
        }
        if (all.isEmpty()) {
            Icons.draw(g, "camera", cx - 8, cy - 30, 16, Theme.TEXT_FAINT);
            g.drawCenteredString(font, Component.translatable("rewatch.browser.empty"), cx, cy - 8, Theme.TEXT);
            g.drawCenteredString(font, Component.translatable("rewatch.browser.empty.hint"), cx, cy + 6, Theme.TEXT_DIM);
            return;
        }
        g.enableScissor(px + 1, listTop, px + pw - 1, listBottom);
        int hover = isOverAction(mouseX, mouseY) ? actionRow : rowAt(mouseX, mouseY);
        int sel = selectedIndex();
        int first = Math.max(0, (int) (scroll / ROW_H));
        int last = Math.min(shown.size() - 1, (int) ((scroll + listBottom - listTop) / ROW_H));
        for (int i = first; i <= last; i++) {
            renderRow(g, shown.get(i), rowTop(i), i == sel, i == hover, i == actionRow && watch.visible);
        }
        g.disableScissor();
        // Scroll bar.
        if (hasScrollBar()) {
            int bar = barHeight(), by = barTop();
            boolean lit = draggingBar || isOverThumb(mouseX, mouseY);
            g.fill(px + pw - 5, by, px + pw - 2, by + bar, lit ? Theme.TEXT_DIM : Theme.TEXT_FAINT);
        }
    }

    private void renderRow(GuiGraphics g, RecordingFiles.Entry entry, int top, boolean selected, boolean hovered, boolean actions) {
        int left = px + 6, right = px + pw - 6;
        if (selected) {
            Theme.roundedBox(g, left, top + 1, right - left, ROW_H - 2, 0xFF1E2A3D, Theme.ACCENT_DARK);
        } else if (hovered) {
            Theme.rounded(g, left, top + 1, right - left, ROW_H - 2, 0xFF1C222B);
        }
        ResourceLocation thumb = thumbnails.get(entry.path());
        int tx0 = left + 4, ty0 = top + 4;
        if (thumb != null) {
            g.blit(thumb, tx0, ty0, 0, 0, THUMB_W, THUMB_H, THUMB_W, THUMB_H);
        } else {
            g.fill(tx0, ty0, tx0 + THUMB_W, ty0 + THUMB_H, Theme.TRACK);
            Icons.draw(g, "play", tx0 + THUMB_W / 2 - 8, ty0 + THUMB_H / 2 - 8, 16, Theme.TEXT_FAINT);
        }
        RecordingMeta m = entry.meta();
        int tx = tx0 + THUMB_W + 8;
        int textW = right - tx - 6 - (actions ? watch.getWidth() + rename.getWidth() + delete.getWidth() + 12 : 0);
        g.drawString(font, font.plainSubstrByWidth(entry.baseName(), textW), tx, top + 9, selected ? 0xFFFFFFFF : Theme.TEXT, false);
        String date = m.startedAt > 0 ? new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(m.startedAt)) : "";
        g.drawString(font, font.plainSubstrByWidth(m.world + " · " + date, textW), tx, top + 22, Theme.TEXT_DIM, false);
        String size = entry.sizeBytes() > 1024 * 1024 ? String.format(Locale.ROOT, "%.1f MB", entry.sizeBytes() / (1024.0 * 1024))
                : (entry.sizeBytes() / 1024) + " KB";
        String line = ReplaySession.formatTime(m.durationMs).replaceAll("\\.\\d+$", "") + " · " + size
                + (m.markers.isEmpty() ? "" : " · " + Component.translatable(m.markers.size() == 1
                ? "rewatch.browser.marker_one" : "rewatch.browser.markers", m.markers.size()).getString());
        g.drawString(font, font.plainSubstrByWidth(line, textW), tx, top + 34, Theme.TEXT_DIM, false);
        if (!modDifferences(m).isEmpty()) {
            Component badge = Component.translatable("rewatch.browser.badge.mods");
            int bw = font.width(badge) + 8;
            Theme.rounded(g, tx, top + 45, bw, 11, 0xFF3A2C14);
            g.drawString(font, badge, tx + 4, top + 47, Theme.WARNING, false);
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        // The scroll bar comes first so a press on it never reaches a row or its buttons.
        if (button == 0 && isOverScrollBar(mx, my)) {
            if (isOverThumb(mx, my)) {
                barGrab = my - barTop();
            } else {
                // Track click: jump so the thumb is centred on the click, then keep dragging.
                barGrab = barHeight() / 2.0;
                scrollThumbTo(my - barGrab);
            }
            draggingBar = true;
            return true;
        }
        if (super.mouseClicked(mx, my, button)) {
            return true;
        }
        int row = rowAt(mx, my);
        if (row >= 0 && button == 0) {
            Path path = shown.get(row).path();
            long now = Util.getMillis();
            boolean twice = path.equals(lastClickPath) && now - lastClick < 300;
            selectedPath = path;
            lastClick = now;
            lastClickPath = path;
            if (twice) {
                actionRow = row;
                watchSelected();
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingBar && button == 0) {
            if (hasScrollBar()) {
                scrollThumbTo(my - barGrab);
            }
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (draggingBar && button == 0) {
            draggingBar = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (my >= listTop && my < listBottom) {
            scroll -= scrollY * ROW_H / 2.0;
            clampScroll();
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        boolean typing = search.isFocused();
        if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            if (!shown.isEmpty()) {
                int sel = selectedIndex();
                int next = sel < 0 ? 0 : Math.max(0, Math.min(shown.size() - 1, sel + (key == GLFW.GLFW_KEY_UP ? -1 : 1)));
                selectedPath = shown.get(next).path();
                // Keep it in view.
                int top = next * ROW_H, view = listBottom - listTop;
                if (top < scroll) {
                    scroll = top;
                } else if (top + ROW_H > scroll + view) {
                    scroll = top + ROW_H - view;
                }
                clampScroll();
            }
            return true;
        }
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) && selected() != null) {
            actionRow = selectedIndex();
            watchSelected();
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE && !typing && selected() != null) {
            actionRow = selectedIndex();
            deleteSelected();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void onClose() {
        releaseThumbnails();
        minecraft.setScreen(parent);
    }

    @Override
    public void removed() {
        // Thumbnails stay registered while a sub-screen (rename, confirm) is open; released on close.
    }
}
