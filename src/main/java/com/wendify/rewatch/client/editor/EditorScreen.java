package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.compat.Ships;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.client.ui.Icons;
import com.wendify.rewatch.client.ui.Segmented;
import com.wendify.rewatch.client.ui.Toggle;
import com.wendify.rewatch.client.ui.StudioButton;
import com.wendify.rewatch.client.ui.StudioMenu;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.client.ui.TextPromptScreen;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.render.DepthOfField;
import com.wendify.rewatch.timeline.Attach;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Focus;
import com.wendify.rewatch.timeline.FocalLength;
import com.wendify.rewatch.render.ColorGrade;
import com.wendify.rewatch.timeline.Grade;
import com.wendify.rewatch.timeline.Shake;
import com.wendify.rewatch.timeline.Easing;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Pose;
import com.wendify.rewatch.timeline.SpeedKey;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.TrackKey;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.Locale;
import java.util.Set;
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
 * transport controls and the timeline with one lane per property. Right: the inspector for what is selected. Hold the
 * right mouse button over the world to fly the camera; release it to come back here.
 */
public final class EditorScreen extends Screen {
    /** Kept across openings so the zoom and scroll of the timeline stay where the user left them. */
    private static final TimelineWidget TIMELINE = new TimelineWidget();
    /** Inspector sections the user folded away, kept across openings. */
    /** Folded inspector sections, kept in the config so they stay folded between keyframes and sessions. */
    private static final Set<String> FOLDED = new HashSet<>();
    private static boolean foldedLoaded;
    /** Set while the user flies with the right button held; the editor reopens when it is released. */
    public static boolean flyingFromEditor;

    private static final int TOP_H = 24;
    private static final int TRANSPORT_H = 24;
    private static final int INSPECTOR_W = 164;
    private static final int ICON_W = 20;

    private final EditorState editor;
    private final ReplaySession session;

    private final List<NumberField> fields = new ArrayList<>();
    /** The boxes behind groups of icon buttons, drawn before the buttons. */
    private final List<int[]> groups = new ArrayList<>();
    private String builtForSelection = "";
    private int builtForTimelineCount = -1;
    private int builtForActive = -1;
    private int builtForTimelineHeight = -1;
    private boolean showHelp;
    @Nullable
    private EasingMenu easingMenu;
    @Nullable
    private ContextMenu contextMenu;
    @Nullable
    private EntityPicker picker;
    /** Plain text labels in the inspector, drawn after the widgets. */
    private final List<Label> labels = new ArrayList<>();
    /** Small captions above fields (yaw, pitch, roll) and notes, drawn fainter. */
    private final List<Label> faintLabels = new ArrayList<>();

    private record Label(int x, int y, Component text) {
    }
    private int draggingHandle = -1;
    private int curveX = Integer.MIN_VALUE, curveY;
    private static final int CURVE_W = 70, CURVE_H = 34;
    private Component toast;
    private long toastUntil;
    /** Following a shot just attached to, to put its end keyframe where it lands. */
    @Nullable
    private RideScout scout;
    private Component inspectorTitle = Component.empty();
    private int inspectorTitleColor = Theme.KEYFRAME;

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

    private int timelineHeight() {
        return TimelineWidget.heightFor(editor);
    }

    private int bottomTop() {
        return height - timelineHeight() - TRANSPORT_H - 6;
    }

    private boolean inspectorVisible() {
        return editor.selected() != null || selectedSpeedKey() != null || editor.selectedLensKey() != null
                || editor.selectedShakeKey() != null || editor.selectedGradeKey() != null || lensPanel
                || editor.selectedActor() != null || editor.selectedVoice() != null;
    }

    /** The free camera's lens settings are shown in the inspector (when nothing is selected). */
    private boolean lensPanel;
    private static final int NO_PICK = -2, LIVE_FOCUS = -1;
    /** Waiting for a click in the world to set focus: a lens key's id, or {@link #LIVE_FOCUS} for the free camera. */
    private int pickingFocusFor = NO_PICK;

    @Nullable
    private SpeedKey selectedSpeedKey() {
        int id = editor.selectedSpeedKey();
        if (id < 0) {
            return null;
        }
        return editor.timeline().speedKeys().stream().filter(k -> k.id() == id).findFirst().orElse(null);
    }

    /** What is selected, as a string, so the inspector is rebuilt when it changes. */
    private String selectionKey() {
        Keyframe k = editor.selected();
        SpeedKey s = selectedSpeedKey();
        TrackKey<Focus> l = editor.selectedLensKey();
        TrackKey<Shake> sh = editor.selectedShakeKey();
        TrackKey<Grade> gr = editor.selectedGradeKey();
        com.wendify.rewatch.timeline.Actor ac = editor.selectedActor();
        TrackKey<?> ak = editor.selectedActorKey();
        return (k != null ? "k" + k.id : s != null ? "s" + s.id() : l != null ? "l" + l.id : sh != null ? "h" + sh.id
                : gr != null ? "g" + gr.id : ac != null ? "a" + ac.id + "." + (ak == null ? -1 : ak.id)
                : editor.selectedVoice() != null ? "v" + editor.selectedVoice().id : "-")
                + (lensPanel ? "+lens" : "");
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
        if (!selectionKey().equals(builtForSelection)) {
            inspectorScroll = 0;
        }
        contentMark = -1;
        builtForPoseTime = -1;
        builtWithoutEntity = false;
        clearWidgets();
        fields.clear();
        groups.clear();
        labels.clear();
        faintLabels.clear();
        dividers.clear();
        inspectorTitleRight = Integer.MAX_VALUE;
        lensField = null;
        gradeLook = null;
        easingMenu = null;
        curveX = Integer.MIN_VALUE;
        builtForSelection = selectionKey();
        builtForTimelineCount = editor.timelines().size();
        builtForActive = editor.activeIndex();
        builtForTimelineHeight = timelineHeight();

        buildTopBar();
        buildTransport();
        TIMELINE.setBounds(4, height - timelineHeight() - 4, contentRight() - 4);
        Keyframe sel = editor.selected();
        SpeedKey speedSel = selectedSpeedKey();
        TrackKey<Focus> lensSel = editor.selectedLensKey();
        TrackKey<Shake> shakeSel = editor.selectedShakeKey();
        if (sel != null) {
            buildKeyframeInspector(sel);
        } else if (speedSel != null) {
            buildSpeedInspector(speedSel);
        } else if (lensSel != null) {
            buildLensKeyInspector(lensSel);
        } else if (shakeSel != null) {
            buildShakeKeyInspector(shakeSel);
        } else if (editor.selectedGradeKey() != null) {
            buildGradeKeyInspector(editor.selectedGradeKey());
        } else if (editor.selectedActor() != null) {
            buildActorInspector(editor.selectedActor(), editor.selectedActorKey());
        } else if (editor.selectedVoice() != null) {
            buildVoiceInspector(editor.selectedVoice());
        } else if (lensPanel) {
            buildLensInspector();
        }
        if (clipInspector()) {
            return;
        }
        for (NumberField f : fields) {
            addRenderableWidget(f.box);
        }
    }

    // ------------------------------------------------------------------ inspector scrolling

    /** How far the inspector's content is scrolled up, and the most it can be. */
    private int inspectorScroll, inspectorMaxScroll;
    /** Sizes of the widget lists when the inspector's content began (its first {@link #contentTop()}); -1 before. */
    private int contentMark = -1, fieldsMark, labelsMark, faintMark, dividersMark;

    /** The top of the inspector's scrolling area. */
    private int contentBase() {
        return TOP_H + 4 + BAR_H + 5;
    }

    private int contentBottom() {
        return height - 8;
    }

    /**
     * Fits the inspector's content to its area: works out how far it can scroll, and drops what is scrolled out of
     * view. Returns true when it rebuilt instead (the scroll was past the end).
     */
    private boolean clipInspector() {
        if (contentMark < 0) {
            inspectorMaxScroll = 0;
            return false;
        }
        int top = contentBase(), bottom = contentBottom();
        int end = top;
        List<? extends net.minecraft.client.gui.components.events.GuiEventListener> kids = new ArrayList<>(children());
        for (int i = contentMark; i < kids.size(); i++) {
            if (kids.get(i) instanceof net.minecraft.client.gui.components.AbstractWidget w) {
                end = Math.max(end, w.getY() + w.getHeight());
            }
        }
        for (int i = fieldsMark; i < fields.size(); i++) {
            end = Math.max(end, fields.get(i).box.getY() + fields.get(i).box.getHeight());
        }
        for (int i = faintMark; i < faintLabels.size(); i++) {
            end = Math.max(end, faintLabels.get(i).y() + 9);
        }
        for (int i = labelsMark; i < labels.size(); i++) {
            end = Math.max(end, labels.get(i).y() + 9);
        }
        int full = end + inspectorScroll - top;
        inspectorMaxScroll = Math.max(0, full - (bottom - top) + 4);
        if (inspectorScroll > inspectorMaxScroll) {
            inspectorScroll = inspectorMaxScroll;
            rebuild();
            return true;
        }
        if (inspectorScroll == 0 && inspectorMaxScroll == 0) {
            return false;
        }
        // Rows cut by the top slide under the title bar (drawn again over them); rows cut by the bottom are left out.
        for (int i = contentMark; i < kids.size(); i++) {
            if (kids.get(i) instanceof net.minecraft.client.gui.components.AbstractWidget w
                    && (w.getY() + w.getHeight() <= top || w.getY() < TOP_H + 5 || w.getY() + w.getHeight() > bottom)) {
                removeWidget(w);
            }
        }
        cut(fields, fieldsMark, f -> f.box.getY() + f.box.getHeight() <= top || f.box.getY() + f.box.getHeight() > bottom);
        cut(faintLabels, faintMark, l -> l.y() + 9 <= top || l.y() + 9 > bottom);
        cut(labels, labelsMark, l -> l.y() + 9 <= top || l.y() + 9 > bottom);
        cut(dividers, dividersMark, d -> d[1] < top || d[1] > bottom);
        if (curveX != Integer.MIN_VALUE && (curveY < top || curveY + CURVE_H > bottom)) {
            curveX = Integer.MIN_VALUE;
        }
        return false;
    }

    private static <T> void cut(List<T> list, int from, java.util.function.Predicate<T> out) {
        for (int i = list.size() - 1; i >= from; i--) {
            if (out.test(list.get(i))) {
                list.remove(i);
            }
        }
    }

    private boolean scrollInspector(double mx, double my, double amount) {
        if (!inspectorVisible() || inspectorMaxScroll <= 0 || mx < inspectorX() || my < contentBase()) {
            return false;
        }
        int next = Math.max(0, Math.min(inspectorMaxScroll, inspectorScroll - (int) Math.round(amount * 24)));
        if (next != inspectorScroll) {
            inspectorScroll = next;
            rebuild();
        }
        return true;
    }

    /** Draws the inspector's title bar (and its widgets) again, over content scrolled up under it. */
    private void renderInspectorBarOver(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (!inspectorVisible() || inspectorScroll <= 0 || contentMark < 0) {
            return;
        }
        int ix = inspectorX(), top = TOP_H + 4, base = contentBase();
        g.fill(ix + 1, top + 1, ix + INSPECTOR_W - 1, base, Theme.PANEL | 0xFF000000);
        int barBottom = top + BAR_H;
        g.fill(ix + 1, top + 1, ix + INSPECTOR_W - 1, barBottom, Theme.PANEL_LIGHT);
        g.fill(ix + 1, barBottom, ix + INSPECTOR_W - 1, barBottom + 1, Theme.PANEL_BORDER);
        int midY = top + BAR_H / 2;
        Theme.diamond(g, ix + 9, midY, 3, inspectorTitleColor);
        int titleRight = Math.min(ix + INSPECTOR_W - 6, inspectorTitleRight);
        g.drawString(font, font.plainSubstrByWidth(inspectorTitle.getString(), titleRight - (ix + 16)), ix + 16, midY - 4,
                Theme.TEXT, false);
        List<? extends net.minecraft.client.gui.components.events.GuiEventListener> kids = children();
        for (int i = 0; i < Math.min(contentMark, kids.size()); i++) {
            if (kids.get(i) instanceof net.minecraft.client.gui.components.AbstractWidget w && w.getX() >= ix
                    && w.getY() < base) {
                w.render(g, mouseX, mouseY, partialTick);
            }
        }
        for (int i = 0; i < Math.min(fieldsMark, fields.size()); i++) {
            NumberField f = fields.get(i);
            if (f.box.getX() >= ix && f.box.getY() < base) {
                f.box.render(g, mouseX, mouseY, partialTick);
                f.renderLabel(g);
            }
        }
    }

    /** Whether a click lands on the inspector's title strip where only scrolled-away content lies (it is eaten). */
    private boolean underInspectorBar(double mx, double my) {
        if (!inspectorVisible() || inspectorScroll <= 0 || contentMark < 0 || mx < inspectorX() || my < TOP_H
                || my >= contentBase()) {
            return false;
        }
        List<? extends net.minecraft.client.gui.components.events.GuiEventListener> kids = children();
        for (int i = 0; i < Math.min(contentMark, kids.size()); i++) {
            if (kids.get(i).isMouseOver(mx, my)) {
                return false;
            }
        }
        for (int i = 0; i < Math.min(fieldsMark, fields.size()); i++) {
            if (fields.get(i).box.isMouseOver(mx, my)) {
                return false;
            }
        }
        return true;
    }

    private void renderInspectorScrollBar(GuiGraphics g) {
        if (!inspectorVisible() || inspectorMaxScroll <= 0) {
            return;
        }
        int top = contentBase(), bottom = contentBottom(), view = bottom - top;
        int thumb = Math.max(16, view * view / (view + inspectorMaxScroll));
        int ty = top + (int) Math.round((view - thumb) * (inspectorScroll / (double) inspectorMaxScroll));
        int x = inspectorX() + INSPECTOR_W - 4;
        g.fill(x, top, x + 2, bottom, Theme.TRACK);
        g.fill(x, ty, x + 2, ty + thumb, Theme.TEXT_FAINT);
    }

    private static Tooltip tip(@Nullable String key, @Nullable String shortcut) {
        Component text = key == null ? Component.empty() : Component.translatable(key);
        if (shortcut != null) {
            text = text.copy().append(Component.literal("  " + shortcut).withColor(Theme.TEXT_FAINT));
        }
        return Tooltip.create(text);
    }

    private StudioButton add(StudioButton b, @Nullable String tooltipKey, @Nullable String shortcut) {
        if (tooltipKey != null || shortcut != null) {
            b.setTooltip(tip(tooltipKey, shortcut));
        }
        return addRenderableWidget(b);
    }

    /** A text button (translated). */
    private StudioButton button(String key, int x, int y, int w, Button.OnPress action, @Nullable String tooltipKey) {
        return add(new StudioButton(x, y, w, 18, Component.translatable(key), null, StudioButton.Style.NORMAL, action), tooltipKey, null);
    }

    /** An icon button in a group box. */
    private StudioButton icon(String icon, int x, int y, Button.OnPress action, @Nullable String tooltipKey, @Nullable String shortcut) {
        return add(new StudioButton(x, y, ICON_W, ICON_W, Component.empty(), icon, StudioButton.Style.GROUP, action), tooltipKey, shortcut);
    }

    /** Starts a group box of icon buttons at x; returns where the first button goes. */
    private int[] group(int x, int y, int count) {
        int[] box = {x, y, count * ICON_W + 2, ICON_W + 2};
        groups.add(box);
        return box;
    }

    private void buildTopBar() {
        int y = 1;
        int x = 4;
        // Timeline tabs, as a group.
        List<Timeline> timelines = editor.timelines();
        int tabsStart = x;
        int[] tabBox = {x, y, 0, ICON_W + 2};
        groups.add(tabBox);
        x += 1;
        // Tabs stop short of the smallest the right side can get (help, Export icon, view toggles) and the + group.
        int tabLimit = width - 4 - (ICON_W + 6) - (ICON_W + 6) - (4 * ICON_W + 6) - (3 * ICON_W + 2) - 8;
        for (int i = 0; i < timelines.size(); i++) {
            int index = i;
            String name = timelines.get(i).name;
            int w = Math.min(96, font.width(name) + (index == editor.activeIndex() ? 30 : 12));
            if (x + w > tabLimit && index != editor.activeIndex()) {
                continue;
            }
            boolean active = index == editor.activeIndex();
            StudioButton tab = new StudioButton(x, y + 1, w, ICON_W, Component.literal(name), active ? "camera" : null,
                    StudioButton.Style.GROUP, b -> {
                if (index == editor.activeIndex()) {
                    rename();
                } else {
                    editor.switchTo(index);
                    rebuild();
                }
            }).selected(active);
            add(tab, active ? "rewatch.editor.tab.rename" : "rewatch.editor.tab.switch", null);
            x += w;
        }
        tabBox[2] = x - tabsStart + 1;
        x += 4;
        int[] box = group(x, y, 3);
        int bx = box[0] + 1;
        icon("plus", bx, y + 1, b -> {
            editor.newTimeline("Shot " + (editor.timelines().size() + 1));
            rebuild();
        }, "rewatch.editor.tab.new", null);
        icon("copy", bx + ICON_W, y + 1, b -> {
            editor.duplicateTimeline();
            rebuild();
        }, "rewatch.editor.tab.duplicate", null);
        StudioButton del = icon("close", bx + 2 * ICON_W, y + 1, b -> {
            editor.deleteTimeline();
            rebuild();
        }, "rewatch.editor.tab.delete", null);
        del.active = editor.timelines().size() > 1;
        int leftEnd = box[0] + box[2] + 4;

        // Right side: help, export, then the view toggles and undo / redo, each as a group. On a narrow screen
        // undo / redo go first (Ctrl+Z and Ctrl+Y still work), then Export shrinks to its icon.
        Component exportText = Component.translatable("rewatch.editor.export");
        int fullExport = font.width(exportText) + 30;
        int avail = width - 4 - leftEnd;
        int need = (ICON_W + 2 + 4) + (fullExport + 4) + (4 * ICON_W + 2 + 4) + (2 * ICON_W + 2 + 4);
        boolean showUndo = need <= avail;
        if (!showUndo) {
            need -= 2 * ICON_W + 2 + 4;
        }
        boolean compactExport = need > avail;
        int rx = width - 4;
        rx -= ICON_W + 2;
        group(rx, y, 1);
        icon("help", rx + 1, y + 1, b -> showHelp = !showHelp, "rewatch.editor.help", "F1");
        int ew = compactExport ? ICON_W + 2 : fullExport;
        rx -= ew + 4;
        add(new StudioButton(rx, y + 1, ew, ICON_W, compactExport ? Component.empty() : exportText, "export",
                StudioButton.Style.ACCENT, b -> minecraft.setScreen(new ExportScreen(this))), "rewatch.editor.export.tip", "X");
        rx -= 4 * ICON_W + 2 + 4;
        group(rx, y, 4);
        Timeline active = editor.timeline();
        int gx = rx + 1;
        icon("sun", gx, y + 1, b -> openEnvironmentMenu(b.getX(), b.getY() + ICON_W), "rewatch.editor.environment", null)
                .selected(active.dayTime != null || active.weather != null);
        icon("lens", gx + ICON_W, y + 1, b -> {
            if (editor.selected() != null || selectedSpeedKey() != null || editor.selectedLensKey() != null
                    || editor.selectedShakeKey() != null || editor.selectedGradeKey() != null) {
                editor.clearSelection();
                lensPanel = true;
            } else {
                lensPanel = !lensPanel;
            }
            rebuild();
        }, "rewatch.editor.lens", null).selected(lensPanel);
        icon("magnet", gx + 2 * ICON_W, y + 1, b -> {
            editor.snapToTicks = !editor.snapToTicks;
            rebuild();
        }, editor.snapToTicks ? "rewatch.editor.snap.on" : "rewatch.editor.snap.off", "Shift").selected(editor.snapToTicks);
        icon(editor.showPath ? "path" : "eye_off", gx + 3 * ICON_W, y + 1, b -> {
            editor.showPath = !editor.showPath;
            rebuild();
        }, "rewatch.editor.path", null).selected(editor.showPath);
        if (!showUndo) {
            return;
        }
        rx -= 2 * ICON_W + 2 + 4;
        group(rx, y, 2);
        StudioButton undo = icon("undo", rx + 1, y + 1, b -> {
            editor.undo();
            rebuild();
        }, "rewatch.editor.undo", "Ctrl+Z");
        undo.active = editor.canUndo();
        StudioButton redo = icon("redo", rx + 1 + ICON_W, y + 1, b -> {
            editor.redo();
            rebuild();
        }, "rewatch.editor.redo", "Ctrl+Y");
        redo.active = editor.canRedo();
    }

    /** Where the time readout starts and ends in the transport row (between the two button groups). */
    private int readoutLeft, readoutRight;

