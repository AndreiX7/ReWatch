package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.client.ui.TextPromptScreen;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.render.DepthOfField;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Focus;
import com.wendify.rewatch.timeline.Shake;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.SpeedKey;
import com.wendify.rewatch.timeline.Timeline;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The camera path editor, over the live replay (it never pauses the game). Top: timelines, undo and toggles. Bottom:
 * transport controls and the timeline. Right: the inspector for the selected keyframe or speed key. Hold the right
 * mouse button over the world to fly the camera; release it to come back here.
 */
public final class EditorScreen extends Screen {
    /** Kept across openings so the zoom and scroll of the timeline stay where the user left them. */
    private static final TimelineWidget TIMELINE = new TimelineWidget();
    /** Set while the user flies with the right button held; the editor reopens when it is released. */
    public static boolean flyingFromEditor;

    private static final int TOP_H = 22;
    private static final int TRANSPORT_H = 22;
    private static final int INSPECTOR_W = 158;

    private final EditorState editor;
    private final ReplaySession session;

    private final List<NumberField> fields = new ArrayList<>();
    private int builtForKeyframe = Integer.MIN_VALUE;
    private int builtForSpeedKey = Integer.MIN_VALUE;
    private int builtForTimelineCount = -1;
    private int builtForActive = -1;
    private boolean showHelp;
    @Nullable
    private EasingMenu easingMenu;
    @Nullable
    private ContextMenu contextMenu;
    private int draggingHandle = -1;
    private int curveX, curveY;
    private static final int CURVE_W = 70, CURVE_H = 34;
    private Component toast;
    private long toastUntil;

    public EditorScreen() {
        super(Component.translatable("rewatch.editor.title"));
        this.editor = EditorState.get();
        this.session = editor.session();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // The world stays fully visible behind the editor.
    }

    // ------------------------------------------------------------------ layout

    private int bottomTop() {
        return height - TimelineWidget.HEIGHT - TRANSPORT_H - 6;
    }

    private boolean inspectorVisible() {
        return editor.selected() != null || selectedSpeedKey() != null || lensPanel;
    }

    /** The free camera's lens settings are shown in the inspector (when nothing is selected). */
    private boolean lensPanel;
    private static final int NO_PICK = -2, LIVE_FOCUS = -1;
    /** Waiting for a click in the world to set focus: a keyframe's id, or {@link #LIVE_FOCUS} for the free camera. */
    private int pickingFocusFor = NO_PICK;

    @Nullable
    private SpeedKey selectedSpeedKey() {
        int id = editor.selectedSpeedKey();
        if (id < 0) {
            return null;
        }
        return editor.timeline().speedKeys().stream().filter(k -> k.id() == id).findFirst().orElse(null);
    }

    @Override
    protected void init() {
        rebuild();
        if (ReWatchConfig.FIRST_RUN_TIPS.get()) {
            showHelp = true;
            ReWatchConfig.FIRST_RUN_TIPS.set(false);
            ReWatchConfig.FIRST_RUN_TIPS.save();
        }
    }

    private void rebuild() {
        clearWidgets();
        fields.clear();
        easingMenu = null;
        Keyframe sel = editor.selected();
        SpeedKey speedSel = selectedSpeedKey();
        builtForKeyframe = sel == null ? -1 : sel.id;
        builtForSpeedKey = speedSel == null ? -1 : speedSel.id();
        builtForTimelineCount = editor.timelines().size();
        builtForActive = editor.activeIndex();

        buildTopBar();
        buildTransport();
        TIMELINE.setBounds(4, height - TimelineWidget.HEIGHT - 4, contentRight() - 4);
        if (sel != null) {
            buildKeyframeInspector(sel);
        } else if (speedSel != null) {
            buildSpeedInspector(speedSel);
        } else if (lensPanel) {
            buildLensInspector();
        }
    }

    private Button button(String key, int x, int y, int w, Button.OnPress action, @Nullable String tooltipKey) {
        Button b = Button.builder(Component.translatable(key), action).bounds(x, y, w, 18).build();
        if (tooltipKey != null) {
            b.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
        }
        return addRenderableWidget(b);
    }

    private Button literal(String text, int x, int y, int w, Button.OnPress action, @Nullable String tooltipKey) {
        Button b = Button.builder(Component.literal(text), action).bounds(x, y, w, 18).build();
        if (tooltipKey != null) {
            b.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
        }
        return addRenderableWidget(b);
    }

    private void buildTopBar() {
        int x = 4, y = 2;
        // Timeline tabs.
        List<Timeline> timelines = editor.timelines();
        for (int i = 0; i < timelines.size() && x < width / 2; i++) {
            int index = i;
            String name = timelines.get(i).name;
            int w = Math.min(90, font.width(name) + 14);
            Button tab = literal(name, x, y, w, b -> {
                if (index == editor.activeIndex()) {
                    rename();
                } else {
                    editor.switchTo(index);
                    rebuild();
                }
            }, index == editor.activeIndex() ? "rewatch.editor.tab.rename" : "rewatch.editor.tab.switch");
            tab.active = true;
            if (index == editor.activeIndex()) {
                tab.setFocused(false);
            }
            x += w + 2;
        }
        literal("+", x, y, 18, b -> {
            editor.newTimeline("Shot " + (editor.timelines().size() + 1));
            rebuild();
        }, "rewatch.editor.tab.new");
        x += 20;
        literal("⧉", x, y, 18, b -> {
            editor.duplicateTimeline();
            rebuild();
        }, "rewatch.editor.tab.duplicate");
        x += 20;
        Button del = literal("✕", x, y, 18, b -> {
            editor.deleteTimeline();
            rebuild();
        }, "rewatch.editor.tab.delete");
        del.active = editor.timelines().size() > 1;

        int rx = width - 4;
        rx -= 18;
        literal("?", rx, y, 18, b -> showHelp = !showHelp, "rewatch.editor.help");
        rx -= 54;
        button("rewatch.editor.export", rx, y, 52, b -> minecraft.setScreen(new ExportScreen(this)), "rewatch.editor.export.tip");
        rx -= 24;
        Button path = literal(editor.showPath ? "◉" : "○", rx, y, 22, b -> {
            editor.showPath = !editor.showPath;
            rebuild();
        }, "rewatch.editor.path");
        path.setMessage(Component.literal(editor.showPath ? "◉" : "○"));
        rx -= 24;
        literal(editor.snapToTicks ? "⊞" : "⊡", rx, y, 22, b -> {
            editor.snapToTicks = !editor.snapToTicks;
            rebuild();
        }, editor.snapToTicks ? "rewatch.editor.snap.on" : "rewatch.editor.snap.off");
        rx -= 22;
        literal("◎", rx, y, 20, b -> {
            if (editor.selected() != null || selectedSpeedKey() != null) {
                editor.select(-1);
                editor.selectSpeedKey(-1);
                lensPanel = true;
            } else {
                lensPanel = !lensPanel;
            }
            rebuild();
        }, "rewatch.editor.lens");
        rx -= 22;
        Timeline active = editor.timeline();
        literal(active.dayTime != null || active.weather != null ? "☀*" : "☀", rx, y, 20,
                b -> openEnvironmentMenu(b.getX(), b.getY() + 18), "rewatch.editor.environment");
        rx -= 22;
        Button redo = literal("↷", rx, y, 20, b -> {
            editor.redo();
            rebuild();
        }, "rewatch.editor.redo");
        redo.active = editor.canRedo();
        rx -= 22;
        Button undo = literal("↶", rx, y, 20, b -> {
            editor.undo();
            rebuild();
        }, "rewatch.editor.undo");
        undo.active = editor.canUndo();
    }

