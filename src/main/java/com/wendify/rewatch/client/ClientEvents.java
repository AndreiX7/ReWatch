package com.wendify.rewatch.client;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.client.editor.EditorScreen;
import com.wendify.rewatch.client.editor.EditorState;
import com.wendify.rewatch.client.editor.PathRenderer;
import com.wendify.rewatch.client.editor.ReplayHud;
import com.wendify.rewatch.client.ui.ReplayBrowserScreen;
import com.wendify.rewatch.record.PacketTap;
import com.wendify.rewatch.record.Recorder;
import com.wendify.rewatch.render.ColorGrade;
import com.wendify.rewatch.render.DepthOfField;
import com.wendify.rewatch.timeline.Grade;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.timeline.Focus;
import com.wendify.rewatch.timeline.Lens;
import com.wendify.rewatch.replay.ReplayCamera;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.CameraPose;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Game-bus event handlers: recording keys, replay keys, menus, the camera's roll and zoom, and frame hooks. */
public final class ClientEvents {
    /** Set when a replay ends through the pause menu, so the multiplayer screen it opens becomes the replay list. */
    private static boolean replayEnded;

    private ClientEvents() {
    }

    public static void registerLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "recording"), RecordingHud::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "replay"), ReplayHud::render);
    }

    // ------------------------------------------------------------------ ticking and keys

    @SubscribeEvent
    public static void onTickPre(ClientTickEvent.Pre event) {
        ReplaySession session = ReplaySession.current();
        if (session != null) {
            // While exporting, the export decides how many ticks run per frame; the session still does the ticking.
            session.tick();
        }
    }

    @SubscribeEvent
    public static void onTickPost(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        Recorder recorder = Recorder.active();
        if (recorder != null) {
            recorder.tick();
        }
        ExportJob.onTick();
        ReplaySession session = ReplaySession.current();
        if (session == null) {
            handleRecordingKeys(mc);
            return;
        }
        // Recording keys are not for replays.
        while (Keybinds.TOGGLE_RECORDING.consumeClick()) {
        }
        while (Keybinds.ADD_MARKER.consumeClick()) {
        }
        if (!session.isLoaded() || ExportJob.isRunning()) {
            return;
        }
        session.camera().tick();
        EditorState editor = EditorState.get();
        editor.tick();
        handleReplayKeys(mc, session, editor);
    }

    private static void handleRecordingKeys(Minecraft mc) {
        while (Keybinds.TOGGLE_RECORDING.consumeClick()) {
            if (Recorder.isRecording()) {
                Recorder.stopActive(true);
            } else {
                Recorder.start(mc);
            }
        }
        while (Keybinds.ADD_MARKER.consumeClick()) {
            Recorder r = Recorder.active();
            if (r != null && Recorder.isRecording()) {
                r.addMarker("Marker " + (r.markerCount() + 1));
                mc.gui.setOverlayMessage(Component.translatable("rewatch.marker.added", r.markerCount()), false);
            }
        }
    }

    private static void handleReplayKeys(Minecraft mc, ReplaySession session, EditorState editor) {
        ReplayCamera camera = session.camera();
        while (Keybinds.PLAY_PAUSE.consumeClick()) {
            session.togglePaused();
        }
        while (Keybinds.EDIT_MODE.consumeClick()) {
            if (mc.screen == null) {
                mc.setScreen(new EditorScreen());
            }
        }
        while (Keybinds.ADD_KEYFRAME.consumeClick()) {
            editor.addKeyframeHere();
            mc.gui.setOverlayMessage(Component.translatable("rewatch.keyframe.added",
                    ReplaySession.formatTime(session.timeMs())), false);
        }
        while (Keybinds.PREVIEW_PATH.consumeClick()) {
            if (editor.isPreviewing()) {
                editor.stopPreview();
            } else if (editor.timeline().keyframes().isEmpty()) {
                mc.gui.setOverlayMessage(Component.translatable("rewatch.preview.no_keyframes"), false);
            } else {
                editor.startPreview();
            }
        }
        while (Keybinds.STEP_BACK.consumeClick()) {
            stepBy(session, -1);
        }
        while (Keybinds.STEP_FORWARD.consumeClick()) {
            stepBy(session, 1);
        }
        while (Keybinds.FASTER.consumeClick()) {
            session.setSpeed(nextSpeed(session.speed(), true));
            mc.gui.setOverlayMessage(Component.translatable("rewatch.speed", formatSpeed(session.speed())), false);
        }
        while (Keybinds.SLOWER.consumeClick()) {
            session.setSpeed(nextSpeed(session.speed(), false));
            mc.gui.setOverlayMessage(Component.translatable("rewatch.speed", formatSpeed(session.speed())), false);
        }
        while (Keybinds.RESET_VIEW.consumeClick()) {
            camera.resetRollAndFov();
        }
        while (Keybinds.FOCUS_HERE.consumeClick()) {
            // Focus on what is in the middle of the view (keeping the aperture).
            DepthOfField.Pick pick = DepthOfField.pick(0.5, 0.5);
            if (pick == null) {
                mc.gui.setOverlayMessage(Component.translatable("rewatch.focus.nothing"), false);
            } else {
                Focus f = camera.focus();
                camera.setFocus(f == null ? Focus.manual(pick.distance())
                        : f.withMode(Focus.Mode.MANUAL).withDistance(pick.distance()));
                mc.gui.setOverlayMessage(focusMessage(camera.focus()), false);
            }
        }
        while (Keybinds.SET_IN.consumeClick()) {
            editor.setIn(Math.round(session.timeMs()));
            mc.gui.setOverlayMessage(Component.translatable("rewatch.range.in", ReplaySession.formatTime(session.timeMs())), false);
        }
        while (Keybinds.SET_OUT.consumeClick()) {
            editor.setOut(Math.round(session.timeMs()));
            mc.gui.setOverlayMessage(Component.translatable("rewatch.range.out", ReplaySession.formatTime(session.timeMs())), false);
        }
        while (Keybinds.REPLAY_MARKER.consumeClick()) {
            editor.addMarker("Marker " + (editor.timeline().markers().size() + 1));
        }
        while (Keybinds.SPECTATE.consumeClick()) {
            if (camera.spectating() != null) {
                camera.spectate(null);
            } else if (mc.hitResult instanceof EntityHitResult hit) {
                camera.spectate(hit.getEntity());
            } else {
                Entity target = lookedAtEntity(mc);
                if (target != null) {
                    camera.spectate(target);
                }
            }
        }
        while (Keybinds.EXPORT.consumeClick()) {
            if (mc.screen == null) {
                mc.setScreen(new com.wendify.rewatch.client.editor.ExportScreen(null));
            }
        }
        if (camera.spectating() != null && mc.options.keyShift.isDown()) {
            camera.spectate(null);
        }
    }

    /** Degrees per second while a roll key is held. */
    private static final float ROLL_SPEED = 50F;
    /** Degrees of field of view per second while a zoom key is held. */
    private static final float ZOOM_SPEED = 30F;
    private static long lastHeldKeysNanos;
    /** How fast held focus keys move the focus: e to this power, per second. */
    private static final float FOCUS_SPEED = 1.2F;

    /** Where the camera is focused now, in blocks, for keys that start from it. */
    private static double currentFocusDistance(ReplayCamera camera, @org.jetbrains.annotations.Nullable Focus f) {
        if (f != null && f.mode() == Focus.Mode.MANUAL) {
            return f.distance();
        }
        DepthOfField.Pick pick = DepthOfField.pick(0.5, 0.5);
        return pick != null ? pick.distance() : f != null ? f.distance() : Focus.DEFAULT_DISTANCE;
    }

    public static Component focusMessage(@org.jetbrains.annotations.Nullable Focus f) {
        if (f == null) {
            return Component.translatable("rewatch.focus.off");
        }
        String fStop = formatFStop(f.fStop());
        return switch (f.mode()) {
            case MANUAL -> Component.translatable("rewatch.focus.manual", formatDistance(f.distance()), fStop);
            case TARGET -> Component.translatable("rewatch.focus.target", fStop);
            case CENTER -> Component.translatable("rewatch.focus.center", fStop);
        };
    }

    public static String formatDistance(double blocks) {
        return blocks < 10 ? String.format(java.util.Locale.ROOT, "%.2f", blocks) : String.format(java.util.Locale.ROOT, "%.1f", blocks);
    }

    public static String formatFStop(float fStop) {
        return fStop < 10 ? String.format(java.util.Locale.ROOT, "%.1f", fStop) : String.format(java.util.Locale.ROOT, "%.0f", fStop);
    }

    /**
     * Held keys roll and zoom the camera. Done every frame by the time since the last one (not every tick), so the
     * view turns smoothly at any frame rate.
     */
    private static void applyHeldKeys(Minecraft mc, ReplaySession session, EditorState editor) {
        long now = System.nanoTime();
        float seconds = lastHeldKeysNanos == 0 ? 0 : Math.min(0.1F, (now - lastHeldKeysNanos) / 1e9F);
        lastHeldKeysNanos = now;
        if (mc.screen != null || editor.isPreviewing() || seconds <= 0) {
            return;
        }
        ReplayCamera camera = session.camera();
        float roll = (Keybinds.ROLL_RIGHT.isDown() ? 1 : 0) - (Keybinds.ROLL_LEFT.isDown() ? 1 : 0);
        if (roll != 0) {
            camera.addRoll(roll * ROLL_SPEED * seconds);
        }
        float zoom = (Keybinds.FOV_OUT.isDown() ? 1 : 0) - (Keybinds.FOV_IN.isDown() ? 1 : 0);
        if (zoom != 0) {
            camera.addFov(zoom * ZOOM_SPEED * seconds);
        }
        float pull = (Keybinds.FOCUS_FARTHER.isDown() ? 1 : 0) - (Keybinds.FOCUS_NEARER.isDown() ? 1 : 0);
        if (pull != 0) {
            // Focus moves by a steady share of its distance, so it is as easy to set at 1 block as at 100.
            Focus f = camera.focus();
            double from = f == null || f.mode() != Focus.Mode.MANUAL ? currentFocusDistance(camera, f) : f.distance();
            Focus base = f == null ? Focus.manual(from) : f.withMode(Focus.Mode.MANUAL);
            camera.setFocus(base.withDistance(from * Math.exp(pull * FOCUS_SPEED * seconds)));
            mc.gui.setOverlayMessage(focusMessage(camera.focus()), false);
        }
    }

    /** One tick when paused, otherwise five seconds (Shift: one second). */
    private static void stepBy(ReplaySession session, int direction) {
        double step = session.isPaused() ? 50 : (Screen.hasShiftDown() ? 1000 : 5000);
        session.seek(session.timeMs() + direction * step);
    }

    private static final double[] SPEEDS = {0.05, 0.1, 0.25, 0.5, 0.75, 1, 1.5, 2, 4, 8, 16};

    public static double nextSpeed(double current, boolean faster) {
        if (faster) {
            for (double s : SPEEDS) {
                if (s > current + 1e-6) {
                    return s;
                }
            }
            return SPEEDS[SPEEDS.length - 1];
        }
        for (int i = SPEEDS.length - 1; i >= 0; i--) {
            if (SPEEDS[i] < current - 1e-6) {
                return SPEEDS[i];
            }
        }
        return SPEEDS[0];
    }

    public static String formatSpeed(double s) {
        return (s == Math.floor(s) ? String.valueOf((int) s) : String.valueOf(s)) + "×";
    }

    /** The entity in the middle of the view up to 64 blocks away (spectators' own picking stops much sooner). */
    private static Entity lookedAtEntity(Minecraft mc) {
        Entity camera = mc.getCameraEntity();
        if (camera == null || mc.level == null) {
            return null;
        }
        var eye = camera.getEyePosition();
        var look = camera.getViewVector(1.0F);
        var end = eye.add(look.scale(64));
        var box = camera.getBoundingBox().expandTowards(look.scale(64)).inflate(1.0);
        var hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(camera, eye, end, box,
                e -> !e.isSpectator() && e != mc.player, 64 * 64);
        return hit == null ? null : hit.getEntity();
    }

    // ------------------------------------------------------------------ connection events

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        Minecraft mc = Minecraft.getInstance();
        if (ReplaySession.isActive()) {
            return;
        }
        boolean auto = mc.hasSingleplayerServer() ? ReWatchConfig.AUTO_RECORD_SINGLEPLAYER.get()
                : ReWatchConfig.AUTO_RECORD_MULTIPLAYER.get();
        if (auto) {
            // A moment later, once the login packet has been handled and the player exists.
            mc.tell(() -> {
                if (!Recorder.start(mc)) {
                    PacketTap.takeJoinMessages(event.getConnection());
                }
            });
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        com.wendify.rewatch.actor.MouthColors.clear();
        com.wendify.rewatch.actor.ActorDirector.clear();
        com.wendify.rewatch.actor.PuppetPlayer.releaseFileTextures();
        com.wendify.rewatch.actor.VoicePlayer.clear();
        com.wendify.rewatch.actor.VoiceAssets.clear();
        ReplaySession session = ReplaySession.current();
        if (session != null && event.getConnection() == session.connection()) {
            ExportJob.cancelRunning();
            EditorState.closed();
            Environment.clear();
            session.cleanup();
            replayEnded = true;
            return;
        }
        Recorder.stopActive(true);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            com.wendify.rewatch.compat.ContraptionWorlds.forget(event.getLevel());
        }
    }

    // ------------------------------------------------------------------ menus

    /** Flying from the editor lasts while the right button is held; releasing it brings the editor back. */
    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Post event) {
        if (EditorScreen.flyingFromEditor && event.getButton() == 1 && event.getAction() == 0) {
            EditorScreen.flyingFromEditor = false;
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen == null && ReplaySession.isActive()) {
                mc.setScreen(new EditorScreen());
            }
        }
    }

    /** Esc stops an export. */
    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (ExportJob.isRunning() && event.getKey() == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE
                && event.getAction() == org.lwjgl.glfw.GLFW.GLFW_PRESS) {
            ExportJob.cancelRunning();
        }
    }

    /** No crosshair in exported videos, even when they keep the HUD. */
    @SubscribeEvent
    public static void onGuiLayer(net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Pre event) {
        if (ExportJob.isRunning() && (event.getName().equals(VanillaGuiLayers.CROSSHAIR)
                || event.getName().equals(VanillaGuiLayers.HOTBAR) || event.getName().equals(VanillaGuiLayers.SPECTATOR_TOOLTIP))) {
            event.setCanceled(true);
            return;
        }
        // Chat sits just above the replay bar instead of behind it (not while typing, so clicks on chat still land).
        if (event.getName().equals(VanillaGuiLayers.CHAT) && ReplayHud.isShown()
                && !(net.minecraft.client.Minecraft.getInstance().screen instanceof net.minecraft.client.gui.screens.ChatScreen)) {
            event.getGuiGraphics().pose().pushPose();
            event.getGuiGraphics().pose().translate(0, -ReplayHud.CHAT_LIFT, 0);
            chatLifted = true;
        }
    }

    private static boolean chatLifted;

    @SubscribeEvent
    public static void onGuiLayerPost(net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Post event) {
        if (chatLifted && event.getName().equals(VanillaGuiLayers.CHAT)) {
            event.getGuiGraphics().pose().popPose();
            chatLifted = false;
        }
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        // Nothing opens over an export (losing focus would otherwise open the pause menu); Esc cancels it instead.
        if (ExportJob.isRunning() && event.getNewScreen() != null) {
            event.setCanceled(true);
            return;
        }
        // The game gave up on the recorded world before it was there, mostly because a mod is missing. No world was left,
        // so nothing else ends the replay: it would stay open and take over the next world.
        ReplaySession failed = ReplaySession.current();
        if (failed != null && event.getNewScreen() instanceof DisconnectedScreen) {
            failed.cleanup();
            event.setNewScreen(new DisconnectedScreen(new ReplayBrowserScreen(new TitleScreen()),
                    Component.translatable("rewatch.replay.failed"), whyFailed(failed), Component.translatable("rewatch.replay.failed.back")));
            return;
        }
        // P is also vanilla's social screen, which means nothing in a replay; there it plays and pauses.
        if (ReplaySession.isActive() && event.getNewScreen() instanceof net.minecraft.client.gui.screens.social.SocialInteractionsScreen) {
            event.setCanceled(true);
            return;
        }
        if (!(event.getNewScreen() instanceof EditorScreen) && event.getNewScreen() != null) {
            EditorScreen.flyingFromEditor = false;
        }
        if (replayEnded && event.getNewScreen() instanceof JoinMultiplayerScreen) {
            replayEnded = false;
            event.setNewScreen(new ReplayBrowserScreen(new TitleScreen()));
        } else if (event.getNewScreen() instanceof TitleScreen) {
            replayEnded = false;
        }
    }

    private static Component whyFailed(ReplaySession session) {
        List<String> differences = ReplayBrowserScreen.modDifferences(session.meta());
        if (!differences.isEmpty()) {
            return Component.translatable("rewatch.replay.failed.mods",
                    String.join(", ", differences.subList(0, Math.min(8, differences.size()))));
        }
        var details = session.connection().getDisconnectionDetails();
        return details == null ? Component.empty() : details.reason();
    }

    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        Screen screen = event.getScreen();
        Minecraft mc = Minecraft.getInstance();
        if (screen instanceof TitleScreen) {
            int x = screen.width / 2 + 104;
            int y = screen.height / 4 + 48;
            for (var child : event.getListenersList()) {
                if (child instanceof LayoutElement el && el.getX() == x && el.getY() == y) {
                    y += 24;
                }
            }
            Button button = Button.builder(Component.literal("▶"), b -> mc.setScreen(new ReplayBrowserScreen(screen)))
                    .bounds(x, y, 20, 20).tooltip(Tooltip.create(Component.translatable("rewatch.browser.title"))).build();
            event.addListener(button);
        } else if (screen instanceof PauseScreen pause && pause.showsPauseMenu()) {
            if (ReplaySession.isActive()) {
                for (var child : event.getListenersList()) {
                    if (child instanceof AbstractWidget w && w.getMessage().getContents() instanceof TranslatableContents t
                            && t.getKey().equals("menu.disconnect")) {
                        w.setMessage(Component.translatable("rewatch.replay.exit"));
                    }
                }
            } else if (mc.level != null) {
                boolean recording = Recorder.isRecording();
                Component label = recording
                        ? Component.translatable("rewatch.pause.stop_recording", ReplaySession.formatTime(Recorder.active().timeMs()).replaceAll("\\.\\d+$", ""))
                        : Component.translatable("rewatch.pause.start_recording");
                event.addListener(Button.builder(label, b -> {
                    if (Recorder.isRecording()) {
                        Recorder.stopActive(true);
                    } else {
                        Recorder.start(mc);
                    }
                    mc.setScreen(null);
                }).bounds(4, 4, 130, 20).build());
            }
        }
    }

    // ------------------------------------------------------------------ rendering hooks

    @SubscribeEvent
    public static void onComputeAngles(ViewportEvent.ComputeCameraAngles event) {
        ReplaySession session = ReplaySession.current();
        if (session != null) {
            float roll = session.camera().roll();
            if (roll != 0) {
                event.setRoll(roll);
            }
        }
    }

    @SubscribeEvent
    public static void onComputeFov(ViewportEvent.ComputeFov event) {
        ReplaySession session = ReplaySession.current();
        if (session != null && event.usedConfiguredFov()) {
            float fov = session.camera().fovOrNaN();
            if (!Float.isNaN(fov)) {
                event.setFOV(fov);
            }
        }
    }

    @SubscribeEvent
    public static void onFrameStart(RenderFrameEvent.Pre event) {
        ReplaySession session = ReplaySession.current();
        if (session == null || !session.isLoaded()) {
            com.wendify.rewatch.actor.ActorDirector.clear();
            com.wendify.rewatch.actor.VoicePlayer.update(null, 0, false, 1);
            return;
        }
        if (ExportJob.isRunning()) {
            com.wendify.rewatch.actor.VoicePlayer.update(null, 0, false, 1);
            Environment.apply(EditorState.get().timeline());
            ExportJob.onFrameStart();
            return;
        }
        EditorState editor = EditorState.get();
        Environment.apply(editor.timeline());
        applyHeldKeys(Minecraft.getInstance(), session, editor);
        // The point in the tick the world's entities are drawn at: while paused (the world frozen) the game draws them at
        // the end of the tick, so the camera must be there too, or a camera on an arrow trails up to a tick behind it.
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        // Actors at the moment the world's entities are drawn (see above).
        com.wendify.rewatch.actor.ActorDirector.applyFrame(editor.timeline(), session.timeMs() - 50 + partial * 50);
        // Voice lines at their natural speed, only while playing forward.
        com.wendify.rewatch.actor.VoicePlayer.update(editor.timeline(), session.timeMs() - 50 + partial * 50,
                !session.isPaused() && session.speed() > 0, session.speed());
        if (editor.isPreviewing()) {
            double renderTime = session.timeMs() - 50 + partial * 50;
            CameraPose pose = editor.poseAt(renderTime, partial);
            if (pose != null) {
                pose = com.wendify.rewatch.timeline.Shake.along(editor.timeline().shake().keys(), renderTime).apply(pose);
            }
            session.camera().force(pose);
            DepthOfField.setFrameLens(pose == null ? Lens.SHARP
                    : DepthOfField.lensAlong(editor.timeline(), renderTime, pose, session, partial));
            ColorGrade.setFrameGrade(Grade.along(editor.timeline().grade().keys(), renderTime));
        } else {
            DepthOfField.setFrameLens(DepthOfField.liveLens(session, session.camera().currentPose(), partial));
            ColorGrade.setFrameGrade(Grade.along(editor.timeline().grade().keys(), session.timeMs()));
        }
    }

    @SubscribeEvent
    public static void onFrameEnd(RenderFrameEvent.Post event) {
        if (ExportJob.isRunning()) {
            ExportJob.onFrameEnd();
        }
    }

    @SubscribeEvent
    public static void onRenderGuiPre(RenderGuiEvent.Pre event) {
        Recorder r = Recorder.active();
        if (r != null) {
            r.maybeCaptureThumbnail();
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        // The part posing gizmo records the posed actor's parts while entities draw.
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            com.wendify.rewatch.client.editor.PartCapture.beginLevel();
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            com.wendify.rewatch.client.editor.PartCapture.endEntities();
            // After the capture window, so the gizmo keeps the real entity's parts.
            com.wendify.rewatch.client.editor.OnionSkin.afterEntities(event);
        }
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS && ReplaySession.isActive()
                && !ExportJob.isRunning()) {
            PathRenderer.render(event);
        }
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL && ReplaySession.isActive()) {
            com.wendify.rewatch.render.DepthOfField.afterLevel(event);
            ColorGrade.afterLevel(event);
            // After the blur and grade, so the gizmo stays sharp and true to colour.
            com.wendify.rewatch.client.editor.PartGizmo.afterLevel(event, !ExportJob.isRunning());
        }
    }

    @SuppressWarnings("unused")
    private static final ResourceLocation HOTBAR = VanillaGuiLayers.HOTBAR;
}
