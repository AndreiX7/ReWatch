package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.render.ExportSettings;
import com.wendify.rewatch.render.FfmpegLocator;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Timeline;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

/** Video settings and the button that starts rendering. Shows the length, frame count and whether FFmpeg is ready. */
public final class ExportScreen extends Screen {
    private record Preset(String name, int width, int height, int fps, boolean spherical) {
    }

    private static final List<Preset> PRESETS = List.of(
            new Preset("1080p · 60 fps", 1920, 1080, 60, false),
            new Preset("1080p · 30 fps", 1920, 1080, 30, false),
            new Preset("1440p · 60 fps", 2560, 1440, 60, false),
            new Preset("4K · 30 fps", 3840, 2160, 30, false),
            new Preset("4K · 60 fps", 3840, 2160, 60, false),
            new Preset("720p · 30 fps", 1280, 720, 30, false),
            new Preset("Vertical 1080×1920 · 60 fps", 1080, 1920, 60, false),
            new Preset("Square 1080 · 30 fps", 1080, 1080, 30, false),
            new Preset("360° · 4K · 30 fps", 3840, 1920, 30, true),
            new Preset("360° · 2560×1280 · 60 fps", 2560, 1280, 60, true));
    private static final int[] FPS = {24, 25, 30, 48, 50, 60, 120};
    private static final int[] BLUR = {1, 2, 4, 8, 16};
    private static final float[] SHUTTER = {0.25F, 0.5F, 0.75F, 1F};

    @Nullable
    private final Screen parent;
    private final ExportSettings settings = ExportSettings.load();
    private final EditorState editor;
    private EditBox widthBox, heightBox, nameBox;
    @Nullable
    private Path ffmpeg;
    @Nullable
    private String ffmpegVersion;
    private boolean ffmpegChecked;
    @Nullable
    private Set<ExportSettings.Encoder> available;
    @Nullable
    private Component status;
    private int panelX, panelY, panelW, panelH;
    @Nullable
    private String fileName;

    public ExportScreen(@Nullable Screen parent) {
        super(Component.translatable("rewatch.export.title"));
        this.parent = parent;
        this.editor = EditorState.get();
        checkFfmpeg();
    }

    private void checkFfmpeg() {
        ffmpegChecked = false;
        CompletableFuture.supplyAsync(() -> {
            Path p = FfmpegLocator.find();
            return new Object[] {p, p == null ? null : FfmpegLocator.version(p)};
        }, Util.backgroundExecutor()).thenAcceptAsync(r -> {
            ffmpeg = (Path) r[0];
            ffmpegVersion = (String) r[1];
            ffmpegChecked = true;
            FfmpegLocator.availableEncoders().thenAcceptAsync(set -> {
                available = set;
                if (minecraft != null && minecraft.screen == this) {
                    rebuildWidgets();
                }
            }, minecraft);
            if (minecraft != null && minecraft.screen == this) {
                rebuildWidgets();
            }
        }, net.minecraft.client.Minecraft.getInstance());
    }