    /** Where the time readout starts and ends in the transport row (between the two button groups). */
    private int readoutLeft, readoutRight;

    private void buildTransport() {
        int y = bottomTop() + 2;
        int right = contentRight();
        boolean compact = right < 560;
        boolean narrow = right < 400;
        int bw = compact ? 18 : 20;
        int x = 4;
        if (!narrow) {
            literal("⏮", x, y, bw, b -> jumpKeyframe(-1), "rewatch.editor.prev_keyframe");
            x += bw + 2;
        }
        literal("◀", x, y, bw, b -> step(-1), "rewatch.editor.step_back");
        x += bw + 2;
        literal(session.isPaused() && !editor.isPreviewing() ? "▶" : "⏸", x, y, bw + 6, b -> {
            if (editor.isPreviewing()) {
                editor.stopPreview();
            } else {
                session.togglePaused();
            }
            rebuild();
        }, "rewatch.editor.play");
        x += bw + 8;
        literal("▶", x, y, bw, b -> step(1), "rewatch.editor.step_forward");
        x += bw + 2;
        if (!narrow) {
            literal("⏭", x, y, bw, b -> jumpKeyframe(1), "rewatch.editor.next_keyframe");
            x += bw + 2;
        }
        literal(formatSpeed(session.speed()), x, y, 32, b -> {
            session.setSpeed(nextSpeed(session.speed(), !hasShiftDown()));
            rebuild();
        }, "rewatch.editor.speed");
        x += 34;
        readoutLeft = x + 4;

        // Right group, most useful first; whatever does not fit is left out (each has a key: V, K, I, O).
        int rx = right;
        int minReadout = font.width("00:00.000") + 8;
        int pw = compact ? 50 : 70;
        if (rx - pw - x >= minReadout) {
            rx -= pw;
            button(editor.isPreviewing() ? "rewatch.editor.stop_preview" : "rewatch.editor.preview", rx, y, pw, b -> {
                if (editor.isPreviewing()) {
                    editor.stopPreview();
                } else if (editor.timeline().keyframes().isEmpty()) {
                    flash(Component.translatable("rewatch.preview.no_keyframes"));
                } else {
                    editor.startPreview();
                }
                rebuild();
            }, "rewatch.editor.preview.tip");
        }
        int kw = compact ? 46 : 80;
        if (rx - kw - 2 - x >= minReadout) {
            rx -= kw + 2;
            button(compact ? "rewatch.editor.add_keyframe.short" : "rewatch.editor.add_keyframe", rx, y, kw, b -> {
                editor.addKeyframeHere();
                rebuild();
            }, "rewatch.editor.add_keyframe.tip");
        }
        if (rx - 36 - x >= minReadout) {
            rx -= 18;
            literal("]", rx, y, 16, b -> {
                editor.setOut(Math.round(session.timeMs()));
                rebuild();
            }, "rewatch.editor.set_out");
            rx -= 18;
            literal("[", rx, y, 16, b -> {
                editor.setIn(Math.round(session.timeMs()));
                rebuild();
            }, "rewatch.editor.set_in");
        }
        readoutRight = rx - 4;
    }

    // ------------------------------------------------------------------ inspector

    private int inspectorX() {
        return width - INSPECTOR_W - 4;
    }

    /** The right edge of the transport row and the timeline: the inspector, when shown, takes the full height. */
    private int contentRight() {
        return inspectorVisible() ? inspectorX() - 4 : width - 4;
    }

    private static final int ROW = 16;

    private Button small(String key, int x, int y, int w, Button.OnPress action, @Nullable String tooltipKey) {
        Button b = Button.builder(Component.translatable(key), action).bounds(x, y, w, ROW).build();
        if (tooltipKey != null) {
            b.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
        }
        return addRenderableWidget(b);
    }

    private CameraPose rot(Keyframe k, float yaw, float pitch, float roll, float fov) {
        return new CameraPose(k.pose.x(), k.pose.y(), k.pose.z(), yaw, pitch, roll, fov);
    }

    /** Compact on purpose: it has to fit beside the world at GUI scale 3 on a 1080p screen. */
    private void buildKeyframeInspector(Keyframe k) {
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = TOP_H + 18;
        fields.add(new NumberField(x, y, w, "rewatch.inspector.time", 46, () -> k.timeMs / 1000.0, v -> {
            long t = Math.max(0, Math.min(session.durationMs(), Math.round(v * 1000)));
            if (t != k.timeMs) {
                editor.beginEdit("Retime keyframe");
                editor.timeline().retime(k, t);
                editor.changed();
            }
        }, 3));
        y += 15;
        int third = (w - 4) / 3;
        fields.add(new NumberField(x, y, third, "X", 8, () -> k.pose.x(), v -> setPose(k, k.pose.withPosition(v, k.pose.y(), k.pose.z())), 2));
        fields.add(new NumberField(x + third + 2, y, third, "Y", 8, () -> k.pose.y(), v -> setPose(k, k.pose.withPosition(k.pose.x(), v, k.pose.z())), 2));
        fields.add(new NumberField(x + 2 * (third + 2), y, third, "Z", 8, () -> k.pose.z(), v -> setPose(k, k.pose.withPosition(k.pose.x(), k.pose.y(), v)), 2));
        y += 15;
        int half = (w - 2) / 2;
        fields.add(new NumberField(x, y, half, "rewatch.inspector.yaw", 26, () -> k.pose.yaw(), v -> setPose(k, rot(k, (float) v, k.pose.pitch(), k.pose.roll(), k.pose.fov())), 1));
        fields.add(new NumberField(x + half + 2, y, half, "rewatch.inspector.pitch", 26, () -> k.pose.pitch(), v -> setPose(k, rot(k, k.pose.yaw(), (float) Math.max(-90, Math.min(90, v)), k.pose.roll(), k.pose.fov())), 1));
        y += 15;
        fields.add(new NumberField(x, y, half, "rewatch.inspector.roll", 26, () -> k.pose.roll(), v -> setPose(k, rot(k, k.pose.yaw(), k.pose.pitch(), (float) v, k.pose.fov())), 1));
        fields.add(new NumberField(x + half + 2, y, half, "rewatch.inspector.fov", 26, () -> k.pose.fov(), v -> setPose(k, rot(k, k.pose.yaw(), k.pose.pitch(), k.pose.roll(), (float) Math.max(1, Math.min(170, v)))), 1));
        y += 16;
        small("rewatch.inspector.use_view", x, y, half, b -> {
            editor.beginEdit("Update keyframe");
            k.pose = session.camera().currentPose();
            k.focus = session.camera().focus();
            editor.changed();
        }, "rewatch.inspector.use_view.tip");
        small("rewatch.inspector.go_to", x + half + 2, y, half, b -> goTo(k), "rewatch.inspector.go_to.tip");
        y += ROW + 4;

        // Motion into the next keyframe: easing (with its curve), path shape and even speed.
        addRenderableWidget(Button.builder(Component.literal("\u25BE " + k.easing.label()), b -> easingMenu = new EasingMenu(b.getX(), b.getY() + ROW, e -> {
            editor.beginEdit("Change easing");
            k.easing = e;
            editor.changed();
            rebuild();
        })).bounds(x, y, w, ROW).tooltip(Tooltip.create(Component.translatable("rewatch.inspector.easing.tip"))).build());
        y += ROW + 2;
        curveX = x;
        curveY = y;
        int rx = x + CURVE_W + 4, rw = w - CURVE_W - 4;
        small(k.shape == Keyframe.PathShape.SMOOTH ? "rewatch.inspector.shape.smooth" : "rewatch.inspector.shape.linear",
                rx, y, rw, b -> {
                    editor.beginEdit("Change path shape");
                    k.shape = k.shape == Keyframe.PathShape.SMOOTH ? Keyframe.PathShape.LINEAR : Keyframe.PathShape.SMOOTH;
                    editor.changed();
                    rebuild();
                }, "rewatch.inspector.shape.tip");
        small(k.constantSpeed ? "rewatch.inspector.constant.on" : "rewatch.inspector.constant.off", rx, y + ROW + 2, rw, b -> {
            editor.beginEdit("Toggle constant speed");
            k.constantSpeed = !k.constantSpeed;
            editor.changed();
            rebuild();
        }, "rewatch.inspector.constant.tip");
        y += Math.max(CURVE_H, ROW * 2 + 2) + 4;
        small(k.lookAt == null ? "rewatch.inspector.look_at" : "rewatch.inspector.look_at.clear", x, y, half, b -> {
            editor.beginEdit("Look at");
            if (k.lookAt != null) {
                k.lookAt = null;
            } else {
                k.lookAt = aimedTarget();
                if (k.lookAt == null) {
                    flash(Component.translatable("rewatch.inspector.nothing_aimed"));
                }
            }
            editor.changed();
            rebuild();
        }, "rewatch.inspector.look_at.tip");
        small(k.follow == null ? "rewatch.inspector.follow" : "rewatch.inspector.follow.clear", x + half + 2, y, half, b -> {
            editor.beginEdit("Follow");
            if (k.follow != null) {
                k.follow = null;
            } else {
                Entity e = aimedEntity();
                if (e == null) {
                    flash(Component.translatable("rewatch.inspector.no_entity"));
                } else {
                    k.follow = e.getUUID();
                }
            }
            editor.changed();
            rebuild();
        }, "rewatch.inspector.follow.tip");
        y += ROW + 2;
        y = buildFocusRows(x, y, w, () -> k.focus, f -> {
            editor.beginEdit("Edit focus");
            k.focus = f;
            editor.changed();
        }, k.id, k);
        y = buildShakeRows(x, y, w, k);
        small("rewatch.inspector.orbit", x, y, half, b -> makeOrbit(k), "rewatch.inspector.orbit.tip");
        Button delete = small("rewatch.inspector.delete", x + half + 2, y, half, b -> {
            editor.deleteSelected();
            rebuild();
        }, null);
        delete.setMessage(delete.getMessage().copy().withColor(0xFF8080));
        for (NumberField f : fields) {
            addRenderableWidget(f.box);
        }
    }

