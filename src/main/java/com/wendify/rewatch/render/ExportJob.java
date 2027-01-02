package com.wendify.rewatch.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.client.editor.EditorScreen;
import com.wendify.rewatch.client.editor.EditorState;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.compat.DistantHorizonsLand;
import com.wendify.rewatch.compat.ShipBlocks;
import com.wendify.rewatch.compat.SodiumLand;
import com.wendify.rewatch.mixin.LevelRendererAccessor;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.PathEvaluator;
import com.wendify.rewatch.timeline.TimeMap;
import com.wendify.rewatch.timeline.Timeline;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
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
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;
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
 * sub-frames spread over the shutter time are averaged into each frame. A 360° frame is six 90° views of the same
 * instant, stitched together (see {@link CubeStitcher}).
 */
public final class ExportJob {
    @Nullable
    private static ExportJob running;

    private enum Phase { SEEKING, WARMUP, RENDERING }

    /** How an export ended, for whoever started it (the render queue). */
    public enum Outcome { DONE, FAILED, CANCELLED }

    /** Told once, on the main thread, when an export has completely ended (the file is closed or given up). */
    @FunctionalInterface
    public interface Listener {
        void ended(Outcome outcome, @Nullable Path output, @Nullable String message);
    }

    private static final double TICK_MS = 50.0;
    private static final long WARMUP_TIMEOUT_MS = 20_000;
    /**
     * How long the world must have looked finished before filming starts. Far terrain, light and what shaders carry over
     * from earlier frames keep coming in for a moment after a jump, with nothing that says so.
     */
    private static final long WARMUP_SETTLED_MS = 1_500;
    private static final int WARMUP_SETTLED_FRAMES = 40;
    /** For 360°, the views other than the front one: how long each must have looked finished before filming starts. */
    private static final long WARMUP_VIEW_SETTLED_MS = 700;
    /** A camera that sees every point at the same place, off the screen (also when used as both view and projection). */
    public static final org.joml.Matrix4fc OFF_SCREEN = new org.joml.Matrix4f().zero().m30(3).m31(3).m32(3).m33(1);

    private final Minecraft mc = Minecraft.getInstance();
    private final ExportSettings settings;
    private final ExportSettings.Encoder encoder;
    private final ReplaySession session;
    private final PathEvaluator evaluator;
    private final boolean hasPath;
    private final TimeMap timeMap;
    private final Shutter shutter;
    private final long startMs;
    private final int totalFrames;
    private final Path output;
    private final FrameSink sink;
    /** Views per moment: 6 for 360°, else 1. */
    private final int faces;
    /** The size the game renders at: the video's, or one cube view's for 360°. */
    private final int renderW, renderH;
    @Nullable
    private final CubeStitcher stitcher;
    /** For 360°: the six views read back, then the stitched image. */
    @Nullable
    private byte[] faceData, sphere;
    /** For 360° without a camera path: where the camera stood when rendering began. */
    @Nullable
    private CameraPose fixedPose;
    /** For 360°: the heading the fog colour is worked out from, the same for all six views (no seams). */
    @Nullable
    private Vector3f frontLook;
    /** For 360°: a copy of the front view, shown in the window while the other views render. */
    @Nullable
    private TextureTarget preview;
    private int renderedFace;
    /** For 360°: the view shown while the world gets ready; all six take a turn, the front one last. */
    private int warmupFace;
    /** The sounds heard while rendering, for the soundtrack; null when the video has no sound. */
    @Nullable
    private final SoundCapture sounds;
    /** Voice lines for the soundtrack (natural speed, see VoiceMix); null when there are none or no sound. */
    @Nullable
    private final com.wendify.rewatch.actor.VoiceExport voices;