    @Override
    protected void init() {
        panelW = Math.min(320, width - 16);
        panelH = Math.min(height - 12, 236);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        int x = panelX + 10, w = panelW - 20, half = (w - 4) / 2;
        int y = panelY + 34;

        // Preset and size.
        addRenderableWidget(Button.builder(Component.literal("▾ " + presetName()), b -> {
            int i = presetIndex();
            Preset p = PRESETS.get((i + (hasShiftDown() ? PRESETS.size() - 1 : 1)) % PRESETS.size());
            settings.width = p.width();
            settings.height = p.height();
            settings.fps = p.fps();
            settings.spherical = p.spherical();
            rebuildWidgets();
        }).bounds(x, y, w, 18).tooltip(Tooltip.create(Component.translatable("rewatch.export.preset.tip"))).build());
        y += 21;
        int third = (w - 8) / 3;
        widthBox = numberBox(x + 34, y + 1, third - 34, settings.width);
        heightBox = numberBox(x + third + 4 + 14, y + 1, third - 14, settings.height);
        widthBox.setResponder(v -> parseSize());
        heightBox.setResponder(v -> parseSize());
        if (settings.spherical) {
            // A 360° video is always twice as wide as high.
            heightBox.setEditable(false);
            heightBox.setTextColorUneditable(Theme.TEXT_DIM);
        }
        addRenderableWidget(Button.builder(Component.literal(settings.fps + " fps"), b -> {
            settings.fps = next(FPS, settings.fps, !hasShiftDown());
            rebuildWidgets();
        }).bounds(x + 2 * (third + 4), y, third, 18).build());
        y += 21;

        // Quality and encoder.
        addRenderableWidget(Button.builder(Component.translatable("rewatch.export.quality", settings.quality.label), b -> {
            ExportSettings.Quality[] q = ExportSettings.Quality.values();
            settings.quality = q[(settings.quality.ordinal() + (hasShiftDown() ? q.length - 1 : 1)) % q.length];
            rebuildWidgets();
        }).bounds(x, y, half, 18).tooltip(Tooltip.create(Component.translatable("rewatch.export.quality.tip"))).build());
        Button enc = addRenderableWidget(Button.builder(Component.literal(encoderLabel()), b -> cycleEncoder())
                .bounds(x + half + 4, y, half, 18).tooltip(Tooltip.create(Component.translatable("rewatch.export.encoder.tip"))).build());
        enc.active = available != null;
        y += 21;

        // Motion blur.
        addRenderableWidget(Button.builder(settings.motionBlur <= 1 ? Component.translatable("rewatch.export.blur.off")
                : Component.translatable("rewatch.export.blur", settings.motionBlur), b -> {
            settings.motionBlur = next(BLUR, settings.motionBlur, !hasShiftDown());
            rebuildWidgets();
        }).bounds(x, y, half, 18).tooltip(Tooltip.create(Component.translatable("rewatch.export.blur.tip"))).build());
        Button shutter = addRenderableWidget(Button.builder(Component.translatable("rewatch.export.shutter",
                Math.round(settings.shutter * 360)), b -> {
            int i = 0;
            for (int k = 0; k < SHUTTER.length; k++) {
                if (Math.abs(SHUTTER[k] - settings.shutter) < 0.01) {
                    i = k;
                }
            }
            settings.shutter = SHUTTER[(i + 1) % SHUTTER.length];
            rebuildWidgets();
        }).bounds(x + half + 4, y, half, 18).tooltip(Tooltip.create(Component.translatable("rewatch.export.shutter.tip"))).build());
        shutter.active = settings.motionBlur > 1;
        y += 21;

        // Three checkboxes, spaced by their label widths.
        Checkbox hud = addRenderableWidget(Checkbox.builder(Component.translatable("rewatch.export.hud"), font).pos(x, y)
                .selected(settings.includeHud && !settings.spherical).onValueChange((c, v) -> settings.includeHud = v)
                .tooltip(Tooltip.create(Component.translatable(settings.spherical
                        ? "rewatch.export.hud.tip.spherical" : "rewatch.export.hud.tip"))).build());
        hud.active = !settings.spherical;
        Checkbox wait = addRenderableWidget(Checkbox.builder(Component.translatable("rewatch.export.wait"), font)
                .pos(hud.getX() + hud.getWidth() + 10, y)
                .selected(settings.waitForChunks).onValueChange((c, v) -> settings.waitForChunks = v)
                .tooltip(Tooltip.create(Component.translatable("rewatch.export.wait.tip"))).build());
        addRenderableWidget(Checkbox.builder(Component.translatable("rewatch.export.spherical"), font)
                .pos(Math.max(wait.getX() + wait.getWidth() + 10, x + w - 17 - 6 - font.width(Component.translatable("rewatch.export.spherical"))), y)
                .selected(settings.spherical).onValueChange((c, v) -> {
                    settings.spherical = v;
                    if (v) {
                        settings.width = Math.max(64, settings.width) & ~3;
                        settings.height = settings.width / 2;
                    }
                    rebuildWidgets();
                })
                .tooltip(Tooltip.create(Component.translatable("rewatch.export.spherical.tip"))).build());
        y += 22;

        nameBox = new EditBox(font, x + 34, y + 1, w - 34, 14, Component.translatable("rewatch.export.file"));
        nameBox.setMaxLength(120);
        nameBox.setValue(fileName == null ? defaultName() : fileName);
        nameBox.setResponder(v -> fileName = v);
        addRenderableWidget(nameBox);
        y += 21;

        // FFmpeg.
        if (ffmpegChecked && ffmpeg == null) {
            addRenderableWidget(Button.builder(Component.translatable("rewatch.export.ffmpeg.get"), b -> ConfirmLinkScreen
                    .confirmLinkNow(this, "https://ffmpeg.org/download.html")).bounds(x, y + 11, (w - 8) / 3, 18)
                    .tooltip(Tooltip.create(Component.translatable(FfmpegLocator.isWindows()
                            ? "rewatch.export.ffmpeg.get.tip.windows" : "rewatch.export.ffmpeg.get.tip"))).build());
            addRenderableWidget(Button.builder(Component.translatable("rewatch.export.ffmpeg.locate"), b -> locate())
                    .bounds(x + (w - 8) / 3 + 4, y + 11, (w - 8) / 3, 18).build());
            addRenderableWidget(Button.builder(Component.translatable("rewatch.export.ffmpeg.recheck"), b -> {
                FfmpegLocator.reset();
                checkFfmpeg();
            }).bounds(x + 2 * ((w - 8) / 3 + 4), y + 11, (w - 8) / 3, 18).build());
        }

        int by = panelY + panelH - 24;
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose()).bounds(x, by, (w - 8) / 3, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("rewatch.export.open_folder"), b -> {
            try {
                Files.createDirectories(exportsFolder());
            } catch (Exception ignored) {
            }
            Util.getPlatform().openFile(exportsFolder().toFile());
        }).bounds(x + (w - 8) / 3 + 4, by, (w - 8) / 3, 18).build());
        Button go = addRenderableWidget(Button.builder(Component.translatable("rewatch.export.start"), b -> startExport())
                .bounds(x + 2 * ((w - 8) / 3 + 4), by, (w - 8) / 3, 18).build());
        go.active = canExport();
    }

    private EditBox numberBox(int x, int y, int w, int value) {
        EditBox box = new EditBox(font, x, y, w, 14, Component.empty());
        box.setMaxLength(5);
        box.setFilter(s -> s.matches("[0-9]*"));
        box.setValue(Integer.toString(value));
        return addRenderableWidget(box);
    }

    private void parseSize() {
        try {
            settings.width = Integer.parseInt(widthBox.getValue());
            if (settings.spherical) {
                settings.height = settings.width / 2;
                String h = Integer.toString(settings.height);
                if (!h.equals(heightBox.getValue())) {
                    heightBox.setValue(h);
                }
            } else {
                settings.height = Integer.parseInt(heightBox.getValue());
            }
        } catch (NumberFormatException ignored) {
        }
    }

    private int presetIndex() {
        for (int i = 0; i < PRESETS.size(); i++) {
            Preset p = PRESETS.get(i);
            if (p.width() == settings.width && p.height() == settings.height && p.fps() == settings.fps
                    && p.spherical() == settings.spherical) {
                return i;
            }
        }
        return -1;
    }

    private String presetName() {
        int i = presetIndex();
        return i >= 0 ? PRESETS.get(i).name() : Component.translatable("rewatch.export.custom").getString();
    }

    private static int next(int[] values, int current, boolean up) {
        int best = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                best = i;
            }
        }
        return values[(best + (up ? 1 : values.length - 1)) % values.length];
    }

    private String encoderLabel() {
        if (available == null) {
            return Component.translatable("rewatch.export.encoder.checking").getString();
        }
        if (settings.encoder == ExportSettings.Encoder.AUTO) {
            ExportSettings.Encoder resolved = FfmpegLocator.resolveAuto(available);
            return "Auto: " + shortName(resolved);
        }
        return shortName(settings.encoder) + (available.contains(settings.encoder) ? "" : " ✕");
    }

    private static String shortName(ExportSettings.Encoder e) {
        return switch (e) {
            case X264 -> "x264 (CPU)";
            case X265 -> "HEVC (CPU)";
            case NVENC -> "NVIDIA";
            case AMF -> "AMD";
            case QSV -> "Intel";
            case PNG -> "PNG frames";
            case AUTO -> "Auto";
        };
    }

    private void cycleEncoder() {
        if (available == null) {
            return;
        }
        ExportSettings.Encoder[] all = ExportSettings.Encoder.values();
        int i = settings.encoder.ordinal();
        for (int step = 1; step <= all.length; step++) {
            ExportSettings.Encoder e = all[(i + (hasShiftDown() ? all.length - step : step)) % all.length];
            if (available.contains(e)) {
                settings.encoder = e;
                break;
            }
        }
        rebuildWidgets();
    }

    private ExportSettings.Encoder resolvedEncoder() {
        Set<ExportSettings.Encoder> set = available != null ? available : EnumSet.of(ExportSettings.Encoder.PNG);
        ExportSettings.Encoder e = settings.encoder;
        if (e == ExportSettings.Encoder.AUTO || !set.contains(e)) {
            e = FfmpegLocator.resolveAuto(set);
        }
        return e;
    }

    private boolean canExport() {
        if (lengthSeconds() <= 0) {
            return false;
        }
        return resolvedEncoder() == ExportSettings.Encoder.PNG || ffmpeg != null;
    }

    private double lengthSeconds() {
        return ExportJob.videoSeconds(editor.timeline(), editor.session().durationMs());
    }

    private String defaultName() {
        String rec = editor.session().file().getFileName().toString();
        rec = rec.endsWith(RecordingFiles.EXTENSION) ? rec.substring(0, rec.length() - RecordingFiles.EXTENSION.length()) : rec;
        return rec + " - " + editor.timeline().name;
    }

    private static Path exportsFolder() {
        return net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath().resolve("rewatch").resolve("exports");
    }

    private void locate() {
        String picked;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(1);
            filters.put(stack.UTF8(FfmpegLocator.isWindows() ? "ffmpeg.exe" : "ffmpeg"));
            filters.flip();
            picked = TinyFileDialogs.tinyfd_openFileDialog(Component.translatable("rewatch.export.ffmpeg.locate").getString(),
                    null, filters, "FFmpeg", false);
        }
        if (picked != null && !picked.isBlank()) {
            ReWatchConfig.FFMPEG_PATH.set(picked);
            ReWatchConfig.FFMPEG_PATH.save();
            FfmpegLocator.reset();
            checkFfmpeg();
        }
    }

    private void startExport() {
        parseSize();
        settings.sanitize();
        settings.save();
        ExportSettings.Encoder encoder = resolvedEncoder();
        try {
            Path dir = exportsFolder();
            Files.createDirectories(dir);
            String base = RecordingFiles.sanitize(nameBox.getValue().isBlank() ? defaultName() : nameBox.getValue().trim());
            String ext = encoder == ExportSettings.Encoder.PNG ? "" : ".mp4";
            Path out = dir.resolve(base + ext);
            for (int i = 2; Files.exists(out); i++) {
                out = dir.resolve(base + " (" + i + ")" + ext);
            }
            ExportJob.start(settings, encoder, out, ffmpeg);
        } catch (Exception e) {
            ReWatch.LOGGER.error("Could not start the export", e);
            status = Component.translatable("rewatch.export.failed", String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED);
            if (minecraft.screen != this) {
                minecraft.setScreen(this);
            }
        }
    }

    @Override
    public void onClose() {
        parseSize();
        settings.sanitize();
        settings.save();
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        int x = panelX + 10, w = panelW - 20;
        g.drawString(font, title, x, panelY + 8, Theme.ACCENT, false);
        Timeline t = editor.timeline();
        double secs = lengthSeconds();
        long[] range = ExportJob.range(t, editor.session().durationMs());
        String info = t.name + " · " + ReplaySession.formatTime(range[0]) + " → " + ReplaySession.formatTime(range[1])
                + " · " + String.format(Locale.ROOT, "%.1f s · %d frames", secs, (int) Math.floor(secs * settings.fps));
        g.drawString(font, info, x, panelY + 20, Theme.TEXT_DIM, false);
        // Without a camera path the warning goes after the summary if it fits, else on the hint line at the bottom.
        Component noPath = t.keyframes().isEmpty() ? Component.translatable("rewatch.export.no_path") : null;
        if (noPath != null && font.width(info) + 6 + font.width(noPath) <= w) {
            g.drawString(font, noPath, x + font.width(info) + 6, panelY + 20, Theme.WARNING, false);
            noPath = null;
        }

        int y = panelY + 34 + 21;
        g.drawString(font, Component.translatable("rewatch.export.size"), x, y + 4, Theme.TEXT_DIM, false);
        int third = (w - 8) / 3;
        g.drawString(font, "×", x + third + 6, y + 4, Theme.TEXT_DIM, false);
        y += 21 * 3 + 22;
        g.drawString(font, Component.translatable("rewatch.export.file"), x, y + 4, Theme.TEXT_DIM, false);
        y += 21;

        Component ff;
        if (!ffmpegChecked) {
            ff = Component.translatable("rewatch.export.ffmpeg.checking").withColor(Theme.TEXT_DIM);
        } else if (ffmpeg == null) {
            ff = Component.translatable(resolvedEncoder() == ExportSettings.Encoder.PNG
                    ? "rewatch.export.ffmpeg.missing.png" : "rewatch.export.ffmpeg.missing").withColor(Theme.WARNING);
        } else {
            ff = Component.translatable("rewatch.export.ffmpeg.ok", ffmpegVersion == null ? "?" : ffmpegVersion).withColor(Theme.SPEED);
        }
        g.drawString(font, ff, x, y, Theme.TEXT, false);
        if (status != null) {
            g.drawCenteredString(font, status, width / 2, panelY + panelH - 36, Theme.TEXT);
        } else if (noPath != null) {
            g.drawCenteredString(font, noPath, width / 2, panelY + panelH - 36, Theme.WARNING);
        } else if (settings.spherical) {
            Component cost = Component.translatable("rewatch.export.spherical.cost", settings.rendersPerFrame(),
                    settings.faceSize());
            g.drawCenteredString(font, cost, width / 2, panelY + panelH - 36, Theme.TEXT_FAINT);
        } else if (settings.motionBlur > 1) {
            Component cost = Component.translatable("rewatch.export.blur.cost", settings.motionBlur);
            g.drawCenteredString(font, cost, width / 2, panelY + panelH - 36, Theme.TEXT_FAINT);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0x90000000);
        Theme.panel(g, panelX, panelY, panelW, panelH);
    }
}