    private void buildSpeedInspector(SpeedKey s) {
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = TOP_H + 18;
        fields.add(new NumberField(x, y, w, "rewatch.inspector.time", 46, () -> s.timeMs() / 1000.0, v -> {
            SpeedKey cur = selectedSpeedKey();
            if (cur != null) {
                editor.beginEdit("Retime speed key");
                editor.timeline().replaceSpeedKey(cur.withTime(Math.max(0, Math.round(v * 1000))));
                editor.changed();
            }
        }, 3));
        y += 16;
        fields.add(new NumberField(x, y, w, "rewatch.inspector.speed", 46, () -> {
            SpeedKey cur = selectedSpeedKey();
            return cur == null ? 1 : cur.speed();
        }, v -> {
            SpeedKey cur = selectedSpeedKey();
            if (cur != null) {
                editor.beginEdit("Change speed");
                editor.timeline().replaceSpeedKey(cur.withSpeed(v));
                editor.changed();
            }
        }, 2));
        y += 16;
        addRenderableWidget(Button.builder(Component.literal(s.easing().label()), b -> easingMenu = new EasingMenu(b.getX(), b.getY() + 18, e -> {
            SpeedKey cur = selectedSpeedKey();
            if (cur != null) {
                editor.beginEdit("Change speed easing");
                editor.timeline().replaceSpeedKey(cur.withEasing(e));
                editor.changed();
            }
            rebuild();
        })).bounds(x, y, w, ROW).build());
        y += 16;
        small("rewatch.inspector.delete", x, y, w, b -> {
            editor.deleteSelected();
            rebuild();
        }, null);
        for (NumberField f : fields) {
            addRenderableWidget(f.box);
        }
    }

    private void setPose(Keyframe k, CameraPose pose) {
        editor.beginEdit("Edit keyframe");
        k.pose = pose;
        editor.changed();
    }

    private void goTo(Keyframe k) {
        editor.stopPreview();
        session.seek(k.timeMs);
        session.camera().force(k.pose);
        session.camera().release();
        session.camera().setRoll(k.pose.roll());
        session.camera().setFov(k.pose.fov());
        session.camera().setFocus(k.focus);
    }

    // ------------------------------------------------------------------ focus

    /** The free camera's lens: focus, aperture and whether the blur shows while editing. */
    private void buildLensInspector() {
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = TOP_H + 18;
        y = buildFocusRows(x, y, w, () -> session.camera().focus(), f -> session.camera().setFocus(f), LIVE_FOCUS, null);
        small(DepthOfField.livePreview() ? "rewatch.inspector.dof_preview.on" : "rewatch.inspector.dof_preview.off", x, y, w, b -> {
            DepthOfField.setLivePreview(!DepthOfField.livePreview());
            rebuild();
        }, "rewatch.inspector.dof_preview.tip");
        for (NumberField f : fields) {
            addRenderableWidget(f.box);
        }
    }

    /** Focus mode, click-to-focus, distance and f-stop: two rows. Returns the y below them. */
    private int buildFocusRows(int x, int y, int w, java.util.function.Supplier<Focus> get,
                               java.util.function.Consumer<Focus> set, int pickId, @Nullable Keyframe k) {
        int half = (w - 2) / 2;
        Focus now = get.get();
        String mode = now == null ? "off" : now.mode().id();
        small("rewatch.inspector.focus." + mode, x, y, half, b -> {
            Focus f = get.get();
            Focus next;
            if (f == null) {
                next = Focus.manual(startingFocusDistance());
            } else {
                next = switch (f.mode()) {
                    case MANUAL -> f.withMode(Focus.Mode.TARGET);
                    case TARGET -> f.withMode(Focus.Mode.CENTER);
                    case CENTER -> null;
                };
            }
            set.accept(next);
            boolean needsTarget = next != null && next.mode() == Focus.Mode.TARGET && next.target() == null
                    && (k == null || k.lookAt == null || k.lookAt.entity() == null);
            if (needsTarget) {
                pickingFocusFor = pickId;
            }
            rebuild();
        }, "rewatch.inspector.focus.tip");
        boolean picking = pickingFocusFor == pickId;
        small(picking ? "rewatch.inspector.focus_pick.cancel" : "rewatch.inspector.focus_pick", x + half + 2, y, half, b -> {
            pickingFocusFor = picking ? NO_PICK : pickId;
            rebuild();
        }, "rewatch.inspector.focus_pick.tip");
        y += ROW + 2;
        fields.add(new NumberField(x, y, half, "rewatch.inspector.focus_distance", 24, () -> {
            Focus f = get.get();
            return f == null ? 0 : f.distance();
        }, v -> {
            Focus f = get.get();
            set.accept(f == null ? Focus.manual(v) : f.withDistance(v));
        }, 2));
        fields.add(new NumberField(x + half + 2, y, half, "rewatch.inspector.f_stop", 14, () -> {
            Focus f = get.get();
            return f == null ? Focus.DEFAULT_F_STOP : f.fStop();
        }, v -> {
            Focus f = get.get();
            set.accept((f == null ? Focus.manual(startingFocusDistance()) : f).withFStop((float) v));
        }, 1));
        return y + 15;
    }

