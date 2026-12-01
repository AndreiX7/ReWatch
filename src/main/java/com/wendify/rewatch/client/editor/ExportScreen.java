package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.client.ui.Icons;
import com.wendify.rewatch.client.ui.Segmented;
import com.wendify.rewatch.client.ui.StudioButton;
import com.wendify.rewatch.client.ui.StudioField;
import com.wendify.rewatch.client.ui.StudioMenu;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.client.ui.Toggle;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.render.ExportSettings;
import com.wendify.rewatch.render.FfmpegLocator;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Timeline;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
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

    private static final int ROW = 16, GAP = 3, SECTION = 13, HEADER = 32;

    /** Text drawn by render: section titles and row labels, placed by init. */
    private record Label(Component text, int x, int y, int color) {
    }

    private final List<Label> labels = new ArrayList<>();
    /** Where the FFmpeg line and the hint line go. */
    private int ffmpegX, ffmpegY, hintY, contentW;
    @Nullable
    private StudioMenu menu;

    private int labelW() {
        return contentW < 200 ? 38 : 48;
    }

    private boolean ffmpegMissing() {
        return ffmpegChecked && ffmpeg == null;
    }

    private int videoHeight() {
        return SECTION + 3 * (ROW + GAP);
    }

    private int qualityHeight() {
        return SECTION + 2 * (ROW + GAP);
    }

    private int effectsHeight(int w) {
        return SECTION + 2 * (ROW + GAP) + toggleLines(w) * 16;
    }

    private int fileHeight() {
        return SECTION + ROW + GAP + 12 + (ffmpegMissing() ? ROW + GAP : 0);
    }

    private List<Component> toggleLabels() {
        return List.of(Component.translatable("rewatch.export.hud"), Component.translatable("rewatch.export.wait"),
                Component.translatable("rewatch.export.spherical"), Component.translatable("rewatch.export.sound"));
    }

    private int toggleLines(int w) {
        int lines = 1, x = 0;
        for (Component c : toggleLabels()) {
            int tw = 25 + font.width(c) + 10;
            if (x > 0 && x + tw > w) {
                lines++;
                x = 0;
            }
            x += tw;
        }
        return lines;
    }

    @Override
    protected void init() {
        labels.clear();
        menu = null;
        int footer = 12 + ROW + 8;
        int singleW = Math.min(300, width - 16);
        int singleH = HEADER + videoHeight() + qualityHeight() + effectsHeight(singleW - 20) + fileHeight() + footer + 4;
        boolean twoColumns = singleH > height - 12 && width >= 330;
        if (twoColumns) {
            panelW = Math.min(560, width - 16);
            contentW = (panelW - 20 - 12) / 2;
            int left = videoHeight() + qualityHeight();
            int right = effectsHeight(contentW) + fileHeight();
            panelH = Math.min(height - 8, HEADER + Math.max(left, right) + footer + 4);
        } else {
            panelW = singleW;
            contentW = panelW - 20;
            panelH = Math.min(height - 8, singleH);
        }
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;
        int x = panelX + 10;
        int y = panelY + HEADER + 2;
        y = buildVideo(x, y, contentW);
        y = buildQuality(x, y, contentW);
        if (twoColumns) {
            x += contentW + 12;
            y = panelY + HEADER + 2;
        }
        y = buildEffects(x, y, contentW);
        buildFile(x, y, contentW);

        // Footer: Cancel, Open folder, Start export.
        int fx = panelX + 10, fw = panelW - 20;
        int by = panelY + panelH - ROW - 6;
        hintY = by - 12;
        int startW = Math.max(fw * 2 / 5, font.width(Component.translatable("rewatch.export.start")) + 30);
        int other = (fw - startW - 8) / 2;
        addRenderableWidget(new StudioButton(fx, by, other, ROW, Component.translatable("gui.cancel"), null,
                StudioButton.Style.NORMAL, b -> onClose()));
        addRenderableWidget(new StudioButton(fx + other + 4, by, other, ROW, Component.translatable("rewatch.export.open_folder"),
                "folder", StudioButton.Style.NORMAL, b -> {
            try {
                Files.createDirectories(exportsFolder());
            } catch (Exception ignored) {
            }
            Util.getPlatform().openFile(exportsFolder().toFile());
        }));
        StudioButton go = addRenderableWidget(new StudioButton(fx + 2 * (other + 4), by, fw - 2 * (other + 4), ROW,
                Component.translatable("rewatch.export.start"), "export", StudioButton.Style.ACCENT, b -> startExport()));
        go.active = canExport();
    }

    private void section(String key, int x, int y) {
        labels.add(new Label(Component.translatable(key), x, y + 3, Theme.TEXT_DIM));
    }

    private void rowLabel(String key, int x, int y) {
        labels.add(new Label(Component.translatable(key), x, y + 4, Theme.TEXT_DIM));
    }

    private static <T extends net.minecraft.client.gui.components.AbstractWidget> T tip(T widget, String key) {
        widget.setTooltip(Tooltip.create(Component.translatable(key)));
        return widget;
    }

    private int buildVideo(int x, int y, int w) {
        section("rewatch.export.section.video", x, y);
        y += SECTION;
        StudioButton preset = addRenderableWidget(new StudioButton(x, y, w, ROW, Component.literal(presetName()), "camera",
                StudioButton.Style.NORMAL, b -> openPresetMenu(b.getX(), b.getY() + ROW + 1, b.getWidth())).dropdown());
        tip(preset, "rewatch.export.preset.tip");
        y += ROW + GAP;

        int lw = labelW();
        rowLabel("rewatch.export.size", x, y);
        int fw = (w - lw - 12) / 2;
        widthBox = numberBox(x + lw, y, fw, settings.width);
        heightBox = numberBox(x + lw + fw + 12, y, fw, settings.height);
        labels.add(new Label(Component.literal("×"), x + lw + fw + 3, y + 4, Theme.TEXT_DIM));
        widthBox.setResponder(v -> parseSize());
        heightBox.setResponder(v -> parseSize());
        if (settings.spherical) {
            // A 360° video is always twice as wide as high.
            heightBox.setEditable(false);
        }
        y += ROW + GAP;

        rowLabel("rewatch.export.fps", x, y);
        List<Component> fps = new ArrayList<>();
        int current = -1;
        for (int i = 0; i < FPS.length; i++) {
            fps.add(Component.literal(Integer.toString(FPS[i])));
            if (FPS[i] == settings.fps) {
                current = i;
            }
        }
        addRenderableWidget(new Segmented(x + lw, y, w - lw, ROW, fps, current, i -> {
            settings.fps = FPS[i];
            rebuildWidgets();
        }));
        return y + ROW + GAP;
    }

    private int buildQuality(int x, int y, int w) {
        section("rewatch.export.section.quality", x, y);
        y += SECTION;
        List<Component> names = new ArrayList<>();
        for (ExportSettings.Quality q : ExportSettings.Quality.values()) {
            names.add(Component.literal(q.label));
        }
        tip(addRenderableWidget(new Segmented(x, y, w, ROW, names, settings.quality.ordinal(), i -> {
            settings.quality = ExportSettings.Quality.values()[i];
            rebuildWidgets();
        })), "rewatch.export.quality.tip");
        y += ROW + GAP;
        StudioButton enc = addRenderableWidget(new StudioButton(x, y, w, ROW,
                Component.translatable("rewatch.export.encoder", encoderLabel()), null, StudioButton.Style.NORMAL,
                b -> openEncoderMenu(b.getX(), b.getY() + ROW + 1, b.getWidth())).dropdown());
        tip(enc, "rewatch.export.encoder.tip");
        enc.active = available != null;
        return y + ROW + GAP;
    }

    private int buildEffects(int x, int y, int w) {
        section("rewatch.export.section.effects", x, y);
        y += SECTION;
        int lw = labelW();
        rowLabel("rewatch.export.blur.label", x, y);
        List<Component> blur = new ArrayList<>();
        int current = 0;
        for (int i = 0; i < BLUR.length; i++) {
            blur.add(BLUR[i] <= 1 ? Component.translatable("rewatch.export.off") : Component.literal(BLUR[i] + "×"));
            if (BLUR[i] == settings.motionBlur) {
                current = i;
            }
        }
        tip(addRenderableWidget(new Segmented(x + lw, y, w - lw, ROW, blur, current, i -> {
            settings.motionBlur = BLUR[i];
            rebuildWidgets();
        })), "rewatch.export.blur.tip");
        y += ROW + GAP;

        rowLabel("rewatch.export.shutter.label", x, y);
        List<Component> angles = new ArrayList<>();
        int shutterIndex = 0;
        for (int i = 0; i < SHUTTER.length; i++) {
            angles.add(Component.literal(Math.round(SHUTTER[i] * 360) + "°"));
            if (Math.abs(SHUTTER[i] - settings.shutter) < 0.01) {
                shutterIndex = i;
            }
        }
        Segmented shutter = tip(addRenderableWidget(new Segmented(x + lw, y, w - lw, ROW, angles, shutterIndex, i -> {
            settings.shutter = SHUTTER[i];
            rebuildWidgets();
        })), "rewatch.export.shutter.tip");
        shutter.active = settings.motionBlur > 1;
        y += ROW + GAP;

        // Switches, wrapping onto a second line when the column is narrow.
        int tx = x;
        Toggle hud = new Toggle(tx, y, Component.translatable("rewatch.export.hud"), settings.includeHud && !settings.spherical,
                v -> settings.includeHud = v);
        hud.active = !settings.spherical;
        tip(hud, settings.spherical ? "rewatch.export.hud.tip.spherical" : "rewatch.export.hud.tip");
        Toggle wait = tip(new Toggle(0, y, Component.translatable("rewatch.export.wait"), settings.waitForChunks,
                v -> settings.waitForChunks = v), "rewatch.export.wait.tip");
        Toggle sphere = tip(new Toggle(0, y, Component.translatable("rewatch.export.spherical"), settings.spherical, v -> {
            settings.spherical = v;
            if (v) {
                settings.width = Math.max(64, settings.width) & ~3;
                settings.height = settings.width / 2;
            }
            rebuildWidgets();
        }), "rewatch.export.spherical.tip");
        Toggle sound = tip(new Toggle(0, y, Component.translatable("rewatch.export.sound"), settings.sound,
                v -> settings.sound = v), "rewatch.export.sound.tip");
        int ty = y;
        for (Toggle t : List.of(hud, wait, sphere, sound)) {
            if (tx > x && tx + t.getWidth() > x + w) {
                tx = x;
                ty += 16;
            }
            t.setPosition(tx, ty);
            addRenderableWidget(t);
            tx += t.getWidth() + 10;
        }
        return ty + 16 + 2;
    }

    private void buildFile(int x, int y, int w) {
        section("rewatch.export.section.file", x, y);
        y += SECTION;
        int lw = labelW();
        rowLabel("rewatch.export.file", x, y);
        String ext = resolvedEncoder() == ExportSettings.Encoder.PNG ? "/" : ".mp4";
        int extW = font.width(ext) + 4;
        nameBox = new StudioField(font, x + lw, y, w - lw - extW, ROW, Component.translatable("rewatch.export.file"));
        nameBox.setMaxLength(120);
        nameBox.setValue(fileName == null ? defaultName() : fileName);
        nameBox.setResponder(v -> fileName = v);
        addRenderableWidget(nameBox);
        labels.add(new Label(Component.literal(ext), x + w - extW + 3, y + 4, Theme.TEXT_DIM));
        y += ROW + GAP;
        ffmpegX = x;
        ffmpegY = y + 1;
        y += 12;

        if (ffmpegMissing()) {
            int third = (w - 8) / 3;
            tip(addRenderableWidget(new StudioButton(x, y, third, ROW, Component.translatable("rewatch.export.ffmpeg.get"), null,
                    StudioButton.Style.ACCENT, b -> ConfirmLinkScreen.confirmLinkNow(this, "https://ffmpeg.org/download.html"))),
                    FfmpegLocator.isWindows() ? "rewatch.export.ffmpeg.get.tip.windows" : "rewatch.export.ffmpeg.get.tip");
            addRenderableWidget(new StudioButton(x + third + 4, y, third, ROW, Component.translatable("rewatch.export.ffmpeg.locate"),
                    "folder", StudioButton.Style.NORMAL, b -> locate()));
            addRenderableWidget(new StudioButton(x + 2 * (third + 4), y, w - 2 * (third + 4), ROW,
                    Component.translatable("rewatch.export.ffmpeg.recheck"), "refresh", StudioButton.Style.NORMAL, b -> {
                FfmpegLocator.reset();
                checkFfmpeg();
            }));
        }
    }

    private void openPresetMenu(int x, int y, int w) {
        StudioMenu m = new StudioMenu(x, y).minWidth(w);
        int current = presetIndex();
        for (int i = 0; i < PRESETS.size(); i++) {
            Preset p = PRESETS.get(i);
            m.add(Component.literal(p.name()), () -> {
                settings.width = p.width();
                settings.height = p.height();
                settings.fps = p.fps();
                settings.spherical = p.spherical();
                rebuildWidgets();
            }).checked(i == current);
            if (i == 4 || i == 7) {
                m.separator();
            }
        }
        menu = m.fitTo(width, height);
    }

    private void openEncoderMenu(int x, int y, int w) {
        if (available == null) {
            return;
        }
        StudioMenu m = new StudioMenu(x, y).minWidth(w);
        for (ExportSettings.Encoder e : ExportSettings.Encoder.values()) {
            if (e != ExportSettings.Encoder.AUTO && !available.contains(e)) {
                continue;
            }
            String name = e == ExportSettings.Encoder.AUTO ? "Auto (" + shortName(FfmpegLocator.resolveAuto(available)) + ")" : shortName(e);
            m.add(Component.literal(name), () -> {
                settings.encoder = e;
                rebuildWidgets();
            }).checked(settings.encoder == e);
            if (e == ExportSettings.Encoder.AUTO) {
                m.separator();
            }
        }
        menu = m.fitTo(width, height);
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
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (menu != null && key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            menu = null;
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private EditBox numberBox(int x, int y, int w, int value) {
        EditBox box = new StudioField(font, x, y, w, ROW, Component.empty());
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

    private String encoderLabel() {
        if (available == null) {
            return Component.translatable("rewatch.export.encoder.checking").getString();
        }
        if (settings.encoder == ExportSettings.Encoder.AUTO) {
            ExportSettings.Encoder resolved = FfmpegLocator.resolveAuto(available);
            return "Auto (" + shortName(resolved) + ")";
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
        // While a menu is open, the widgets under it do not light up.
        boolean menuOpen = menu != null;
        super.render(g, menuOpen ? -1 : mouseX, menuOpen ? -1 : mouseY, partialTick);
        int x = panelX + 10, w = panelW - 20;
        Icons.draw(g, "export", x, panelY + 6, 12, Theme.ACCENT_WARM);
        g.drawString(font, title, x + 16, panelY + 8, Theme.TEXT, false);
        Timeline t = editor.timeline();
        double secs = lengthSeconds();
        long[] range = ExportJob.range(t, editor.session().durationMs());
        String info = t.name + " · " + ReplaySession.formatTime(range[0]) + " → " + ReplaySession.formatTime(range[1])
                + " · " + String.format(Locale.ROOT, "%.1f s · %d frames", secs, (int) Math.floor(secs * settings.fps));
        g.drawString(font, font.plainSubstrByWidth(info, w), x, panelY + 19, Theme.TEXT_DIM, false);
        g.fill(panelX + 1, panelY + HEADER - 2, panelX + panelW - 1, panelY + HEADER - 1, Theme.PANEL_BORDER);
        // Without a camera path the warning goes after the summary if it fits, else on the hint line at the bottom.
        Component noPath = t.keyframes().isEmpty() ? Component.translatable("rewatch.export.no_path") : null;
        if (noPath != null && font.width(info) + 6 + font.width(noPath) <= w) {
            g.drawString(font, noPath, x + font.width(info) + 6, panelY + 19, Theme.WARNING, false);
            noPath = null;
        }
        for (Label l : labels) {
            g.drawString(font, l.text(), l.x(), l.y(), l.color(), false);
        }

        Component ff;
        int dot;
        if (!ffmpegChecked) {
            ff = Component.translatable("rewatch.export.ffmpeg.checking");
            dot = Theme.TEXT_FAINT;
        } else if (ffmpeg == null) {
            ff = Component.translatable(resolvedEncoder() == ExportSettings.Encoder.PNG
                    ? "rewatch.export.ffmpeg.missing.png" : "rewatch.export.ffmpeg.missing");
            dot = Theme.WARNING;
        } else {
            ff = Component.translatable("rewatch.export.ffmpeg.ok", ffmpegVersion == null ? "?" : ffmpegVersion);
            dot = Theme.SHAKE;
        }
        Theme.circle(g, ffmpegX + 2, ffmpegY + 3, 2, dot);
        g.drawString(font, font.substrByWidth(ff, contentW - 8).getString(), ffmpegX + 8, ffmpegY, dot == Theme.SHAKE ? Theme.TEXT_DIM : dot, false);

        Component hint = null;
        int hintColor = Theme.TEXT_FAINT;
        if (status != null) {
            hint = status;
            hintColor = Theme.TEXT;
        } else if (noPath != null) {
            hint = noPath;
            hintColor = Theme.WARNING;
        } else if (settings.spherical) {
            hint = Component.translatable("rewatch.export.spherical.cost", settings.rendersPerFrame(), settings.faceSize());
        } else if (settings.motionBlur > 1) {
            hint = Component.translatable("rewatch.export.blur.cost", settings.motionBlur);
        }
        if (hint != null) {
            g.drawCenteredString(font, hint, width / 2, hintY, hintColor);
        }
        if (menu != null) {
            menu.render(g, mouseX, mouseY);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0x90000000);
        Theme.roundedBox(g, panelX, panelY, panelW, panelH, Theme.PANEL | 0xFF000000, Theme.PANEL_BORDER);
    }
}
