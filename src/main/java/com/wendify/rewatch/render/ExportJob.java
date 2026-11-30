package com.wendify.rewatch.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.client.editor.EditorScreen;
import com.wendify.rewatch.client.editor.EditorState;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.PathEvaluator;
import com.wendify.rewatch.timeline.TimeMap;
import com.wendify.rewatch.timeline.Timeline;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fStack;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * Renders a camera path to a video, frame by frame, independent of how fast the computer is.
 *
 * <p>Each output frame has an exact replay time. The game's frame timer is taken over (see the timer mixin): it runs
 * exactly the game ticks needed to reach that time and reports the exact partial tick, so entities, particles and the
 * camera are where they should be at that instant. A frame is only kept once the world around the camera has finished
 * building, then read back from the GPU and handed to a writer thread that feeds FFmpeg. With motion blur, several
 * sub-frames spread over the shutter time are averaged into each frame.
 */
public final class ExportJob {
    @Nullable
    private static ExportJob running;

    private enum Phase { SEEKING, WARMUP, RENDERING }

    private static final double TICK_MS = 50.0;
    private static final long WARMUP_TIMEOUT_MS = 20_000;
    private static final long FRAME_SETTLE_TIMEOUT_MS = 3_000;

    private final Minecraft mc = Minecraft.getInstance();
    private final ExportSettings settings;
    private final ExportSettings.Encoder encoder;
    private final ReplaySession session;
    private final PathEvaluator evaluator;
    private final boolean hasPath;
    private final TimeMap timeMap;
    private final long startMs;
    private final int totalFrames;
    private final Path output;
    private final FrameSink sink;

    private Phase phase = Phase.SEEKING;
    private long phaseStarted = Util.getMillis();
    private int settledFrames;
    private int frameIndex;
    private int subIndex;
    /** Session time when rendering began; tick n ends at base + 50 * n. */
    private double baseMs;
    private int ticksIssued;
    private int ticksNeeded;
    private double targetMs;
    private float partial;
    private boolean targetSet;
    private long holdingSince;
    private final long startedAt = Util.getMillis();

    // GPU read-back and blending.
    @Nullable
    private ByteBuffer readBuffer;
    @Nullable
    private int[] accumulator;
    private final BlockingQueue<byte[]> freeBuffers;
    private final BlockingQueue<byte[]> queue;
    private static final byte[] END = new byte[0];
    private final Thread writer;
    @Nullable
    private volatile Throwable writerError;
    private volatile boolean cancelRequested;

    // What is put back afterwards.
    private final boolean savedHideGui;
    private final int savedFramerate;
    private final boolean savedVsync;

    private ExportJob(ExportSettings settings, ExportSettings.Encoder encoder, Path output, Path ffmpeg) throws IOException {
        this.settings = settings;
        this.encoder = encoder;
        this.session = ReplaySession.current();
        EditorState editor = EditorState.get();
        Timeline timeline = editor.timeline().copy();
        this.evaluator = new PathEvaluator(timeline);
        this.hasPath = !timeline.keyframes().isEmpty();
        long[] range = range(timeline, session.durationMs());
        this.startMs = range[0];
        this.timeMap = new TimeMap(timeline, range[0], range[1]);
        this.totalFrames = Math.max(1, (int) Math.floor(timeMap.videoDurationMs() / 1000.0 * settings.fps));
        this.output = output;
        this.sink = FrameSink.create(settings, encoder, output, ffmpeg);
        int frameBytes = settings.width * settings.height * 4;
        this.freeBuffers = new ArrayBlockingQueue<>(4);
        this.queue = new ArrayBlockingQueue<>(5);
        for (int i = 0; i < 3; i++) {
            freeBuffers.add(new byte[frameBytes]);
        }
        this.writer = new Thread(this::writeLoop, "ReWatch video writer");
        this.writer.setDaemon(true);
        this.savedHideGui = mc.options.hideGui;
        this.savedFramerate = mc.options.framerateLimit().get();
        this.savedVsync = mc.options.enableVsync().get();
    }