    // ------------------------------------------------------------------ shake

    /** Camera shake: style (off, handheld, walking, impact) and strength, then whether the camera also moves. */
    private int buildShakeRows(int x, int y, int w, Keyframe k) {
        int half = (w - 2) / 2;
        String style = k.shake == null ? "off" : k.shake.style().id();
        small("rewatch.inspector.shake." + style, x, y, half, b -> {
            Shake now = k.shake;
            editor.beginEdit("Edit shake");
            k.shake = now == null ? Shake.handheld() : switch (now.style()) {
                case HANDHELD -> now.withStyle(Shake.Style.WALKING);
                case WALKING -> now.withStyle(Shake.Style.IMPACT);
                case IMPACT -> null;
            };
            editor.changed();
            rebuild();
        }, "rewatch.inspector.shake.tip");
        fields.add(new NumberField(x + half + 2, y, half, "rewatch.inspector.shake_amount", 14, () ->
                k.shake == null ? 0 : k.shake.amount() * 100, v -> {
            editor.beginEdit("Edit shake");
            k.shake = (k.shake == null ? Shake.handheld() : k.shake).withAmount(v / 100);
            editor.changed();
        }, 0));
        y += ROW + 2;
        if (k.shake != null) {
            small(k.shake.move() ? "rewatch.inspector.shake_move.on" : "rewatch.inspector.shake_move.off", x, y, w, b -> {
                editor.beginEdit("Edit shake");
                k.shake = k.shake.withMove(!k.shake.move());
                editor.changed();
                rebuild();
            }, "rewatch.inspector.shake_move.tip");
            y += ROW + 2;
        }
        return y;
    }

    /** Where focus starts when it is turned on: the free camera's focus, else what is in the middle of the view. */
    private double startingFocusDistance() {
        Focus live = session.camera().focus();
        if (live != null) {
            return live.distance();
        }
        DepthOfField.Pick p = DepthOfField.pick(0.5, 0.5);
        return p != null ? p.distance() : Focus.DEFAULT_DISTANCE;
    }

    /** A click in the world while picking: focus there (on the entity, in target mode). */
    private void applyFocusPick(double fx, double fy) {
        int id = pickingFocusFor;
        pickingFocusFor = NO_PICK;
        DepthOfField.Pick p = DepthOfField.pick(fx, fy);
        Keyframe k = id == LIVE_FOCUS ? null : editor.timeline().keyframe(id);
        if (p == null || (id != LIVE_FOCUS && k == null)) {
            flash(Component.translatable("rewatch.focus.nothing"));
            rebuild();
            return;
        }
        Focus f = k != null ? k.focus : session.camera().focus();
        Focus next;
        if (f != null && f.mode() == Focus.Mode.TARGET) {
            next = p.entity() != null ? f.withTarget(p.entity().getUUID()).withDistance(p.distance()) : f.withDistance(p.distance());
        } else {
            next = f == null ? Focus.manual(p.distance()) : f.withMode(Focus.Mode.MANUAL).withDistance(p.distance());
        }
        if (k != null) {
            editor.beginEdit("Edit focus");
            k.focus = next;
            editor.changed();
        } else {
            session.camera().setFocus(next);
        }
        flash(next.mode() == Focus.Mode.TARGET && p.entity() == null ? Component.translatable("rewatch.focus.no_target")
                : com.wendify.rewatch.client.ClientEvents.focusMessage(next));
        rebuild();
    }

    @Nullable
    private Entity aimedEntity() {
        HitResult hit = minecraft.hitResult;
        if (hit instanceof EntityHitResult eh) {
            return eh.getEntity();
        }
        return null;
    }

    @Nullable
    private Keyframe.Target aimedTarget() {
        Entity e = aimedEntity();
        if (e != null) {
            Vec3 p = e.getEyePosition();
            return Keyframe.Target.entity(e.getUUID(), p.x, p.y, p.z);
        }
        Entity view = minecraft.getCameraEntity();
        if (view == null) {
            return null;
        }
        HitResult far = view.pick(256, 1, false);
        if (far.getType() == HitResult.Type.MISS) {
            return null;
        }
        Vec3 p = far.getLocation();
        return Keyframe.Target.point(p.x, p.y, p.z);
    }

    /**
     * Turns the selected keyframe into a full orbit: seven more keyframes around the point the camera looks at, at the
     * same height and distance, one per second, all looking at that point.
     */
    private void makeOrbit(Keyframe k) {
        Keyframe.Target target = k.lookAt != null ? k.lookAt : aimedTarget();
        if (target == null) {
            flash(Component.translatable("rewatch.inspector.nothing_aimed"));
            return;
        }
        editor.beginEdit("Orbit");
        double cx = target.x(), cz = target.z();
        double dx = k.pose.x() - cx, dz = k.pose.z() - cz;
        double radius = Math.max(1.0, Math.sqrt(dx * dx + dz * dz));
        double angle0 = Math.atan2(dz, dx);
        k.lookAt = target;
        k.easing = Easing.LINEAR;
        k.constantSpeed = true;
        long step = 1000;
        for (int i = 1; i <= 8; i++) {
            double a = angle0 + Math.PI * 2 * i / 8;
            long t = k.timeMs + step * i;
            if (t > session.durationMs()) {
                break;
            }
            CameraPose p = new CameraPose(cx + Math.cos(a) * radius, k.pose.y(), cz + Math.sin(a) * radius,
                    k.pose.yaw(), k.pose.pitch(), k.pose.roll(), k.pose.fov());
            Keyframe nk = editor.timeline().addKeyframe(t, p);
            nk.lookAt = target;
            nk.easing = i == 8 ? Easing.SMOOTH : Easing.LINEAR;
            nk.constantSpeed = true;
        }
        editor.changed();
        flash(Component.translatable("rewatch.inspector.orbit.done"));
        rebuild();
    }

    private void rename() {
        Timeline t = editor.timeline();
        minecraft.setScreen(new TextPromptScreen(this, Component.translatable("rewatch.editor.tab.rename"), t.name, name -> {
            if (!name.isBlank()) {
                editor.beginEdit("Rename timeline");
                t.name = name.trim();
                editor.changed();
            }
        }));
    }

    // ------------------------------------------------------------------ transport helpers

    private void step(int direction) {
        editor.stopPreview();
        double amount = session.isPaused() ? 50 : (hasShiftDown() ? 1000 : 5000);
        if (hasControlDown()) {
            amount = 1000;
        }
        session.seek(Math.max(0, Math.min(session.durationMs(), session.timeMs() + direction * amount)));
    }

    private void jumpKeyframe(int direction) {
        long now = Math.round(session.timeMs());
        Keyframe k = direction < 0 ? editor.timeline().previousKeyframe(now) : editor.timeline().nextKeyframe(now);
        if (k != null) {
            editor.stopPreview();
            session.seek(k.timeMs);
            editor.select(k.id);
        }
    }

    static String formatSpeed(double speed) {
        if (speed >= 1 && speed == Math.floor(speed)) {
            return (int) speed + "×";
        }
        return String.format(Locale.ROOT, "%.2f×", speed).replaceAll("0+×$", "×").replace(".×", "×");
    }

