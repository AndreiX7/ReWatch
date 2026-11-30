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
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;

/** The list of recordings: watch, rename, delete, open the folder. Reached from the title screen. */
public final class ReplayBrowserScreen extends Screen {
    private static final int THUMB_W = 96;
    private static final int THUMB_H = 54;

    private final Screen parent;
    private RecordingList list;
    private EditBox search;
    private Button watch;
    private Button rename;
    private Button delete;
    private List<RecordingFiles.Entry> all = List.of();
    private final Map<Path, ResourceLocation> thumbnails = new HashMap<>();
    private boolean loading = true;
    @Nullable
    private Component status;

    public ReplayBrowserScreen(Screen parent) {
        super(Component.translatable("rewatch.browser.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        search = new EditBox(font, width / 2 - 110, 22, 220, 18, Component.translatable("rewatch.browser.search"));
        search.setHint(Component.translatable("rewatch.browser.search").withStyle(ChatFormatting.DARK_GRAY));
        search.setResponder(s -> refreshList());
        addRenderableWidget(search);

        list = new RecordingList(minecraft, width, height - 96, 46, THUMB_H + 8);
        addRenderableWidget(list);

        int y = height - 46;
        int w = 100;
        int x = width / 2 - (w * 3 + 8) / 2;
        watch = addRenderableWidget(Button.builder(Component.translatable("rewatch.browser.watch"), b -> watchSelected())
                .bounds(x, y, w, 20).build());
        rename = addRenderableWidget(Button.builder(Component.translatable("rewatch.browser.rename"), b -> renameSelected())
                .bounds(x + w + 4, y, w, 20).build());
        delete = addRenderableWidget(Button.builder(Component.translatable("rewatch.browser.delete"), b -> deleteSelected())
                .bounds(x + 2 * (w + 4), y, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("rewatch.browser.folder"), b -> openFolder())
                .bounds(x, y + 24, w, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("rewatch.browser.refresh"), b -> reload())
                .bounds(x + w + 4, y + 24, w, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(x + 2 * (w + 4), y + 24, w, 20).build());
        reload();
        updateButtons();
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
        if (list == null) {
            return;
        }
        String q = search == null ? "" : search.getValue().toLowerCase(Locale.ROOT).trim();
        List<RecordingFiles.Entry> shown = new ArrayList<>();
        for (RecordingFiles.Entry e : all) {
            if (q.isEmpty() || e.baseName().toLowerCase(Locale.ROOT).contains(q)
                    || e.meta().world.toLowerCase(Locale.ROOT).contains(q)) {
                shown.add(e);
            }
        }
        list.setEntries(shown);
        updateButtons();
    }

    private void releaseThumbnails() {
        for (ResourceLocation id : thumbnails.values()) {
            minecraft.getTextureManager().release(id);
        }
        thumbnails.clear();
    }

    @Nullable
    private RecordingFiles.Entry selected() {
        RecordingList.Row row = list == null ? null : list.getSelected();
        return row == null ? null : row.entry;
    }

    private void updateButtons() {
        boolean has = selected() != null;
        if (watch != null) {
            watch.active = has && !ReplaySession.isActive();
            rename.active = has;
            delete.active = has;
        }
    }

    private void watchSelected() {
        RecordingFiles.Entry e = selected();
        if (e == null) {
            return;
        }
        List<String> differences = modDifferences(e.meta());
        if (!differences.isEmpty()) {
            minecraft.setScreen(new ConfirmScreen(yes -> {
                if (yes) {
                    open(e.path());
                } else {
                    minecraft.setScreen(this);
                }
            }, Component.translatable("rewatch.browser.mods_differ"),
                    Component.translatable("rewatch.browser.mods_differ.body", String.join(", ", differences.subList(0, Math.min(8, differences.size()))))));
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
        RecordingFiles.Entry e = selected();
        if (e == null) {
            return;
        }
        minecraft.setScreen(new TextPromptScreen(this, Component.translatable("rewatch.browser.rename.title"), e.baseName(), name -> {
            try {
                RecordingFiles.rename(e.path(), name);
            } catch (Exception ex) {
                status = Component.translatable("rewatch.browser.rename_failed", ex.getMessage()).withStyle(ChatFormatting.RED);
            }
            minecraft.setScreen(this);
        }));
    }

    private void deleteSelected() {
        RecordingFiles.Entry e = selected();
        if (e == null) {
            return;
        }
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                try {
                    RecordingFiles.moveToTrash(e.path());
                } catch (Exception ex) {
                    status = Component.translatable("rewatch.browser.delete_failed", ex.getMessage()).withStyle(ChatFormatting.RED);
                }
            }
            minecraft.setScreen(this);
        }, Component.translatable("rewatch.browser.delete.title"),
                Component.translatable("rewatch.browser.delete.body", e.baseName())));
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
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        if (loading) {
            g.drawCenteredString(font, Component.translatable("rewatch.browser.loading"), width / 2, height / 2 - 20, Theme.TEXT_DIM);
        } else if (all.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("rewatch.browser.empty"), width / 2, height / 2 - 30, Theme.TEXT);
            g.drawCenteredString(font, Component.translatable("rewatch.browser.empty.hint"), width / 2, height / 2 - 16, Theme.TEXT_DIM);
        }
        if (status != null) {
            g.drawCenteredString(font, status, width / 2, height - 58, Theme.WARNING);
        }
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