    private void buildTransport() {
        int y = bottomTop() + 2;
        int right = contentRight();
        boolean narrow = right < 420;
        int x = 4;
        int count = narrow ? 3 : 5;
        group(x, y - 1, count);
        int bx = x + 1;
        if (!narrow) {
            icon("skip_back", bx, y, b -> jumpKeyframe(-1), "rewatch.editor.prev_keyframe", "Ctrl+←");
            bx += ICON_W;
        }
        icon("step_back", bx, y, b -> step(-1), "rewatch.editor.step_back", "←");
        bx += ICON_W;
        boolean playing = !session.isPaused();
        icon(playing ? "pause" : "play", bx, y, b -> {
            session.togglePaused();
            rebuild();
        }, "rewatch.editor.play", "Space").selected(playing);
        bx += ICON_W;
        icon("step_forward", bx, y, b -> step(1), "rewatch.editor.step_forward", "→");
        bx += ICON_W;
        if (!narrow) {
            icon("skip_forward", bx, y, b -> jumpKeyframe(1), "rewatch.editor.next_keyframe", "Ctrl+→");
            bx += ICON_W;
        }
        x = bx + 5;
        add(new StudioButton(x, y, 32, ICON_W, Component.literal(formatSpeed(session.speed())), null, StudioButton.Style.NORMAL, b -> {
            session.setSpeed(nextSpeed(session.speed(), !hasShiftDown()));
            rebuild();
        }), "rewatch.editor.speed", "↑ ↓");
        x += 34;
        readoutLeft = x + 4;

        // Right group, most useful first; whatever does not fit is left out (each has a key: V, K, I, O).
        int rx = right;
        int minReadout = font.width("00:00.000") + 8;
        Component previewText = Component.translatable("rewatch.editor.preview");
        int pw = font.width(previewText) + 30;
        if (rx - pw - x >= minReadout) {
            rx -= pw;
            add(new StudioButton(rx, y, pw, ICON_W, previewText, "preview", StudioButton.Style.NORMAL, b -> {
                if (editor.isPreviewing()) {
                    editor.stopPreview();
                } else if (editor.timeline().keyframes().isEmpty()) {
                    flash(Component.translatable("rewatch.preview.no_keyframes"));
                } else {
                    editor.startPreview();
                }
                rebuild();
            }).selected(editor.isPreviewing()), "rewatch.editor.preview.tip", "V");
        }
        Component keyText = Component.translatable("rewatch.editor.add_keyframe.short");
        int kw = font.width(keyText) + 30;
        if (rx - kw - 2 - x >= minReadout) {
            rx -= kw + 2;
            add(new StudioButton(rx, y, kw, ICON_W, keyText, "key", StudioButton.Style.NORMAL, b -> {
                editor.addKeyframeHere();
                rebuild();
            }), "rewatch.editor.add_keyframe.tip", "K");
        }
        if (rx - 2 * ICON_W - 8 - x >= minReadout) {
            rx -= 2 * ICON_W + 2 + 4;
            group(rx, y - 1, 2);
            add(new StudioButton(rx + 1, y, ICON_W, ICON_W, Component.literal("["), null, StudioButton.Style.GROUP, b -> {
                editor.setIn(Math.round(session.timeMs()));
                rebuild();
            }), "rewatch.editor.set_in", "I");
            add(new StudioButton(rx + 1 + ICON_W, y, ICON_W, ICON_W, Component.literal("]"), null, StudioButton.Style.GROUP, b -> {
                editor.setOut(Math.round(session.timeMs()));
                rebuild();
            }), "rewatch.editor.set_out", "O");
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

    private StudioButton small(String key, int x, int y, int w, Button.OnPress action, @Nullable String tooltipKey) {
        return add(new StudioButton(x, y, w, ROW, Component.translatable(key), null, StudioButton.Style.NORMAL, action), tooltipKey, null);
    }

    private StudioButton smallIcon(String key, String icon, int x, int y, int w, Button.OnPress action, @Nullable String tooltipKey) {
        return add(new StudioButton(x, y, w, ROW, Component.translatable(key), icon, StudioButton.Style.NORMAL, action), tooltipKey, null);
    }

    /**
     * A foldable section heading; returns whether the section is open. Folded sections keep the inspector short at
     * large GUI scales.
     */
    private boolean section(String id, String key, int x, int y, int w) {
        if (!foldedLoaded) {
            foldedLoaded = true;
            for (String f : ReWatchConfig.FOLDED_SECTIONS.get().split(",")) {
                if (!f.isBlank()) {
                    FOLDED.add(f.trim());
                }
            }
        }
        boolean open = !FOLDED.contains(id);
        // A line with space around it, then the heading on a shaded band.
        dividers.add(new int[] {x - 2, y + 3, w + 4});
        add(new StudioButton(x - 2, y + 7, w + 4, 14, Component.literal((open ? "▾ " : "▸ ")).append(Component.translatable(key)), null,
                StudioButton.Style.SECTION, b -> {
            if (!FOLDED.remove(id)) {
                FOLDED.add(id);
            }
            ReWatchConfig.FOLDED_SECTIONS.set(String.join(",", new java.util.TreeSet<>(FOLDED)));
            ReWatchConfig.FOLDED_SECTIONS.save();
            rebuild();
        }), null, null);
        return open;
    }

    private void title(Component text, int color) {
        inspectorTitle = text;
        inspectorTitleColor = color;
    }

    /** Where a section's content starts below its top, open; and where the next one goes when it is folded. */
    private static final int SECTION_OPEN = 25, SECTION_CLOSED = 23;
    /** Lines between inspector sections: x, y, w. */
    private final List<int[]> dividers = new ArrayList<>();

    /** Height of the inspector's title bar. */
    private static final int BAR_H = 18;
    /** Where the title text must stop (the time field and icons on the bar start there). */
    private int inspectorTitleRight = Integer.MAX_VALUE;

    /** The first row under the inspector's title bar (moved up by the scroll); marks where the content starts. */
    private int contentTop() {
        if (contentMark < 0) {
            contentMark = children().size();
            fieldsMark = fields.size();
            labelsMark = labels.size();
            faintMark = faintLabels.size();
            dividersMark = dividers.size();
        }
        return contentBase() - inspectorScroll;
    }

    /**
     * The inspector's title bar for a key: its kind on the left; its time (editable) and a delete button on the right.
     */
    private void titleBar(Component name, int color, DoubleSupplier time, DoubleConsumer setTime) {
        title(name, color);
        int right = inspectorX() + INSPECTOR_W - 4;
        int by = TOP_H + 4 + (BAR_H - 14) / 2 + 1;
        add(new StudioButton(right - 14, by, 14, 14, Component.empty(), "trash", StudioButton.Style.DANGER, b -> {
            editor.deleteSelected();
            rebuild();
        }), "rewatch.inspector.delete", "Del");
        int tw = 50;
        int tx = right - 14 - 3 - tw;
        fields.add(new NumberField(tx, by, tw, "", 0, time, setTime, 3));
        inspectorTitleRight = tx - 4;
    }

    private CameraPose withFov(Keyframe k, double fov) {
        return rot(k, k.pose.yaw(), k.pose.pitch(), k.pose.roll(), (float) fov);
    }

    /** The keyframe's lens field, which also zooms with the mouse wheel. */
    @Nullable
    private NumberField lensField;

    private CameraPose rot(Keyframe k, float yaw, float pitch, float roll, float fov) {
        return new CameraPose(k.pose.x(), k.pose.y(), k.pose.z(), yaw, pitch, roll, fov);
    }

    /** Compact on purpose: it has to fit beside the world at GUI scale 3 on a 1080p screen. */
    private void buildKeyframeInspector(Keyframe k) {
        titleBar(Component.translatable("rewatch.inspector.title.camera"), Theme.KEYFRAME, () -> k.timeMs / 1000.0, v -> {
            long t = Math.max(0, Math.min(session.durationMs(), Math.round(v * 1000)));
            if (t != k.timeMs) {
                editor.beginEdit("Retime keyframe");
                editor.timeline().retime(k, t);
                editor.changed();
            }
        });
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        int half = (w - 2) / 2;
        smallIcon("rewatch.inspector.use_view", "camera", x, y, half, b -> {
            editor.beginEdit("Update keyframe");
            k.pose = editor.storedPose(k.attach, session.camera().currentPose(), k.timeMs);
            editor.changed();
        }, "rewatch.inspector.use_view.tip");
        smallIcon("rewatch.inspector.go_to", "target", x + half + 2, y, half, b -> goTo(k), "rewatch.inspector.go_to.tip");
        y += ROW + 4;
        int third = (w - 4) / 3;
        if (section("position", "rewatch.inspector.section.position", x, y, w)) {
            y += SECTION_OPEN;
            for (int i = 0; i < 3; i++) {
                faintLabels.add(new Label(x + i * (third + 2) + 1, y, Component.literal("XYZ".substring(i, i + 1))));
            }
            y += 10;
            fields.add(new NumberField(x, y, third, "", 0, () -> k.pose.x(), v -> setPose(k, k.pose.withPosition(v, k.pose.y(), k.pose.z())), 2));
            fields.add(new NumberField(x + third + 2, y, third, "", 0, () -> k.pose.y(), v -> setPose(k, k.pose.withPosition(k.pose.x(), v, k.pose.z())), 2));
            fields.add(new NumberField(x + 2 * (third + 2), y, third, "", 0, () -> k.pose.z(), v -> setPose(k, k.pose.withPosition(k.pose.x(), k.pose.y(), v)), 2));
            y += 17;
            // Turning: yaw, pitch and roll on one row, named above their fields.
            String[] names = {"rewatch.inspector.yaw", "rewatch.inspector.pitch", "rewatch.inspector.roll"};
            for (int i = 0; i < 3; i++) {
                faintLabels.add(new Label(x + i * (third + 2) + 1, y, Component.translatable(names[i])));
            }
            y += 10;
            fields.add(new NumberField(x, y, third, "", 0, () -> k.pose.yaw(), v -> setPose(k, rot(k, (float) v, k.pose.pitch(), k.pose.roll(), k.pose.fov())), 1));
            fields.add(new NumberField(x + third + 2, y, third, "", 0, () -> k.pose.pitch(), v -> setPose(k, rot(k, k.pose.yaw(), (float) Math.max(-90, Math.min(90, v)), k.pose.roll(), k.pose.fov())), 1));
            fields.add(new NumberField(x + 2 * (third + 2), y, third, "", 0, () -> k.pose.roll(), v -> setPose(k, rot(k, k.pose.yaw(), k.pose.pitch(), (float) v, k.pose.fov())), 1));
            y += 18;
        } else {
            y += SECTION_CLOSED;
        }

        if (section("lens", "rewatch.inspector.section.lens", x, y, w)) {
            y += SECTION_OPEN;
            // Zoom as a lens in mm (full frame), with the same value as a field of view beside it.
            lensField = new NumberField(x, y, half, "rewatch.inspector.lens_mm", 18, () -> FocalLength.fromFov(k.pose.fov()),
                    v -> setPose(k, withFov(k, FocalLength.toFov(v))), 1);
            fields.add(lensField);
            fields.add(new NumberField(x + half + 2, y, half, "rewatch.inspector.fov", 22, () -> k.pose.fov(),
                    v -> setPose(k, withFov(k, FocalLength.clampFov(v))), 1).dim());
            y += 15;
            int presets = FocalLength.PRESETS.length;
            double mm = FocalLength.fromFov(k.pose.fov());
            for (int i = 0; i < presets; i++) {
                int lens = FocalLength.PRESETS[i];
                int bx = x + (w + 2) * i / presets, bw = x + (w + 2) * (i + 1) / presets - 2 - bx;
                add(new StudioButton(bx, y, bw, 13, Component.literal(String.valueOf(lens)), null, StudioButton.Style.NORMAL, b -> {
                    setPose(k, withFov(k, FocalLength.toFov(lens)));
                    rebuild();
                }).selected(Math.abs(mm - lens) < 0.5), "rewatch.inspector.lens_preset.tip", null);
            }
            y += 17;
        } else {
            y += SECTION_CLOSED;
        }

        if (section("motion", "rewatch.inspector.section.motion", x, y, w)) {
            y += SECTION_OPEN;
            // Hold: no movement from here until the next keyframe (where the camera cuts to it).
            boolean held = k.easing == Easing.HOLD;
            Toggle hold = new Toggle(x, y, Component.translatable("rewatch.inspector.hold"), held, on -> toggleHold(k));
            hold.setTooltip(tip("rewatch.inspector.hold.tip", "Ctrl+H"));
            addRenderableWidget(hold);
            y += 16;
            if (!held) {
                // Motion into the next keyframe: easing (with its curve), path shape and even speed.
                add(new StudioButton(x, y, w, ROW, Component.literal(k.easing.label()), null, StudioButton.Style.NORMAL,
                        b -> easingMenu = new EasingMenu(b.getX(), b.getY() + ROW, k.easing, e -> {
                            editor.beginEdit("Change easing");
                            k.easing = e;
                            editor.changed();
                            rebuild();
                        })).dropdown(), "rewatch.inspector.easing.tip", null);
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
                }, "rewatch.inspector.constant.tip").selected(k.constantSpeed);
                y += Math.max(CURVE_H, ROW * 2 + 2) + 4;
            } else {
                faintLabels.add(new Label(x, y, Component.translatable("rewatch.inspector.hold.note")));
                y += 12;
            }
            // Dolly zoom into this keyframe.
            boolean first = editor.timeline().keyframes().indexOf(k) <= 0;
            Toggle keep = new Toggle(x, y - 2, Component.translatable("rewatch.inspector.keep_subject"), k.keepSubject, on -> {
                editor.beginEdit("Keep subject size");
                k.keepSubject = on;
                if (on) {
                    double fov = editor.evaluator().matchedFov(k, session.locator(1F));
                    k.pose = withFov(k, fov);
                    flash(Component.translatable("rewatch.inspector.keep_subject.done",
                            String.format(Locale.ROOT, "%.0f", FocalLength.fromFov(fov))));
                }
                editor.changed();
                rebuild();
            });
            keep.active = !first || k.keepSubject;
            keep.setTooltip(tip(first ? "rewatch.inspector.keep_subject.first" : "rewatch.inspector.keep_subject.tip", null));
            addRenderableWidget(keep);
            y += 16;
        } else {
            y += SECTION_CLOSED;
        }

        if (section("aim", "rewatch.inspector.section.aim", x, y, w)) {
            y += SECTION_OPEN;
            // How the camera points: free, at a target, around one (makes orbit keys), or riding an entity.
            Attach at = k.attach;
            int[] box = {x, y, w, ROW};
            groups.add(box);
            int q = (w - 2) / 4;
            String[] modes = {"rewatch.inspector.aim.free", "rewatch.inspector.aim.look", "rewatch.inspector.orbit", "rewatch.inspector.aim.attach"};
            String[] tips = {"rewatch.inspector.aim.free.tip", "rewatch.inspector.look_at.tip", "rewatch.inspector.orbit.tip", "rewatch.inspector.attach.tip"};
            boolean[] on = {k.lookAt == null && at == null, k.lookAt != null, false, at != null};
            for (int i = 0; i < 4; i++) {
                int mode = i;
                int bx = x + 1 + i * q, bw = i == 3 ? x + w - 1 - bx : q;
                add(new StudioButton(bx, y + 1, bw, ROW - 2, Component.translatable(modes[i]), null, StudioButton.Style.GROUP, b -> {
                    switch (mode) {
                        case 0 -> {
                            if (k.lookAt != null || k.attach != null) {
                                editor.beginEdit("Free aim");
                                k.lookAt = null;
                                if (k.attach != null) {
                                    editor.remount(k, null);
                                }
                                editor.changed();
                            }
                        }
                        case 1 -> {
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
                        }
                        case 2 -> makeOrbit(k);
                        default -> openPicker(k, b.getY());
                    }
                    rebuild();
                }).selected(on[i]), tips[i], null);
            }
            y += ROW + 3;
            if (at != null) {
                // What it rides: change it from the list, or let go.
                add(new StudioButton(x, y, w - ROW - 2, ROW, Component.literal(attachName(at)), "attach", StudioButton.Style.NORMAL,
                        b -> openPicker(k, b.getY())).dropdown().selected(true), "rewatch.inspector.attach.tip", null);
                add(new StudioButton(x + w - ROW, y, ROW, ROW, Component.empty(), "close", StudioButton.Style.NORMAL, b -> {
                    editor.beginEdit("Detach");
                    editor.remount(k, null);
                    editor.changed();
                    rebuild();
                }), "rewatch.inspector.detach.tip", null);
                y += ROW + 3;
                Toggle turn = new Toggle(x, y, Component.translatable("rewatch.inspector.attach.turn"), at.turn(), v -> {
                    editor.beginEdit("Attach turning");
                    editor.remount(k, k.attach.withTurn(v));
                    editor.changed();
                });
                turn.setTooltip(tip("rewatch.inspector.attach.turn.tip", null));
                addRenderableWidget(turn);
                y += 16;
                Component smooth = Component.translatable("rewatch.inspector.attach.smooth");
                labels.add(new Label(x, y + 3, smooth));
                int lw = font.width(smooth) + 6;
                List<Component> levels = new ArrayList<>();
                for (int i = 0; i < Attach.SMOOTHING.length; i++) {
                    levels.add(Component.translatable("rewatch.inspector.attach.smooth." + i));
                }
                Segmented seg = new Segmented(x + lw, y, w - lw, 14, levels, smoothingIndex(at.smoothing()), i -> {
                    editor.beginEdit("Attach smoothing");
                    editor.remount(k, k.attach.withSmoothing(Attach.SMOOTHING[i]));
                    editor.changed();
                });
                seg.setTooltip(tip("rewatch.inspector.attach.smooth.tip", null));
                addRenderableWidget(seg);
            }
        }
    }

    private static int smoothingIndex(double smoothing) {
        int best = 0;
        for (int i = 1; i < Attach.SMOOTHING.length; i++) {
            if (Math.abs(Attach.SMOOTHING[i] - smoothing) < Math.abs(Attach.SMOOTHING[best] - smoothing)) {
                best = i;
            }
        }
        return best;
    }

    /** An attached entity's name: as it is now when it is in the world, else as it was when attached. */
    private String attachName(Attach a) {
        Entity e = minecraft.level == null ? null : minecraft.level.getEntities().get(a.entity());
        if (e != null) {
            return e.getName().getString();
        }
        Ships.Ship ship = minecraft.level == null ? null : Ships.byId(minecraft.level, a.entity(), 1F);
        if (ship != null) {
            return EntityPicker.shipName(ship);
        }
        return a.name().isEmpty() ? Component.translatable("rewatch.attach.entity").getString() : a.name();
    }

    /** Opens the entity list for a keyframe, first going to its time so the list shows what is there then. */
    private void openPicker(Keyframe k, int buttonY) {
        // The list is of what is there at the keyframe's moment: hold the replay there.
        session.setPaused(true);
        if (Math.abs(session.timeMs() - k.timeMs) > 25) {
            goTo(k);
        }
        picker = new EntityPicker(k.id, inspectorX() - EntityPicker.W - 4, buttonY, height, e -> attachTo(k.id, e),
                ship -> attachToShip(k.id, ship));
        picker.refresh(aimedEntity(), session.isSeeking());
    }

    /** The picker's id when it chooses an entity to animate rather than one for a keyframe to follow. */
    static final int ANIMATE_PICK = Integer.MIN_VALUE;

    /** What a picker that is not for a keyframe does with the chosen entity. */
    @Nullable
    private java.util.function.Consumer<Entity> pickerAction;
    static final int SKIN_PICK = Integer.MIN_VALUE + 1;
    static final int VOICE_PICK = Integer.MIN_VALUE + 2;

    /** Opens the entity list to choose an entity to animate. */
    void openAnimatePicker(int y) {
        openActionPicker(ANIMATE_PICK, y, this::animate);
    }

    private void openActionPicker(int id, int y, java.util.function.Consumer<Entity> action) {
        session.setPaused(true);
        pickerAction = e -> {
            closePicker();
            action.accept(e);
        };
        picker = new EntityPicker(id, inspectorX() - EntityPicker.W - 4, Math.max(TOP_H + 4, Math.min(y, height - 200)),
                height, pickerAction, null);
        picker.refresh(aimedEntity(), session.isSeeking());
    }

    private void animate(Entity e) {
        closePicker();
        String name = e.getName().getString();
        editor.animate(e.getUUID(), name);
        flash(Component.translatable("rewatch.actor.animating", name));
        rebuild();
    }

    private void closePicker() {
        picker = null;
        editor.highlight = null;
    }

    /** Attaches the selected keyframe to an entity, keeping where its camera is now. */
    private void attachTo(int keyframeId, Entity e) {
        // Vehicles and projectiles carry the camera like a mount; players and mobs are followed.
        boolean turn = e instanceof net.minecraft.world.entity.vehicle.VehicleEntity
                || e instanceof net.minecraft.world.entity.projectile.Projectile;
        attachTo(keyframeId, new Attach(e.getUUID(), e.getName().getString(), turn, Attach.DEFAULT_SMOOTHING, null), RideScout.rides(e));
    }

    /** Mounts it on a flying ship: rigidly, or the wing it sits on would move under it in every turn. */
    private void attachToShip(int keyframeId, Ships.Ship ship) {
        attachTo(keyframeId, new Attach(ship.id(), EntityPicker.shipName(ship), true, 0, null), false);
    }

    /** @param ride play on to find where its flight ends, for an end keyframe there */
    private void attachTo(int keyframeId, Attach next, boolean ride) {
        Keyframe k = editor.selected();
        if (k == null || k.id != keyframeId) {
            closePicker();
            return;
        }
        if (session.isSeeking() || Math.abs(session.timeMs() - k.timeMs) > 60) {
            flash(Component.translatable("rewatch.attach.waiting"));
            return;
        }
        double[] anchor = session.anchor(next.entity(), k.timeMs, next.smoothing());
        if (anchor == null) {
            flash(Component.translatable("rewatch.inspector.no_entity"));
            return;
        }
        editor.beginEdit("Attach");
        editor.remount(k, next.withFallback(anchor));
        editor.changed();
        closePicker();
        flash(Component.translatable("rewatch.attach.done", next.name()));
        rebuild();
        if (ride) {
            // Arrows and other shots: ride it until it lands, with an end keyframe found by playing the flight.
            editor.stopPreview();
            scout = new RideScout(k.id, next.entity(), next.smoothing(), k.timeMs, session);
        }
    }

    /** Easings keyframes had before Hold was turned on, to give back when it is turned off. */
    private final java.util.Map<Integer, Easing> easingBeforeHold = new java.util.HashMap<>();

