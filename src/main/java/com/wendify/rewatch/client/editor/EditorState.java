package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.format.RecordingMeta;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Attach;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Marker;
import com.wendify.rewatch.timeline.PathEvaluator;
import com.wendify.rewatch.timeline.Focus;
import com.wendify.rewatch.timeline.Grade;
import com.wendify.rewatch.timeline.Shake;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.TrackKey;
import com.wendify.rewatch.timeline.TimelineJson;
import com.wendify.rewatch.timeline.UndoStack;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

/**
 * The camera timelines of the open replay and everything the editor does to them: keyframes, selection, undo, the
 * path preview and saving. Saved next to the recording as {@code <name>.timeline.json}, automatically.
 */
public final class EditorState {
    @Nullable
    private static EditorState current;

    private final ReplaySession session;
    private final Path file;
    private final List<Timeline> timelines = new ArrayList<>();
    private int active;
    private PathEvaluator evaluator;
    private final UndoStack undo = new UndoStack();
    private int selectedKeyframe = -1;
    private int selectedSpeedKey = -1;
    private int selectedLensKey = -1;
    private int selectedShakeKey = -1;
    private int selectedGradeKey = -1;
    /** Effect lanes shown on the timeline even before they have keys (the "+ lane" button). */
    public boolean showLensLane, showShakeLane, showGradeLane;
    private boolean previewing;
    private long previewEnd;
    private boolean dirty;
    private long lastChange;
    /** Snap keyframe drags to whole ticks. */
    public boolean snapToTicks = true;
    /** Show the camera path in the world. */
    public boolean showPath = true;

    private EditorState(ReplaySession session) {
        this.session = session;
        this.file = RecordingFiles.timelineFile(session.file());
        load();
        this.evaluator = new PathEvaluator(timeline());
    }

    public static EditorState get() {
        ReplaySession session = ReplaySession.current();
        if (session == null) {
            throw new IllegalStateException("No replay open");
        }
        if (current == null || current.session != session) {
            current = new EditorState(session);
        }
        return current;
    }

    @Nullable
    public static EditorState currentOrNull() {
        ReplaySession session = ReplaySession.current();
        return session == null ? null : get();
    }

    public static void closed() {
        if (current != null) {
            current.saveNow();
            current = null;
        }
    }

    private void load() {
        timelines.clear();
        if (Files.exists(file)) {
            try {
                TimelineJson.Project project = TimelineJson.read(Files.readString(file, StandardCharsets.UTF_8));
                timelines.addAll(project.timelines());
                active = Math.max(0, Math.min(timelines.size() - 1, project.active()));
            } catch (Exception e) {
                ReWatch.LOGGER.warn("Could not read {}; starting a new timeline", file.getFileName(), e);
            }
        }
        if (timelines.isEmpty()) {
            timelines.add(new Timeline());
            active = 0;
        }
        // Markers dropped while recording show on every timeline.
        RecordingMeta meta = session.meta();
        for (Timeline t : timelines) {
            for (RecordingMeta.MarkerEntry m : meta.markers) {
                boolean has = t.markers().stream().anyMatch(x -> x.timeMs() == m.timeMs);
                if (!has) {
                    t.markers().add(new Marker(m.timeMs, m.name));
                }
            }
        }
    }

    public ReplaySession session() {
        return session;
    }

    public Timeline timeline() {
        return timelines.get(active);
    }

    public List<Timeline> timelines() {
        return timelines;
    }

    public int activeIndex() {
        return active;
    }

    public void switchTo(int index) {
        if (index >= 0 && index < timelines.size()) {
            active = index;
            evaluator = new PathEvaluator(timeline());
            clearSelection();
            undo.clear();
            changed();
        }
    }

    public void newTimeline(String name) {
        Timeline t = new Timeline();
        t.name = name;
        timelines.add(t);
        switchTo(timelines.size() - 1);
    }

    public void duplicateTimeline() {
        Timeline t = timeline().copy();
        t.name = timeline().name + " copy";
        timelines.add(t);
        switchTo(timelines.size() - 1);
    }