    static double nextSpeed(double current, boolean up) {
        double[] steps = {0.05, 0.1, 0.25, 0.5, 0.75, 1, 1.5, 2, 4, 8, 16};
        if (up) {
            for (double s : steps) {
                if (s > current + 1e-6) {
                    return s;
                }
            }
            return steps[steps.length - 1];
        }
        for (int i = steps.length - 1; i >= 0; i--) {
            if (steps[i] < current - 1e-6) {
                return steps[i];
            }
        }
        return steps[0];
    }

    private void flash(Component message) {
        toast = message;
        toastUntil = net.minecraft.Util.getMillis() + 2500;
    }

    // ------------------------------------------------------------------ frame

    @Override
    public void tick() {
        Keyframe sel = editor.selected();
        SpeedKey ss = selectedSpeedKey();
        int kid = sel == null ? -1 : sel.id;
        int sid = ss == null ? -1 : ss.id();
        if (kid != builtForKeyframe || sid != builtForSpeedKey || builtForTimelineCount != editor.timelines().size()
                || builtForActive != editor.activeIndex()) {
            rebuild();
        }
        for (NumberField f : fields) {
            f.refresh();
        }
        if (!ReplaySession.isActive()) {
            onClose();
        }
    }

    private boolean playStateShown = true;

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Keep the play button in step with the replay (it can stop by itself at the end of a preview).
        boolean playing = !session.isPaused() || editor.isPreviewing();
        if (playing != playStateShown) {
            playStateShown = playing;
            rebuild();
        }
        // Panels behind the widgets.
        g.fill(0, 0, width, TOP_H, Theme.PANEL);
        g.fill(0, TOP_H - 1, width, TOP_H, Theme.PANEL_BORDER);
        int bt = bottomTop();
        g.fill(0, bt, contentRight() + 4, height, Theme.withAlpha(0x0E1117, 0xD8));
        g.fill(0, bt, contentRight() + 4, bt + 1, Theme.PANEL_BORDER);
        if (inspectorVisible()) {
            int ix = inspectorX();
            Theme.panel(g, ix, TOP_H + 4, INSPECTOR_W, height - TOP_H - 8);
            Keyframe k = editor.selected();
            Component title = k != null
                    ? Component.translatable("rewatch.inspector.keyframe", ReplaySession.formatTime(k.timeMs))
                    : selectedSpeedKey() != null ? Component.translatable("rewatch.inspector.speed_key")
                    : Component.translatable("rewatch.inspector.lens");
            g.drawString(font, title, ix + 6, TOP_H + 8, Theme.KEYFRAME, false);
        }

        // While a menu is open, the buttons under it are not hovered (no tooltips over the menu).
        boolean menuOpen = easingMenu != null || contextMenu != null || showHelp;
        super.render(g, menuOpen ? -1000 : mouseX, menuOpen ? -1000 : mouseY, partialTick);

        for (NumberField f : fields) {
            f.renderLabel(g);
        }
        Keyframe k = editor.selected();
        if (k != null) {
            renderCurve(g, k, mouseX, mouseY);
        }

        // Time readout, between the two button groups; the total is dropped when space is short.
        int ty = bt + 8;
        String now = ReplaySession.formatTime(session.timeMs());
        String total = " / " + ReplaySession.formatTime(session.durationMs());
        int space = readoutRight - readoutLeft;
        boolean showTotal = font.width(now + total) <= space;
        int textW = font.width(showTotal ? now + total : now);
        int tx = readoutLeft + Math.max(0, (space - textW) / 2);
        g.drawString(font, now, tx, ty, Theme.TEXT, false);
        if (showTotal) {
            g.drawString(font, total, tx + font.width(now), ty, Theme.TEXT_FAINT, false);
        }
        Component state = editor.isPreviewing() ? Component.translatable("rewatch.hud.preview")
                : session.isFastForwarding() ? Component.translatable("rewatch.editor.seeking") : null;
        if (state != null) {
            g.drawCenteredString(font, state, readoutLeft + space / 2, ty - 10,
                    editor.isPreviewing() ? Theme.PLAYHEAD : Theme.WARNING);
        }

        TIMELINE.render(g, editor, mouseX, mouseY, easingMenu == null && contextMenu == null);
        renderTimelineTooltip(g, mouseX, mouseY);