    /** Turns "hold until the next keyframe" on or off for a keyframe. */
    private void toggleHold(Keyframe k) {
        boolean on = k.easing != Easing.HOLD;
        editor.beginEdit(on ? "Hold until next" : "Move to next");
        if (on) {
            easingBeforeHold.put(k.id, k.easing);
            k.easing = Easing.HOLD;
        } else {
            k.easing = easingBeforeHold.getOrDefault(k.id, Easing.SMOOTH);
        }
        editor.changed();
        flash(Component.translatable(on ? "rewatch.hold.on" : "rewatch.hold.off"));
        rebuild();
    }

    private void tickScout() {
        RideScout s = scout;
        Keyframe k = editor.timeline().keyframe(s.keyframeId);
        if (k == null || k.attach == null || !k.attach.entity().equals(s.entity)) {
            scout = null;
            s.restore(session);
            return;
        }
        flash(Component.translatable("rewatch.ride.scouting"));
        RideScout.Result r = s.tick(session);
        if (r == null) {
            return;
        }
        scout = null;
        s.restore(session);
        long end = Math.round(r.endMs() / ReplaySession.TICK_MS) * (long) ReplaySession.TICK_MS;
        if (end <= k.timeMs + (long) ReplaySession.TICK_MS) {
            flash(Component.translatable("rewatch.ride.landed"));
            return;
        }
        for (Keyframe o : editor.timeline().keyframes()) {
            if (o != k && o.timeMs > k.timeMs && o.timeMs <= end) {
                flash(Component.translatable("rewatch.ride.kept"));
                return;
            }
        }
        editor.beginEdit("Ride to landing");
        Keyframe last = editor.timeline().addKeyframe(end, k.pose);
        last.attach = r.anchor() != null ? k.attach.withFallback(r.anchor()) : k.attach;
        // Same place on the shot at both ends, joined straight: the camera stays put on it all the way.
        if (k.easing == Easing.HOLD) {
            k.easing = Easing.LINEAR;
        }
        k.shape = Keyframe.PathShape.LINEAR;
        editor.changed();
        rebuild();
        flash(Component.translatable("rewatch.ride.done", ReplaySession.formatTime(end)));
    }

    private void buildSpeedInspector(SpeedKey s) {
        titleBar(Component.translatable("rewatch.inspector.title.speed"), Theme.SPEED, () -> s.timeMs() / 1000.0, v -> {
            SpeedKey cur = selectedSpeedKey();
            if (cur != null) {
                editor.beginEdit("Retime speed key");
                editor.timeline().replaceSpeedKey(cur.withTime(Math.max(0, Math.round(v * 1000))));
                editor.changed();
            }
        });
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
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
        add(new StudioButton(x, y, w, ROW, Component.literal(s.easing().label()), null, StudioButton.Style.NORMAL,
                b -> easingMenu = new EasingMenu(b.getX(), b.getY() + ROW, s.easing(), e -> {
                    SpeedKey cur = selectedSpeedKey();
                    if (cur != null) {
                        editor.beginEdit("Change speed easing");
                        editor.timeline().replaceSpeedKey(cur.withEasing(e));
                        editor.changed();
                    }
                    rebuild();
                })).dropdown(), "rewatch.inspector.easing.tip", null);
        y += ROW + 4;
    }

    /** The title bar of a lens, shake or grade key: its kind, its time and delete. */
    private void trackTitleBar(String nameKey, int color, TrackKey<?> k, com.wendify.rewatch.timeline.Track<?> track, String what) {
        titleBar(Component.translatable(nameKey), color, () -> k.timeMs / 1000.0, v -> {
            long t = Math.max(0, Math.min(session.durationMs(), Math.round(v * 1000)));
            if (t != k.timeMs) {
                editor.beginEdit("Retime " + what);
                retime(track, k, t);
                editor.changed();
            }
        });
    }

    /** The easing row shared by lens, shake and grade keys. Returns the y below it. */
    private int trackKeyRows(TrackKey<?> k, com.wendify.rewatch.timeline.Track<?> track, int x, int y, int w, String what) {
        add(new StudioButton(x, y, w, ROW, Component.literal(k.easing.label()), null, StudioButton.Style.NORMAL,
                b -> easingMenu = new EasingMenu(b.getX(), b.getY() + ROW, k.easing, e -> {
                    editor.beginEdit("Change easing");
                    k.easing = e;
                    editor.changed();
                    rebuild();
                })).dropdown(), "rewatch.inspector.track_easing.tip", null);
        return y + ROW + 4;
    }

    @SuppressWarnings("unchecked")
    private static <T> void retime(com.wendify.rewatch.timeline.Track<T> track, TrackKey<?> k, long t) {
        track.retime((TrackKey<T>) k, t);
    }

    private void buildLensKeyInspector(TrackKey<Focus> k) {
        trackTitleBar("rewatch.inspector.title.lens", Theme.LENS, k, editor.timeline().lens(), "lens key");
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        int half = (w - 2) / 2;
        y = trackKeyRows(k, editor.timeline().lens(), x, y, w, "lens key");
        y = buildFocusRows(x, y, w, () -> k.value, f -> {
            editor.beginEdit("Edit focus");
            k.value = f;
            editor.changed();
        }, k.id);
        smallIcon("rewatch.inspector.lens_from_view", "camera", x, y, half, b -> {
            editor.beginEdit("Edit focus");
            k.value = session.camera().focus();
            editor.changed();
            rebuild();
        }, "rewatch.inspector.lens_from_view.tip");
        smallIcon("rewatch.inspector.go_to", "target", x + half + 2, y, half, b -> {
            editor.stopPreview();
            session.seek(k.timeMs);
            session.camera().setFocus(k.value);
        }, "rewatch.inspector.lens_go_to.tip");
        y += ROW + 2;
        small(DepthOfField.livePreview() ? "rewatch.inspector.dof_preview.on" : "rewatch.inspector.dof_preview.off", x, y, w, b -> {
            DepthOfField.setLivePreview(!DepthOfField.livePreview());
            rebuild();
        }, "rewatch.inspector.dof_preview.tip").selected(DepthOfField.livePreview());
        y += ROW + 4;
    }

    private void buildShakeKeyInspector(TrackKey<Shake> k) {
        trackTitleBar("rewatch.inspector.title.shake", Theme.SHAKE, k, editor.timeline().shake(), "shake key");
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        y = trackKeyRows(k, editor.timeline().shake(), x, y, w, "shake key");
        y = buildShakeRows(x, y, w, k);
        y += 2;
    }

    // ------------------------------------------------------------------ actors

    @Nullable
    private static Entity actorEntity(com.wendify.rewatch.timeline.Actor a) {
        return mc().level == null ? null : mc().level.getEntities().get(a.entity);
    }

    @SuppressWarnings("unchecked")
    private void buildActorInspector(com.wendify.rewatch.timeline.Actor a, @Nullable TrackKey<?> key) {
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int half = (w - 2) / 2;
        if (key != null && a.pose().key(key.id) != null) {
            buildPoseKeyInspector(a, (TrackKey<Pose>) key);
            return;
        }
        if (key != null && a.hidden().key(key.id) != null) {
            TrackKey<Boolean> k = (TrackKey<Boolean>) key;
            trackTitleBar("rewatch.inspector.title.hide", Theme.TEXT_DIM, k, a.hidden(), "hide key");
            int y = contentTop();
            boolean hide = Boolean.TRUE.equals(k.value);
            small("rewatch.actor.hide_from_here", x, y, half, b -> setHide(k, true), "rewatch.actor.hide.tip").selected(hide);
            small("rewatch.actor.show_from_here", x + half + 2, y, half, b -> setHide(k, false), "rewatch.actor.hide.tip").selected(!hide);
            return;
        }
        if (key != null && a.move().key(key.id) != null) {
            buildMoveKeyInspector(a, (TrackKey<com.wendify.rewatch.timeline.Xform>) key);
            return;
        }
        if (key != null && a.look().key(key.id) != null) {
            buildLookKeyInspector(a, (TrackKey<com.wendify.rewatch.timeline.Look>) key);
            return;
        }
        if (key != null && a.mouth().key(key.id) != null) {
            buildMouthKeyInspector(a, (TrackKey<com.wendify.rewatch.timeline.MouthShape>) key);
            return;
        }
        // The actor itself.
        titleBarNoTime(Component.literal(a.name), Theme.ACTOR);
        int y = contentTop();
        if (a.kind == com.wendify.rewatch.timeline.Actor.Kind.PUPPET) {
            buildPuppetRows(a, x, y, w);
            return;
        }
        Entity e = actorEntity(a);
        builtWithoutEntity |= e == null;
        faintLabels.add(new Label(x, y, e == null ? Component.translatable("rewatch.actor.not_here")
                : Component.translatable("rewatch.actor.kind." + a.kind.id())));
        y += 12;
        smallIcon("rewatch.actor.look_at", "target", x, y, w, b -> lookAt(a), "rewatch.actor.look_at.tip");
        y += ROW + 2;
        if (e != null) {
            smallIcon("rewatch.actor.replace", "copy", x, y, w, b -> replaceWithPuppet(a), "rewatch.actor.replace.tip");
            y += ROW + 2;
        }
        if (a.kind == com.wendify.rewatch.timeline.Actor.Kind.RECORDED) {
            boolean hiddenNow = a.hiddenAt(session.timeMs());
            smallIcon(hiddenNow ? "rewatch.actor.show_here" : "rewatch.actor.hide_here", hiddenNow ? "eye" : "eye_off", x, y, w, b -> {
                editor.addHideKeyHere(a);
                rebuild();
            }, "rewatch.actor.hide.tip");
            y += ROW + 2;
        }
        small("rewatch.clip.menu", x, y, w, b -> openClipMenu(a, b.getX(), b.getY() + ROW, null, Math.round(session.timeMs())),
                "rewatch.clip.menu.tip");
        y += ROW + 4;
        y = buildEasyPose(a, x, y, w);
        y = buildMouthActorRows(a, x, y, w);
        small(a.visible ? "rewatch.actor.edits_on" : "rewatch.actor.edits_off", x, y, w, b -> {
            editor.beginEdit(a.visible ? "Hide edits" : "Show edits");
            a.visible = !a.visible;
            editor.changed();
            rebuild();
        }, "rewatch.actor.edits.tip").selected(a.visible);
        y += ROW + 2;
        small(com.wendify.rewatch.actor.ActorDirector.showEdits ? "rewatch.actor.all_on" : "rewatch.actor.all_off", x, y, w, b -> {
            com.wendify.rewatch.actor.ActorDirector.showEdits = !com.wendify.rewatch.actor.ActorDirector.showEdits;
            rebuild();
        }, "rewatch.actor.all.tip").selected(com.wendify.rewatch.actor.ActorDirector.showEdits);
        y += ROW + 6;
        add(new StudioButton(x, y, w, ROW, Component.translatable("rewatch.actor.remove"), "trash", StudioButton.Style.DANGER, b -> {
            editor.beginEdit("Remove actor");
            editor.timeline().removeActor(a.id);
            editor.clearSelection();
            editor.changed();
            rebuild();
        }), "rewatch.actor.remove.tip", null);
    }

    /** Puts the free camera a few blocks in front of the entity, facing it. */
    private void lookAt(com.wendify.rewatch.timeline.Actor a) {
        Entity e = actorEntity(a);
        if (e == null) {
            flash(Component.translatable("rewatch.actor.not_here"));
            return;
        }
        editor.stopPreview();
        float yaw = e instanceof net.minecraft.world.entity.LivingEntity l ? l.yBodyRot : e.getYRot();
        double dist = 1.6 + Math.max(e.getBbHeight() * 1.1, e.getBbWidth() * 0.8);
        double rad = Math.toRadians(yaw);
        // In front of it (the way it faces), a little above, looking back at its middle.
        double cx = e.getX() - Math.sin(rad) * dist, cz = e.getZ() + Math.cos(rad) * dist;
        double cy = e.getY() + e.getBbHeight() * 0.5 + dist * 0.35;
        double dx = e.getX() - cx, dy = e.getY() + e.getBbHeight() * 0.5 - cy, dz = e.getZ() - cz;
        float camYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float camPitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        CameraPose now = session.camera().currentPose();
        // Aim a little low so the entity sits in the middle of the picture left above the timeline.
        double half = height / 2.0, shift = (half - (TOP_H + bottomTop()) / 2.0) / half;
        camPitch += (float) Math.toDegrees(Math.atan(shift * Math.tan(Math.toRadians(now.fov() / 2.0))));
        session.camera().force(new CameraPose(cx, cy, cz, camYaw, camPitch, 0, now.fov()));
        session.camera().release();
    }

    // ------------------------------------------------------------------ puppets

    private static final String[] PUPPET_TYPES = {"minecraft:player", "minecraft:zombie", "minecraft:skeleton",
            "minecraft:creeper", "minecraft:villager", "minecraft:pillager", "minecraft:piglin", "minecraft:enderman",
            "minecraft:iron_golem", "minecraft:wolf", "minecraft:pig", "minecraft:cow", "minecraft:horse",
            "minecraft:warden", "minecraft:wither", "minecraft:ender_dragon"};

