package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.actor.ActorDirector;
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
import com.wendify.rewatch.render.QueueRunner;
import com.wendify.rewatch.render.RenderQueue;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.HiddenEdits;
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
import net.minecraft.util.FormattedCharSequence;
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
    /** Exports to render one after another with these settings; saved beside the recording. */
    private final RenderQueue queue;

    public ExportScreen(@Nullable Screen parent) {
        super(Component.translatable("rewatch.export.title"));
        this.parent = parent;
        this.editor = EditorState.get();
        this.queue = QueueRunner.load(editor.session().file());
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

    private static final int ROW = 16, GAP = 3, BAR = 20, CARD_HEAD = 13, PAD = 6, CARD_GAP = 5;

    /** Text drawn by render: card titles and row labels, placed by init. */
    private record Label(Component text, int x, int y, int color) {
    }

    private final List<Label> labels = new ArrayList<>();
    /** The cards behind each group of settings: x, y, w, h. */
    private final List<int[]> cards = new ArrayList<>();
    /** Where the summary chips, the hint line and the FFmpeg status go. */
    private int chipsY, chipsH, hintY, footY, contentW;
    /** The warning about hidden animation, wrapped to the window; empty when there is none. */
    private List<FormattedCharSequence> warning = List.of();
    @Nullable
    private StudioMenu menu;

    private int labelW() {
        return contentW < 230 ? 40 : 50;
    }

    private boolean ffmpegMissing() {
        return ffmpegChecked && ffmpeg == null;
    }

    private int videoHeight() {
        return CARD_HEAD + 4 * (ROW + GAP) - GAP + 2 * PAD;
    }

    private int blurHeight() {
        return CARD_HEAD + 2 * (ROW + GAP) - GAP + 2 * PAD + (blurNote() != null ? 11 : 0);
    }

    private int optionsHeight() {
        return CARD_HEAD + 2 * 16 + 2 * PAD - 2;
    }

    private int fileHeight() {
        return CARD_HEAD + ROW + 2 * PAD + (ffmpegMissing() ? ROW + GAP : 0) + ROW + GAP;
    }

    /** What motion blur or 360° costs, shown under the blur settings. */
    @Nullable
    private Component blurNote() {
        if (settings.spherical) {
            return Component.translatable("rewatch.export.spherical.cost", settings.rendersPerFrame(), settings.faceSize());
        }
        if (settings.motionBlur > 1) {
            return Component.translatable("rewatch.export.blur.cost", settings.motionBlur);
        }
        return null;
    }

    /**
     * A warning when a tab's animation is switched off in the editor: a video leaves it out too. Null when everything
     * that is animated shows.
     */
    @Nullable
    static Component hiddenWarning(Timeline t) {
        if (!ActorDirector.showEdits && !t.actors().isEmpty()) {
            return Component.translatable("rewatch.export.warn.all_hidden", Component.translatable("rewatch.actor.all_off"));
        }
        List<String> names = HiddenEdits.names(t);
        return names.isEmpty() ? null : Component.translatable("rewatch.export.warn.edits_hidden",
                Component.translatable("rewatch.actor.edits_off"), HiddenEdits.list(names));
    }

    /** Wraps the warning to a width and returns the height it needs above the footer. */
    private int wrapWarning(int w) {
        Component c = hiddenWarning(editor.timeline());
        warning = c == null ? List.of() : font.split(c, w);
        return warning.isEmpty() ? 0 : warning.size() * 10 + 2;
    }

    /** The clip summary: timeline, range, length, frames, and rough size and time. */
    private List<String> chips() {
        Timeline t = editor.timeline();
        double secs = lengthSeconds();
        long[] range = ExportJob.range(t, editor.session().durationMs());
        int frames = (int) Math.floor(secs * settings.fps);
        List<String> out = new ArrayList<>();
        out.add(t.name);
        out.add(ReplaySession.formatTime(range[0]) + " → " + ReplaySession.formatTime(range[1]));
        out.add(String.format(Locale.ROOT, "%.1f s", secs));
        out.add(frames + " " + Component.translatable("rewatch.export.frames").getString());
        if (frames > 0) {
            out.add("≈ " + formatBytes(estimatedBytes(secs, frames)));
            double ms = estimatedMillis(frames);
            if (ms > 0) {
                out.add(Component.translatable("rewatch.export.estimate.time", ExportJob.formatDuration((long) ms)).getString());
            }
        }
        return out;
    }

    /**
     * A rough file size. Video: bits per pixel from the quality (CRF; every 6 steps halves it), measured on typical
     * Minecraft footage; PNG frames: about 1.6 bytes a pixel. Sound adds 192 kbit/s.
     */
    private double estimatedBytes(double secs, int frames) {
        double pixels = (double) settings.width * settings.height;
        double bytes;
        if (resolvedEncoder() == ExportSettings.Encoder.PNG) {
            bytes = frames * pixels * 1.6;
        } else {
            double bpp = 0.24 * Math.pow(2, (18 - settings.quality.crf) / 6.0);
            bytes = bpp * pixels * frames / 8;
        }
        if (settings.sound) {
            bytes += secs * 192_000 / 8;
        }
        return bytes;
    }

    /** A rough render time from how fast the last exports went; 0 when there were none yet. */
    private double estimatedMillis(int frames) {
        double rate = ReWatchConfig.EXPORT_MS_PER_MEGAPIXEL.get();
        if (rate <= 0) {
            return 0;
        }
        double mp = settings.spherical ? settings.faceSize() * (double) settings.faceSize() / 1e6
                : settings.width * (double) settings.height / 1e6;
        return rate * frames * settings.rendersPerFrame() * mp;
    }

    private static String formatBytes(double bytes) {
        if (bytes >= 1e9) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / 1e9);
        }
        return String.format(Locale.ROOT, "%.0f MB", Math.max(1, bytes / 1e6));
    }

    /** Lines the summary chips take in a width. */
    private int chipLines(int w) {
        int lines = 1, x = 0;
        for (String c : chips()) {
            int cw = font.width(c) + 8;
            if (x > 0 && x + cw > w) {
                lines++;
                x = 0;
            }
            x += cw + 3;
        }
        return lines;
    }

    @Override
    protected void init() {
        labels.clear();
        cards.clear();
        menu = null;
        int footer = ROW + 12;
        int singleW = Math.min(340, width - 16);
        int singleChips = chipLines(singleW - 20) * 14;
        int singleH = BAR + 6 + singleChips + 4 + videoHeight() + blurHeight() + optionsHeight() + fileHeight() + 3 * CARD_GAP
                + 14 + footer + wrapWarning(singleW - 20);
        boolean twoColumns = singleH > height - 12 && width >= 360;
        int columnW;
        if (twoColumns) {
            panelW = Math.min(600, width - 16);
            columnW = (panelW - 20 - 8) / 2;
            chipsH = chipLines(panelW - 20) * 14;
            int left = videoHeight() + CARD_GAP + blurHeight();
            int right = optionsHeight() + CARD_GAP + fileHeight();
            panelH = Math.min(height - 8, BAR + 6 + chipsH + 4 + Math.max(left, right) + 14 + footer + wrapWarning(panelW - 20));
        } else {
            panelW = singleW;
            columnW = panelW - 20;
            chipsH = singleChips;
            panelH = Math.min(height - 8, singleH);
        }
        contentW = columnW - 2 * PAD;
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        // Title bar: close button on the right.
        addRenderableWidget(new StudioButton(panelX + panelW - 4 - 14, panelY + (BAR - 14) / 2, 14, 14, Component.empty(), "close",
                StudioButton.Style.NORMAL, b -> onClose()));
        chipsY = panelY + BAR + 6;
        int x = panelX + 10;
        int top = chipsY + chipsH + 4;
        int y = top;
        y = card(x, y, columnW, videoHeight(), "rewatch.export.section.video", this::buildVideo);
        y = card(x, y, columnW, blurHeight(), "rewatch.export.section.blur", this::buildBlur);
        if (twoColumns) {
            x += columnW + 8;
            y = top;
        }
        y = card(x, y, columnW, optionsHeight(), "rewatch.export.section.options", this::buildOptions);
        card(x, y, columnW, fileHeight(), "rewatch.export.section.file", this::buildFile);

        // Footer: FFmpeg on the left (drawn by render); Cancel and Start export on the right.
        int fx = panelX + 10, fw = panelW - 20;
        footY = panelY + panelH - ROW - 6;
        hintY = footY - 13;
        int startW = font.width(Component.translatable("rewatch.export.start")) + 34;
        int cancelW = font.width(Component.translatable("gui.cancel")) + 20;
        StudioButton go = addRenderableWidget(new StudioButton(fx + fw - startW, footY, startW, ROW,
                Component.translatable("rewatch.export.start"), "export", StudioButton.Style.ACCENT, b -> startExport()));
        go.active = canExport();
        addRenderableWidget(new StudioButton(fx + fw - startW - 4 - cancelW, footY, cancelW, ROW, Component.translatable("gui.cancel"),
                null, StudioButton.Style.NORMAL, b -> onClose()));
    }

    @FunctionalInterface
    private interface CardBody {
        void build(int x, int y, int w);
    }

    /** A card with a title and its settings inside; returns the y below it. */
    private int card(int x, int y, int w, int h, String titleKey, CardBody body) {
        cards.add(new int[] {x, y, w, h});
        labels.add(new Label(Component.translatable(titleKey), x + PAD, y + PAD - 1, Theme.TEXT_DIM));
        body.build(x + PAD, y + PAD + CARD_HEAD, w - 2 * PAD);
        return y + h + CARD_GAP;
    }

    private void rowLabel(String key, int x, int y) {
        labels.add(new Label(Component.translatable(key), x, y + 4, Theme.TEXT_DIM));
    }

    private static <T extends net.minecraft.client.gui.components.AbstractWidget> T tip(T widget, String key) {
        widget.setTooltip(Tooltip.create(Component.translatable(key)));
        return widget;
    }

    private void buildVideo(int x, int y, int w) {
        int lw = labelW();
        // Size: a preset, or the width and height typed in.
        rowLabel("rewatch.export.size", x, y);
        int boxes = Math.max(40, (w - lw) / 4);
        int pw = w - lw - 2 * boxes - 12 - 4;
        StudioButton preset = addRenderableWidget(new StudioButton(x + lw, y, pw, ROW, Component.literal(presetName()), null,
                StudioButton.Style.NORMAL, b -> openPresetMenu(b.getX(), b.getY() + ROW + 1, Math.max(b.getWidth(), 150))).dropdown());
        tip(preset, "rewatch.export.preset.tip");
        int bx = x + lw + pw + 4;
        widthBox = numberBox(bx, y, boxes, settings.width);
        heightBox = numberBox(bx + boxes + 12, y, boxes, settings.height);
        labels.add(new Label(Component.literal("×"), bx + boxes + 3, y + 4, Theme.TEXT_DIM));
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
        y += ROW + GAP;

        rowLabel("rewatch.export.quality.label", x, y);
        List<Component> names = new ArrayList<>();
        for (ExportSettings.Quality q : ExportSettings.Quality.values()) {
            names.add(Component.literal(q.label));
        }
        tip(addRenderableWidget(new Segmented(x + lw, y, w - lw, ROW, names, settings.quality.ordinal(), i -> {
            settings.quality = ExportSettings.Quality.values()[i];
            rebuildWidgets();
        })), "rewatch.export.quality.tip");
        y += ROW + GAP;

        rowLabel("rewatch.export.encoder.label", x, y);
        StudioButton enc = addRenderableWidget(new StudioButton(x + lw, y, w - lw, ROW, Component.literal(encoderLabel()), null,
                StudioButton.Style.NORMAL, b -> openEncoderMenu(b.getX(), b.getY() + ROW + 1, b.getWidth())).dropdown());
        tip(enc, "rewatch.export.encoder.tip");
        enc.active = available != null;
    }

    private void buildBlur(int x, int y, int w) {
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
        Component note = blurNote();
        if (note != null) {
            labels.add(new Label(note, x, y + 1, Theme.TEXT_FAINT));
        }
    }

    private void buildOptions(int x, int y, int w) {
        // Two columns of switches.
        int colW = (w - 6) / 2;
        Toggle sound = tip(new Toggle(x, y, Component.translatable("rewatch.export.sound"), settings.sound,
                v -> settings.sound = v), "rewatch.export.sound.tip");
        Toggle wait = tip(new Toggle(x + colW + 6, y, Component.translatable("rewatch.export.wait"), settings.waitForChunks,
                v -> settings.waitForChunks = v), "rewatch.export.wait.tip");
        Toggle hud = new Toggle(x, y + 16, Component.translatable("rewatch.export.hud"), settings.includeHud && !settings.spherical,
                v -> settings.includeHud = v);
        hud.active = !settings.spherical;
        tip(hud, settings.spherical ? "rewatch.export.hud.tip.spherical" : "rewatch.export.hud.tip");
        Toggle sphere = tip(new Toggle(x + colW + 6, y + 16, Component.translatable("rewatch.export.spherical"), settings.spherical, v -> {
            settings.spherical = v;
            if (v) {
                settings.width = Math.max(64, settings.width) & ~3;
                settings.height = settings.width / 2;
            }
            rebuildWidgets();
        }), "rewatch.export.spherical.tip");
        for (Toggle t : List.of(sound, wait, hud, sphere)) {
            addRenderableWidget(t);
        }
    }

    private void buildFile(int x, int y, int w) {
        String ext = resolvedEncoder() == ExportSettings.Encoder.PNG ? "/" : ".mp4";
        int extW = font.width(ext) + 6;
        nameBox = new StudioField(font, x, y, w - extW - ROW - 4, ROW, Component.translatable("rewatch.export.file"));
        nameBox.setMaxLength(120);
        nameBox.setValue(fileName == null ? defaultName() : fileName);
        nameBox.setResponder(v -> fileName = v);
        addRenderableWidget(nameBox);
        labels.add(new Label(Component.literal(ext), x + w - extW - ROW - 1, y + 4, Theme.TEXT_DIM));
        tip(addRenderableWidget(new StudioButton(x + w - ROW, y, ROW, ROW, Component.empty(), "folder", StudioButton.Style.NORMAL, b -> {
            try {
                Files.createDirectories(exportsFolder());
            } catch (Exception ignored) {
            }
            Util.getPlatform().openFile(exportsFolder().toFile());
        })), "rewatch.export.open_folder");
        y += ROW + GAP;

        // The render queue: add this tab and range, or open the list.
        int half = (w - 4) / 2;
        StudioButton add = tip(addRenderableWidget(new StudioButton(x, y, half, ROW, Component.translatable("rewatch.export.queue.add"),
                "plus", StudioButton.Style.NORMAL, b -> addToQueue())), "rewatch.export.queue.add.tip");
        add.active = lengthSeconds() > 0 && !QueueRunner.isRunning();
        tip(addRenderableWidget(new StudioButton(x + half + 4, y, w - half - 4, ROW,
                Component.translatable("rewatch.export.queue.open", queue.size()), "list", StudioButton.Style.NORMAL,
                b -> minecraft.setScreen(new RenderQueueScreen(this, queue)))), "rewatch.export.queue.open.tip");
        y += ROW + GAP;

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
        return defaultName(editor.timeline());
    }

    /** The file name an export of a tab gets unless another is typed: recording name, then tab name. */
    String defaultName(Timeline t) {
        return recordingName() + " - " + t.name;
    }

    private String recordingName() {
        String rec = editor.session().file().getFileName().toString();
        return rec.endsWith(RecordingFiles.EXTENSION) ? rec.substring(0, rec.length() - RecordingFiles.EXTENSION.length()) : rec;
    }

    // ------------------------------------------------------------------ render queue

    /** Queues the active tab with its range, under the name in the file box. */
    private void addToQueue() {
        Timeline t = editor.timeline();
        long[] range = ExportJob.range(t, editor.session().durationMs());
        if (range[1] <= range[0]) {
            return;
        }
        String name = nameBox.getValue().isBlank() ? defaultName() : nameBox.getValue().trim();
        queue.add(new RenderQueue.Job(name, t.name, editor.activeIndex(), range[0], range[1]));
        saveQueue();
        fileName = null;
        status = Component.translatable("rewatch.export.queue.added", name, queue.size());
        rebuildWidgets();
    }

    void saveQueue() {
        QueueRunner.save(editor.session().file(), queue);
    }

    EditorState editor() {
        return editor;
    }

    /** Whether the queue can start now: jobs in it, and an encoder that can run (FFmpeg found unless PNG frames). */
    boolean canRenderQueue() {
        return !queue.isEmpty() && !QueueRunner.isRunning() && !ExportJob.isRunning()
                && (resolvedEncoder() == ExportSettings.Encoder.PNG || ffmpeg != null);
    }

    /** A short line of the shared video settings, for the queue window. */
    String settingsSummary() {
        return settings.width + "×" + settings.height + " · " + settings.fps + " fps · " + settings.quality.label + " · "
                + (available == null ? "…" : shortName(resolvedEncoder()));
    }

    /** Renders every queued job with the settings on this screen. */
    void startQueue() {
        parseSize();
        settings.sanitize();
        settings.save();
        try {
            Path dir = exportsFolder();
            Files.createDirectories(dir);
            QueueRunner.start(queue, settings, resolvedEncoder(), ffmpeg, dir, recordingName());
        } catch (Exception e) {
            ReWatch.LOGGER.error("Could not start the render queue", e);
            status = Component.translatable("rewatch.export.failed", String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED);
            if (minecraft.screen != this) {
                minecraft.setScreen(this);
            }
        }
    }

    static Path exportsFolder() {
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

    /** Just the version number of an FFmpeg version string ("9.0.2-full_build-www.gyan.dev" gives "9.0.2"). */
    static String shortVersion(@Nullable String version) {
        if (version == null || version.isBlank()) {
            return "?";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+(\\.\\d+)*").matcher(version);
        return m.find() ? m.group() : version.split("[-\\s]")[0];
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // While a menu is open, the widgets under it do not light up.
        boolean menuOpen = menu != null;
        super.render(g, menuOpen ? -1 : mouseX, menuOpen ? -1 : mouseY, partialTick);
        int x = panelX + 10, w = panelW - 20;
        Icons.draw(g, "export", x, panelY + (BAR - 12) / 2, 12, Theme.ACCENT_WARM);
        g.drawString(font, title, x + 16, panelY + (BAR - 8) / 2, Theme.TEXT, false);

        // Summary chips, wrapping.
        int cx = x, cy = chipsY;
        for (String c : chips()) {
            int cw = font.width(c) + 8;
            if (cx > x && cx + cw > x + w) {
                cx = x;
                cy += 14;
            }
            Theme.roundedBox(g, cx, cy, cw, 12, Theme.FIELD, Theme.FIELD_BORDER);
            g.drawString(font, c, cx + 4, cy + 2, c.startsWith("≈") || c.startsWith("~") ? Theme.TEXT_DIM : Theme.TEXT, false);
            cx += cw + 3;
        }
        for (Label l : labels) {
            g.drawString(font, l.text(), l.x(), l.y(), l.color(), false);
        }

        // FFmpeg, bottom left.
        Component ff;
        int dot;
        if (!ffmpegChecked) {
            ff = Component.translatable("rewatch.export.ffmpeg.checking");
            dot = Theme.TEXT_FAINT;
        } else if (ffmpeg == null) {
            ff = Component.translatable("rewatch.export.ffmpeg.not_found");
            dot = Theme.WARNING;
        } else {
            ff = Component.literal("FFmpeg " + shortVersion(ffmpegVersion));
            dot = Theme.SHAKE;
        }
        Theme.circle(g, x + 2, footY + ROW / 2, 2, dot);
        g.drawString(font, ff, x + 8, footY + (ROW - 8) / 2, dot == Theme.SHAKE ? Theme.TEXT_DIM : dot, false);

        // One line above the footer: what went wrong, or what is missing.
        Component hint = null;
        int hintColor = Theme.TEXT_FAINT;
        if (status != null) {
            hint = status;
            hintColor = Theme.TEXT;
        } else if (editor.timeline().keyframes().isEmpty()) {
            hint = Component.translatable("rewatch.export.no_path");
            hintColor = Theme.WARNING;
        } else if (ffmpegMissing()) {
            hint = Component.translatable(resolvedEncoder() == ExportSettings.Encoder.PNG
                    ? "rewatch.export.ffmpeg.missing.png" : "rewatch.export.ffmpeg.missing");
            hintColor = Theme.WARNING;
        }
        if (hint != null) {
            g.drawCenteredString(font, font.substrByWidth(hint, w).getString(), width / 2, hintY, hintColor);
        }
        for (int i = 0; i < warning.size(); i++) {
            FormattedCharSequence line = warning.get(i);
            g.drawString(font, line, (width - font.width(line)) / 2, hintY - 2 - (warning.size() - i) * 10, Theme.WARNING, false);
        }
        if (menu != null) {
            menu.render(g, mouseX, mouseY);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 0x90000000);
        Theme.roundedBox(g, panelX, panelY, panelW, panelH, Theme.PANEL | 0xFF000000, Theme.PANEL_BORDER);
        // Title bar.
        g.fill(panelX + 1, panelY + 1, panelX + panelW - 1, panelY + BAR, Theme.PANEL_LIGHT | 0xFF000000);
        g.fill(panelX + 1, panelY + BAR, panelX + panelW - 1, panelY + BAR + 1, Theme.PANEL_BORDER);
        for (int[] c : cards) {
            Theme.roundedBox(g, c[0], c[1], c[2], c[3], Theme.PANEL_LIGHT | 0xFF000000, Theme.PANEL_BORDER);
        }
        // Footer line.
        g.fill(panelX + 1, footY - 5, panelX + panelW - 1, footY - 4, Theme.PANEL_BORDER);
    }
}