        if (pickingFocusFor != NO_PICK) {
            Focus f = pickingFocusFor == LIVE_FOCUS ? session.camera().focus()
                    : editor.timeline().keyframe(pickingFocusFor) == null ? null : editor.timeline().keyframe(pickingFocusFor).focus;
            Component hint = Component.translatable(f != null && f.mode() == Focus.Mode.TARGET
                    ? "rewatch.focus.pick_target" : "rewatch.focus.picking");
            int hw = font.width(hint) + 16;
            int hx = (width - hw) / 2, hy = TOP_H + 30;
            Theme.panel(g, hx, hy, hw, 18);
            g.drawString(font, hint, hx + 8, hy + 5, Theme.PLAYHEAD, false);
        }
        if (toast != null && net.minecraft.Util.getMillis() < toastUntil) {
            int w = font.width(toast) + 16;
            int x = (width - w) / 2, y = TOP_H + 8;
            Theme.panel(g, x, y, w, 18);
            g.drawString(font, toast, x + 8, y + 5, Theme.TEXT, false);
        }
        if (!showHelp && editor.timeline().keyframes().isEmpty()) {
            List<net.minecraft.util.FormattedCharSequence> hint = font.split(
                    Component.translatable("rewatch.editor.empty_hint"), Math.min(360, width - 40));
            int hy = bt - 8 - hint.size() * 10;
            g.fill(width / 2 - Math.min(360, width - 40) / 2 - 6, hy - 4, width / 2 + Math.min(360, width - 40) / 2 + 6,
                    hy + hint.size() * 10 + 2, Theme.withAlpha(0x0E1117, 0xA0));
            for (int i = 0; i < hint.size(); i++) {
                g.drawCenteredString(font, hint.get(i), width / 2, hy + i * 10, Theme.TEXT);
            }
        }
        if (easingMenu != null) {
            easingMenu.render(g, mouseX, mouseY);
        }
        if (contextMenu != null) {
            contextMenu.render(g, mouseX, mouseY);
        }
        if (showHelp) {
            renderHelp(g);
        }
    }

    private void renderTimelineTooltip(GuiGraphics g, int mouseX, int mouseY) {
        if (easingMenu != null || contextMenu != null) {
            return;
        }
        TimelineWidget.Hover h = TIMELINE.hover();
        if (h == null) {
            return;
        }
        List<Component> lines = new ArrayList<>();
        if (h.keyframe() != null) {
            Keyframe k = h.keyframe();
            lines.add(Component.translatable("rewatch.inspector.keyframe", ReplaySession.formatTime(k.timeMs)).withColor(Theme.KEYFRAME));
            lines.add(Component.literal(k.easing.label()).withColor(Theme.TEXT_DIM));
            if (k.lookAt != null) {
                lines.add(Component.translatable("rewatch.tooltip.looks_at").withColor(Theme.MARKER));
            }
            if (k.follow != null) {
                lines.add(Component.translatable("rewatch.tooltip.follows").withColor(Theme.MARKER));
            }
        } else if (h.speedKey() != null) {
            lines.add(Component.literal(formatSpeed(h.speedKey().speed()) + "  @ " + ReplaySession.formatTime(h.speedKey().timeMs())).withColor(Theme.SPEED));
        } else if (h.marker() != null) {
            lines.add(Component.literal(h.marker().name()).withColor(Theme.MARKER));
        } else {
            return;
        }
        g.renderComponentTooltip(font, lines, mouseX, mouseY - 20);
    }

    /** The easing curve of the selected keyframe; with a custom curve, its two handles can be dragged. */
    private void renderCurve(GuiGraphics g, Keyframe k, int mouseX, int mouseY) {
        int x = curveX, y = curveY, w = CURVE_W, h = CURVE_H;
        g.fill(x, y, x + w, y + h, Theme.TRACK);
        Theme.outline(g, x, y, w, h, Theme.PANEL_BORDER);
        int pad = 6;
        int gx = x + pad, gy = y + pad, gw = w - pad * 2, gh = h - pad * 2;
        // Overshooting easings (back, elastic) can leave [0, 1]; the graph shows -0.25..1.25.
        int prevX = -1, prevY = -1;
        for (int i = 0; i <= gw; i++) {
            double t = i / (double) gw;
            double v = k.easing == Easing.SMOOTH ? t * t * (3 - 2 * t) : k.easing.apply(t, k.curve);
            int px = gx + i;
            int py = gy + gh - (int) Math.round((v + 0.25) / 1.5 * gh);
            if (prevX >= 0) {
                g.fill(px - 1, Math.min(prevY, py), px, Math.max(prevY, py) + 1, Theme.ACCENT);
            }
            prevX = px;
            prevY = py;
        }
        if (k.easing == Easing.CUSTOM) {
            int[] h1 = handlePos(k, 0), h2 = handlePos(k, 1);
            int x0 = gx, y0 = gy + gh - (int) Math.round(0.25 / 1.5 * gh);
            int x1 = gx + gw, y1 = gy + gh - (int) Math.round(1.25 / 1.5 * gh);
            line(g, x0, y0, h1[0], h1[1], 0x80FFFFFF);
            line(g, x1, y1, h2[0], h2[1], 0x80FFFFFF);
            Theme.square(g, h1[0], h1[1], 2, Theme.KEYFRAME);
            Theme.square(g, h2[0], h2[1], 2, Theme.KEYFRAME);
        }
        // Hovering the curve tells how long and how far the move into the next keyframe is.
        if (mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h && draggingHandle < 0) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.translatable("rewatch.inspector.into_next").withColor(Theme.TEXT_DIM));
            Keyframe next = editor.timeline().nextKeyframe(k.timeMs);
            if (next != null) {
                double secs = Math.max(0.001, (next.timeMs - k.timeMs) / 1000.0);
                double dist = k.pose.distanceTo(next.pose);
                lines.add(Component.literal(String.format(Locale.ROOT, "%.2f s \u00b7 %.1f m \u00b7 %.1f m/s", secs, dist, dist / secs)));
            } else {
                lines.add(Component.translatable("rewatch.inspector.last"));
            }
            if (k.easing == Easing.CUSTOM) {
                lines.add(Component.translatable("rewatch.inspector.curve_hint").withColor(Theme.TEXT_FAINT));
            }
            g.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
    }

    private int[] handlePos(Keyframe k, int which) {
        int pad = 6;
        int gx = curveX + pad, gy = curveY + pad, gw = CURVE_W - pad * 2, gh = CURVE_H - pad * 2;
        double hx = k.curve[which * 2], hy = k.curve[which * 2 + 1];
        return new int[] {gx + (int) Math.round(hx * gw), gy + gh - (int) Math.round((hy + 0.25) / 1.5 * gh)};
    }

    private static void line(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : i / (double) steps;
            int x = (int) Math.round(x0 + (x1 - x0) * t), y = (int) Math.round(y0 + (y1 - y0) * t);
            g.fill(x, y, x + 1, y + 1, color);
        }
    }

    private void renderHelp(GuiGraphics g) {
        String[][] rows = {
                {"rewatch.help.fly", "RMB hold + WASD"},
                {"rewatch.help.play", "Space"},
                {"rewatch.help.keyframe", "K"},
                {"rewatch.help.delete", "Del"},
                {"rewatch.help.preview", "V"},
                {"rewatch.help.step", "← →  (Shift: 1 s)"},
                {"rewatch.help.jump", "Ctrl ← →"},
                {"rewatch.help.range", "I  O"},
                {"rewatch.help.undo", "Ctrl Z / Ctrl Y"},
                {"rewatch.help.zoom", "Scroll / Shift scroll"},
                {"rewatch.help.speed_key", "Ctrl + click speed track"},
                {"rewatch.help.snap", "Shift while dragging"},
                {"rewatch.help.menu", "RMB on timeline"},
                {"rewatch.help.close", "M / Esc"},
        };
        g.pose().pushPose();
        g.pose().translate(0, 0, 500);
        g.fill(0, 0, width, height, 0x90000000);
        int w = Math.min(300, width - 20), h = 34 + rows.length * 12;
        int x = (width - w) / 2, y = Math.max(4, (height - h) / 2 - 6);
        Theme.panel(g, x, y, w, h);
        g.drawString(font, Component.translatable("rewatch.help.title"), x + 10, y + 8, Theme.ACCENT, false);
        for (int i = 0; i < rows.length; i++) {
            int ry = y + 24 + i * 12;
            g.drawString(font, Component.translatable(rows[i][0]), x + 10, ry, Theme.TEXT, false);
            g.drawString(font, rows[i][1], x + w - 10 - font.width(rows[i][1]), ry, Theme.TEXT_DIM, false);
        }
        g.drawCenteredString(font, Component.translatable("rewatch.help.dismiss"), x + w / 2, y + h + 4, Theme.TEXT_DIM);
        g.pose().popPose();
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (showHelp) {
            showHelp = false;
            return true;
        }
        if (contextMenu != null) {
            boolean handled = contextMenu.click(mx, my);
            contextMenu = null;
            if (handled) {
                rebuild();
            }
            return true;
        }
        if (easingMenu != null) {
            easingMenu.click(mx, my);
            easingMenu = null;
            return true;
        }
        Keyframe k = editor.selected();
        if (k != null && k.easing == Easing.CUSTOM && button == 0) {
            for (int i = 0; i < 2; i++) {
                int[] p = handlePos(k, i);
                if (Math.abs(p[0] - mx) <= 4 && Math.abs(p[1] - my) <= 4) {
                    editor.beginEdit("Edit curve");
                    draggingHandle = i;
                    return true;
                }
            }
        }
        if (super.mouseClicked(mx, my, button)) {
            return true;
        }
        for (NumberField f : fields) {
            f.box.setFocused(false);
        }
        setFocused(null);
        if (TIMELINE.isOver(mx, my)) {
            if (button == 1) {
                openContextMenu(mx, my);
                return true;
            }
            return TIMELINE.mouseClicked(editor, mx, my, button);
        }
        boolean overWorld = my > TOP_H && my < bottomTop() && !(inspectorVisible() && mx >= inspectorX());
        if (overWorld && button == 0 && pickingFocusFor != NO_PICK) {
            applyFocusPick(mx / width, my / height);
            return true;
        }
        if (overWorld && button == 1) {
            // Fly: hand the mouse and keys to the game until the right button is released.
            editor.stopPreview();
            flyingFromEditor = true;
            minecraft.setScreen(null);
            return true;
        }
        if (overWorld && button == 0) {
            editor.select(-1);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingHandle >= 0) {
            Keyframe k = editor.selected();
            if (k != null) {
                int pad = 6;
                int gx = curveX + pad, gy = curveY + pad, gw = CURVE_W - pad * 2, gh = CURVE_H - pad * 2;
                double hx = Math.max(0, Math.min(1, (mx - gx) / gw));
                double hy = Math.max(-0.25, Math.min(1.25, (gy + gh - my) / gh * 1.5 - 0.25));
                k.curve[draggingHandle * 2] = Math.round(hx * 100) / 100.0;
                k.curve[draggingHandle * 2 + 1] = Math.round(hy * 100) / 100.0;
                editor.changed();
            }
            return true;
        }
        if (TIMELINE.mouseDragged(editor, mx, my)) {
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        draggingHandle = -1;
        if (TIMELINE.mouseReleased()) {
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (easingMenu != null) {
            easingMenu.scroll(scrollY);
            return true;
        }
        if (TIMELINE.mouseScrolled(editor, mx, my, scrollY)) {
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    private boolean typing() {
        for (NumberField f : fields) {
            if (f.box.isFocused()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (showHelp && key != GLFW.GLFW_KEY_ESCAPE) {
            showHelp = false;
        }
        if (typing()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_ESCAPE) {
                for (NumberField f : fields) {
                    if (f.box.isFocused()) {
                        f.commit();
                        f.box.setFocused(false);
                    }
                }
                setFocused(null);
                return true;
            }
            return super.keyPressed(key, scan, mods);
        }
        if (pickingFocusFor != NO_PICK && key == GLFW.GLFW_KEY_ESCAPE) {
            pickingFocusFor = NO_PICK;
            rebuild();
            return true;
        }
        if (contextMenu != null || easingMenu != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                contextMenu = null;
                easingMenu = null;
                return true;
            }
        }
        boolean ctrl = hasControlDown();
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE, GLFW.GLFW_KEY_M -> {
                if (showHelp) {
                    showHelp = false;
                } else {
                    onClose();
                }
                return true;
            }
            case GLFW.GLFW_KEY_SPACE, GLFW.GLFW_KEY_P -> {
                if (editor.isPreviewing()) {
                    editor.stopPreview();
                } else {
                    session.togglePaused();
                }
                return true;
            }
            case GLFW.GLFW_KEY_K -> {
                editor.addKeyframeHere();
                return true;
            }
            case GLFW.GLFW_KEY_V -> {
                if (editor.isPreviewing()) {
                    editor.stopPreview();
                } else if (!editor.timeline().keyframes().isEmpty()) {
                    editor.startPreview();
                } else {
                    flash(Component.translatable("rewatch.preview.no_keyframes"));
                }
                return true;
            }
            case GLFW.GLFW_KEY_DELETE, GLFW.GLFW_KEY_BACKSPACE -> {
                editor.deleteSelected();
                return true;
            }
            case GLFW.GLFW_KEY_LEFT -> {
                if (ctrl) {
                    jumpKeyframe(-1);
                } else {
                    step(-1);
                }
                return true;
            }
            case GLFW.GLFW_KEY_RIGHT -> {
                if (ctrl) {
                    jumpKeyframe(1);
                } else {
                    step(1);
                }
                return true;
            }
            case GLFW.GLFW_KEY_HOME -> {
                session.seek(editor.timeline().rangeStart());
                return true;
            }
            case GLFW.GLFW_KEY_END -> {
                session.seek(editor.timeline().rangeEnd(session.durationMs()));
                return true;
            }
            case GLFW.GLFW_KEY_I -> {
                editor.setIn(Math.round(session.timeMs()));
                return true;
            }
            case GLFW.GLFW_KEY_O -> {
                editor.setOut(Math.round(session.timeMs()));
                return true;
            }
            case GLFW.GLFW_KEY_UP -> {
                session.setSpeed(nextSpeed(session.speed(), true));
                rebuild();
                return true;
            }
            case GLFW.GLFW_KEY_DOWN -> {
                session.setSpeed(nextSpeed(session.speed(), false));
                rebuild();
                return true;
            }
            case GLFW.GLFW_KEY_F, GLFW.GLFW_KEY_0 -> {
                TIMELINE.zoomAll(session.durationMs());
                return true;
            }
            case GLFW.GLFW_KEY_F1, GLFW.GLFW_KEY_SLASH -> {
                showHelp = !showHelp;
                return true;
            }
            case GLFW.GLFW_KEY_X -> {
                minecraft.setScreen(new ExportScreen(this));
                return true;
            }
            default -> {
            }
        }
        if (ctrl && key == GLFW.GLFW_KEY_Z) {
            if (hasShiftDown()) {
                editor.redo();
            } else {
                editor.undo();
            }
            rebuild();
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_Y) {
            editor.redo();
            rebuild();
            return true;
        }
        if (ctrl && key == GLFW.GLFW_KEY_D) {
            Keyframe k = editor.selected();
            if (k != null) {
                editor.beginEdit("Duplicate keyframe");
                Keyframe copy = editor.timeline().addKeyframe(Math.round(session.timeMs()), k.pose);
                copy.easing = k.easing;
                copy.curve = k.curve.clone();
                copy.shape = k.shape;
                copy.lookAt = k.lookAt;
                copy.follow = k.follow;
                editor.select(copy.id);
                editor.changed();
            }
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void onClose() {
        for (NumberField f : fields) {
            if (f.box.isFocused()) {
                f.commit();
            }
        }
        editor.saveNow();
        minecraft.setScreen(null);
    }

    // ------------------------------------------------------------------ context menu

    /** Time of day and weather for this timeline (previews and exports), instead of what was recorded. */
    private void openEnvironmentMenu(int x, int y) {
        Timeline t = editor.timeline();
        ContextMenu menu = new ContextMenu(x, y);
        Object[][] times = {{"rewatch.env.time.recorded", null}, {"rewatch.env.time.sunrise", 23200}, {"rewatch.env.time.morning", 1000},
                {"rewatch.env.time.noon", 6000}, {"rewatch.env.time.sunset", 12500}, {"rewatch.env.time.night", 18000}};
        for (Object[] option : times) {
            Integer value = (Integer) option[1];
            boolean current = java.util.Objects.equals(t.dayTime, value);
            menu.add((String) option[0], current, () -> {
                editor.beginEdit("Time of day");
                t.dayTime = value;
                editor.changed();
            });
        }
        String[][] weathers = {{"rewatch.env.weather.recorded", null}, {"rewatch.env.weather.clear", "clear"},
                {"rewatch.env.weather.rain", "rain"}, {"rewatch.env.weather.thunder", "thunder"}};
        for (String[] option : weathers) {
            boolean current = java.util.Objects.equals(t.weather, option[1]);
            menu.add(option[0], current, () -> {
                editor.beginEdit("Weather");
                t.weather = option[1];
                editor.changed();
            });
        }
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    private void openContextMenu(double mx, double my) {
        TimelineWidget.Hover h = TIMELINE.hover();
        double time = h == null ? TIMELINE.msAt(mx) : h.timeMs();
        long t = Math.round(Math.round(time / 50.0) * 50.0);
        ContextMenu menu = new ContextMenu((int) mx, (int) my);
        if (h != null && h.keyframe() != null) {
            Keyframe k = h.keyframe();
            editor.select(k.id);
            menu.add("rewatch.menu.go_to", () -> goTo(k));
            menu.add("rewatch.menu.update", () -> {
                editor.beginEdit("Update keyframe");
                k.pose = session.camera().currentPose();
                editor.changed();
            });
            menu.add("rewatch.menu.delete_keyframe", editor::deleteSelected);
        } else if (h != null && h.speedKey() != null) {
            editor.selectSpeedKey(h.speedKey().id());
            menu.add("rewatch.menu.delete_speed", editor::deleteSelected);
        } else {
            menu.add("rewatch.menu.seek_here", () -> session.seek(t));
            menu.add("rewatch.menu.keyframe_here", () -> {
                editor.beginEdit("Add keyframe");
                Keyframe k = editor.timeline().addKeyframe(t, session.camera().currentPose());
                editor.select(k.id);
                editor.changed();
            });
            menu.add("rewatch.menu.speed_here", () -> {
                editor.beginEdit("Add speed key");
                SpeedKey s = editor.timeline().setSpeedKey(t, editor.timeline().speedAt(t));
                editor.selectSpeedKey(s.id());
                editor.changed();
            });
            menu.add("rewatch.menu.marker_here", () -> {
                editor.beginEdit("Add marker");
                editor.timeline().addMarker(new com.wendify.rewatch.timeline.Marker(t, "Marker " + (editor.timeline().markers().size() + 1)));
                editor.changed();
            });
        }
        menu.add("rewatch.menu.set_in", () -> editor.setIn(t));
        menu.add("rewatch.menu.set_out", () -> editor.setOut(t));
        if (editor.timeline().inMs != null || editor.timeline().outMs != null) {
            menu.add("rewatch.menu.clear_range", editor::clearRange);
        }
        menu.add("rewatch.menu.zoom_fit", () -> TIMELINE.zoomAll(session.durationMs()));
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    private final class ContextMenu {
        private final List<Component> labels = new ArrayList<>();
        private final List<Runnable> actions = new ArrayList<>();
        private int x, y;
        private int w = 80;

        ContextMenu(int x, int y) {
            this.x = x;
            this.y = y;
        }

        void add(String key, Runnable action) {
            add(key, false, action);
        }

        void add(String key, boolean checked, Runnable action) {
            Component c = Component.literal(checked ? "● " : "   ").append(Component.translatable(key));
            labels.add(c);
            actions.add(action);
            w = Math.max(w, font.width(c) + 16);
        }

        void fitTo(int sw, int sh) {
            int h = labels.size() * 12 + 4;
            if (x + w > sw) {
                x = sw - w - 2;
            }
            if (y + h > sh) {
                y = sh - h - 2;
            }
        }

        void render(GuiGraphics g, int mx, int my) {
            g.pose().pushPose();
            g.pose().translate(0, 0, 400);
            int h = labels.size() * 12 + 4;
            Theme.panel(g, x, y, w, h);
            for (int i = 0; i < labels.size(); i++) {
                int ry = y + 2 + i * 12;
                if (mx >= x && mx < x + w && my >= ry && my < ry + 12) {
                    g.fill(x + 1, ry, x + w - 1, ry + 12, Theme.HOVER);
                }
                g.drawString(font, labels.get(i), x + 8, ry + 2, Theme.TEXT, false);
            }
            g.pose().popPose();
        }

        boolean click(double mx, double my) {
            for (int i = 0; i < labels.size(); i++) {
                int ry = y + 2 + i * 12;
                if (mx >= x && mx < x + w && my >= ry && my < ry + 12) {
                    actions.get(i).run();
                    return true;
                }
            }
            return false;
        }
    }

    /** A scrollable drop-down list of easings, each with a tiny curve preview. */
    private final class EasingMenu {
        private final int x, y;
        private final Consumer<Easing> onPick;
        private int scroll;
        private static final int ROW = 13, W = 150;

        EasingMenu(int x, int y, Consumer<Easing> onPick) {
            this.x = Math.min(x, EditorScreen.this.width - W - 2);
            this.y = y;
            this.onPick = onPick;
        }

        private int visibleRows() {
            return Math.max(4, Math.min(Easing.values().length, (EditorScreen.this.height - y - 30) / ROW));
        }

        void scroll(double amount) {
            scroll = Math.max(0, Math.min(Easing.values().length - visibleRows(), scroll - (int) Math.signum(amount)));
        }

        void render(GuiGraphics g, int mx, int my) {
            g.pose().pushPose();
            g.pose().translate(0, 0, 400);
            int rows = visibleRows();
            Theme.panel(g, x, y, W, rows * ROW + 4);
            Easing[] all = Easing.values();
            for (int i = 0; i < rows && i + scroll < all.length; i++) {
                Easing e = all[i + scroll];
                int ry = y + 2 + i * ROW;
                if (mx >= x && mx < x + W && my >= ry && my < ry + ROW) {
                    g.fill(x + 1, ry, x + W - 1, ry + ROW, Theme.HOVER);
                }
                // Tiny curve.
                int cx = x + 4, cw = 16, ch = 9;
                for (int px = 0; px < cw; px++) {
                    double t = px / (double) (cw - 1);
                    double v = e == Easing.SMOOTH ? t * t * (3 - 2 * t) : e.apply(t, new double[] {0.42, 0, 0.58, 1});
                    int py = ry + 2 + ch - (int) Math.round(Math.max(-0.2, Math.min(1.2, v)) * ch);
                    g.fill(cx + px, py, cx + px + 1, py + 1, Theme.ACCENT);
                }
                g.drawString(font, e.label(), x + 26, ry + 3, Theme.TEXT, false);
            }
            g.pose().popPose();
        }

        void click(double mx, double my) {
            int rows = visibleRows();
            for (int i = 0; i < rows; i++) {
                int ry = y + 2 + i * ROW;
                if (mx >= x && mx < x + W && my >= ry && my < ry + ROW && i + scroll < Easing.values().length) {
                    onPick.accept(Easing.values()[i + scroll]);
                    return;
                }
            }
        }
    }

    /** A labelled numeric text field bound to a value; Enter or leaving the field applies it. */
    private final class NumberField {
        final EditBox box;
        private final String label;
        private final DoubleSupplier getter;
        private final DoubleConsumer setter;
        private final int decimals;

        private final int labelX, labelY;

        NumberField(int x, int y, int w, String label, int labelW, DoubleSupplier getter, DoubleConsumer setter, int decimals) {
            this.label = label;
            this.getter = getter;
            this.setter = setter;
            this.decimals = decimals;
            this.labelX = x;
            this.labelY = y + 3;
            this.box = new EditBox(font, x + labelW, y, w - labelW, 13, Component.translatable(label));
            box.setMaxLength(16);
            box.setValue(format(getter.getAsDouble()));
            box.setFilter(s -> s.matches("-?[0-9]*[.,]?[0-9]*"));
        }

        private String format(double v) {
            return String.format(Locale.ROOT, "%." + decimals + "f", v);
        }

        void refresh() {
            if (!box.isFocused()) {
                String want = format(getter.getAsDouble());
                if (!want.equals(box.getValue())) {
                    box.setValue(want);
                }
            }
        }

        void commit() {
            try {
                double v = Double.parseDouble(box.getValue().replace(',', '.'));
                if (Math.abs(v - getter.getAsDouble()) > Math.pow(10, -decimals) / 2) {
                    setter.accept(v);
                }
            } catch (NumberFormatException ignored) {
            }
            box.setValue(format(getter.getAsDouble()));
        }

        void renderLabel(GuiGraphics g) {
            Component c = label.contains(".") ? Component.translatable(label) : Component.literal(label);
            g.drawString(font, c, labelX, labelY, Theme.TEXT_DIM, false);
        }
    }

    @Override
    public void setFocused(@Nullable net.minecraft.client.gui.components.events.GuiEventListener listener) {
        // Leaving a number field applies what was typed.
        for (NumberField f : fields) {
            if (f.box.isFocused() && f.box != listener) {
                f.commit();
            }
        }
        super.setFocused(listener);
    }

    public static Minecraft mc() {
        return Minecraft.getInstance();
    }
}