    // ------------------------------------------------------------------ public API

    public static boolean isRunning() {
        return running != null;
    }

    @Nullable
    public static ExportJob running() {
        return running;
    }

    public static void cancelRunning() {
        if (running != null) {
            running.cancelRequested = true;
        }
    }

    public static boolean includesHud() {
        return running != null && running.settings.includeHud;
    }

    /** Starts an export of the editor's active timeline. Throws if it cannot start (FFmpeg missing or failing). */
    public static void start(ExportSettings settings, ExportSettings.Encoder encoder, Path output, @Nullable Path ffmpeg)
            throws IOException {
        if (running != null) {
            throw new IllegalStateException("An export is already running");
        }
        if (encoder != ExportSettings.Encoder.PNG && ffmpeg == null) {
            throw new IOException("FFmpeg was not found");
        }
        ReplaySession session = ReplaySession.current();
        if (session == null || !session.isLoaded()) {
            throw new IllegalStateException("No replay is open");
        }
        ExportJob job = new ExportJob(settings, encoder, output, ffmpeg);
        job.begin();
        running = job;
    }

    private void begin() {
        EditorState.get().stopPreview();
        mc.setScreen(null);
        session.setSpeed(1.0);
        session.setPaused(true);
        session.seek(timeMap.startMs());
        mc.options.hideGui = !settings.includeHud;
        mc.options.framerateLimit().set(260);
        mc.options.enableVsync().set(false);
        mc.getSoundManager().pause();
        applySize();
        readBuffer = MemoryUtil.memAlloc(settings.width * settings.height * 4);
        if (settings.motionBlur > 1) {
            accumulator = new int[settings.width * settings.height * 4];
        }
        writer.start();
        phase = Phase.SEEKING;
        phaseStarted = Util.getMillis();
        ReWatch.LOGGER.info("Exporting {} frames at {}x{} {} fps ({}, motion blur {}) to {}", totalFrames, settings.width,
                settings.height, settings.fps, encoder, settings.motionBlur, output);
    }

    /** Makes the game render at the video's size. Re-applied if the window is resized during the export. */
    private void applySize() {
        Window window = mc.getWindow();
        if (window.framebufferWidth != settings.width || window.framebufferHeight != settings.height) {
            window.framebufferWidth = settings.width;
            window.framebufferHeight = settings.height;
            mc.resizeDisplay();
        }
    }