    private Phase phase = Phase.SEEKING;
    private long phaseStarted = Util.getMillis();
    private int settledFrames;
    private long settledSince;
    private int frameIndex;
    private int subIndex;
    /** Session time when rendering began; tick n ends at base + 50 * n. */
    private double baseMs;
    private int ticksIssued;
    private int ticksNeeded;
    private double targetMs;
    private float partial;
    private boolean targetSet;
    private final SettleWait settle = new SettleWait();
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
    /** Who to tell when it ends; with one, the editor is not reopened (the listener decides what comes next). */
    @Nullable
    private final Listener listener;
    /** Shown beside the progress bar, such as "Job 2 of 4"; null for a single export. */
    @Nullable
    private final String label;

    private ExportJob(ExportSettings settings, ExportSettings.Encoder encoder, Path output, Path ffmpeg, @Nullable String label,
            @Nullable Listener listener) throws IOException {
        this.settings = settings;
        this.label = label;
        this.listener = listener;
        this.encoder = encoder;
        this.session = ReplaySession.current();
        EditorState editor = EditorState.get();
        Timeline timeline = editor.timeline().copy();
        this.evaluator = new PathEvaluator(timeline);
        this.hasPath = !timeline.keyframes().isEmpty();
        long[] range = range(timeline, session.durationMs());
        this.startMs = range[0];
        this.timeMap = new TimeMap(timeline, range[0], range[1]);
        this.shutter = new Shutter(timeMap, timeline.keyframes());
        this.totalFrames = Math.max(1, (int) Math.floor(timeMap.videoDurationMs() / 1000.0 * settings.fps));
        this.output = output;
        this.faces = settings.spherical ? CubeStitcher.FACES : 1;
        this.renderW = settings.spherical ? settings.faceSize() : settings.width;
        this.renderH = settings.spherical ? settings.faceSize() : settings.height;
        this.stitcher = settings.spherical ? new CubeStitcher(settings.width, settings.height, renderW) : null;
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
        this.sounds = settings.sound ? SoundCapture.start(settings.fps) : null;
        com.wendify.rewatch.actor.VoiceExport lines = settings.sound && !timeline.voices().isEmpty()
                ? new com.wendify.rewatch.actor.VoiceExport(timeline, range[0], range[1], settings.fps) : null;
        this.voices = lines == null || lines.isEmpty() ? null : lines;
    }

    // ------------------------------------------------------------------ public API

    /** True while a 360° video is being exported. */
    public static boolean isSpherical() {
        return running != null && running.stitcher != null;
    }