    private final class RecordingList extends ObjectSelectionList<RecordingList.Row> {
        RecordingList(Minecraft mc, int width, int height, int top, int itemHeight) {
            super(mc, width, height, top, itemHeight);
        }

        void setEntries(List<RecordingFiles.Entry> entries) {
            Path keep = selected() == null ? null : selected().path();
            clearEntries();
            for (RecordingFiles.Entry e : entries) {
                Row row = new Row(e);
                addEntry(row);
                if (e.path().equals(keep)) {
                    setSelected(row);
                }
            }
        }

        @Override
        public int getRowWidth() {
            return Math.min(420, width - 40);
        }

        @Override
        public void setSelected(@Nullable Row row) {
            super.setSelected(row);
            updateButtons();
        }

        final class Row extends ObjectSelectionList.Entry<Row> {
            final RecordingFiles.Entry entry;
            private long lastClick;

            Row(RecordingFiles.Entry entry) {
                this.entry = entry;
            }

            @Override
            public Component getNarration() {
                return Component.literal(entry.baseName());
            }

            @Override
            public void render(GuiGraphics g, int index, int top, int left, int width, int height, int mouseX, int mouseY,
                               boolean hovered, float partialTick) {
                ResourceLocation thumb = thumbnails.get(entry.path());
                if (thumb != null) {
                    g.blit(thumb, left + 2, top + 2, 0, 0, THUMB_W, THUMB_H, THUMB_W, THUMB_H);
                } else {
                    g.fill(left + 2, top + 2, left + 2 + THUMB_W, top + 2 + THUMB_H, Theme.TRACK);
                    g.drawCenteredString(font, "▶", left + 2 + THUMB_W / 2, top + THUMB_H / 2 - 2, Theme.TEXT_FAINT);
                }
                RecordingMeta m = entry.meta();
                int tx = left + THUMB_W + 10;
                g.drawString(font, font.plainSubstrByWidth(entry.baseName(), width - THUMB_W - 16), tx, top + 5, Theme.TEXT, false);
                String date = m.startedAt > 0 ? new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date(m.startedAt)) : "";
                g.drawString(font, m.world + "  •  " + date, tx, top + 18, Theme.TEXT_DIM, false);
                String size = entry.sizeBytes() > 1024 * 1024 ? String.format(java.util.Locale.ROOT, "%.1f MB", entry.sizeBytes() / (1024.0 * 1024))
                        : (entry.sizeBytes() / 1024) + " KB";
                g.drawString(font, ReplaySession.formatTime(m.durationMs).replaceAll("\\.\\d+$", "") + "  •  " + size
                        + (m.markers.isEmpty() ? "" : "  •  " + Component.translatable(m.markers.size() == 1
                        ? "rewatch.browser.marker_one" : "rewatch.browser.markers", m.markers.size()).getString()), tx, top + 30, Theme.TEXT_DIM, false);
                if (!modDifferences(m).isEmpty()) {
                    g.drawString(font, Component.translatable("rewatch.browser.badge.mods"), tx, top + 42, Theme.WARNING, false);
                }
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                setSelected(this);
                long now = Util.getMillis();
                if (now - lastClick < 300) {
                    watchSelected();
                }
                lastClick = now;
                return true;
            }
        }
    }
}