    public void deleteTimeline() {
        if (timelines.size() <= 1) {
            return;
        }
        timelines.remove(active);
        switchTo(Math.max(0, active - 1));
    }

    public PathEvaluator evaluator() {
        if (evaluator.timeline() != timeline()) {
            evaluator = new PathEvaluator(timeline());
        }
        return evaluator;
    }

    // ------------------------------------------------------------------ editing (each records an undo step)

    /** Call before every change, with a few words describing it ("Move keyframe"). */
    public void beginEdit(String description) {
        undo.push(timeline(), description);
    }

    public void changed() {
        timeline().touch();
        dirty = true;
        lastChange = Util.getMillis();
    }

    public Keyframe addKeyframeHere() {
        return addKeyframeAt(Math.round(session.timeMs()), session.camera().currentPose());
    }

    /**
     * Adds (or updates) a keyframe from a camera pose in the world. It stays on the entity its neighbour is attached
     * to (the one it replaces, else the one before it), so a shot riding a minecart keeps riding it.
     */
    public Keyframe addKeyframeAt(long t, CameraPose world) {
        Keyframe existing = timeline().keyframeAt(t);
        Keyframe from = existing != null ? existing : timeline().previousKeyframe(t);
        Attach attach = from != null ? from.attach : null;
        beginEdit(existing != null ? "Update keyframe" : "Add keyframe");
        Keyframe k = timeline().addKeyframe(t, storedPose(attach, world, t));
        k.attach = attach;
        selectedKeyframe = k.id;
        changed();
        return k;
    }

    /** The entity whose box is drawn in the world (hovered in the entity list). */
    @Nullable
    public UUID highlight;

    /** Where an attached keyframe's entity is at a time: as seen in the replay, else where it was when attached. */
    @Nullable
    public double[] anchorOf(Attach attach, double timeMs) {
        return PathEvaluator.anchorFor(attach, timeMs, session.locator(1F));
    }

    /** A keyframe's camera pose in the world at its own time. */
    public CameraPose worldPose(Keyframe k) {
        if (k.attach == null) {
            return k.pose;
        }
        double[] anchor = PathEvaluator.heldAnchor(k.attach, k.timeMs, session.locator(1F));
        if (anchor == null) {
            return k.pose;
        }
        double[] v = {k.pose.x(), k.pose.y(), k.pose.z(), k.pose.yaw(), k.pose.pitch(), k.pose.roll()};
        Attach.toWorld(anchor, k.attach.turn(), v);
        return new CameraPose(v[0], v[1], v[2], (float) PathEvaluator.wrapDegrees(v[3]), (float) v[4], (float) v[5], k.pose.fov());
    }

    /** A camera pose in the world as a keyframe at that time stores it: an offset from its entity when attached. */
    public CameraPose storedPose(@Nullable Attach attach, CameraPose world, double timeMs) {
        if (attach == null) {
            return world;
        }
        double[] anchor = anchorOf(attach, timeMs);
        return anchor == null ? world : Attach.toLocal(anchor, attach.turn(), world);
    }

    /** Attaches a keyframe to another entity or setting (or detaches it, with null), keeping where its camera is. */
    public void remount(Keyframe k, @Nullable Attach next) {
        CameraPose world = worldPose(k);
        k.attach = next;
        k.pose = storedPose(next, world, k.timeMs);
    }

    public void deleteSelected() {
        if (selectedKeyframe >= 0 && timeline().keyframe(selectedKeyframe) != null) {
            beginEdit("Delete keyframe");
            timeline().removeKeyframe(selectedKeyframe);
            selectedKeyframe = -1;
            changed();
        } else if (selectedSpeedKey >= 0) {
            beginEdit("Delete speed key");
            timeline().removeSpeedKey(selectedSpeedKey);
            selectedSpeedKey = -1;
            changed();
        } else if (selectedLensKey >= 0) {
            beginEdit("Delete lens key");
            timeline().lens().remove(selectedLensKey);
            selectedLensKey = -1;
            changed();
        } else if (selectedShakeKey >= 0) {
            beginEdit("Delete shake key");
            timeline().shake().remove(selectedShakeKey);
            selectedShakeKey = -1;
            changed();
        } else if (selectedGradeKey >= 0) {
            beginEdit("Delete grade key");
            timeline().grade().remove(selectedGradeKey);
            selectedGradeKey = -1;
            changed();
        }
    }