    /** True while a 360° video renders its views: each looks somewhere else than the frame before it. */
    public static boolean viewsJump() {
        return running != null && running.stitcher != null && running.phase == Phase.RENDERING;
    }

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
        start(settings, encoder, output, ffmpeg, null, null);
    }

    /**
     * Starts an export of the editor's active timeline and tells the listener when it has ended. With a listener the
     * editor is not reopened afterwards. Throws if it cannot start; the listener is then not told.
     */
    public static void start(ExportSettings settings, ExportSettings.Encoder encoder, Path output, @Nullable Path ffmpeg,
            @Nullable String label, @Nullable Listener listener) throws IOException {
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
        ExportJob job = new ExportJob(settings, encoder, output, ffmpeg, label, listener);
        job.begin();
        running = job;
    }

    private void begin() {
        EditorState.get().stopPreview();
        mc.setScreen(null);
        session.setSpeed(1.0);
        session.setPaused(true);
        session.seek(timeMap.startMs());
        mc.options.hideGui = !settings.includeHud || settings.spherical;
        if (!mc.options.hideGui) {
            // Only what the recording shows belongs in the video: not ReWatch's own notes ("Saved ..." of the export
            // before this one) and not chat left from watching. The chat of the moments before the start comes back.
            mc.gui.getChat().clearMessages(false);
            mc.getToasts().clear();
            mc.gui.setOverlayMessage(Component.empty(), false);
        }
        mc.options.framerateLimit().set(260);
        mc.options.enableVsync().set(false);
        mc.getSoundManager().pause();
        applySize();
        readBuffer = MemoryUtil.memAlloc(renderW * renderH * 4 * faces);
        if (settings.motionBlur > 1) {
            accumulator = new int[settings.width * settings.height * 4];
        }
        if (stitcher != null) {
            faceData = new byte[renderW * renderH * 4 * faces];
            sphere = new byte[settings.width * settings.height * 4];
            preview = new TextureTarget(renderW, renderH, false, Minecraft.ON_OSX);
        }
        writer.start();
        phase = Phase.SEEKING;
        phaseStarted = Util.getMillis();
        ReWatch.LOGGER.info("Exporting {} frames at {}x{} {} fps ({}, motion blur {}{}) to {}", totalFrames, settings.width,
                settings.height, settings.fps, encoder, settings.motionBlur,
                settings.spherical ? ", 360° from " + renderW + "px views" : "", output);
    }

    /** Makes the game render at the video's size. Re-applied if the window is resized during the export. */
    private void applySize() {
        Window window = mc.getWindow();
        if (window.framebufferWidth != renderW || window.framebufferHeight != renderH) {
            window.framebufferWidth = renderW;
            window.framebufferHeight = renderH;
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
        ExportJob job = running;
        if (job != null && job.preview != null) {
            target = job.preview;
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

    /** For 360°: the look direction the fog colour should use, so all six views agree. Null otherwise. */
    @Nullable
    public static Vector3f fogLook() {
        ExportJob job = running;
        return job == null ? null : job.frontLook;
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
            double replayMs = settings.motionBlur > 1
                    ? shutter.sampleAt(videoMs, 1000.0 / settings.fps * settings.shutter, subIndex / faces, settings.motionBlur)
                    : timeMap.replayTimeAt(videoMs);
            targetMs = Math.max(baseMs - TICK_MS, replayMs);
            // The frame shows the moment between the last two ticks: tick n-1 ends at base + 50(n-1), tick n at base + 50n.
            int n = Math.max(ticksIssued, (int) Math.floor((targetMs - baseMs) / TICK_MS) + 1);
            ticksNeeded = n;
            partial = (float) Math.max(0, Math.min(0.9999, (targetMs - (baseMs + TICK_MS * (n - 1))) / TICK_MS));
            targetSet = true;
            settle.begin(Util.getMillis());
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
        com.wendify.rewatch.actor.ActorDirector.applyFrame(evaluator.timeline(),
                phase == Phase.RENDERING ? targetMs : timeMap.startMs());
        CameraPose pose = null;
        if (hasPath) {
            double at = phase == Phase.RENDERING ? targetMs : timeMap.startMs();
            pose = evaluator.evaluate(at, session.locator(partial));
        } else if (stitcher != null) {
            pose = fixedPose;
        }
        if (stitcher == null) {
            // Depth of field: the path's lens, or the free camera's when there is no path. (Not in 360° videos.)
            double at = phase == Phase.RENDERING ? targetMs : timeMap.startMs();
            DepthOfField.setFrameLens(pose != null ? DepthOfField.lensAlong(evaluator.timeline(), at, pose, session, partial)
                    : DepthOfField.liveLens(session, session.camera().currentPose(), partial));
        }
        // The colour grade (in 360 degree videos too, without the vignette).
        ColorGrade.setFrameGrade(com.wendify.rewatch.timeline.Grade.along(evaluator.timeline().grade().keys(),
                phase == Phase.RENDERING ? targetMs : timeMap.startMs()));
        if (pose == null) {
            return;
        }
        if (stitcher == null && hasPath) {
            // Camera shake (not in 360° videos, where it would make viewers feel sick).
            pose = com.wendify.rewatch.timeline.Shake.along(evaluator.timeline().shake().keys(),
                    phase == Phase.RENDERING ? targetMs : timeMap.startMs()).apply(pose);
        }
        if (stitcher != null) {
            renderedFace = phase == Phase.RENDERING ? subIndex % faces : phase == Phase.WARMUP ? warmupFace : 0;
            pose = cubeView(pose, renderedFace);
        }
        session.camera().force(pose);
    }

    /**
     * One of the six views of a 360° frame: the keyframed orientation (heading, tilt and roll) turned a quarter turn
     * one way or another. Minecraft orients its camera as yaw, then pitch, then roll (see {@code Camera.setRotation});
     * the combined rotation is split back into those three. Zoom does not apply: each view has the stitcher's fixed
     * width, a little more than the 90° it covers.
     */
    private CameraPose cubeView(CameraPose pose, int face) {
        frontLook = CubeStitcher.orientation(pose.yaw(), pose.pitch(), pose.roll()).transform(new Vector3f(0, 0, -1));
        float[] a = CubeStitcher.viewAngles(pose.yaw(), pose.pitch(), pose.roll(), face);
        return new CameraPose(pose.x(), pose.y(), pose.z(), a[0], a[1], a[2], CubeStitcher.VIEW_FOV);
    }

    /** Where the camera is now, for a 360° video without a camera path. */
    private CameraPose currentPose() {
        net.minecraft.client.Camera camera = mc.gameRenderer.getMainCamera();
        var p = camera.getPosition();
        return new CameraPose(p.x, p.y, p.z, camera.getYRot(), camera.getXRot(), session.camera().roll(), 90);
    }

    /** After a frame: whether it showed all the land in view, with nothing found, being built or lit after it. */
    private boolean worldSettled() {
        return unsettled().isEmpty();
    }

    /** What the picture still waits for, in words for the log; empty when everything is there. */
    private String unsettled() {
        // Every part is asked each time: some answer for the time since they were last asked.
        boolean searching = ((PendingLand) ((LevelRendererAccessor) mc.levelRenderer).rewatch$sectionOcclusionGraph()).rewatch$pending();
        SectionRenderDispatcher builder = mc.levelRenderer.getSectionRenderDispatcher();
        boolean building = builder != null && ((PendingLand) builder).rewatch$pending();
        boolean farLand = DistantHorizonsLand.isPending(Util.getMillis());
        boolean sodium = SodiumLand.isPending();
        boolean ships = mc.level != null && ShipBlocks.pending(mc.level);
        boolean light = mc.level != null && (!mc.level.isLightUpdateQueueEmpty() || mc.level.getLightEngine().hasLightWork());
        return (searching ? "search " : "") + (building ? "building " : "") + (farLand ? "far land " : "") + (sodium ? "Sodium " : "") + (ships ? "ships " : "")
                + (mc.levelRenderer.hasRenderedAllSections() ? "" : "waiting sections ") + (light ? "light " : "");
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
                    if (!hasPath && stitcher != null) {
                        fixedPose = currentPose();
                    }
                    phase = Phase.WARMUP;
                    phaseStarted = Util.getMillis();
                    settledFrames = 0;
                    warmupFace = faces - 1;
                }
            }
            case WARMUP -> {
                long now = Util.getMillis();
                if (session.refreshTerrain() || !worldSettled()) {
                    settledFrames = 0;
                } else if (settledFrames++ == 0) {
                    settledSince = now;
                }
                long wait = warmupFace > 0 ? WARMUP_VIEW_SETTLED_MS : WARMUP_SETTLED_MS;
                if (settledFrames >= WARMUP_SETTLED_FRAMES && now - settledSince >= wait
                        || now - phaseStarted > WARMUP_TIMEOUT_MS) {
                    if (warmupFace > 0) {
                        // 360°: the land in this direction is ready; now the next one.
                        warmupFace--;
                        phaseStarted = now;
                        settledFrames = 0;
                        drawProgress();
                        return;
                    }
                    phase = Phase.RENDERING;
                    baseMs = session.timeMs();
                    ticksIssued = 0;
                    targetSet = false;
                    session.setPaused(false);
                    if (settings.waitForChunks) {
                        SodiumLand.finishWithinFrame(true);
                        DistantHorizonsLand.begin();
                        ReWatch.LOGGER.info("Every picture waits for its land ({})", SodiumLand.isOffered()
                                ? "Sodium finishes it within the frame" : "drawing again until it is there");
                    }
                    if (sounds != null) {
                        sounds.setListening(true);
                    }
                }
            }
            case RENDERING -> renderingFrameEnd();
        }
        drawProgress();
        if (preview != null && running == this && renderedFace == 0) {
            RenderTarget main = mc.getMainRenderTarget();
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, preview.frameBufferId);
            GL30.glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, preview.width, preview.height,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            main.bindWrite(true);
        }
    }

    private void renderingFrameEnd() {
        if (!targetSet || ticksIssued < ticksNeeded) {
            return; // more ticks to run before this frame's moment
        }
        RenderTarget target = mc.getMainRenderTarget();
        if (target.width != renderW || target.height != renderH) {
            return; // the size is being re-applied
        }
        if (settings.waitForChunks) {
            int before = settle.givenUp();
            String waitingFor = unsettled();
            if (settle.hold(waitingFor.isEmpty(), Util.getMillis())) {
                return; // render the same moment again once the world has caught up
            }
            if (before == 0 && settle.givenUp() > 0) {
                ReWatch.LOGGER.warn("Frame {} was taken before all its land was ready: the wait took too long (for: {})", frameIndex, waitingFor.trim());
            }
        }
        if (sounds != null && subIndex == 0) {
            sounds.frame();
            if (voices != null) {
                voices.frame(); // the camera for the voice lines, frame for frame with the other sounds
            }
        }
        capture(target);
        targetSet = false;
        subIndex++;
        if (subIndex >= settings.motionBlur * faces) {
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
        int face = subIndex % faces;
        int viewBytes = renderW * renderH * 4;
        ByteBuffer buf = readBuffer;
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(0, 0, renderW, renderH, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                buf.slice(face * viewBytes, viewBytes));
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        if (face < faces - 1) {
            return; // the other views of this moment come next
        }
        if (stitcher != null) {
            buf.get(0, faceData);
            stitcher.stitch(faceData, sphere);
        }
        if (accumulator != null) {
            int[] acc = accumulator;
            if (subIndex / faces == 0) {
                java.util.Arrays.fill(acc, 0);
            }
            if (sphere != null) {
                byte[] src = sphere;
                for (int i = 0; i < acc.length; i++) {
                    acc[i] += src[i] & 0xFF;
                }
            } else {
                for (int i = 0; i < acc.length; i++) {
                    acc[i] += buf.get(i) & 0xFF;
                }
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
        } else if (sphere != null) {
            System.arraycopy(sphere, 0, frame, 0, frame.length);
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
        if (label != null) {
            g.drawString(mc.font, label, bx + bw - mc.font.width(label), by + 7, Theme.ACCENT, false);
        }
        g.flush();
        modelView.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    public static String formatDuration(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    // ------------------------------------------------------------------ ending

    /** Every game tick (end of tick) while exporting. */
    public static void onTick() {
        ExportJob job = running;
        if (job != null && job.sounds != null && job.phase == Phase.RENDERING) {
            job.sounds.tick();
            if (job.voices != null) {
                job.voices.tick(job.session.timeMs()); // where the speakers are
            }
        }
    }

    private void restore() {
        running = null;
        SodiumLand.finishWithinFrame(false);
        if (settle.givenUp() > 0) {
            ReWatch.LOGGER.warn("{} pictures (samples, with motion blur) were taken before all their land was ready", settle.givenUp());
        }
        if (sounds != null) {
            sounds.stop();
        }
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
        faceData = null;
        sphere = null;
        frontLook = null;
        if (preview != null) {
            preview.destroyBuffers();
            preview = null;
        }
    }

    /** Keeps how fast this export rendered, for the time estimate in the export window. */
    private void rememberSpeed(long took) {
        if (totalFrames < 30 || took <= 0) {
            return;
        }
        double images = (double) totalFrames * settings.rendersPerFrame();
        double mp = settings.spherical ? settings.faceSize() * (double) settings.faceSize() / 1e6
                : settings.width * (double) settings.height / 1e6;
        double rate = took / (images * Math.max(0.01, mp));
        double old = com.wendify.rewatch.ReWatchConfig.EXPORT_MS_PER_MEGAPIXEL.get();
        com.wendify.rewatch.ReWatchConfig.EXPORT_MS_PER_MEGAPIXEL.set(Math.min(1_000_000, old > 0 ? (old + rate) / 2 : rate));
        com.wendify.rewatch.ReWatchConfig.EXPORT_MS_PER_MEGAPIXEL.save();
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
                Path wav = soundtrack();
                try {
                    return sink.finish(wav);
                } finally {
                    if (wav != null) {
                        Files.deleteIfExists(wav);
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        }, Util.ioPool()).whenComplete((path, error) -> mc.execute(() -> {
            if (error != null) {
                Throwable cause = error.getCause() != null ? error.getCause() : error;
                ReWatch.LOGGER.error("Export failed while finishing", cause);
                report(false, Component.translatable("rewatch.export.failed", String.valueOf(cause.getMessage())));
                tell(Outcome.FAILED, null, String.valueOf(cause.getMessage()));
                return;
            }
            ReWatch.LOGGER.info("Exported {} frames to {} in {}", totalFrames, path, formatDuration(took));
            rememberSpeed(took);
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
            if (listener != null) {
                tell(Outcome.DONE, path, null);
            } else if (ReplaySession.isActive() && mc.screen == null) {
                mc.setScreen(new EditorScreen());
            }
        }));
    }

    /** Mixes the soundtrack into a WAV file next to the video; null if there is none or it could not be made. */
    @Nullable
    private Path soundtrack() {
        if (sounds == null || sounds.soundCount() == 0 && voices == null) {
            return null;
        }
        try {
            double durationMs = totalFrames * 1000.0 / settings.fps;
            float[] samples = sounds.soundCount() > 0 ? sounds.mix(timeMap, durationMs) : null;
            if (voices != null) {
                // Voice lines on top, at their natural speed (slow motion does not stretch them).
                samples = voices.mixOnto(samples, timeMap, durationMs);
            }
            if (SoundMix.isSilent(samples)) {
                return null;
            }
            Path wav = Files.createTempFile("rewatch-sound", ".wav");
            wav.toFile().deleteOnExit();
            SoundMix.writeWav(wav, samples);
            ReWatch.LOGGER.info("Soundtrack: {} sounds", sounds.soundCount());
            return wav;
        } catch (Throwable t) {
            ReWatch.LOGGER.warn("Could not make the soundtrack; the video has no sound", t);
            return null;
        }
    }

    private void cancel() {
        restore();
        queue.clear();
        writer.interrupt();
        sink.abort();
        ReWatch.LOGGER.info("Export cancelled at frame {} of {}", frameIndex, totalFrames);
        report(false, Component.translatable("rewatch.export.cancelled"));
        if (listener != null) {
            tell(Outcome.CANCELLED, null, null);
        } else if (ReplaySession.isActive()) {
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
        if (listener != null) {
            tell(Outcome.FAILED, null, message);
        } else if (ReplaySession.isActive()) {
            mc.setScreen(new EditorScreen());
        }
    }

    /** Tells the listener how the export ended, on a later pass of the main loop (not from inside a frame). */
    private void tell(Outcome outcome, @Nullable Path path, @Nullable String message) {
        Listener l = listener;
        if (l == null) {
            return;
        }
        mc.tell(() -> {
            try {
                l.ended(outcome, path, message);
            } catch (Throwable t) {
                ReWatch.LOGGER.error("The export listener failed", t);
            }
        });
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
