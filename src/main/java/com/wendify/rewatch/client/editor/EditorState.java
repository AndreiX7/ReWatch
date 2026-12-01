package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.format.RecordingMeta;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Marker;
import com.wendify.rewatch.timeline.PathEvaluator;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.TimelineJson;
import com.wendify.rewatch.timeline.UndoStack;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
            selectedKeyframe = -1;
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
        long t = Math.round(session.timeMs());
        CameraPose pose = session.camera().currentPose();
        Keyframe existing = timeline().keyframeAt(t);
        beginEdit(existing != null ? "Update keyframe" : "Add keyframe");
        Keyframe k = timeline().addKeyframe(t, pose);
        k.focus = session.camera().focus();
        if (existing == null) {
            // Lasting shake carries on into a new keyframe; a jolt does not repeat.
            com.wendify.rewatch.timeline.Shake inherited = null;
            for (Keyframe o : timeline().keyframes()) {
                if (o.timeMs < t && (o.shake == null || o.shake.style() != com.wendify.rewatch.timeline.Shake.Style.IMPACT)) {
                    inherited = o.shake;
                }
            }
            k.shake = inherited;
        }
        selectedKeyframe = k.id;
        changed();
        return k;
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
        selectedKeyframe = keyframeId;
        selectedSpeedKey = -1;
    }

    public int selectedSpeedKey() {
        return selectedSpeedKey;
    }

    public void selectSpeedKey(int id) {
        selectedSpeedKey = id;
        selectedKeyframe = -1;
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
        return evaluator().evaluate(replayMs, id -> session.locate(id, partialTick));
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