    public void undo() {
        Timeline restored = undo.undo(timeline());
        if (restored != null) {
            replaceActive(restored);
        }
    }

    public void redo() {
        Timeline restored = undo.redo(timeline());
        if (restored != null) {
            replaceActive(restored);
        }
    }

    public boolean canUndo() {
        return undo.canUndo();
    }

    public boolean canRedo() {
        return undo.canRedo();
    }

    @Nullable
    public String undoDescription() {
        return undo.undoDescription();
    }

    private void replaceActive(Timeline t) {
        timelines.set(active, t);
        evaluator = new PathEvaluator(t);
        if (t.keyframe(selectedKeyframe) == null) {
            selectedKeyframe = -1;
        }
        if (t.lens().key(selectedLensKey) == null) {
            selectedLensKey = -1;
        }
        if (t.shake().key(selectedShakeKey) == null) {
            selectedShakeKey = -1;
        }
        if (t.grade().key(selectedGradeKey) == null) {
            selectedGradeKey = -1;
        }
        dirty = true;
        lastChange = Util.getMillis();
    }

    public void setIn(long t) {
        beginEdit("Set start");
        timeline().inMs = t;
        if (timeline().outMs != null && timeline().outMs <= t) {
            timeline().outMs = null;
        }
        changed();
    }

    public void setOut(long t) {
        beginEdit("Set end");
        timeline().outMs = t;
        if (timeline().inMs != null && timeline().inMs >= t) {
            timeline().inMs = null;
        }
        changed();
    }

    public void clearRange() {
        beginEdit("Clear range");
        timeline().inMs = null;
        timeline().outMs = null;
        changed();
    }

    public void addMarker(String name) {
        beginEdit("Add marker");
        timeline().addMarker(new Marker(Math.round(session.timeMs()), name));
        changed();
    }

    // ------------------------------------------------------------------ selection

    @Nullable
    public Keyframe selected() {
        return selectedKeyframe < 0 ? null : timeline().keyframe(selectedKeyframe);
    }

    public int selectedId() {
        return selectedKeyframe;
    }

    public void select(int keyframeId) {
        clearSelection();
        selectedKeyframe = keyframeId;
    }

    public void clearSelection() {
        selectedKeyframe = -1;
        selectedSpeedKey = -1;
        selectedLensKey = -1;
        selectedShakeKey = -1;
        selectedGradeKey = -1;
    }

    public int selectedSpeedKey() {
        return selectedSpeedKey;
    }

    public void selectSpeedKey(int id) {
        clearSelection();
        selectedSpeedKey = id;
    }

    @Nullable
    public TrackKey<Focus> selectedLensKey() {
        return selectedLensKey < 0 ? null : timeline().lens().key(selectedLensKey);
    }

    public void selectLensKey(int id) {
        clearSelection();
        selectedLensKey = id;
    }

    @Nullable
    public TrackKey<Shake> selectedShakeKey() {
        return selectedShakeKey < 0 ? null : timeline().shake().key(selectedShakeKey);
    }

    public void selectShakeKey(int id) {
        clearSelection();
        selectedShakeKey = id;
    }

    /** Whether the lens lane is on the timeline: it has keys, or the user added it. */
    public boolean lensLane() {
        return showLensLane || !timeline().lens().isEmpty();
    }

    public boolean shakeLane() {
        return showShakeLane || !timeline().shake().isEmpty();
    }

    @Nullable
    public TrackKey<Grade> selectedGradeKey() {
        return selectedGradeKey < 0 ? null : timeline().grade().key(selectedGradeKey);
    }

    public void selectGradeKey(int id) {
        clearSelection();
        selectedGradeKey = id;
    }

    public boolean gradeLane() {
        return showGradeLane || !timeline().grade().isEmpty();
    }