    private void restoreSize() {
        Window window = mc.getWindow();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var w = stack.mallocInt(1);
            var h = stack.mallocInt(1);
            GLFW.glfwGetFramebufferSize(window.getWindow(), w, h);
            window.framebufferWidth = Math.max(1, w.get(0));
            window.framebufferHeight = Math.max(1, h.get(0));
        }
        mc.resizeDisplay();
    }

    /**
     * Shows the frame in the window, scaled to fit with black bars (the window and the video sizes differ). Returns
     * false to fall back to the plain copy.
     */
    public static boolean showFitted(RenderTarget target) {
        Minecraft mc = Minecraft.getInstance();
        int ww, wh;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var w = stack.mallocInt(1);
            var h = stack.mallocInt(1);
            GLFW.glfwGetFramebufferSize(mc.getWindow().getWindow(), w, h);
            ww = w.get(0);
            wh = h.get(0);
        }
        if (ww <= 0 || wh <= 0) {
            return true;
        }
        double scale = Math.min(ww / (double) target.width, wh / (double) target.height);
        int dw = (int) (target.width * scale), dh = (int) (target.height * scale);
        int dx = (ww - dw) / 2, dy = (wh - dh) / 2;
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
        GlStateManager._viewport(0, 0, ww, wh);
        GlStateManager._clearColor(0, 0, 0, 1);
        GlStateManager._clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, target.width, target.height, dx, dy, dx + dw, dy + dh, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        return true;
    }

    // ------------------------------------------------------------------ timing (called by the timer mixin)

    /**
     * How many game ticks to run before the next frame, and the partial tick to render it at. Returns the tick count;
     * the partial tick is read back with {@link #partialTick()}.
     */
    public static int ticksForFrame() {
        ExportJob job = running;
        return job == null ? 0 : job.nextTicks();
    }

    public static float partialTick() {
        ExportJob job = running;
        return job == null ? 0 : job.partial;
    }

    private int nextTicks() {
        switch (phase) {
            case SEEKING -> {
                // The session handles the seek on a tick; it is paused, so time does not move.
                partial = 1F;
                return 1;
            }
            case WARMUP -> {
                partial = 1F;
                return 0;
            }
            default -> {
            }
        }
        if (!targetSet) {
            double videoMs = frameIndex * 1000.0 / settings.fps;
            if (settings.motionBlur > 1) {
                double frameMs = 1000.0 / settings.fps;
                double open = frameMs * settings.shutter;
                videoMs += -open / 2 + (subIndex + 0.5) * open / settings.motionBlur;
                videoMs = Math.max(0, videoMs);
            }
            targetMs = Math.max(baseMs - TICK_MS, timeMap.replayTimeAt(videoMs));
            // The frame shows the moment between the last two ticks: tick n-1 ends at base + 50(n-1), tick n at base + 50n.
            int n = Math.max(ticksIssued, (int) Math.floor((targetMs - baseMs) / TICK_MS) + 1);
            ticksNeeded = n;
            partial = (float) Math.max(0, Math.min(0.9999, (targetMs - (baseMs + TICK_MS * (n - 1))) / TICK_MS));
            targetSet = true;
            holdingSince = Util.getMillis();
        }
        int give = Math.min(10, ticksNeeded - ticksIssued);
        ticksIssued += give;
        return Math.max(0, give);
    }

    // ------------------------------------------------------------------ frame hooks

    public static void onFrameStart() {
        if (running != null) {
            running.frameStart();
        }
    }

    public static void onFrameEnd() {
        if (running != null) {
            running.frameEnd();
        }
    }

    private void frameStart() {
        applySize();
        if (!hasPath) {
            return;
        }
        double at = phase == Phase.RENDERING ? targetMs : timeMap.startMs();
        CameraPose pose = evaluator.evaluate(at, id -> session.locate(id, partial));
        session.camera().force(pose);
    }

    private boolean worldSettled() {
        return mc.levelRenderer.hasRenderedAllSections() && (mc.level == null || mc.level.isLightUpdateQueueEmpty());
    }

    private void frameEnd() {
        Throwable error = writerError;
        if (error != null) {
            fail(error.getMessage() == null ? error.toString() : error.getMessage());
            return;
        }
        if (cancelRequested) {
            cancel();
            return;
        }
        switch (phase) {
            case SEEKING -> {
                if (!session.isSeeking()) {
                    phase = Phase.WARMUP;
                    phaseStarted = Util.getMillis();
                    settledFrames = 0;
                }
            }
            case WARMUP -> {
                settledFrames = worldSettled() ? settledFrames + 1 : 0;
                if (settledFrames >= 5 || Util.getMillis() - phaseStarted > WARMUP_TIMEOUT_MS) {
                    phase = Phase.RENDERING;
                    baseMs = session.timeMs();
                    ticksIssued = 0;
                    targetSet = false;
                    session.setPaused(false);
                }
            }
            case RENDERING -> renderingFrameEnd();
        }
        drawProgress();
    }

    private void renderingFrameEnd() {
        if (!targetSet || ticksIssued < ticksNeeded) {
            return; // more ticks to run before this frame's moment
        }
        RenderTarget target = mc.getMainRenderTarget();
        if (target.width != settings.width || target.height != settings.height) {
            return; // the size is being re-applied
        }
        if (settings.waitForChunks && !worldSettled() && Util.getMillis() - holdingSince < FRAME_SETTLE_TIMEOUT_MS) {
            return; // render the same moment again once the world has caught up
        }
        capture(target);
        targetSet = false;
        subIndex++;
        if (subIndex >= settings.motionBlur) {
            subIndex = 0;
            if (!emitFrame()) {
                return;
            }
            frameIndex++;
            if (frameIndex >= totalFrames) {
                finish();
            }
        }
    }

    private void capture(RenderTarget target) {
        ByteBuffer buf = readBuffer;
        buf.clear();
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(0, 0, settings.width, settings.height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        if (accumulator != null) {
            int[] acc = accumulator;
            if (subIndex == 0) {
                java.util.Arrays.fill(acc, 0);
            }
            for (int i = 0; i < acc.length; i++) {
                acc[i] += buf.get(i) & 0xFF;
            }
        }
    }

    /** Hands the finished frame to the writer. Returns false if the export stopped meanwhile. */
    private boolean emitFrame() {
        byte[] frame;
        try {
            frame = null;
            while (frame == null) {
                frame = freeBuffers.poll(200, TimeUnit.MILLISECONDS);
                if (frame == null && (writerError != null || !writer.isAlive())) {
                    fail(writerError == null ? "The video writer stopped" : writerError.getMessage());
                    return false;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (accumulator != null) {
            int n = settings.motionBlur;
            int[] acc = accumulator;
            for (int i = 0; i < acc.length; i++) {
                frame[i] = (byte) ((acc[i] + n / 2) / n);
            }
        } else {
            readBuffer.get(0, frame);
        }
        try {
            queue.put(frame);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return true;
    }

    private void writeLoop() {
        try {
            while (true) {
                byte[] frame = queue.take();
                if (frame == END) {
                    return;
                }
                sink.write(frame);
                freeBuffers.put(frame);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            writerError = t;
            ReWatch.LOGGER.error("Writing the video failed", t);
        }
    }

    // ------------------------------------------------------------------ progress

    private void drawProgress() {
        int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.translation(0, 0, -11000);
        RenderSystem.applyModelViewMatrix();
        GuiGraphics g = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
        int bw = Math.min(360, w - 20), bx = (w - bw) / 2, by = h - 34;
        g.fill(bx - 6, by - 16, bx + bw + 6, by + 18, Theme.withAlpha(0x0E1117, 0xD0));
        float progress = phase == Phase.RENDERING ? frameIndex / (float) totalFrames : 0;
        g.fill(bx, by, bx + bw, by + 4, Theme.TRACK);
        g.fill(bx, by, bx + (int) (bw * progress), by + 4, Theme.ACCENT);
        String status = switch (phase) {
            case SEEKING -> Component.translatable("rewatch.export.progress.seeking").getString();
            case WARMUP -> Component.translatable("rewatch.export.progress.warmup").getString();
            case RENDERING -> {
                long elapsed = Util.getMillis() - startedAt;
                String eta = frameIndex > 10 ? formatDuration((long) (elapsed / (double) frameIndex * (totalFrames - frameIndex))) : "…";
                yield Component.translatable("rewatch.export.progress.frames", frameIndex, totalFrames,
                        String.format(Locale.ROOT, "%.0f%%", progress * 100), eta).getString();
            }
        };
        g.drawString(mc.font, status, bx, by - 11, Theme.TEXT, false);
        Component hint = Component.translatable("rewatch.export.progress.cancel");
        g.drawString(mc.font, hint, bx + bw - mc.font.width(hint), by - 11, Theme.TEXT_FAINT, false);
        g.drawString(mc.font, output.getFileName().toString(), bx, by + 7, Theme.TEXT_DIM, false);
        g.flush();
        modelView.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    private static String formatDuration(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ ending

    private void restore() {
        running = null;
        mc.options.hideGui = savedHideGui;
        mc.options.framerateLimit().set(savedFramerate);
        mc.options.enableVsync().set(savedVsync);
        mc.getSoundManager().resume();
        restoreSize();
        session.setPaused(true);
        session.camera().release();
        if (readBuffer != null) {
            MemoryUtil.memFree(readBuffer);
            readBuffer = null;
        }
        accumulator = null;
    }

    private void finish() {
        restore();
        long took = Util.getMillis() - startedAt;
        CompletableFuture.supplyAsync(() -> {
            try {
                queue.put(END);
                writer.join();
                if (writerError != null) {
                    throw new IOException(writerError.getMessage(), writerError);
                }
                return sink.finish();
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        }, Util.ioPool()).whenComplete((path, error) -> mc.execute(() -> {
            if (error != null) {
                Throwable cause = error.getCause() != null ? error.getCause() : error;
                ReWatch.LOGGER.error("Export failed while finishing", cause);
                report(false, Component.translatable("rewatch.export.failed", String.valueOf(cause.getMessage())));
                return;
            }
            ReWatch.LOGGER.info("Exported {} frames to {} in {}", totalFrames, path, formatDuration(took));
            SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    Component.translatable("rewatch.export.done"), Component.literal(path.getFileName().toString()));
            if (mc.player != null) {
                Component link = Component.literal(path.getFileName().toString()).withStyle(style -> style
                        .withColor(ChatFormatting.AQUA).withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, path.toAbsolutePath().toString()))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable("rewatch.export.open"))));
                Component folder = Component.translatable("rewatch.export.folder").withStyle(style -> style
                        .withColor(ChatFormatting.GRAY).withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, path.toAbsolutePath().getParent().toString())));
                mc.player.displayClientMessage(Component.translatable("rewatch.export.saved", link, formatDuration(took), folder), false);
            }
            if (ReplaySession.isActive() && mc.screen == null) {
                mc.setScreen(new EditorScreen());
            }
        }));
    }

    private void cancel() {
        restore();
        queue.clear();
        writer.interrupt();
        sink.abort();
        ReWatch.LOGGER.info("Export cancelled at frame {} of {}", frameIndex, totalFrames);
        report(false, Component.translatable("rewatch.export.cancelled"));
        if (ReplaySession.isActive()) {
            mc.setScreen(new EditorScreen());
        }
    }

    private void fail(String message) {
        restore();
        queue.clear();
        writer.interrupt();
        sink.abort();
        ReWatch.LOGGER.error("Export failed at frame {}: {}", frameIndex, message);
        report(false, Component.translatable("rewatch.export.failed", message));
        if (ReplaySession.isActive()) {
            mc.setScreen(new EditorScreen());
        }
    }

    private void report(boolean ok, Component message) {
        SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.translatable(ok ? "rewatch.export.done" : "rewatch.export.stopped"), message);
        if (mc.player != null) {
            mc.player.displayClientMessage(message.copy().withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED), false);
        }
    }

    // ------------------------------------------------------------------ info for the export screen

    /** Frames the active timeline would export to at this frame rate, and the video length. */
    public static double videoSeconds(Timeline timeline, long duration) {
        long[] range = range(timeline, duration);
        return range[1] <= range[0] ? 0 : new TimeMap(timeline, range[0], range[1]).videoDurationMs() / 1000.0;
    }

    /** The replay time span a timeline exports: its in/out range, or else the span of its camera path, or else all. */
    public static long[] range(Timeline timeline, long duration) {
        if (timeline.inMs == null && timeline.outMs == null && timeline.keyframes().size() >= 2) {
            return new long[] {timeline.keyframes().get(0).timeMs,
                    Math.min(duration, timeline.keyframes().get(timeline.keyframes().size() - 1).timeMs)};
        }
        return new long[] {timeline.rangeStart(), timeline.rangeEnd(duration)};
    }
}