    private void openPuppetMenu(int x, int y) {
        ContextMenu menu = new ContextMenu(x, y);
        for (String type : PUPPET_TYPES) {
            menu.addLiteral(typeName(type), false, () -> newPuppet(type));
        }
        menu.addLiteral(Component.translatable("rewatch.puppet.other_type"), false, () -> minecraft.setScreen(new TextPromptScreen(this,
                Component.translatable("rewatch.puppet.other_type"), "minecraft:", id -> {
            net.minecraft.resources.ResourceLocation rl = net.minecraft.resources.ResourceLocation.tryParse(id.trim());
            if (rl != null && net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.containsKey(rl)) {
                newPuppet(rl.toString());
            } else {
                flash(Component.translatable("rewatch.puppet.unknown_type", id));
            }
        })));
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    private static Component typeName(String type) {
        net.minecraft.resources.ResourceLocation rl = net.minecraft.resources.ResourceLocation.tryParse(type);
        if (rl == null) {
            return Component.literal(type);
        }
        return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(rl)
                .map(t -> (Component) t.getDescription()).orElse(Component.literal(type));
    }

    /** Where the camera looks, on the ground (or 4 blocks ahead), facing back at the camera. */
    private com.wendify.rewatch.timeline.Xform lookPlace() {
        CameraPose cam = session.camera().currentPose();
        double yaw = Math.toRadians(cam.yaw()), pitch = Math.toRadians(cam.pitch());
        net.minecraft.world.phys.Vec3 from = new net.minecraft.world.phys.Vec3(cam.x(), cam.y(), cam.z());
        net.minecraft.world.phys.Vec3 dir = new net.minecraft.world.phys.Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch),
                Math.cos(yaw) * Math.cos(pitch));
        net.minecraft.world.phys.Vec3 at = from.add(dir.scale(4));
        if (mc().level != null) {
            net.minecraft.world.phys.BlockHitResult hit = mc().level.clip(new net.minecraft.world.level.ClipContext(from,
                    from.add(dir.scale(48)), net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, net.minecraft.world.phys.shapes.CollisionContext.empty()));
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
                at = hit.getLocation();
            }
        }
        float face = (float) net.minecraft.util.Mth.wrapDegrees(cam.yaw() + 180);
        return new com.wendify.rewatch.timeline.Xform(at.x, at.y, at.z, face, face, 0);
    }

    private void newPuppet(String type) {
        if (mc().level == null) {
            return;
        }
        com.wendify.rewatch.timeline.PuppetSpec spec = new com.wendify.rewatch.timeline.PuppetSpec(type,
                mc().level.dimension().location().toString(), null, null, java.util.Map.of(), false, false, true);
        String name = typeName(type).getString();
        editor.beginEdit("New puppet");
        com.wendify.rewatch.timeline.Actor a = editor.timeline().addPuppet(spec, name);
        a.move().set(Math.round(session.timeMs()), lookPlace());
        editor.selectActor(a.id, -1);
        editor.changed();
        flash(Component.translatable("rewatch.puppet.created", name));
        rebuild();
    }

    /** A puppet that looks like the entity and stands where it is, with the entity hidden from here. */
    private void replaceWithPuppet(com.wendify.rewatch.timeline.Actor a) {
        Entity e = actorEntity(a);
        if (e == null || mc().level == null) {
            return;
        }
        String type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
        com.wendify.rewatch.timeline.PuppetSpec.Skin skin = e instanceof net.minecraft.client.player.AbstractClientPlayer p
                ? com.wendify.rewatch.actor.SkinSources.fromPlayer(p) : null;
        String look = e instanceof net.minecraft.world.entity.player.Player ? null : com.wendify.rewatch.actor.PuppetLook.capture(e);
        java.util.Map<String, String> gear = new java.util.LinkedHashMap<>();
        if (e instanceof net.minecraft.world.entity.LivingEntity l) {
            for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
                net.minecraft.world.item.ItemStack st = l.getItemBySlot(slot);
                if (!st.isEmpty() && slot.getType() != net.minecraft.world.entity.EquipmentSlot.Type.ANIMAL_ARMOR) {
                    gear.put(slot.getName(), net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString());
                }
            }
        }
        boolean baby = e instanceof net.minecraft.world.entity.LivingEntity l && l.isBaby();
        com.wendify.rewatch.timeline.PuppetSpec spec = new com.wendify.rewatch.timeline.PuppetSpec(type,
                mc().level.dimension().location().toString(), skin, look, gear, e instanceof net.minecraft.world.entity.player.Player,
                baby, true);
        long t = Math.round(session.timeMs());
        float pt = mc().getTimer().getGameTimeDeltaPartialTick(false);
        float body = e instanceof net.minecraft.world.entity.LivingEntity l ? net.minecraft.util.Mth.rotLerp(pt, l.yBodyRotO, l.yBodyRot) : e.getYRot();
        float head = e.getYHeadRot();
        editor.beginEdit("Replace with puppet");
        com.wendify.rewatch.timeline.Actor p = editor.timeline().addPuppet(spec, a.name);
        double px = net.minecraft.util.Mth.lerp(pt, e.xo, e.getX()), py = net.minecraft.util.Mth.lerp(pt, e.yo, e.getY()),
                pz = net.minecraft.util.Mth.lerp(pt, e.zo, e.getZ());
        // Where it is seen: a pinned pose moves it.
        com.wendify.rewatch.actor.ActorDirector.Resolved seen = com.wendify.rewatch.actor.ActorDirector.get(e);
        if (seen != null && seen.pose() != null && seen.pose().pinned()) {
            double[] at = com.wendify.rewatch.timeline.PoseBlend.pinPlace(seen.pose(), px, py, pz, body);
            head += (float) at[3] - body;
            px = at[0];
            py = at[1];
            pz = at[2];
            body = (float) at[3];
        }
        p.move().set(t, new com.wendify.rewatch.timeline.Xform(px, py, pz, body, head, e.getXRot()));
        TrackKey<Boolean> hide = a.hidden().set(t, true);
        hide.easing = Easing.HOLD;
        editor.selectActor(p.id, -1);
        editor.changed();
        flash(Component.translatable("rewatch.puppet.replaced", a.name));
        rebuild();
    }

    private void editSpec(com.wendify.rewatch.timeline.Actor a, String what,
            java.util.function.UnaryOperator<com.wendify.rewatch.timeline.PuppetSpec> change) {
        com.wendify.rewatch.timeline.PuppetSpec after = change.apply(a.puppet);
        if (!after.equals(a.puppet)) {
            editor.beginEdit(what);
            a.puppet = after;
            editor.changed();
        }
        rebuild();
    }

    private void buildPuppetRows(com.wendify.rewatch.timeline.Actor a, int x, int y, int w) {
        com.wendify.rewatch.timeline.PuppetSpec spec = a.puppet;
        int half = (w - 2) / 2;
        faintLabels.add(new Label(x, y, Component.translatable("rewatch.puppet.kind", typeName(spec.type()))));
        y += 12;
        smallIcon("rewatch.puppet.rename", "edit", x, y, half, b -> minecraft.setScreen(new TextPromptScreen(this,
                Component.translatable("rewatch.puppet.rename"), a.name, name -> {
            if (!name.isBlank() && !name.trim().equals(a.name)) {
                editor.beginEdit("Rename puppet");
                a.name = name.trim();
                editor.changed();
            }
        })), null);
        smallIcon("rewatch.actor.look_at", "target", x + half + 2, y, half, b -> lookAt(a), "rewatch.actor.look_at.tip");
        y += ROW + 2;
        smallIcon("rewatch.puppet.move_here", "path", x, y, w, b -> {
            com.wendify.rewatch.timeline.Xform cur = com.wendify.rewatch.timeline.MoveBlend.at(a.move().keys(), session.timeMs());
            com.wendify.rewatch.timeline.Xform at = lookPlace();
            if (cur != null && Math.hypot(at.x() - cur.x(), at.z() - cur.z()) > 0.3) {
                // Arrive facing the way it walked.
                float travel = (float) Math.toDegrees(Math.atan2(-(at.x() - cur.x()), at.z() - cur.z()));
                at = new com.wendify.rewatch.timeline.Xform(at.x(), at.y(), at.z(), travel, travel, 0);
            }
            editor.addMoveKeyHere(a, at);
            rebuild();
        }, "rewatch.puppet.move_here.tip");
        y += ROW + 2;
        small("rewatch.clip.menu", x, y, w, b -> openClipMenu(a, b.getX(), b.getY() + ROW, null, Math.round(session.timeMs())),
                "rewatch.clip.menu.tip");
        y += ROW + 4;
        y = buildEasyPose(a, x, y, w);
        y = buildMouthActorRows(a, x, y, w);
        if (spec.isPlayer() && section("puppet_skin", "rewatch.puppet.section.skin", x, y, w)) {
            y += SECTION_OPEN;
            com.wendify.rewatch.timeline.PuppetSpec.Skin skin = spec.skin();
            Component now = skin == null ? Component.translatable("rewatch.puppet.skin.default")
                    : skin.file() != null ? Component.translatable("rewatch.puppet.skin.file", skin.file())
                    : Component.translatable("rewatch.puppet.skin.of", skin.name() == null ? "?" : skin.name());
            faintLabels.add(new Label(x, y, now));
            y += 12;
            small("rewatch.puppet.skin.copy", x, y, half, b -> openActionPicker(SKIN_PICK, b.getY(), ent -> {
                if (ent instanceof net.minecraft.client.player.AbstractClientPlayer pl) {
                    editSpec(a, "Copy skin", s -> s.withSkin(com.wendify.rewatch.actor.SkinSources.fromPlayer(pl)));
                } else {
                    flash(Component.translatable("rewatch.puppet.skin.not_player"));
                }
            }), "rewatch.puppet.skin.copy.tip");
            small("rewatch.puppet.skin.lookup", x + half + 2, y, half, b -> minecraft.setScreen(new TextPromptScreen(this,
                    Component.translatable("rewatch.puppet.skin.lookup.title"), skin != null && skin.name() != null ? skin.name() : "", name -> {
                if (name.isBlank()) {
                    return;
                }
                flash(Component.translatable("rewatch.puppet.skin.looking", name.trim()));
                com.wendify.rewatch.actor.SkinSources.lookUp(name.trim()).whenCompleteAsync((found, err) -> {
                    if (err != null) {
                        Throwable cause = err.getCause() != null ? err.getCause() : err;
                        flash(Component.translatable("rewatch.puppet.skin.lookup_failed", String.valueOf(cause.getMessage())));
                    } else {
                        editSpec(a, "Skin by name", s -> s.withSkin(found));
                    }
                }, minecraft);
            })), "rewatch.puppet.skin.lookup.tip");
            y += ROW + 2;
            small("rewatch.puppet.skin.png", x, y, half, b -> pickSkinFile(a), "rewatch.puppet.skin.png.tip");
            boolean slim = skin != null && skin.slim();
            small(slim ? "rewatch.puppet.skin.slim" : "rewatch.puppet.skin.wide", x + half + 2, y, half, b -> {
                com.wendify.rewatch.timeline.PuppetSpec.Skin sk = spec.skin() != null ? spec.skin()
                        : new com.wendify.rewatch.timeline.PuppetSpec.Skin(null, null, null, null, null, false);
                editSpec(a, "Arm width", s -> s.withSkin(new com.wendify.rewatch.timeline.PuppetSpec.Skin(sk.file(), sk.profileId(),
                        sk.textures(), sk.signature(), sk.name(), !sk.slim())));
            }, "rewatch.puppet.skin.arms.tip");
            y += ROW + 4;
        } else if (spec.isPlayer()) {
            y += SECTION_CLOSED;
        }
        if (section("puppet_look", "rewatch.puppet.section.look", x, y, w)) {
            y += SECTION_OPEN;
            Toggle name = new Toggle(x, y, Component.translatable("rewatch.puppet.show_name"), spec.showName(),
                    on -> editSpec(a, "Name tag", s -> s.withShowName(on)));
            addRenderableWidget(name);
            y += 16;
            // How the legs move along the Move lane.
            Component gaitLabel = Component.translatable("rewatch.puppet.gait");
            labels.add(new Label(x, y + 3, gaitLabel));
            int gw = font.width(gaitLabel) + 6;
            com.wendify.rewatch.timeline.PuppetSpec.Gait[] gaits = com.wendify.rewatch.timeline.PuppetSpec.Gait.values();
            List<Component> gaitNames = new ArrayList<>();
            for (com.wendify.rewatch.timeline.PuppetSpec.Gait gt : gaits) {
                gaitNames.add(Component.translatable("rewatch.puppet.gait." + gt.id()));
            }
            Segmented gaitSeg = new Segmented(x + gw, y, w - gw, 14, gaitNames, spec.gait().ordinal(),
                    i -> editSpec(a, "Gait", s -> s.withGait(gaits[i])));
            gaitSeg.setTooltip(tip("rewatch.puppet.gait.tip", null));
            addRenderableWidget(gaitSeg);
            y += 16;
            if (!spec.isPlayer()) {
                Toggle baby = new Toggle(x, y, Component.translatable("rewatch.puppet.baby"), spec.baby(),
                        on -> editSpec(a, "Baby", s -> s.withBaby(on)));
                addRenderableWidget(baby);
                y += 16;
            }
            String hand = spec.gear().getOrDefault("mainhand", "");
            small(hand.isEmpty() ? "rewatch.puppet.hand.empty" : "rewatch.puppet.hand", x, y, w, b -> minecraft.setScreen(new TextPromptScreen(this,
                    Component.translatable("rewatch.puppet.hand.title"), hand.isEmpty() ? "minecraft:" : hand, id -> {
                java.util.Map<String, String> gear = new java.util.LinkedHashMap<>(spec.gear());
                net.minecraft.resources.ResourceLocation rl = net.minecraft.resources.ResourceLocation.tryParse(id.trim());
                if (id.isBlank() || "minecraft:".equals(id.trim())) {
                    gear.remove("mainhand");
                } else if (rl != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl)) {
                    gear.put("mainhand", rl.toString());
                } else {
                    flash(Component.translatable("rewatch.puppet.unknown_item", id));
                    return;
                }
                editSpec(a, "Hand item", s -> s.withGear(gear));
            })), "rewatch.puppet.hand.tip");
            y += ROW + 4;
        } else {
            y += SECTION_CLOSED;
        }
        add(new StudioButton(x, y, w, ROW, Component.translatable("rewatch.puppet.remove"), "trash", StudioButton.Style.DANGER, b -> {
            editor.beginEdit("Remove puppet");
            editor.timeline().removeActor(a.id);
            editor.clearSelection();
            editor.changed();
            rebuild();
        }), null, null);
    }

    private void pickSkinFile(com.wendify.rewatch.timeline.Actor a) {
        String picked;
        try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
            org.lwjgl.PointerBuffer filters = stack.mallocPointer(1);
            filters.put(stack.UTF8("*.png"));
            filters.flip();
            picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_openFileDialog(
                    Component.translatable("rewatch.puppet.skin.png").getString(), null, filters, "PNG", false);
        }
        if (picked == null || picked.isBlank()) {
            return;
        }
        try {
            com.wendify.rewatch.timeline.PuppetSpec.Skin skin = com.wendify.rewatch.actor.SkinSources.importPng(
                    java.nio.file.Path.of(picked), com.wendify.rewatch.actor.SkinSources.assetsDir());
            boolean slim = a.puppet.skin() != null && a.puppet.skin().slim();
            editSpec(a, "Skin file", s -> s.withSkin(new com.wendify.rewatch.timeline.PuppetSpec.Skin(skin.file(), null, null, null,
                    skin.name(), slim || skin.slim())));
        } catch (Exception ex) {
            flash(Component.translatable("rewatch.puppet.skin.png_failed", String.valueOf(ex.getMessage())));
        }
    }

    private static com.wendify.rewatch.timeline.Xform xf(TrackKey<com.wendify.rewatch.timeline.Xform> k) {
        return k.value == null ? new com.wendify.rewatch.timeline.Xform(0, 0, 0, 0, 0, 0) : k.value;
    }

    private void editMove(TrackKey<com.wendify.rewatch.timeline.Xform> k, String what,
            java.util.function.UnaryOperator<com.wendify.rewatch.timeline.Xform> change) {
        com.wendify.rewatch.timeline.Xform after = change.apply(xf(k));
        if (!after.equals(k.value)) {
            editor.beginEdit(what);
            k.value = after;
            editor.changed();
        }
    }

    private void buildMoveKeyInspector(com.wendify.rewatch.timeline.Actor a, TrackKey<com.wendify.rewatch.timeline.Xform> k) {
        trackTitleBar("rewatch.inspector.title.move", Theme.ACTOR, k, a.move(), "move key");
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        int third = (w - 4) / 3, half = (w - 2) / 2;
        y = trackKeyRows(k, a.move(), x, y, w, "move key");
        smallIcon("rewatch.puppet.put_here", "target", x, y, half, b -> {
            com.wendify.rewatch.timeline.Xform at = lookPlace();
            editMove(k, "Move puppet", v -> v.withPlace(at.x(), at.y(), at.z()));
            rebuild();
        }, "rewatch.puppet.put_here.tip");
        smallIcon("rewatch.puppet.face_camera", "camera", x + half + 2, y, half, b -> {
            CameraPose cam = session.camera().currentPose();
            com.wendify.rewatch.timeline.Xform v = xf(k);
            float face = (float) Math.toDegrees(Math.atan2(-(cam.x() - v.x()), cam.z() - v.z()));
            editMove(k, "Turn puppet", o -> new com.wendify.rewatch.timeline.Xform(o.x(), o.y(), o.z(), face, face, o.pitch()));
            rebuild();
        }, "rewatch.puppet.face_camera.tip");
        y += ROW + 4;
        for (int i = 0; i < 3; i++) {
            faintLabels.add(new Label(x + i * (third + 2) + 1, y, Component.literal("XYZ".substring(i, i + 1))));
        }
        y += 10;
        fields.add(new NumberField(x, y, third, "", 0, () -> xf(k).x(), v -> editMove(k, "Move puppet", o -> o.withPlace(v, o.y(), o.z())), 2));
        fields.add(new NumberField(x + third + 2, y, third, "", 0, () -> xf(k).y(), v -> editMove(k, "Move puppet", o -> o.withPlace(o.x(), v, o.z())), 2));
        fields.add(new NumberField(x + 2 * (third + 2), y, third, "", 0, () -> xf(k).z(), v -> editMove(k, "Move puppet", o -> o.withPlace(o.x(), o.y(), v)), 2));
        y += 17;
        String[] names = {"rewatch.puppet.body_yaw", "rewatch.puppet.head_yaw", "rewatch.inspector.pitch"};
        for (int i = 0; i < 3; i++) {
            faintLabels.add(new Label(x + i * (third + 2) + 1, y, Component.translatable(names[i])));
        }
        y += 10;
        fields.add(new NumberField(x, y, third, "", 0, () -> xf(k).yaw(), v -> editMove(k, "Turn puppet",
                o -> new com.wendify.rewatch.timeline.Xform(o.x(), o.y(), o.z(), (float) v, o.headYaw(), o.pitch())), 1));
        fields.add(new NumberField(x + third + 2, y, third, "", 0, () -> xf(k).headYaw(), v -> editMove(k, "Turn head",
                o -> new com.wendify.rewatch.timeline.Xform(o.x(), o.y(), o.z(), o.yaw(), (float) v, o.pitch())), 1));
        fields.add(new NumberField(x + 2 * (third + 2), y, third, "", 0, () -> xf(k).pitch(), v -> editMove(k, "Tilt head",
                o -> new com.wendify.rewatch.timeline.Xform(o.x(), o.y(), o.z(), o.yaw(), o.headYaw(), (float) Math.max(-90, Math.min(90, v)))), 1));
        y += 18;
    }

    // ------------------------------------------------------------------ voice lines

    private void importVoice() {
        String picked;
        try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
            String[] patterns = com.wendify.rewatch.actor.AudioDecoder.PATTERNS;
            org.lwjgl.PointerBuffer filters = stack.mallocPointer(patterns.length);
            for (String pat : patterns) {
                filters.put(stack.UTF8(pat));
            }
            filters.flip();
            picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_openFileDialog(
                    Component.translatable("rewatch.voice.import").getString(), null, filters,
                    Component.translatable("rewatch.voice.import.filter").getString(), false);
        }
        if (picked == null || picked.isBlank()) {
            return;
        }
        java.nio.file.Path src = java.nio.file.Path.of(picked);
        java.nio.file.Path dir = com.wendify.rewatch.actor.VoiceAssets.voicesDir();
        long at = Math.round(session.timeMs());
        com.wendify.rewatch.timeline.Actor sel = editor.selectedActor();
        int speakerId = sel == null ? -1 : sel.id;
        flash(Component.translatable("rewatch.voice.importing", src.getFileName().toString()));
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                return com.wendify.rewatch.actor.VoiceAssets.prepare(src, dir);
            } catch (java.io.IOException ex) {
                throw new java.util.concurrent.CompletionException(ex);
            }
        }, net.minecraft.Util.backgroundExecutor()).whenComplete((prep, err) -> minecraft.execute(() -> {
            if (minecraft.screen != this) {
                return;
            }
            Throwable cause = err instanceof java.util.concurrent.CompletionException ce && ce.getCause() != null ? ce.getCause() : err;
            if (cause instanceof com.wendify.rewatch.actor.AudioDecoder.NeedsFfmpegException nf) {
                minecraft.setScreen(new com.wendify.rewatch.client.ui.ConfirmPromptScreen(
                        Component.translatable("rewatch.voice.needs_ffmpeg.title"),
                        Component.translatable("rewatch.voice.needs_ffmpeg", nf.getMessage()),
                        Component.translatable("rewatch.voice.needs_ffmpeg.get"), false, yes -> {
                    if (yes) {
                        net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(this, "https://ffmpeg.org/download.html");
                    } else {
                        minecraft.setScreen(this);
                    }
                }));
                return;
            }
            if (cause != null) {
                flash(Component.translatable("rewatch.voice.import_failed", String.valueOf(cause.getMessage())));
                return;
            }
            editor.beginEdit("Add voice line");
            com.wendify.rewatch.timeline.VoiceLine v = com.wendify.rewatch.actor.VoiceAssets.add(editor.timeline(), prep, at);
            if (speakerId >= 0 && editor.timeline().actor(speakerId) != null) {
                v.actorId = speakerId;
            }
            editor.selectVoice(v.id);
            editor.changed();
            rebuild();
        }));
    }

    private void buildVoiceInspector(com.wendify.rewatch.timeline.VoiceLine v) {
        titleBar(Component.translatable("rewatch.inspector.title.voice"), Theme.MOUTH, () -> v.startMs / 1000.0, val -> {
            long t = Math.max(0, Math.min(session.durationMs(), Math.round(val * 1000)));
            if (t != v.startMs) {
                editor.beginEdit("Move voice line");
                editor.moveVoice(v, t);
            }
        });
        int x = inspectorX() + 6, w = INSPECTOR_W - 12, half = (w - 2) / 2;
        int y = contentTop();
        faintLabels.add(new Label(x, y, Component.literal(font.plainSubstrByWidth(v.name + "  " + String.format(Locale.ROOT, "%.1f s", v.lengthMs / 1000.0), w))));
        y += 12;
        smallIcon("rewatch.puppet.rename", "edit", x, y, half, b -> minecraft.setScreen(new TextPromptScreen(this,
                Component.translatable("rewatch.puppet.rename"), v.name, name -> {
            if (!name.isBlank()) {
                editor.beginEdit("Rename voice line");
                v.name = name.trim();
                editor.changed();
            }
        })), null);
        smallIcon("rewatch.inspector.go_to", "target", x + half + 2, y, half, b -> session.seek(v.startMs), null);
        y += ROW + 4;
        // Who says it: an actor, or any entity picked from the list / the world (it becomes an actor).
        java.util.List<com.wendify.rewatch.timeline.Actor> actors = editor.timeline().actors();
        com.wendify.rewatch.timeline.Actor speaker = v.speaker(editor.timeline());
        add(new StudioButton(x, y, w, ROW, Component.translatable("rewatch.voice.speaker",
                speaker == null ? Component.translatable("rewatch.voice.nobody") : Component.literal(speaker.name)), null,
                StudioButton.Style.NORMAL, b -> {
            ContextMenu menu = new ContextMenu(b.getX(), b.getY() + ROW);
            menu.addLiteral(Component.translatable("rewatch.voice.nobody"), speaker == null, () -> setSpeaker(v, -1));
            for (com.wendify.rewatch.timeline.Actor a : actors) {
                menu.addLiteral(Component.literal(a.name), speaker == a, () -> setSpeaker(v, a.id));
            }
            menu.separator();
            menu.addLiteral(Component.translatable("rewatch.voice.pick_entity"), false,
                    () -> openActionPicker(VOICE_PICK, b.getY(), ent -> {
                        com.wendify.rewatch.timeline.Actor a = editor.animate(ent.getUUID(), ent.getName().getString());
                        editor.selectVoice(v.id);
                        setSpeaker(v, a.id);
                    }));
            menu.fitTo(width, height);
            contextMenu = menu;
        }).dropdown(), "rewatch.voice.speaker.tip", null);
        y += ROW + 4;
        y = buildLipSyncRows(v, x, y, w);
        fields.add(new NumberField(x, y, half, "rewatch.voice.gain", labelWidth("rewatch.voice.gain"), () -> v.gain, val -> {
            editor.beginEdit("Voice volume");
            v.gain = Math.max(0, Math.min(2, val));
            editor.changed();
        }, 2));
        Toggle pos = new Toggle(x + half + 4, y, Component.translatable("rewatch.voice.positional"), v.positional, on -> {
            editor.beginEdit("Voice position");
            v.positional = on;
            editor.changed();
            rebuild();
        });
        pos.setTooltip(tip("rewatch.voice.positional.tip", null));
        addRenderableWidget(pos);
        y += 18;
    }

    private void setSpeaker(com.wendify.rewatch.timeline.VoiceLine v, int actorId) {
        if (v.actorId != actorId) {
            editor.beginEdit("Voice speaker");
            com.wendify.rewatch.timeline.Actor old = v.speaker(editor.timeline());
            v.actorId = actorId;
            // A synced line takes its mouth keys to the new speaker.
            if (v.lipSynced) {
                if (old != null) {
                    editor.clearLineMouth(v, old);
                }
                if (actorId >= 0) {
                    editor.lipSyncLine(v, false);
                }
            }
            editor.changed();
        }
        rebuild();
    }

    /** The voice panel's Lip sync section: run it, and its settings (a synced line redoes its keys as they change). */
    private int buildLipSyncRows(com.wendify.rewatch.timeline.VoiceLine v, int x, int y, int w) {
        if (!section("lip_sync", "rewatch.voice.section.lip", x, y, w)) {
            return y + SECTION_CLOSED;
        }
        y += SECTION_OPEN;
        small(v.lipSynced ? "rewatch.voice.resync" : "rewatch.voice.lip_sync", x, y, w, b -> {
            if (v.speaker(editor.timeline()) == null) {
                flash(Component.translatable("rewatch.voice.need_speaker"));
                return;
            }
            int n = editor.lipSyncLine(v, true);
            if (n < 0) {
                flash(Component.translatable("rewatch.voice.unreadable"));
            } else {
                editor.changed();
                flash(Component.translatable("rewatch.voice.lip_synced", n, v.speaker(editor.timeline()).name));
            }
            rebuild();
        }, "rewatch.voice.lip_sync.tip");
        y += ROW + 3;
        y = lipSlider(v, x, y, w, "rewatch.voice.lip.sensitivity", 0, 1, 0.05, v.lipSensitivity, 0.5,
                val -> String.format(Locale.ROOT, "%d%%", Math.round(val * 100)), val -> v.lipSensitivity = val);
        y = lipSlider(v, x, y, w, "rewatch.voice.lip.open", 0.02, 0.5, 0.01, v.lipOpen, 0.12,
                val -> String.format(Locale.ROOT, "%d%%", Math.round(val * 100)), val -> v.lipOpen = val);
        y = lipSlider(v, x, y, w, "rewatch.voice.lip.round", 0, 1, 0.05, v.lipRound, 0.5,
                val -> String.format(Locale.ROOT, "%d%%", Math.round(val * 100)), val -> v.lipRound = val);
        y = lipSlider(v, x, y, w, "rewatch.voice.lip.hold", 0, 300, 10, v.lipHoldMs, 50,
                val -> String.format(Locale.ROOT, "%d ms", Math.round(val)), val -> v.lipHoldMs = (int) Math.round(val));
        Toggle filter = new Toggle(x, y, Component.translatable("rewatch.voice.lip.filter"), v.voiceFilter, on -> {
            editor.beginEdit("Voice filter");
            v.voiceFilter = on;
            if (v.lipSynced) {
                editor.lipSyncLine(v, false);
            }
            editor.changed();
            rebuild();
        });
        filter.setTooltip(tip("rewatch.voice.lip.filter.tip", null));
        addRenderableWidget(filter);
        y += 18;
        return y;
    }

    private int lipSlider(com.wendify.rewatch.timeline.VoiceLine v, int x, int y, int w, String key, double min,
                          double max, double step, double value, double def, java.util.function.DoubleFunction<String> fmt,
                          java.util.function.DoubleConsumer set) {
        com.wendify.rewatch.client.ui.StudioSlider sl = new com.wendify.rewatch.client.ui.StudioSlider(x, y, w, ROW,
                Component.translatable(key), min, max, step, value, def, fmt, val -> {
            set.accept(val);
            if (v.lipSynced) {
                editor.lipSyncLine(v, false);
            }
            editor.changed();
        }).onStart(() -> editor.beginEdit("Lip sync settings")).fill(0xFF8A4A5C);
        sl.setTooltip(tip(key + ".tip", null));
        addRenderableWidget(sl);
        return y + ROW + 2;
    }

    // ------------------------------------------------------------------ mouth

    private static final com.wendify.rewatch.timeline.MouthShape[] SHAPES = com.wendify.rewatch.timeline.MouthShape.values();

    private void buildMouthKeyInspector(com.wendify.rewatch.timeline.Actor a, TrackKey<com.wendify.rewatch.timeline.MouthShape> k) {
        trackTitleBar("rewatch.inspector.title.mouth", Theme.MOUTH, k, a.mouth(), "mouth key");
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        int half = (w - 2) / 2;
        for (int i = 0; i < SHAPES.length; i++) {
            com.wendify.rewatch.timeline.MouthShape shape = SHAPES[i];
            small("rewatch.mouth." + shape.name().toLowerCase(java.util.Locale.ROOT), x + (i % 2) * (half + 2), y + (i / 2) * (ROW + 2), half,
                    b -> setMouth(k, shape), "rewatch.mouth.shape.tip").selected(k.value == shape);
        }
        small("rewatch.mouth.none", x + (SHAPES.length % 2) * (half + 2), y + (SHAPES.length / 2) * (ROW + 2), half,
                b -> setMouth(k, null), "rewatch.mouth.none.tip").selected(k.value == null);
        y += ((SHAPES.length + 2) / 2) * (ROW + 2) + 4;
        y = buildMouthStyleRows(a, x, y, w);
    }

    private void setMouth(TrackKey<com.wendify.rewatch.timeline.MouthShape> k, @Nullable com.wendify.rewatch.timeline.MouthShape shape) {
        if (k.value != shape) {
            editor.beginEdit("Mouth shape");
            k.value = shape;
            editor.changed();
        }
        rebuild();
    }

    private int buildMouthStyleRows(com.wendify.rewatch.timeline.Actor a, int x, int y, int w) {
        if (!section("mouth_style", "rewatch.mouth.section.style", x, y, w)) {
            return y + SECTION_CLOSED;
        }
        y += SECTION_OPEN;
        com.wendify.rewatch.timeline.MouthStyle[] styles = com.wendify.rewatch.timeline.MouthStyle.values();
        for (int i = 0; i < styles.length; i++) {
            com.wendify.rewatch.timeline.MouthStyle st = styles[i];
            int bx = x + (w + 2) * i / styles.length, bw = x + (w + 2) * (i + 1) / styles.length - 2 - bx;
            small("rewatch.mouth.style." + st.id(), bx, y, bw, b -> {
                if (a.mouthStyle != st) {
                    editor.beginEdit("Mouth style");
                    a.mouthStyle = st;
                    editor.changed();
                }
                rebuild();
            }, "rewatch.mouth.style." + st.id() + ".tip").selected(a.mouthStyle == st);
        }
        return y + ROW + 4;
    }

    private void buildLookKeyInspector(com.wendify.rewatch.timeline.Actor a, TrackKey<com.wendify.rewatch.timeline.Look> k) {
        trackTitleBar("rewatch.inspector.title.look", Theme.ACTOR, k, a.look(), "look key");
        int x = inspectorX() + 6, w = INSPECTOR_W - 12, half = (w - 2) / 2;
        int y = contentTop();
        y = trackKeyRows(k, a.look(), x, y, w, "look key");
        com.wendify.rewatch.timeline.Look v = k.value;
        com.wendify.rewatch.timeline.Actor target = v != null && v.target() == com.wendify.rewatch.timeline.Look.Target.ACTOR
                ? editor.timeline().actor(v.actorId()) : null;
        Component now = v == null ? Component.translatable("rewatch.look.none")
                : v.target() == com.wendify.rewatch.timeline.Look.Target.CAMERA ? Component.translatable("rewatch.look.camera")
                : Component.literal(target == null ? "?" : target.name);
        add(new StudioButton(x, y, w, ROW, Component.translatable("rewatch.look.at", now), null, StudioButton.Style.NORMAL, b -> {
            ContextMenu menu = new ContextMenu(b.getX(), b.getY() + ROW);
            double weight = v == null ? 1 : v.weight();
            menu.addLiteral(Component.translatable("rewatch.look.camera"), v != null && v.target() == com.wendify.rewatch.timeline.Look.Target.CAMERA,
                    () -> setLook(k, new com.wendify.rewatch.timeline.Look(com.wendify.rewatch.timeline.Look.Target.CAMERA, -1, weight)));
            for (com.wendify.rewatch.timeline.Actor o : editor.timeline().actors()) {
                if (o != a) {
                    menu.addLiteral(Component.literal(o.name), target == o,
                            () -> setLook(k, new com.wendify.rewatch.timeline.Look(com.wendify.rewatch.timeline.Look.Target.ACTOR, o.id, weight)));
                }
            }
            menu.addLiteral(Component.translatable("rewatch.look.none"), v == null, () -> setLook(k, null));
            menu.fitTo(width, height);
            contextMenu = menu;
        }).dropdown(), "rewatch.look.at.tip", null);
        y += ROW + 4;
        if (v != null) {
            fields.add(new NumberField(x, y, w, "rewatch.look.amount", labelWidth("rewatch.look.amount"), () -> k.value == null ? 0 : k.value.weight() * 100,
                    val -> {
                        if (k.value != null) {
                            setLook(k, k.value.withWeight(Math.max(0, Math.min(100, val)) / 100));
                        }
                    }, 0));
            y += 18;
        }
    }

    private void setLook(TrackKey<com.wendify.rewatch.timeline.Look> k, @Nullable com.wendify.rewatch.timeline.Look look) {
        if (!java.util.Objects.equals(k.value, look)) {
            editor.beginEdit("Look target");
            k.value = look;
            editor.changed();
        }
        rebuild();
    }

    // ------------------------------------------------------------------ clips

    /** The clip menu for an actor; directional clips use the side a hit came from (FRONT when unknown). */
    void openClipMenu(com.wendify.rewatch.timeline.Actor a, int x, int y, @Nullable Float fromYaw, long at) {
        openClipMenu(a, x, y, fromYaw, at, java.util.List.of());
    }

    /** The clip menu; {@code suggested} (the clips that fit the event clicked, best first) come first, in orange. */
    void openClipMenu(com.wendify.rewatch.timeline.Actor a, int x, int y, @Nullable Float fromYaw, long at,
                      java.util.List<com.wendify.rewatch.timeline.Clips.Clip> suggested) {
        Entity e = actorEntity(a);
        if (e == null) {
            flash(Component.translatable("rewatch.clip.no_entity"));
            return;
        }
        java.util.List<String> parts = partsOf(e);
        boolean limbs = parts.contains("right_arm") && parts.contains("right_leg");
        com.wendify.rewatch.timeline.Clips.Side side = fromYaw == null ? com.wendify.rewatch.timeline.Clips.Side.FRONT
                : com.wendify.rewatch.timeline.Clips.Side.of(fromYaw, e instanceof net.minecraft.world.entity.LivingEntity l ? l.yBodyRot : e.getYRot());
        ContextMenu menu = new ContextMenu(x, y);
        java.util.List<com.wendify.rewatch.timeline.Clips.Clip> order = new java.util.ArrayList<>();
        for (com.wendify.rewatch.timeline.Clips.Clip clip : suggested) {
            if (!clip.needsLimbs() || limbs) {
                order.add(clip);
            }
        }
        int firstRest = order.size();
        for (com.wendify.rewatch.timeline.Clips.Clip clip : com.wendify.rewatch.timeline.Clips.Clip.values()) {
            if (!order.contains(clip) && (!clip.needsLimbs() || limbs)) {
                order.add(clip);
            }
        }
        for (int i = 0; i < order.size(); i++) {
            com.wendify.rewatch.timeline.Clips.Clip clip = order.get(i);
            if (i == firstRest && firstRest > 0) {
                menu.separator();
            }
            Component label = Component.translatable("rewatch.clip." + clip.id());
            if (clip.directional() && fromYaw != null) {
                label = Component.translatable("rewatch.clip.from", label,
                        Component.translatable("rewatch.clip.side." + side.name().toLowerCase(java.util.Locale.ROOT)));
            }
            if (i < firstRest) {
                label = label.copy().withColor(Theme.ACCENT_WARM & 0xFFFFFF);
            }
            menu.addLiteral(label, false, () -> {
                editor.insertClipAt(a, clip, at, e.getBbWidth(), e.getBbHeight(), limbs, side);
                rebuild();
            });
        }
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    /** The actor panel's Mouth section: talk for a while from the playhead, or add a key. */
    private int buildMouthActorRows(com.wendify.rewatch.timeline.Actor a, int x, int y, int w) {
        if (!section("actor_mouth", "rewatch.mouth.section", x, y, w)) {
            return y + SECTION_CLOSED;
        }
        y += SECTION_OPEN;
        int third = (w - 4) / 3;
        long[] lengths = {1000, 2000, 4000};
        for (int i = 0; i < 3; i++) {
            long len = lengths[i];
            small("rewatch.mouth.talk_" + len / 1000, x + i * (third + 2), y, third, b -> {
                editor.addTalking(a, len, System.nanoTime());
                rebuild();
            }, "rewatch.mouth.talk.tip");
        }
        y += ROW + 2;
        int half = (w - 2) / 2;
        small("rewatch.mouth.add_key", x, y, half, b -> {
            editor.addMouthKeyHere(a);
            rebuild();
        }, "rewatch.mouth.add_key.tip");
        small("rewatch.look.camera_here", x + half + 2, y, half, b -> {
            editor.addLookKeyHere(a, com.wendify.rewatch.timeline.Look.camera());
            rebuild();
        }, "rewatch.look.camera_here.tip");
        y += ROW + 4;
        return y;
    }

    private void setHide(TrackKey<Boolean> k, boolean hide) {
        if (!Boolean.valueOf(hide).equals(k.value)) {
            editor.beginEdit(hide ? "Hide entity" : "Show entity");
            k.value = hide;
            editor.changed();
        }
        rebuild();
    }

    /** A title bar with just a name and delete (for an actor, which has no time). */
    private void titleBarNoTime(Component name, int color) {
        title(name, color);
        int right = inspectorX() + INSPECTOR_W - 4;
        int by = TOP_H + 4 + (BAR_H - 14) / 2 + 1;
        add(new StudioButton(right - 14, by, 14, 14, Component.empty(), "trash", StudioButton.Style.DANGER, b -> {
            editor.deleteSelected();
            rebuild();
        }), "rewatch.actor.remove.tip", "Del");
        inspectorTitleRight = right - 18;
    }

    private void editPose(TrackKey<Pose> k, String what, java.util.function.UnaryOperator<Pose> change) {
        Pose before = k.value == null ? Pose.NEUTRAL : k.value;
        Pose after = change.apply(before);
        if (!after.equals(k.value)) {
            editor.beginEdit(what);
            k.value = after;
            editor.changed();
        }
    }

    private static Pose.Root root(TrackKey<Pose> k) {
        return k.value == null ? Pose.Root.IDENTITY : k.value.root();
    }

    private void buildPoseKeyInspector(com.wendify.rewatch.timeline.Actor a, TrackKey<Pose> k) {
        trackTitleBar("rewatch.inspector.title.pose", Theme.ACTOR, k, a.pose(), "pose key");
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        int half = (w - 2) / 2, third = (w - 4) / 3;
        boolean advanced = advancedPosing();
        addRenderableWidget(new com.wendify.rewatch.client.ui.Segmented(x, y, w, ROW,
                java.util.List.of(Component.translatable("rewatch.pose.simple"), Component.translatable("rewatch.pose.advanced")),
                advanced ? 1 : 0, i -> {
            ReWatchConfig.ADVANCED_POSING.set(i == 1);
            ReWatchConfig.ADVANCED_POSING.save();
            rebuild();
        })).setTooltip(tip("rewatch.pose.mode.tip", null));
        y += ROW + 4;
        if (advanced) {
            y = trackKeyRows(k, a.pose(), x, y, w, "pose key");
        }
        // "No pose": hands the entity back to the game's own animation from this key.
        boolean none = k.value == null;
        small("rewatch.actor.posed", x, y, half, b -> {
            if (k.value == null) {
                editPose(k, "Pose entity", p -> p);
            }
            rebuild();
        }, "rewatch.actor.posed.tip").selected(!none);
        small("rewatch.actor.no_pose", x + half + 2, y, half, b -> {
            if (k.value != null) {
                editor.beginEdit("Release pose");
                k.value = null;
                editor.changed();
            }
            rebuild();
        }, "rewatch.actor.no_pose.tip").selected(none);
        y += ROW + 4;
        if (none) {
            faintLabels.add(new Label(x, y, Component.translatable("rewatch.actor.no_pose.note")));
            return;
        }
        if (!advanced) {
            if (Math.abs(session.timeMs() - k.timeMs) > 1) {
                faintLabels.add(new Label(x, y, Component.translatable("rewatch.pose.not_at_key")));
                y += 11;
                small("rewatch.pose.go_to_key", x, y, w, b -> session.seek(k.timeMs), null);
                y += ROW + 4;
            }
            buildEasyPose(a, x, y, w);
            return;
        }
        Entity e = actorEntity(a);
        if (e != null) {
            y = buildPoseLibrary(a, e, partsOf(e), poseShown(a), x, y, w);
        }
        double depth = e == null ? 0.6 : e.getBbWidth();
        double tall = e == null ? 1.8 : e.getBbHeight();
        if (section("pose_presets", "rewatch.actor.section.presets", x, y, w)) {
            y += SECTION_OPEN;
            String[] names = {"stand", "on_back", "face_down", "on_side"};
            Pose.Root[] roots = Pose.presets(depth, tall);
            for (int i = 0; i < names.length; i++) {
                Pose.Root r = roots[i];
                int bx = x + (i % 2) * (half + 2), by = y + (i / 2) * (ROW + 2);
                small("rewatch.actor.preset." + names[i], bx, by, half, b -> {
                    editPose(k, "Pose preset", p -> p.withRoot(r).withFreeze(r != Pose.Root.IDENTITY || p.freeze()));
                    rebuild();
                }, "rewatch.actor.preset.tip").selected(root(k).equals(r));
            }
            y += 2 * (ROW + 2) + 2;
        } else {
            y += SECTION_CLOSED;
        }
        y = buildPartRows(a, k, e, x, y, w);
        if (section("pose_body", "rewatch.actor.section.body", x, y, w)) {
            y += SECTION_OPEN;
            String[] turn = {"rewatch.actor.tip_back", "rewatch.inspector.yaw", "rewatch.actor.tip_side"};
            for (int i = 0; i < 3; i++) {
                faintLabels.add(new Label(x + i * (third + 2) + 1, y, Component.translatable(turn[i])));
            }
            y += 10;
            fields.add(new NumberField(x, y, third, "", 0, () -> root(k).pitch(), v -> editPose(k, "Turn body", p -> p.withRoot(withRoot(p.root(), 0, v))), 1));
            fields.add(new NumberField(x + third + 2, y, third, "", 0, () -> root(k).yaw(), v -> editPose(k, "Turn body", p -> p.withRoot(withRoot(p.root(), 1, v))), 1));
            fields.add(new NumberField(x + 2 * (third + 2), y, third, "", 0, () -> root(k).roll(), v -> editPose(k, "Turn body", p -> p.withRoot(withRoot(p.root(), 2, v))), 1));
            y += 17;
            String[] move = {"rewatch.actor.left", "rewatch.actor.up", "rewatch.actor.forward"};
            for (int i = 0; i < 3; i++) {
                faintLabels.add(new Label(x + i * (third + 2) + 1, y, Component.translatable(move[i])));
            }
            y += 10;
            for (int i = 0; i < 3; i++) {
                int idx = 3 + i;
                fields.add(new NumberField(x + i * (third + 2), y, third, "", 0, () -> rootValue(root(k), idx),
                        v -> editPose(k, "Move body", p -> p.withRoot(withRoot(p.root(), idx, v))), 2));
            }
            y += 17;
            fields.add(new NumberField(x, y, half, "rewatch.actor.scale", labelWidth("rewatch.actor.scale"), () -> root(k).scale(),
                    v -> editPose(k, "Scale body", p -> p.withRoot(withRoot(p.root(), 6, Math.max(0.05, Math.min(10, v))))), 2));
            y += 17;
        } else {
            y += SECTION_CLOSED;
        }
        if (section("pose_place", "rewatch.actor.section.place", x, y, w)) {
            y += SECTION_OPEN;
            boolean pinned = k.value.pin() != null;
            Toggle pin = new Toggle(x, y, Component.translatable("rewatch.actor.pin"), pinned, on -> {
                Entity now = actorEntity(a);
                if (on && now == null) {
                    flash(Component.translatable("rewatch.actor.not_here"));
                    rebuild();
                    return;
                }
                editPose(k, on ? "Pin entity" : "Unpin entity", p -> p.withPin(on ? pinOf(now) : null));
                rebuild();
            });
            pin.setTooltip(tip("rewatch.actor.pin.tip", null));
            addRenderableWidget(pin);
            y += 16;
            if (pinned) {
                smallIcon("rewatch.actor.pin_here", "target", x, y, w, b -> {
                    Entity now = actorEntity(a);
                    if (now != null) {
                        editPose(k, "Pin entity", p -> p.withPin(pinOf(now)));
                    }
                    rebuild();
                }, "rewatch.actor.pin_here.tip");
                y += ROW + 2;
            }
            Toggle freeze = new Toggle(x, y, Component.translatable("rewatch.actor.freeze"), k.value.freeze(), on -> {
                editPose(k, on ? "Freeze walk" : "Unfreeze walk", p -> p.withFreeze(on));
                rebuild();
            });
            freeze.setTooltip(tip("rewatch.actor.freeze.tip", null));
            addRenderableWidget(freeze);
            y += 16;
        } else {
            y += SECTION_CLOSED;
        }
    }

    /** The body part chosen in a pose key's Parts section (kept while moving between keys). */
    @Nullable
    private static String poseBone;
    /** Alt+dragging in the world turns the chosen part. */
    private boolean draggingBone;

    /** The parts an entity's model can pose, in display order. */
    static java.util.List<String> partsOf(@Nullable Entity e) {
        if (e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon) {
            return com.wendify.rewatch.actor.DragonRig.bones();
        }
        if (e != null && mc().getEntityRenderDispatcher().getRenderer(e)
                instanceof net.minecraft.client.renderer.entity.LivingEntityRenderer<?, ?> lr) {
            return com.wendify.rewatch.actor.Rigs.bones(lr.getModel());
        }
        return java.util.List.of();
    }

    static Component partName(String bone) {
        String key = "rewatch.part." + bone;
        if (net.minecraft.client.resources.language.I18n.exists(key)) {
            return Component.translatable(key);
        }
        String plain = bone.replace('/', ' ').replace('_', ' ');
        return Component.literal(Character.toUpperCase(plain.charAt(0)) + plain.substring(1));
    }

    @Nullable
    private static Pose.Bone boneOf(TrackKey<Pose> k, String bone) {
        return k.value == null ? null : k.value.bones().get(bone);
    }

    private void editBone(TrackKey<Pose> k, String bone, String what, java.util.function.UnaryOperator<Pose.Bone> change) {
        editPose(k, what, p -> {
            Pose.Bone b = p.bones().getOrDefault(bone, Pose.Bone.of(0, 0, 0));
            return p.withBone(bone, change.apply(b));
        });
    }

    /** The Parts section: choose a part, then its turn (X Y Z), replace or add, and how much. */
    private int buildPartRows(com.wendify.rewatch.timeline.Actor a, TrackKey<Pose> k, @Nullable Entity e, int x, int y, int w) {
        java.util.List<String> parts = partsOf(e);
        if (!section("pose_parts", "rewatch.actor.section.parts", x, y, w)) {
            return y + SECTION_CLOSED;
        }
        y += SECTION_OPEN;
        if (parts.isEmpty()) {
            builtWithoutEntity |= e == null;
            faintLabels.add(new Label(x, y, Component.translatable(e == null ? "rewatch.actor.not_here" : "rewatch.actor.no_parts")));
            return y + 14;
        }
        y = partPickerRow(parts, p -> boneOf(k, p) != null, x, y, w);
        String bone = poseBone;
        Pose.Bone cur = boneOf(k, bone);
        // A dragon's neck and tail are chains: bend every segment so the chain curves to this segment's turn.
        java.util.regex.Matcher chain = java.util.regex.Pattern.compile("(neck|tail)_(\\d+)").matcher(bone);
        if (e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon && chain.matches() && cur != null) {
            String prefix = chain.group(1);
            int count = prefix.equals("neck") ? com.wendify.rewatch.actor.DragonRig.NECK : com.wendify.rewatch.actor.DragonRig.TAIL;
            small("rewatch.actor.chain." + prefix, x, y, w, b -> {
                // This segment's turn, scaled to the whole chain's end.
                double scale = (double) count / Integer.parseInt(chain.group(2));
                Pose.Bone total = new Pose.Bone(cur.x() * scale, cur.y() * scale, cur.z() * scale, cur.mode(), cur.weight());
                java.util.Map<String, Pose.Bone> spread = com.wendify.rewatch.actor.DragonRig.spreadChain(prefix, count, total);
                editPose(k, "Bend " + prefix, p -> {
                    Pose out = p;
                    for (java.util.Map.Entry<String, Pose.Bone> en : spread.entrySet()) {
                        out = out.withBone(en.getKey(), en.getValue());
                    }
                    return out;
                });
                rebuild();
            }, "rewatch.actor.chain.tip");
            y += ROW + 2;
        }

        int third = (w - 4) / 3, half = (w - 2) / 2;
        String[] axes = {"X", "Y", "Z"};
        for (int i = 0; i < 3; i++) {
            faintLabels.add(new Label(x + i * (third + 2) + 1, y, Component.literal(axes[i])));
        }
        y += 10;
        for (int i = 0; i < 3; i++) {
            int axis = i;
            fields.add(new NumberField(x + i * (third + 2), y, third, "", 0, () -> {
                Pose.Bone b = boneOf(k, bone);
                return b == null ? 0 : axis == 0 ? b.x() : axis == 1 ? b.y() : b.z();
            }, v -> editBone(k, bone, "Turn " + bone, b -> new Pose.Bone(axis == 0 ? v : b.x(), axis == 1 ? v : b.y(),
                    axis == 2 ? v : b.z(), b.mode(), b.weight())), 1));
        }
        y += 17;
        boolean additive = cur != null && cur.mode() == Pose.Mode.ADDITIVE;
        small("rewatch.actor.mode.override", x, y, half, b -> {
            editBone(k, bone, "Replace " + bone, bb -> new Pose.Bone(bb.x(), bb.y(), bb.z(), Pose.Mode.OVERRIDE, bb.weight()));
            rebuild();
        }, "rewatch.actor.mode.override.tip").selected(cur != null && !additive);
        small("rewatch.actor.mode.additive", x + half + 2, y, half, b -> {
            editBone(k, bone, "Add to " + bone, bb -> new Pose.Bone(bb.x(), bb.y(), bb.z(), Pose.Mode.ADDITIVE, bb.weight()));
            rebuild();
        }, "rewatch.actor.mode.additive.tip").selected(additive);
        y += ROW + 2;
        fields.add(new NumberField(x, y, half, "rewatch.actor.weight", labelWidth("rewatch.actor.weight"), () -> {
            Pose.Bone b = boneOf(k, bone);
            return b == null ? 1 : b.weight();
        }, v -> editBone(k, bone, "Weight " + bone, b -> new Pose.Bone(b.x(), b.y(), b.z(), b.mode(), Math.max(0, Math.min(1, v)))), 2));
        small("rewatch.actor.part_reset", x + half + 2, y, half, b -> {
            if (boneOf(k, bone) != null) {
                editPose(k, "Reset " + bone, p -> p.withBone(bone, null));
            }
            rebuild();
        }, "rewatch.actor.part_reset.tip");
        y += 15;
        faintLabels.add(new Label(x, y + 1, Component.translatable("rewatch.actor.part_drag")));
        return y + 13;
    }

    /**
     * The part chooser: previous, a dropdown of every part (posed ones marked with a dot) and next. Picks a default
     * part when none (or one this model lacks) is chosen.
     */
    private int partPickerRow(java.util.List<String> parts, java.util.function.Predicate<String> posed, int x, int y, int w) {
        if (poseBone == null || !parts.contains(poseBone)) {
            poseBone = parts.contains("head") ? "head" : parts.getFirst();
        }
        String bone = poseBone;
        int idx = parts.indexOf(bone);
        int arrow = 16;
        add(new StudioButton(x, y, arrow, ROW, Component.literal("<"), null, StudioButton.Style.NORMAL, b -> {
            poseBone = parts.get((idx - 1 + parts.size()) % parts.size());
            rebuild();
        }), "rewatch.actor.part_prev.tip", null);
        Component name = partName(bone).copy().append(Component.literal(posed.test(bone) ? " \u2022" : "").withColor(Theme.ACTOR));
        add(new StudioButton(x + arrow + 2, y, w - 2 * arrow - 4, ROW, name, null, StudioButton.Style.NORMAL, b -> {
            ContextMenu menu = new ContextMenu(b.getX(), b.getY() + ROW);
            for (String p : parts) {
                menu.addLiteral(partName(p), posed.test(p), () -> {
                    poseBone = p;
                    rebuild();
                });
            }
            menu.fitTo(width, height);
            contextMenu = menu;
        }).dropdown(), "rewatch.actor.part.tip", null);
        add(new StudioButton(x + w - arrow, y, arrow, ROW, Component.literal(">"), null, StudioButton.Style.NORMAL, b -> {
            poseBone = parts.get((idx + 1) % parts.size());
            rebuild();
        }), "rewatch.actor.part_next.tip", null);
        return y + ROW + 4;
    }

    // ------------------------------------------------------------------ simple posing

    private static boolean advancedPosing() {
        return ReWatchConfig.ADVANCED_POSING.get();
    }

    /** The pose copied with Copy pose. */
    @Nullable
    private static Pose poseClipboard;
    /** A pose key made by a simple edit, selected once the edit ends (selecting it mid-drag would rebuild the panel). */
    @Nullable
    private TrackKey<Pose> pendingPoseSelect;
    /** The playhead time the simple posing controls were built for (they show the pose there), or -1 when not shown. */
    private long builtForPoseTime = -1;
    /** The actor panel was built while its entity was missing (a new puppet spawns a moment later): rebuild when it shows. */
    private boolean builtWithoutEntity;

    /** The pose an actor has at the playhead (from its keys), or null where it is left as recorded. */
    @Nullable
    private Pose poseShown(com.wendify.rewatch.timeline.Actor a) {
        long t = Math.round(session.timeMs());
        TrackKey<Pose> at = a.pose().at(t);
        if (at != null) {
            return at.value;
        }
        com.wendify.rewatch.timeline.PoseBlend.Frame f = com.wendify.rewatch.timeline.PoseBlend.at(a.pose().keys(), t);
        if (f == null) {
            return null;
        }
        TrackKey<Pose> before = a.pose().before(t);
        return new Pose(f.root(), f.bones(), before != null && before.value != null ? before.value.pin() : null, f.freeze());
    }

    /**
     * The pose key a simple edit changes: the one at the playhead, made there (from the pose shown) when there is
     * none. Call inside an open edit.
     */
    private TrackKey<Pose> poseTarget(com.wendify.rewatch.timeline.Actor a) {
        long t = Math.round(session.timeMs());
        TrackKey<Pose> at = a.pose().at(t);
        if (at != null) {
            if (at.value == null) {
                at.value = Pose.NEUTRAL;
            }
            return at;
        }
        Pose shown = poseShown(a);
        TrackKey<Pose> k = a.pose().set(t, shown == null ? Pose.NEUTRAL : shown);
        k.easing = com.wendify.rewatch.timeline.Easing.SMOOTH;
        pendingPoseSelect = k;
        return k;
    }

    /** One simple pose change (a button): one undo step, on the key at the playhead. */
    private void easyEdit(com.wendify.rewatch.timeline.Actor a, String what, java.util.function.UnaryOperator<Pose> change) {
        editor.beginEdit(what);
        TrackKey<Pose> k = poseTarget(a);
        k.value = change.apply(k.value);
        editor.changed();
        selectPendingPose(a);
        rebuild();
    }

    private void selectPendingPose(com.wendify.rewatch.timeline.Actor a) {
        if (pendingPoseSelect != null) {
            editor.selectActor(a.id, pendingPoseSelect.id);
            pendingPoseSelect = null;
        }
    }

    /** A slider that changes the pose at the playhead while it is dragged (one undo step per drag). */
    private void poseSlider(com.wendify.rewatch.timeline.Actor a, int x, int y, int w, Component label, double min, double max,
                            double step, double value, double def, java.util.function.DoubleFunction<String> fmt,
                            java.util.function.BiFunction<Pose, Double, Pose> change, @Nullable String tipKey) {
        int curveIndex = sliderCurveControl;
        sliderCurveControl = -1;
        com.wendify.rewatch.client.ui.StudioSlider sl = new com.wendify.rewatch.client.ui.StudioSlider(x, y, w, ROW, label,
                min, max, step, value, def, fmt, v -> {
            TrackKey<Pose> k = poseTarget(a);
            k.value = change.apply(k.value, v);
            editor.changed();
        }).onStart(() -> {
            editor.beginEdit("Pose " + label.getString());
            if (curveIndex >= 0) {
                editor.setCurveControl(curveIndex);
            }
        }).onEnd(() -> {
            selectPendingPose(a);
            rebuild();
        }).fill(0xFF4E7A3E);
        if (tipKey != null) {
            sl.setTooltip(tip(tipKey, null));
        }
        addRenderableWidget(sl);
    }

    /** Which slider of the part the next poseSlider is (the curve lane then shows it while it is dragged); -1 none. */
    private int sliderCurveControl = -1;

    private static String degrees(double v) {
        return Math.round(v) + "\u00b0";
    }

    /**
     * The simple posing controls: one-click poses, the chosen part's plain-word sliders and the whole body's turn and
     * height. Every change goes to the pose key at the playhead (made when there is none).
     */
    private int buildEasyPose(com.wendify.rewatch.timeline.Actor a, int x, int y, int w) {
        builtForPoseTime = Math.round(session.timeMs());
        Entity e = actorEntity(a);
        if (e == null) {
            builtWithoutEntity = true;
            faintLabels.add(new Label(x, y, Component.translatable("rewatch.actor.not_here")));
            return y + 12;
        }
        java.util.List<String> parts = partsOf(e);
        Pose shown = poseShown(a);
        y = buildPoseLibrary(a, e, parts, shown, x, y, w);
        // The chosen part.
        if (!parts.isEmpty()) {
            if (section("pose_easy_part", "rewatch.pose.section.part", x, y, w)) {
                y += SECTION_OPEN;
                faintLabels.add(new Label(x, y, Component.translatable("rewatch.pose.click_part")));
                y += 11;
                y = partPickerRow(parts, p -> shown != null && shown.bones().containsKey(p), x, y, w);
                String bone = poseBone;
                Pose.Bone cur = shown == null ? null : shown.bones().get(bone);
                int ci = 0;
                for (com.wendify.rewatch.timeline.PartControls c : com.wendify.rewatch.timeline.PartControls.of(bone)) {
                    sliderCurveControl = ci++;
                    poseSlider(a, x, y, w, Component.translatable("rewatch.part_control." + c.id()), c.min(), c.max(), 1,
                            c.toSlider(cur), 0, EditorScreen::degrees, (p, v) -> {
                        Pose.Bone b = p.bones().getOrDefault(bone, Pose.Bone.of(0, 0, 0));
                        return p.withBone(bone, c.apply(b, v));
                    }, "rewatch.pose.slider.tip");
                    y += ROW + 2;
                }
                int half = (w - 2) / 2;
                small("rewatch.actor.part_reset", x, y, half, b -> {
                    if (shown != null && shown.bones().containsKey(bone)) {
                        easyEdit(a, "Reset " + bone, p -> p.withBone(bone, null));
                    }
                }, "rewatch.actor.part_reset.tip");
                boolean curveOn = editor.curveShown(a);
                small(curveOn ? "rewatch.pose.curve_hide" : "rewatch.pose.curve", x + half + 2, y, w - half - 2, b -> {
                    editor.showCurve(curveOn ? null : a);
                    rebuild();
                }, "rewatch.pose.curve.tip");
                y += ROW + 4;
            } else {
                y += SECTION_CLOSED;
            }
        }
        // The whole body.
        if (section("pose_easy_body", "rewatch.pose.section.body", x, y, w)) {
            y += SECTION_OPEN;
            Pose.Root r = shown == null ? Pose.Root.IDENTITY : shown.root();
            poseSlider(a, x, y, w, Component.translatable("rewatch.pose.turn_body"), -180, 180, 1, r.yaw(), 0,
                    EditorScreen::degrees, (p, v) -> p.withRoot(withRoot(p.root(), 1, v)), null);
            y += ROW + 2;
            poseSlider(a, x, y, w, Component.translatable("rewatch.pose.lean_body"), -90, 90, 1, r.pitch(), 0,
                    EditorScreen::degrees, (p, v) -> p.withRoot(withRoot(p.root(), 0, v)).withFreeze(true), null);
            y += ROW + 2;
            poseSlider(a, x, y, w, Component.translatable("rewatch.pose.tip_body"), -90, 90, 1, r.roll(), 0,
                    EditorScreen::degrees, (p, v) -> p.withRoot(withRoot(p.root(), 2, v)).withFreeze(true), null);
            y += ROW + 2;
            poseSlider(a, x, y, w, Component.translatable("rewatch.pose.raise_body"), -2, 2, 0.05, r.y(), 0,
                    v -> String.format(Locale.ROOT, "%.2f", v), (p, v) -> p.withRoot(withRoot(p.root(), 4, v)), "rewatch.pose.raise_body.tip");
            y += ROW + 4;
        } else {
            y += SECTION_CLOSED;
        }
        return y;
    }

    /** One-click poses (those a body without arms and legs can't take are left out), then mirror, copy and paste. */
    private int buildPoseLibrary(com.wendify.rewatch.timeline.Actor a, Entity e, java.util.List<String> parts,
                                 @Nullable Pose shown, int x, int y, int w) {
        if (!section("pose_library", "rewatch.pose.section.library", x, y, w)) {
            return y + SECTION_CLOSED;
        }
        y += SECTION_OPEN;
        boolean limbs = parts.contains("right_arm") && parts.contains("right_leg");
        int cols = 3, gap = 2, tw = (w - gap * (cols - 1)) / cols, th = 34;
        int i = 0;
        for (com.wendify.rewatch.timeline.PoseLibrary.Entry en : com.wendify.rewatch.timeline.PoseLibrary.Entry.values()) {
            if (en.needsLimbs() && !limbs) {
                continue;
            }
            Pose p = com.wendify.rewatch.timeline.PoseLibrary.build(en, e.getBbWidth(), e.getBbHeight(), null);
            PoseTile tile = new PoseTile(x + (i % cols) * (tw + gap), y + (i / cols) * (th + gap), tw, th,
                    Component.translatable("rewatch.pose.lib." + en.id()), p, () -> easyEdit(a, "Pose: " + en.id(),
                    old -> com.wendify.rewatch.timeline.PoseLibrary.build(en, e.getBbWidth(), e.getBbHeight(), old)));
            tile.selected(shown != null && shown.root().equals(p.root()) && shown.bones().equals(p.bones()));
            tile.setTooltip(tip("rewatch.pose.lib." + en.id() + ".tip", null));
            addRenderableWidget(tile);
            i++;
        }
        y += ((i + cols - 1) / cols) * (th + gap) + 2;
        int third = (w - 4) / 3;
        small("rewatch.pose.mirror", x, y, third, b -> {
            if (shown != null) {
                easyEdit(a, "Mirror pose", com.wendify.rewatch.timeline.PoseLibrary::mirror);
            }
        }, "rewatch.pose.mirror.tip");
        small("rewatch.pose.copy", x + third + 2, y, third, b -> {
            poseClipboard = shown;
            flash(Component.translatable(shown == null ? "rewatch.pose.nothing" : "rewatch.pose.copied"));
            rebuild();
        }, "rewatch.pose.copy.tip");
        StudioButton paste = small("rewatch.pose.paste", x + 2 * (third + 2), y, third, b -> {
            Pose clip = poseClipboard;
            if (clip != null) {
                easyEdit(a, "Paste pose", old -> new Pose(clip.root(), clip.bones(), old == null ? null : old.pin(), clip.freeze()));
            }
        }, "rewatch.pose.paste.tip");
        paste.active = poseClipboard != null;
        y += ROW + 2;
        small("rewatch.editor.onion_skin", x, y, w, b -> {
            onionSkin = !onionSkin;
            rebuild();
        }, "rewatch.editor.onion_skin.tip").selected(onionSkin);
        return y + ROW + 4;
    }

    /** Ghosts of the poses before and after the playhead while posing (this session). */
    private static boolean onionSkin;

    // ------------------------------------------------------------------ posing in the world

    /** The part under the mouse, the ring under it, and the ring (or the part itself) being dragged. */
    @Nullable
    private String hoveredPart;
    private int hoverRing = -1, gizmoRing = -1;
    private boolean gizmoFree, gizmoMoved;
    private double gizmoFx, gizmoFy;

    /** The selected actor's entity while it can be posed in the world (a model with parts, not previewing). */
    @Nullable
    private Entity posingEntity() {
        com.wendify.rewatch.timeline.Actor a = editor.selectedActor();
        if (a == null || editor.isPreviewing() || picker != null) {
            return null;
        }
        Entity e = actorEntity(a);
        return e != null && !partsOf(e).isEmpty() ? e : null;
    }

    private boolean gizmoDragging() {
        return gizmoRing >= 0 || gizmoFree;
    }

    private void updateGizmo(int mouseX, int mouseY) {
        if (poseBone != null) {
            editor.setCurveBone(poseBone);
        }
        Entity e = posingEntity();
        com.wendify.rewatch.timeline.Actor onionActor = editor.selectedActor();
        if (onionSkin && e != null && onionActor != null) {
            OnionSkin.update(e, onionActor.pose().keys(), session.timeMs());
        } else {
            OnionSkin.clear();
        }
        if (e == null) {
            hoveredPart = null;
            hoverRing = -1;
            PartGizmo.update(null, null, null, -1);
            return;
        }
        java.util.List<String> parts = partsOf(e);
        String selected = poseBone != null && parts.contains(poseBone) ? poseBone : null;
        if (!gizmoDragging()) {
            boolean over = inWorld(mouseX, mouseY) && contextMenu == null && easingMenu == null && !showHelp;
            double fx = mouseX / (double) width, fy = mouseY / (double) height;
            hoverRing = over && selected != null ? PartGizmo.ringAt(e, selected, fx, fy) : -1;
            hoveredPart = over && hoverRing < 0 ? PartGizmo.partAt(e, fx, fy) : null;
        }
        PartGizmo.update(e, hoveredPart, selected, gizmoRing >= 0 ? gizmoRing : hoverRing);
    }

    /** A left click in the world on the posed entity: grab a ring, or choose (and grab) a part. */
    private boolean gizmoClick(double mx, double my) {
        Entity e = posingEntity();
        if (e == null || !inWorld(mx, my)) {
            return false;
        }
        double fx = mx / width, fy = my / height;
        java.util.List<String> parts = partsOf(e);
        int ring = poseBone != null && parts.contains(poseBone) ? PartGizmo.ringAt(e, poseBone, fx, fy) : -1;
        String part = ring < 0 ? PartGizmo.partAt(e, fx, fy) : null;
        if (ring < 0 && part == null) {
            return false;
        }
        if (part != null && !part.equals(poseBone)) {
            poseBone = part;
            rebuild();
        }
        gizmoRing = ring;
        gizmoFree = ring < 0;
        gizmoMoved = false;
        gizmoFx = fx;
        gizmoFy = fy;
        return true;
    }

    private void gizmoDrag(double mx, double my, double dx, double dy) {
        com.wendify.rewatch.timeline.Actor a = editor.selectedActor();
        Entity e = posingEntity();
        if (a == null || e == null || poseBone == null) {
            return;
        }
        double fx = mx / width, fy = my / height;
        if (!gizmoMoved) {
            editor.beginEdit("Turn " + poseBone);
            gizmoMoved = true;
        }
        TrackKey<Pose> k = poseTarget(a);
        String bone = poseBone;
        Pose.Bone b = k.value.bones().getOrDefault(bone, Pose.Bone.of(0, 0, 0));
        Pose.Bone after;
        if (gizmoRing >= 0) {
            double d = Math.max(-30, Math.min(30, PartGizmo.ringDrag(e, bone, gizmoRing, gizmoFx, gizmoFy, fx, fy)));
            after = new Pose.Bone(b.x() + (gizmoRing == 0 ? d : 0), b.y() + (gizmoRing == 1 ? d : 0),
                    b.z() + (gizmoRing == 2 ? d : 0), b.mode(), b.weight());
        } else {
            // Dragging the part itself: up and down tips it, left and right turns it (with Shift: rolls it).
            double step = 0.6;
            after = Screen.hasShiftDown()
                    ? new Pose.Bone(b.x(), b.y(), b.z() + dx * step, b.mode(), b.weight())
                    : new Pose.Bone(b.x() - dy * step, b.y() + dx * step, b.z(), b.mode(), b.weight());
        }
        k.value = k.value.withBone(bone, after);
        editor.changed();
        gizmoFx = fx;
        gizmoFy = fy;
    }

    private void gizmoRelease() {
        gizmoRing = -1;
        gizmoFree = false;
        com.wendify.rewatch.timeline.Actor a = editor.selectedActor();
        if (a != null) {
            selectPendingPose(a);
        }
        rebuild();
    }

    /** The pose key being edited, when a part can be dragged in the world. */
    @Nullable
    @SuppressWarnings("unchecked")
    private TrackKey<Pose> boneDragKey() {
        com.wendify.rewatch.timeline.Actor a = editor.selectedActor();
        TrackKey<?> k = editor.selectedActorKey();
        if (a == null || k == null || poseBone == null || a.pose().key(k.id) == null || k.value == null) {
            return null;
        }
        return (TrackKey<Pose>) k;
    }

    /** The entity's place right now (as drawn this frame), for a pin. */
    private Pose.Pin pinOf(Entity e) {
        float pt = mc().getTimer().getGameTimeDeltaPartialTick(false);
        float yaw = e instanceof net.minecraft.world.entity.LivingEntity l
                ? net.minecraft.util.Mth.rotLerp(pt, l.yBodyRotO, l.yBodyRot) : e.getYRot();
        return new Pose.Pin(net.minecraft.util.Mth.lerp(pt, e.xo, e.getX()), net.minecraft.util.Mth.lerp(pt, e.yo, e.getY()),
                net.minecraft.util.Mth.lerp(pt, e.zo, e.getZ()), yaw);
    }

    private static double rootValue(Pose.Root r, int i) {
        return switch (i) {
            case 0 -> r.pitch();
            case 1 -> r.yaw();
            case 2 -> r.roll();
            case 3 -> r.x();
            case 4 -> r.y();
            case 5 -> r.z();
            default -> r.scale();
        };
    }

    private static Pose.Root withRoot(Pose.Root r, int i, double v) {
        double[] d = {r.pitch(), r.yaw(), r.roll(), r.x(), r.y(), r.z(), r.scale()};
        d[i] = v;
        return new Pose.Root(d[0], d[1], d[2], d[3], d[4], d[5], d[6]);
    }

    // ------------------------------------------------------------------ colour grade

    private static final String[] WHEELS = {"shadows", "midtones", "highlights"};

    private int labelWidth(String key) {
        return font.width(Component.translatable(key)) + 5;
    }

    /** Changes a grade key's look (one undo step per change). */
    private void editGrade(TrackKey<Grade> k, String what, java.util.function.UnaryOperator<Grade> change) {
        Grade before = k.value == null ? Grade.NEUTRAL : k.value;
        Grade after = change.apply(before);
        if (!after.equals(before)) {
            editor.beginEdit(what);
            k.value = after;
            editor.changed();
        }
    }

    private static Grade look(TrackKey<Grade> k) {
        return k.value == null ? Grade.NEUTRAL : k.value;
    }

    /** The preset this look is (whatever its LUT), or null for a custom look. */
    @Nullable
    private static Grade.Preset presetOf(Grade g) {
        for (Grade.Preset p : Grade.PRESETS) {
            if (p.grade().withLut(g.lut(), g.lutStrength()).equals(g)) {
                return p;
            }
        }
        return null;
    }

    /** The grade key's look button, whose name follows edits (a preset's name, or "Custom look"). */
    @Nullable
    private StudioButton gradeLook;

    private static Component lookName(Grade g) {
        Grade.Preset preset = presetOf(g);
        return preset == null ? Component.translatable("rewatch.grade.custom")
                : Component.translatable("rewatch.grade.preset." + preset.id());
    }

    private void buildGradeKeyInspector(TrackKey<Grade> k) {
        trackTitleBar("rewatch.inspector.title.grade", Theme.GRADE, k, editor.timeline().grade(), "grade key");
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        int half = (w - 2) / 2;
        y = trackKeyRows(k, editor.timeline().grade(), x, y, w, "grade key");

        // Look: a preset to start from, and whether the grade shows while editing.
        gradeLook = add(new StudioButton(x, y, w - 40, ROW, lookName(look(k)), "grade", StudioButton.Style.NORMAL,
                b -> openPresetMenu(k, b.getX(), b.getY() + ROW)).dropdown(), "rewatch.inspector.grade_preset.tip", null);
        add(new StudioButton(x + w - 38, y, 38, ROW, Component.translatable(ColorGrade.livePreview()
                ? "rewatch.inspector.grade_live.on" : "rewatch.inspector.grade_live.off"),
                ColorGrade.livePreview() ? "eye" : "eye_off", StudioButton.Style.NORMAL, b -> {
            ColorGrade.setLivePreview(!ColorGrade.livePreview());
            rebuild();
        }).selected(ColorGrade.livePreview()), "rewatch.inspector.grade_live.tip", null);
        y += ROW + 4;

        if (section("grade_basic", "rewatch.inspector.section.grade_basic", x, y, w)) {
            y += SECTION_OPEN;
            String[] basics = {"exposure", "contrast", "saturation", "temperature", "tint", "vignette"};
            int lw = 0;
            for (String id : basics) {
                lw = Math.max(lw, labelWidth("rewatch.grade." + id));
            }
            fields.add(new NumberField(x, y, w, "rewatch.grade.exposure", lw, () -> look(k).exposure(),
                    v -> editGrade(k, "Grade exposure", g -> g.withExposure(v)), 2));
            y += 15;
            fields.add(new NumberField(x, y, w, "rewatch.grade.contrast", lw, () -> look(k).contrast() * 100,
                    v -> editGrade(k, "Grade contrast", g -> g.withContrast(v / 100)), 0));
            y += 15;
            fields.add(new NumberField(x, y, w, "rewatch.grade.saturation", lw, () -> look(k).saturation() * 100,
                    v -> editGrade(k, "Grade saturation", g -> g.withSaturation(v / 100)), 0));
            y += 15;
            fields.add(new NumberField(x, y, w, "rewatch.grade.temperature", lw, () -> look(k).temperature() * 100,
                    v -> editGrade(k, "Grade temperature", g -> g.withTemperature(v / 100)), 0));
            y += 15;
            fields.add(new NumberField(x, y, w, "rewatch.grade.tint", lw, () -> look(k).tint() * 100,
                    v -> editGrade(k, "Grade tint", g -> g.withTint(v / 100)), 0));
            y += 15;
            fields.add(new NumberField(x, y, w, "rewatch.grade.vignette", lw, () -> look(k).vignette() * 100,
                    v -> editGrade(k, "Grade vignette", g -> g.withVignette(v / 100)), 0));
            y += 18;
        } else {
            y += SECTION_CLOSED;
        }

        if (section("grade_wheels", "rewatch.inspector.section.grade_wheels", x, y, w)) {
            y += SECTION_OPEN;
            int cell = (w - 4) / 3;
            int size = Math.min(cell - 4, 46);
            for (int i = 0; i < 3; i++) {
                int which = i;
                int cx = x + i * (cell + 2);
                Component name = Component.translatable("rewatch.grade.wheel." + WHEELS[i]);
                labels.add(new Label(cx + (cell - font.width(name)) / 2, y, name));
                ColorWheel wheel = new ColorWheel(cx + (cell - size) / 2, y + 10, size, name, () -> look(k).wheel(which),
                        () -> editor.beginEdit("Grade wheel"), wv -> {
                    k.value = look(k).withWheel(which, wv);
                    editor.changed();
                });
                wheel.setTooltip(tip("rewatch.inspector.grade_wheel.tip", null));
                wheel.setTooltipDelay(java.time.Duration.ofMillis(700));
                addRenderableWidget(wheel);
                fields.add(new NumberField(cx, y + 12 + size, cell, "", 0, () -> look(k).wheel(which).level() * 100, v -> {
                    Grade.Wheel now = look(k).wheel(which);
                    editGrade(k, "Grade level", g -> g.withWheel(which, new Grade.Wheel(now.x(), now.y(), v / 100)));
                }, 0));
            }
            y += 12 + size + 18;
        } else {
            y += SECTION_CLOSED;
        }

        if (section("grade_lut", "rewatch.inspector.section.grade_lut", x, y, w)) {
            y += SECTION_OPEN;
            String lut = look(k).lut();
            String problem = ColorGrade.problem(lut);
            Component lutName = lut == null ? Component.translatable("rewatch.grade.lut.none") : Component.literal(lut);
            StudioButton lutButton = add(new StudioButton(x, y, w, ROW, lutName, "folder",
                    problem != null ? StudioButton.Style.DANGER : StudioButton.Style.NORMAL,
                    b -> openLutMenu(k, b.getX(), b.getY() + ROW)).dropdown().selected(lut != null && problem == null), null, null);
            lutButton.setTooltip(Tooltip.create(problem == null ? Component.translatable("rewatch.inspector.grade_lut.tip")
                    : Component.translatable("rewatch.grade.lut.problem", problem)));
            y += ROW + 2;
            if (lut != null) {
                fields.add(new NumberField(x, y, w, "rewatch.grade.lut_strength", labelWidth("rewatch.grade.lut_strength"),
                        () -> look(k).lutStrength() * 100,
                        v -> editGrade(k, "Grade LUT strength", g -> g.withLut(g.lut(), v / 100)), 0));
                y += 18;
            }
        } else {
            y += SECTION_CLOSED;
        }
        y += 2;
    }

    private void openPresetMenu(TrackKey<Grade> k, int x, int y) {
        ContextMenu menu = new ContextMenu(x, y);
        Grade.Preset now = presetOf(look(k));
        for (Grade.Preset p : Grade.PRESETS) {
            menu.addLiteral(Component.translatable("rewatch.grade.preset." + p.id()), now == p, () -> {
                // A preset sets the look; the LUT stays as chosen.
                editGrade(k, "Grade preset", g -> p.grade().withLut(g.lut(), g.lutStrength()));
                rebuild();
            }).icon("grade", ColorGrade.swatch(p.grade(), ColorGrade.SKIN));
        }
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    private void openLutMenu(TrackKey<Grade> k, int x, int y) {
        ContextMenu menu = new ContextMenu(x, y);
        String current = look(k).lut();
        menu.addLiteral(Component.translatable("rewatch.grade.lut.none"), current == null, () -> {
            editGrade(k, "Grade LUT", g -> g.withLut(null, 1));
            rebuild();
        });
        java.util.List<String> files = ColorGrade.list();
        if (!files.isEmpty()) {
            menu.separator();
        }
        for (String f : files) {
            menu.addLiteral(Component.literal(f), f.equals(current), () -> {
                editGrade(k, "Grade LUT", g -> g.withLut(f, g.lut() == null ? 1 : g.lutStrength()));
                String problem = ColorGrade.problem(f);
                if (problem != null) {
                    flash(Component.translatable("rewatch.grade.lut.problem", problem));
                }
                rebuild();
            }).icon("grade", Theme.GRADE);
        }
        menu.separator();
        menu.addLiteral(Component.translatable("rewatch.grade.lut.open_folder"), false, ColorGrade::openFolder).icon("folder");
        if (files.isEmpty()) {
            menu.addLiteral(Component.translatable("rewatch.grade.lut.empty"), false, () -> {
            }).enabled(false);
        }
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    private void setPose(Keyframe k, CameraPose pose) {
        editor.beginEdit("Edit keyframe");
        k.pose = pose;
        editor.changed();
    }

    private void goTo(Keyframe k) {
        editor.stopPreview();
        session.seek(k.timeMs);
        session.camera().force(editor.worldPose(k));
        session.camera().release();
        session.camera().setRoll(k.pose.roll());
        session.camera().setFov(k.pose.fov());
        TrackKey<Focus> lens = editor.timeline().lens().before(k.timeMs);
        if (lens != null) {
            session.camera().setFocus(lens.value);
        }
    }

    // ------------------------------------------------------------------ focus

    /** The free camera's lens: focus, aperture and whether the blur shows while editing. */
    private void buildLensInspector() {
        title(Component.translatable("rewatch.inspector.lens"), Theme.LENS);
        int x = inspectorX() + 6, w = INSPECTOR_W - 12;
        int y = contentTop();
        y = buildFocusRows(x, y, w, () -> session.camera().focus(), f -> session.camera().setFocus(f), LIVE_FOCUS);
        small(DepthOfField.livePreview() ? "rewatch.inspector.dof_preview.on" : "rewatch.inspector.dof_preview.off", x, y, w, b -> {
            DepthOfField.setLivePreview(!DepthOfField.livePreview());
            rebuild();
        }, "rewatch.inspector.dof_preview.tip").selected(DepthOfField.livePreview());
        y += ROW + 2;
        boolean instant = ReWatchConfig.CAMERA_INSTANT_STOP.get();
        small(instant ? "rewatch.inspector.instant_stop.on" : "rewatch.inspector.instant_stop.off", x, y, w, b -> {
            ReWatchConfig.CAMERA_INSTANT_STOP.set(!ReWatchConfig.CAMERA_INSTANT_STOP.get());
            ReWatchConfig.CAMERA_INSTANT_STOP.save();
            rebuild();
        }, "rewatch.inspector.instant_stop.tip").selected(instant);
        y += ROW + 2;
        smallIcon("rewatch.inspector.add_lens_key", "key", x, y, w, b -> {
            editor.addLensKeyHere();
            lensPanel = false;
            rebuild();
        }, "rewatch.inspector.add_lens_key.tip");
    }

    /** Focus mode, click-to-focus, distance and f-stop: two rows. Returns the y below them. */
    private int buildFocusRows(int x, int y, int w, java.util.function.Supplier<Focus> get,
                               java.util.function.Consumer<Focus> set, int pickId) {
        int half = (w - 2) / 2;
        Focus now = get.get();
        String mode = now == null ? "off" : now.mode().id();
        smallIcon("rewatch.inspector.focus." + mode, "lens", x, y, half, b -> {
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
            if (next != null && next.mode() == Focus.Mode.TARGET && next.target() == null) {
                pickingFocusFor = pickId;
            }
            rebuild();
        }, "rewatch.inspector.focus.tip").selected(now != null);
        boolean picking = pickingFocusFor == pickId;
        smallIcon(picking ? "rewatch.inspector.focus_pick.cancel" : "rewatch.inspector.focus_pick", "target", x + half + 2, y, half, b -> {
            pickingFocusFor = picking ? NO_PICK : pickId;
            rebuild();
        }, "rewatch.inspector.focus_pick.tip").selected(picking);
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
        return y + 17;
    }

    // ------------------------------------------------------------------ shake

    /** Camera shake: style (off, handheld, walking, impact) and strength, then whether the camera also moves. */
    private int buildShakeRows(int x, int y, int w, TrackKey<Shake> k) {
        int half = (w - 2) / 2;
        String style = k.value == null ? "off" : k.value.style().id();
        smallIcon("rewatch.inspector.shake." + style, "shake", x, y, half, b -> {
            Shake now = k.value;
            editor.beginEdit("Edit shake");
            k.value = now == null ? Shake.handheld() : switch (now.style()) {
                case HANDHELD -> now.withStyle(Shake.Style.WALKING);
                case WALKING -> now.withStyle(Shake.Style.IMPACT);
                case IMPACT -> null;
            };
            editor.changed();
            rebuild();
        }, "rewatch.inspector.shake.tip").selected(k.value != null);
        fields.add(new NumberField(x + half + 2, y, half, "rewatch.inspector.shake_amount", 14, () ->
                k.value == null ? 0 : k.value.amount() * 100, v -> {
            editor.beginEdit("Edit shake");
            k.value = (k.value == null ? Shake.handheld() : k.value).withAmount(v / 100);
            editor.changed();
        }, 0));
        y += ROW + 2;
        if (k.value != null) {
            small(k.value.move() ? "rewatch.inspector.shake_move.on" : "rewatch.inspector.shake_move.off", x, y, w, b -> {
                editor.beginEdit("Edit shake");
                k.value = k.value.withMove(!k.value.move());
                editor.changed();
                rebuild();
            }, "rewatch.inspector.shake_move.tip").selected(k.value.move());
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

    /** The focus being picked for: a lens key's, or the free camera's. */
    @Nullable
    private Focus pickingFocus() {
        if (pickingFocusFor == LIVE_FOCUS) {
            return session.camera().focus();
        }
        TrackKey<Focus> k = editor.timeline().lens().key(pickingFocusFor);
        return k == null ? null : k.value;
    }

    /** A click in the world while picking: focus there (on the entity, in target mode). */
    private void applyFocusPick(double fx, double fy) {
        int id = pickingFocusFor;
        pickingFocusFor = NO_PICK;
        DepthOfField.Pick p = DepthOfField.pick(fx, fy);
        TrackKey<Focus> k = id == LIVE_FOCUS ? null : editor.timeline().lens().key(id);
        if (p == null || (id != LIVE_FOCUS && k == null)) {
            flash(Component.translatable("rewatch.focus.nothing"));
            rebuild();
            return;
        }
        Focus f = k != null ? k.value : session.camera().focus();
        Focus next;
        if (f != null && f.mode() == Focus.Mode.TARGET) {
            next = p.target() != null ? f.withTarget(p.target()).withDistance(p.distance()) : f.withDistance(p.distance());
        } else {
            next = f == null ? Focus.manual(p.distance()) : f.withMode(Focus.Mode.MANUAL).withDistance(p.distance());
        }
        if (k != null) {
            editor.beginEdit("Edit focus");
            k.value = next;
            editor.changed();
        } else {
            session.camera().setFocus(next);
        }
        flash(next.mode() == Focus.Mode.TARGET && p.target() == null ? Component.translatable("rewatch.focus.no_target")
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
        // On a flying ship: the ship, wherever it goes.
        UUID ship = Ships.idAt(minecraft.level, far.getLocation());
        Ships.Ship there = ship == null ? null : Ships.byId(minecraft.level, ship, 1F);
        if (there != null) {
            return Keyframe.Target.entity(ship, there.middle().x, there.middle().y, there.middle().z);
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

    @Nullable
    private TimelineWidget.EventHover pendingClip;
    private int pendingClipX;
    private int pendingClipY;

    @Override
    public void tick() {
        if (scout != null) {
            tickScout();
        }
        ActorEvents.ensure(session);
        if (builtWithoutEntity && contextMenu == null && !minecraft.mouseHandler.isLeftPressed()) {
            com.wendify.rewatch.timeline.Actor sa = editor.selectedActor();
            if (sa == null) {
                builtWithoutEntity = false;
            } else if (actorEntity(sa) != null) {
                rebuild();
            }
        }
        if (builtForPoseTime >= 0 && session.isPaused() && !session.isSeeking() && contextMenu == null
                && !minecraft.mouseHandler.isLeftPressed() && Math.round(session.timeMs()) != builtForPoseTime) {
            rebuild();
        }
        if (pendingClip != null && !session.isSeeking()) {
            TimelineWidget.EventHover ev = pendingClip;
            pendingClip = null;
            openClipMenu(ev.actor(), pendingClipX, Math.max(TOP_H, pendingClipY - 200), ActorEvents.fromYaw(ev.event()), ev.event().timeMs(),
                    ActorEvents.suggested(ev.event().kind()));
        }
        if (!selectionKey().equals(builtForSelection) || builtForTimelineCount != editor.timelines().size()
                || builtForActive != editor.activeIndex() || builtForTimelineHeight != timelineHeight()) {
            rebuild();
        }
        for (NumberField f : fields) {
            f.refresh();
        }
        TrackKey<Grade> gradeKey = editor.selectedGradeKey();
        if (gradeLook != null && gradeKey != null) {
            gradeLook.setMessage(lookName(look(gradeKey)));
        }
        if (picker != null) {
            if (picker.keyframeId >= 0 && editor.selectedId() != picker.keyframeId) {
                closePicker();
            } else {
                picker.refresh(aimedEntity(), session.isSeeking());
            }
        }
        if (!ReplaySession.isActive()) {
            onClose();
        }
    }

    private boolean playStateShown = true;

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        updateGizmo(mouseX, mouseY);
        // Keep the play button in step with the replay (it stops by itself at the end).
        boolean playing = !session.isPaused();
        if (playing != playStateShown) {
            playStateShown = playing;
            rebuild();
        }
        // Panels behind the widgets.
        g.fill(0, 0, width, TOP_H, Theme.PANEL);
        g.fill(0, TOP_H - 1, width, TOP_H, Theme.PANEL_BORDER);
        int bt = bottomTop();
        g.fill(0, bt - 1, contentRight() + 4, height, Theme.PANEL | 0xFF000000);
        g.fill(0, bt - 1, contentRight() + 4, bt, Theme.PANEL_BORDER);
        if (inspectorVisible()) {
            int ix = inspectorX();
            Theme.panel(g, ix, TOP_H + 4, INSPECTOR_W, height - TOP_H - 8);
            int barBottom = TOP_H + 4 + BAR_H;
            g.fill(ix + 1, TOP_H + 5, ix + INSPECTOR_W - 1, barBottom, Theme.PANEL_LIGHT);
            g.fill(ix + 1, barBottom, ix + INSPECTOR_W - 1, barBottom + 1, Theme.PANEL_BORDER);
            int midY = TOP_H + 4 + BAR_H / 2;
            Theme.diamond(g, ix + 9, midY, 3, inspectorTitleColor);
            int titleRight = Math.min(ix + INSPECTOR_W - 6, inspectorTitleRight);
            g.drawString(font, font.plainSubstrByWidth(inspectorTitle.getString(), titleRight - (ix + 16)), ix + 16, midY - 4,
                    Theme.TEXT, false);
        }
        for (int[] box : groups) {
            Theme.rounded(g, box[0], box[1], box[2], box[3], Theme.GROUP);
        }

        // While a menu is open, the buttons under it are not hovered (no tooltips over the menu).
        boolean menuOpen = easingMenu != null || contextMenu != null || showHelp;
        // With the entity list open, nothing else shows hover or tooltips (it would cover the list).
        boolean covered = menuOpen || picker != null;
        super.render(g, covered ? -1000 : mouseX, covered ? -1000 : mouseY, partialTick);

        for (NumberField f : fields) {
            f.renderLabel(g);
        }
        for (Label l : labels) {
            g.drawString(font, l.text(), l.x(), l.y(), Theme.TEXT_DIM, false);
        }
        for (Label l : faintLabels) {
            g.drawString(font, l.text(), l.x(), l.y(), Theme.TEXT_FAINT, false);
        }
        for (int[] d : dividers) {
            g.fill(d[0], d[1], d[0] + d[2], d[1] + 1, Theme.PANEL_BORDER);
        }
        renderInspectorBarOver(g, covered ? -1000 : mouseX, covered ? -1000 : mouseY, partialTick);
        renderInspectorScrollBar(g);
        Keyframe k = editor.selected();
        if (k != null && curveX != Integer.MIN_VALUE) {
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
            Focus f = pickingFocus();
            Component hint = Component.translatable(f != null && f.mode() == Focus.Mode.TARGET
                    ? "rewatch.focus.pick_target" : "rewatch.focus.picking");
            int hw = font.width(hint) + 16;
            int hx = (contentRight() - hw) / 2, hy = TOP_H + 30;
            Theme.panel(g, hx, hy, hw, 18);
            g.drawString(font, hint, hx + 8, hy + 5, Theme.PLAYHEAD, false);
        }
        if (toast != null && net.minecraft.Util.getMillis() < toastUntil) {
            int w = font.width(toast) + 16;
            int x = (contentRight() - w) / 2, y = TOP_H + 8;
            Theme.panel(g, x, y, w, 18);
            g.drawString(font, toast, x + 8, y + 5, Theme.TEXT, false);
        }
        if (!showHelp && editor.timeline().keyframes().isEmpty() && editor.selectedActor() == null) {
            // Centred over the picture, clear of the inspector.
            int cx = contentRight() / 2;
            int hw = Math.max(80, Math.min(360, contentRight() - 40));
            List<net.minecraft.util.FormattedCharSequence> hint = font.split(
                    Component.translatable("rewatch.editor.empty_hint"), hw);
            int hy = bt - 8 - hint.size() * 10;
            g.fill(cx - hw / 2 - 6, hy - 4, cx + hw / 2 + 6, hy + hint.size() * 10 + 2, Theme.withAlpha(0x0E1117, 0xA0));
            for (int i = 0; i < hint.size(); i++) {
                g.drawCenteredString(font, hint.get(i), cx, hy + i * 10, Theme.TEXT);
            }
        }
        if (easingMenu != null) {
            easingMenu.render(g, mouseX, mouseY);
        }
        if (picker != null) {
            picker.render(g, mouseX, mouseY);
            // Outline what would be picked: the hovered row, else the entity under the mouse in the world.
            EntityPicker.Row row = picker.hovered(mouseX, mouseY);
            UUID hover = row == null ? null : row.id();
            if (hover == null && !picker.isOver(mouseX, mouseY) && inWorld(mouseX, mouseY)) {
                DepthOfField.Pick p = DepthOfField.pick(mouseX / (double) width, mouseY / (double) height);
                hover = p == null ? null : picker.keyframeId >= 0 ? p.target() : p.entity() == null ? null : p.entity().getUUID();
            }
            editor.highlight = hover;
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
        TimelineWidget.EventHover eh = TIMELINE.eventHover();
        if (eh != null) {
            List<Component> ev = new ArrayList<>();
            ev.add(Component.translatable("rewatch.event." + eh.event().kind().name().toLowerCase(java.util.Locale.ROOT))
                    .withColor(ActorEvents.color(eh.event().kind())));
            if (!eh.event().detail().isEmpty()) {
                ev.add(Component.literal(eh.event().detail()).withColor(Theme.TEXT_DIM));
            }
            ev.add(Component.literal(ReplaySession.formatTime(eh.event().timeMs())).withColor(Theme.TEXT_DIM));
            ev.add(Component.translatable("rewatch.event.click").withColor(Theme.TEXT_FAINT));
            g.renderComponentTooltip(font, ev, mouseX, mouseY);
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
            if (k.attach != null) {
                lines.add(Component.translatable("rewatch.tooltip.attached", attachName(k.attach)).withColor(Theme.MARKER));
            }
        } else if (h.speedKey() != null) {
            lines.add(Component.literal(formatSpeed(h.speedKey().speed()) + "  @ " + ReplaySession.formatTime(h.speedKey().timeMs())).withColor(Theme.SPEED));
        } else if (h.lensKey() != null) {
            TrackKey<Focus> l = h.lensKey();
            lines.add(Component.translatable("rewatch.inspector.lens_key", ReplaySession.formatTime(l.timeMs)).withColor(Theme.LENS));
            lines.add(com.wendify.rewatch.client.ClientEvents.focusMessage(l.value).copy().withColor(Theme.TEXT_DIM));
        } else if (h.shakeKey() != null) {
            TrackKey<Shake> sk = h.shakeKey();
            lines.add(Component.translatable("rewatch.inspector.shake_key", ReplaySession.formatTime(sk.timeMs)).withColor(Theme.SHAKE));
            lines.add(sk.value == null ? Component.translatable("rewatch.inspector.shake.off").withColor(Theme.TEXT_DIM)
                    : Component.translatable("rewatch.inspector.shake." + sk.value.style().id()).append(
                    String.format(Locale.ROOT, " \u00b7 %d%%", Math.round(sk.value.amount() * 100))).withColor(Theme.TEXT_DIM));
        } else if (h.gradeKey() != null) {
            TrackKey<Grade> gk = h.gradeKey();
            lines.add(Component.translatable("rewatch.inspector.grade_key", ReplaySession.formatTime(gk.timeMs)).withColor(Theme.GRADE));
            Grade.Preset p = gk.value == null ? null : presetOf(gk.value);
            Component name = gk.value == null ? Component.translatable("rewatch.grade.preset.neutral")
                    : p == null ? Component.translatable("rewatch.grade.custom") : Component.translatable("rewatch.grade.preset." + p.id());
            if (gk.value != null && gk.value.lut() != null) {
                name = name.copy().append(" \u00b7 " + gk.value.lut());
            }
            lines.add(name.copy().withColor(Theme.TEXT_DIM));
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
                {"rewatch.help.lens_key", "L"},
                {"rewatch.help.shake_key", "H"},
                {"rewatch.help.grade_key", "G"},
                {"rewatch.help.delete", "Del"},
                {"rewatch.help.preview", "V"},
                {"rewatch.help.step", "← →  (Shift: 1 s)"},
                {"rewatch.help.jump", "Ctrl ← →"},
                {"rewatch.help.range", "I  O"},
                {"rewatch.help.undo", "Ctrl Z / Ctrl Y"},
                {"rewatch.help.zoom", "Scroll / Shift scroll"},
                {"rewatch.help.speed_key", "Ctrl + click a lane"},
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
        if (underInspectorBar(mx, my)) {
            return true;
        }
        if (button == 0 && contextMenu == null && easingMenu == null && !Screen.hasAltDown() && gizmoClick(mx, my)) {
            return true;
        }
        if (button == 0 && Screen.hasAltDown() && inWorld(mx, my) && boneDragKey() != null) {
            draggingBone = true;
            editor.beginEdit("Turn " + poseBone);
            return true;
        }
        if (picker != null) {
            if (picker.click(mx, my)) {
                return true;
            }
            if (button == 0 && inWorld(mx, my)) {
                DepthOfField.Pick p = DepthOfField.pick(mx / width, my / height);
                if (p != null && p.entity() != null && picker.keyframeId < 0 && pickerAction != null) {
                    pickerAction.accept(p.entity());
                } else if (p != null && p.entity() != null) {
                    attachTo(picker.keyframeId, p.entity());
                } else if (p != null && p.ship() != null && picker.keyframeId >= 0) {
                    Ships.Ship ship = Ships.byId(minecraft.level, p.ship(), 1F);
                    if (ship != null) {
                        attachToShip(picker.keyframeId, ship);
                    }
                } else {
                    flash(Component.translatable("rewatch.attach.missed"));
                }
                return true;
            }
            closePicker();
        }
        if (contextMenu != null) {
            ContextMenu open = contextMenu;
            boolean handled = open.click(mx, my);
            // An item may open another menu (a sub-menu): keep that one.
            if (contextMenu == open) {
                contextMenu = null;
            }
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
        if (k != null && k.easing == Easing.CUSTOM && button == 0 && curveX != Integer.MIN_VALUE) {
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
        if (button == 0 && TIMELINE.overAddLane(mx, my)) {
            openLaneMenu((int) mx, (int) my);
            return true;
        }
        if (TIMELINE.isOver(mx, my)) {
            if (button == 1) {
                openContextMenu(mx, my);
                return true;
            }
            TimelineWidget.EventHover ev = button == 0 ? TIMELINE.eventHover() : null;
            if (ev != null) {
                // Go to the moment, then offer clips once the world has caught up (the body's facing matters).
                session.seek(ev.event().timeMs());
                pendingClip = ev;
                pendingClipX = (int) mx;
                pendingClipY = (int) my;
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
        if (gizmoDragging()) {
            gizmoDrag(mx, my, dx, dy);
            return true;
        }
        if (draggingBone) {
            TrackKey<Pose> k = boneDragKey();
            if (k != null) {
                String bone = poseBone;
                Pose.Bone b = k.value.bones().getOrDefault(bone, Pose.Bone.of(0, 0, 0));
                double step = 0.6;
                // Up/down turns about X, left/right about Y (with Shift: about Z).
                Pose.Bone after = Screen.hasShiftDown()
                        ? new Pose.Bone(b.x(), b.y(), b.z() + dx * step, b.mode(), b.weight())
                        : new Pose.Bone(b.x() - dy * step, b.y() + dx * step, b.z(), b.mode(), b.weight());
                k.value = k.value.withBone(bone, after);
                editor.changed();
            }
            return true;
        }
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
        if (gizmoDragging()) {
            gizmoRelease();
            return true;
        }
        if (draggingBone) {
            draggingBone = false;
            rebuild();
            return true;
        }
        if (TIMELINE.mouseReleased()) {
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        Keyframe sel = editor.selected();
        if (lensField != null && sel != null && lensField.box.isMouseOver(mx, my) && scrollY != 0) {
            double mm = FocalLength.fromFov(sel.pose.fov()) * Math.pow(1.1, Math.signum(scrollY));
            setPose(sel, withFov(sel, FocalLength.toFov(mm)));
            rebuild();
            return true;
        }
        if (picker != null && picker.isOver(mx, my)) {
            picker.scroll(scrollY);
            return true;
        }
        if (easingMenu != null) {
            easingMenu.scroll(scrollY);
            return true;
        }
        if (contextMenu == null && scrollInspector(mx, my, scrollY)) {
            return true;
        }
        if (TIMELINE.mouseScrolled(editor, mx, my, scrollY)) {
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    /** Whether a point is over the picture (not over a panel). */
    private boolean inWorld(double mx, double my) {
        return mx < contentRight() && my > TOP_H && my < bottomTop() - 1;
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
        if (picker != null && key == GLFW.GLFW_KEY_ESCAPE) {
            closePicker();
            return true;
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
                session.togglePaused();
                return true;
            }
            case GLFW.GLFW_KEY_K -> {
                editor.addKeyframeHere();
                return true;
            }
            case GLFW.GLFW_KEY_L -> {
                editor.addLensKeyHere();
                return true;
            }
            case GLFW.GLFW_KEY_H -> {
                if (ctrl) {
                    Keyframe sel = editor.selected();
                    if (sel != null) {
                        toggleHold(sel);
                    }
                } else {
                    editor.addShakeKeyHere();
                }
                return true;
            }
            case GLFW.GLFW_KEY_G -> {
                editor.addGradeKeyHere();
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
                copy.attach = k.attach;
                editor.select(copy.id);
                editor.changed();
            }
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void onClose() {
        if (scout != null) {
            scout.restore(session);
            scout = null;
        }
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
        menu.separator();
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

    /** "+ lane": shows the lens or shake lane before it has keys. */
    private void openLaneMenu(int x, int y) {
        ContextMenu menu = new ContextMenu(x, y);
        if (!editor.lensLane()) {
            menu.add("rewatch.track.lens", () -> editor.showLensLane = true);
        }
        if (!editor.shakeLane()) {
            menu.add("rewatch.track.shake", () -> editor.showShakeLane = true);
        }
        if (!editor.gradeLane()) {
            menu.add("rewatch.track.grade", () -> editor.showGradeLane = true);
        }
        menu.add("rewatch.track.animate", () -> openAnimatePicker(y));
        menu.add("rewatch.track.new_puppet", () -> openPuppetMenu(x, y));
        menu.add("rewatch.track.voice", this::importVoice);
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    private void openContextMenu(double mx, double my) {
        TimelineWidget.Hover h = TIMELINE.hover();
        double time = h == null ? TIMELINE.msAt(mx) : h.timeMs();
        long t = Math.round(Math.round(time / 50.0) * 50.0);
        ContextMenu menu = new ContextMenu((int) mx, (int) my);
        TimelineWidget.ActorHover ah = TIMELINE.actorHover();
        if (ah != null) {
            com.wendify.rewatch.timeline.Actor actor = ah.actor();
            if (ah.key() != null) {
                editor.selectActor(actor.id, ah.key().id);
                menu.add("rewatch.menu.go_to", () -> session.seek(ah.key().timeMs));
                menu.add("rewatch.menu.delete_key", editor::deleteSelected);
            } else {
                long at = Math.round(Math.round(ah.timeMs() / 50.0) * 50.0);
                menu.add("rewatch.actor.add_pose", () -> {
                    session.seek(at);
                    editor.addPoseKeyHere(actor);
                });
                if (actor.kind == com.wendify.rewatch.timeline.Actor.Kind.RECORDED) {
                    menu.add(actor.hiddenAt(at) ? "rewatch.actor.show_here" : "rewatch.actor.hide_here", () -> {
                        session.seek(at);
                        editor.addHideKeyHere(actor);
                    });
                }
                menu.add("rewatch.actor.remove", () -> {
                    editor.beginEdit("Remove actor");
                    editor.timeline().removeActor(actor.id);
                    editor.clearSelection();
                    editor.changed();
                });
            }
            menu.fitTo(width, height);
            contextMenu = menu;
            return;
        }
        if (h != null && h.keyframe() != null) {
            Keyframe k = h.keyframe();
            editor.select(k.id);
            menu.add("rewatch.menu.go_to", () -> goTo(k));
            menu.add("rewatch.menu.update", () -> {
                editor.beginEdit("Update keyframe");
                k.pose = editor.storedPose(k.attach, session.camera().currentPose(), k.timeMs);
                editor.changed();
            });
            menu.add(k.easing == Easing.HOLD ? "rewatch.menu.hold_off" : "rewatch.menu.hold_on", () -> toggleHold(k));
            menu.add("rewatch.menu.delete_keyframe", editor::deleteSelected);
        } else if (h != null && h.speedKey() != null) {
            editor.selectSpeedKey(h.speedKey().id());
            menu.add("rewatch.menu.delete_speed", editor::deleteSelected);
        } else if (h != null && h.lensKey() != null) {
            TrackKey<Focus> l = h.lensKey();
            editor.selectLensKey(l.id);
            menu.add("rewatch.menu.lens_from_view", () -> {
                editor.beginEdit("Edit focus");
                l.value = session.camera().focus();
                editor.changed();
            });
            menu.add("rewatch.menu.delete_lens", editor::deleteSelected);
        } else if (h != null && h.shakeKey() != null) {
            editor.selectShakeKey(h.shakeKey().id);
            menu.add("rewatch.menu.delete_shake", editor::deleteSelected);
        } else if (h != null && h.gradeKey() != null) {
            editor.selectGradeKey(h.gradeKey().id);
            menu.add("rewatch.menu.delete_grade", editor::deleteSelected);
        } else {
            menu.add("rewatch.menu.seek_here", () -> session.seek(t));
            menu.add("rewatch.menu.keyframe_here", () -> editor.addKeyframeAt(t, session.camera().currentPose()));
            menu.add("rewatch.menu.lens_here", () -> {
                session.seek(t);
                editor.addLensKeyHere();
            });
            menu.add("rewatch.menu.shake_here", () -> {
                session.seek(t);
                editor.addShakeKeyHere();
            });
            menu.add("rewatch.menu.grade_here", () -> {
                session.seek(t);
                editor.addGradeKeyHere();
            });
            menu.add("rewatch.menu.speed_here", () -> {
                editor.beginEdit("Add speed key");
                SpeedKey s = editor.timeline().setSpeedKey(t, editor.timeline().speedAt(t));
                editor.selectSpeedKey(s.id());
                editor.changed();
            });
            menu.separator();
            menu.add("rewatch.menu.marker_here", () -> {
                editor.beginEdit("Add marker");
                editor.timeline().addMarker(new com.wendify.rewatch.timeline.Marker(t, "Marker " + (editor.timeline().markers().size() + 1)));
                editor.changed();
            });
        }
        menu.separator();
        menu.add("rewatch.menu.set_in", () -> editor.setIn(t));
        menu.add("rewatch.menu.set_out", () -> editor.setOut(t));
        if (editor.timeline().inMs != null || editor.timeline().outMs != null) {
            menu.add("rewatch.menu.clear_range", editor::clearRange);
        }
        menu.add("rewatch.menu.zoom_fit", () -> TIMELINE.zoomAll(session.durationMs()));
        menu.fitTo(width, height);
        contextMenu = menu;
    }

    /** The editor's pop-up menus: a {@link StudioMenu} whose rows get their icon and shortcut from the label key. */
    private final class ContextMenu {
        private final StudioMenu menu;

        ContextMenu(int x, int y) {
            menu = new StudioMenu(x, y);
        }

        void add(String key, Runnable action) {
            add(key, false, action);
        }

        void add(String key, boolean checked, Runnable action) {
            if (key.startsWith("rewatch.menu.delete")) {
                menu.separator();
            }
            StudioMenu.Item item = menu.add(Component.translatable(key), action).checked(checked);
            switch (key) {
                case "rewatch.menu.go_to" -> item.icon("eye");
                case "rewatch.menu.update" -> item.icon("camera", Theme.KEYFRAME);
                case "rewatch.menu.keyframe_here" -> item.icon("key", Theme.KEYFRAME).shortcut("K");
                case "rewatch.menu.lens_here", "rewatch.track.lens" -> item.icon("lens", Theme.LENS).shortcut(key.startsWith("rewatch.menu") ? "L" : null);
                case "rewatch.menu.lens_from_view" -> item.icon("lens", Theme.LENS);
                case "rewatch.menu.shake_here", "rewatch.track.shake" -> item.icon("shake", Theme.SHAKE).shortcut(key.startsWith("rewatch.menu") ? "H" : null);
                case "rewatch.menu.grade_here", "rewatch.track.grade" -> item.icon("grade", Theme.GRADE).shortcut(key.startsWith("rewatch.menu") ? "G" : null);
                case "rewatch.menu.speed_here" -> item.icon("speed", Theme.SPEED);
                case "rewatch.track.animate", "rewatch.actor.add_pose" -> item.icon("target", Theme.ACTOR);
                case "rewatch.track.new_puppet" -> item.icon("person", Theme.ACTOR);
                case "rewatch.track.voice" -> item.icon("sound", Theme.MOUTH);
                case "rewatch.menu.marker_here" -> item.icon("marker", Theme.MARKER);
                case "rewatch.menu.seek_here" -> item.icon("play");
                case "rewatch.menu.set_in" -> item.shortcut("I");
                case "rewatch.menu.set_out" -> item.shortcut("O");
                case "rewatch.menu.clear_range" -> item.icon("close");
                case "rewatch.menu.zoom_fit" -> item.shortcut("F");
                default -> {
                    if (key.startsWith("rewatch.menu.delete")) {
                        item.icon("trash").shortcut("Del").danger();
                    } else if (key.startsWith("rewatch.env.time")) {
                        item.icon("sun");
                    }
                }
            }
        }

        /** A row with its own text (not a translation key), no automatic icon. */
        StudioMenu.Item addLiteral(Component label, boolean checked, Runnable action) {
            return menu.add(label, action).checked(checked);
        }

        void separator() {
            menu.separator();
        }

        void fitTo(int sw, int sh) {
            menu.fitTo(sw, sh);
        }

        void render(GuiGraphics g, int mx, int my) {
            menu.render(g, mx, my);
        }

        boolean click(double mx, double my) {
            return menu.click(mx, my);
        }
    }

    /** A scrollable drop-down list of easings, each with a tiny curve preview; the current one is ticked. */
    private final class EasingMenu {
        private final int x, y;
        private final Consumer<Easing> onPick;
        @Nullable
        private final Easing current;
        private int scroll;
        private static final int ROW = 14, W = 150;

        EasingMenu(int x, int y, @Nullable Easing current, Consumer<Easing> onPick) {
            this.x = Math.min(x, EditorScreen.this.width - W - 2);
            this.y = y;
            this.current = current;
            this.onPick = onPick;
            if (current != null) {
                scroll = Math.max(0, Math.min(Easing.values().length - visibleRows(), current.ordinal() - visibleRows() / 2));
            }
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
            int h = rows * ROW + 4;
            Theme.roundedBox(g, x, y, W, h, Theme.MENU, Theme.PANEL_BORDER);
            Easing[] all = Easing.values();
            for (int i = 0; i < rows && i + scroll < all.length; i++) {
                Easing e = all[i + scroll];
                int ry = y + 2 + i * ROW;
                boolean hot = mx >= x && mx < x + W && my >= ry && my < ry + ROW;
                boolean on = e == current;
                if (hot) {
                    Theme.rounded(g, x + 2, ry, W - 6, ROW, Theme.BUTTON_HOVER);
                } else if (on) {
                    Theme.rounded(g, x + 2, ry, W - 6, ROW, Theme.SELECTED);
                }
                // Tiny curve in a dark box.
                int cx = x + 5, cw = 16, ch = 8;
                g.fill(cx - 1, ry + 2, cx + cw + 1, ry + ROW - 2, Theme.FIELD);
                for (int px = 0; px < cw; px++) {
                    double t = px / (double) (cw - 1);
                    double v = e == Easing.SMOOTH ? t * t * (3 - 2 * t) : e.apply(t, new double[] {0.42, 0, 0.58, 1});
                    int py = ry + 2 + ch - (int) Math.round(Math.max(-0.2, Math.min(1.2, v)) * ch);
                    g.fill(cx + px, py, cx + px + 1, py + 1, on ? Theme.SELECTED_TEXT : Theme.ACCENT);
                }
                g.drawString(font, e.label(), x + 27, ry + 3, on ? Theme.SELECTED_TEXT : Theme.TEXT, false);
                if (on) {
                    Icons.draw(g, "check", x + W - 19, ry + 1, 12, Theme.SELECTED_TEXT);
                }
            }
            // Scroll bar.
            if (all.length > rows) {
                int track = h - 4;
                int bar = Math.max(8, track * rows / all.length);
                int by = y + 2 + (track - bar) * scroll / (all.length - rows);
                g.fill(x + W - 3, by, x + W - 2, by + bar, Theme.TEXT_FAINT);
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
        private boolean dim;

        /** Drawn fainter: a secondary way to edit a value shown beside its main field. */
        NumberField dim() {
            dim = true;
            box.setTextColor(Theme.TEXT_DIM);
            return this;
        }

        NumberField(int x, int y, int w, String label, int labelW, DoubleSupplier getter, DoubleConsumer setter, int decimals) {
            this.label = label;
            this.getter = getter;
            this.setter = setter;
            this.decimals = decimals;
            this.labelX = x;
            this.labelY = y + 3;
            this.box = new com.wendify.rewatch.client.ui.StudioField(font, x + labelW, y, w - labelW, 13, Component.translatable(label));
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
            g.drawString(font, c, labelX, labelY, dim ? Theme.TEXT_FAINT : Theme.TEXT_DIM, false);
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