    /**
     * Adds (or selects) a grade key at the playhead with the look there, so it can be changed from that point on. The
     * first key starts from the cinematic look, so it shows at once.
     */
    public TrackKey<Grade> addGradeKeyHere() {
        long t = Math.round(session.timeMs());
        TrackKey<Grade> existing = timeline().grade().at(t);
        if (existing != null) {
            selectGradeKey(existing.id);
            return existing;
        }
        beginEdit("Add grade key");
        Grade look;
        if (timeline().grade().isEmpty()) {
            Grade.Preset cinematic = Grade.preset("cinematic");
            look = cinematic == null ? Grade.NEUTRAL : cinematic.grade();
        } else {
            Grade.Frame f = Grade.along(timeline().grade().keys(), t);
            boolean a = f.weightA() >= f.weightB();
            String lut = a ? f.lutA() : f.lutB();
            look = f.grade().withLut(lut, lut == null ? 1 : a ? f.weightA() : f.weightB());
        }
        TrackKey<Grade> k = timeline().grade().set(t, look);
        selectGradeKey(k.id);
        changed();
        return k;
    }

    /** Adds (or updates) a lens key at the playhead with the free camera's focus. */
    public TrackKey<Focus> addLensKeyHere() {
        long t = Math.round(session.timeMs());
        beginEdit(timeline().lens().at(t) != null ? "Update lens key" : "Add lens key");
        Focus live = session.camera().focus();
        TrackKey<Focus> before = timeline().lens().before(t);
        TrackKey<Focus> k = timeline().lens().set(t, live != null ? live
                : before != null && before.value != null ? before.value : Focus.manual(Focus.DEFAULT_DISTANCE));
        selectLensKey(k.id);
        changed();
        return k;
    }

    /** Adds a shake key at the playhead, carrying on the lasting shake there (handheld when there is none). */
    public TrackKey<Shake> addShakeKeyHere() {
        long t = Math.round(session.timeMs());
        beginEdit("Add shake key");
        Shake carry = null;
        for (TrackKey<Shake> o : timeline().shake().keys()) {
            if (o.timeMs <= t && (o.value == null || o.value.style() != Shake.Style.IMPACT)) {
                carry = o.value;
            }
        }
        TrackKey<Shake> k = timeline().shake().set(t, carry != null ? carry : Shake.handheld());
        selectShakeKey(k.id);
        changed();
        return k;
    }

    // ------------------------------------------------------------------ path preview

    public boolean isPreviewing() {
        return previewing;
    }

    /** Plays the replay with the camera on the path, from the current time (or the range start) to the range end. */
    public void startPreview() {
        Timeline t = timeline();
        if (t.keyframes().isEmpty()) {
            return;
        }
        long start = t.rangeStart();
        long end = t.rangeEnd(session.durationMs());
        double now = session.timeMs();
        if (now < start || now >= end - 50) {
            session.seek(start);
        }
        previewEnd = end;
        previewing = true;
        session.setPaused(false);
    }

    public void stopPreview() {
        if (previewing) {
            previewing = false;
            session.camera().release();
            session.setSpeed(1.0);
            session.setPaused(true);
        }
    }

    /** Every client tick: follows the speed track and stops at the end of the range. */
    public void tick() {
        if (previewing) {
            double now = session.timeMs();
            session.setSpeed(timeline().speedAt(now));
            if (now >= previewEnd) {
                stopPreview();
            }
        }
        if (dirty && Util.getMillis() - lastChange > 1500) {
            saveNow();
        }
    }

    /** Every frame while previewing: the camera pose for this frame's replay time. */
    @Nullable
    public CameraPose poseAt(double replayMs, float partialTick) {
        return evaluator().evaluate(replayMs, session.locator(partialTick));
    }

    // ------------------------------------------------------------------ saving

    public void saveNow() {
        if (!dirty) {
            return;
        }
        try {
            Files.writeString(file, TimelineJson.write(new TimelineJson.Project(timelines, active)), StandardCharsets.UTF_8);
            dirty = false;
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not save {}", file.getFileName(), e);
        }
    }

    public boolean isDirty() {
        return dirty;
    }

    public static Minecraft mc() {
        return Minecraft.getInstance();
    }
}
