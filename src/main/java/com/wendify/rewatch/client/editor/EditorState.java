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
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.ActorKeys;
import com.wendify.rewatch.timeline.Pose;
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
    /** The selected actor (its row), and a key on one of its lanes (or -1 for the actor itself). */
    private int selectedActor = -1;
    private int selectedActorKey = -1;
    private int selectedVoice = -1;
    /** Effect lanes shown on the timeline even before they have keys (the "+ lane" button). */
    public boolean showLensLane, showShakeLane, showGradeLane;
    private boolean previewing;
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
        ActorEvents.clear();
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

    // ------------------------------------------------------------------ render queue (see render/QueueRunner)

    /**
     * Makes another tab the active one while the render queue exports it, without clearing undo or the selection and
     * without marking the project changed: the queue switches back to the user's tab when it ends.
     */
    public void showForExport(int index) {
        if (index >= 0 && index < timelines.size()) {
            active = index;
            evaluator = new PathEvaluator(timeline());
        }
    }

    // ------------------------------------------------------------------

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
        } else if (selectedVoice >= 0 && selectedVoice() != null) {
            beginEdit("Delete voice line");
            timeline().removeVoice(selectedVoice);
            selectedVoice = -1;
            changed();
        } else if (selectedActorKey >= 0 && selectedActor() != null) {
            beginEdit("Delete actor key");
            Actor a = selectedActor();
            a.pose().remove(selectedActorKey);
            a.hidden().remove(selectedActorKey);
            a.move().remove(selectedActorKey);
            a.mouth().remove(selectedActorKey);
            a.look().remove(selectedActorKey);
            ActorKeys.removeExtra(a, selectedActorKey);
            selectedActorKey = -1;
            changed();
        } else if (selectedActor >= 0 && selectedActor() != null) {
            beginEdit("Remove actor");
            timeline().removeActor(selectedActor);
            selectedActor = -1;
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
        if (t.voice(selectedVoice) == null) {
            selectedVoice = -1;
        }
        Actor a = t.actor(selectedActor);
        if (a == null) {
            selectedActor = -1;
            selectedActorKey = -1;
        } else if (a.key(selectedActorKey) == null && ActorKeys.extraKey(a, selectedActorKey) == null) {
            selectedActorKey = -1;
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
        selectedActor = -1;
        selectedActorKey = -1;
        selectedVoice = -1;
    }

    @Nullable
    public com.wendify.rewatch.timeline.VoiceLine selectedVoice() {
        return selectedVoice < 0 ? null : timeline().voice(selectedVoice);
    }

    public void selectVoice(int id) {
        clearSelection();
        selectedVoice = id;
    }

    // ------------------------------------------------------------------ actors

    /** The actor whose curve lane is open (-1: none), the part it shows and which of its sliders. */
    private int curveActor = -1;
    private String curveBone = "head";
    private int curveControl;

    public boolean curveShown(Actor a) {
        return a != null && a.id == curveActor;
    }

    public void showCurve(@Nullable Actor a) {
        curveActor = a == null ? -1 : a.id;
    }

    public String curveBone() {
        return curveBone;
    }

    public void setCurveBone(String bone) {
        if (bone != null && !bone.equals(curveBone)) {
            curveBone = bone;
            curveControl = 0;
        }
    }

    public int curveControl() {
        return curveControl;
    }

    public void setCurveControl(int i) {
        curveControl = i;
    }

    public void cycleCurveControl() {
        curveControl++;
    }

    @Nullable
    public Actor selectedActor() {
        return selectedActor < 0 ? null : timeline().actor(selectedActor);
    }

    /** The selected key on the selected actor's lanes, or null. */
    @Nullable
    public TrackKey<?> selectedActorKey() {
        Actor a = selectedActor();
        if (a == null || selectedActorKey < 0) {
            return null;
        }
        TrackKey<?> k = a.key(selectedActorKey);
        return k != null ? k : ActorKeys.extraKey(a, selectedActorKey);
    }

    public void selectActor(int actorId, int keyId) {
        clearSelection();
        selectedActor = actorId;
        selectedActorKey = keyId;
    }

    /** Starts animating an entity (or selects it if it already is). */
    public Actor animate(java.util.UUID entity, String name) {
        Actor existing = timeline().actorFor(entity);
        if (existing != null) {
            selectActor(existing.id, -1);
            return existing;
        }
        beginEdit("Animate " + name);
        Actor a = timeline().addActor(entity, Actor.Kind.RECORDED, name);
        selectActor(a.id, -1);
        changed();
        return a;
    }

    /** Adds a pose key at the playhead, carrying on the pose there (standing as recorded when there is none). */
    public TrackKey<Pose> addPoseKeyHere(Actor a) {
        long t = Math.round(session.timeMs());
        beginEdit(a.pose().at(t) != null ? "Update pose key" : "Add pose key");
        TrackKey<Pose> before = a.pose().before(t);
        Pose carry = before != null && before.value != null ? before.value : Pose.NEUTRAL;
        TrackKey<Pose> k = a.pose().set(t, carry);
        selectActor(a.id, k.id);
        changed();
        return k;
    }

    /**
     * Adds a Move key at the playhead: at a given place, or (null) where the puppet is along its lane there. Returns
     * null when there is nowhere to put it.
     */
    @Nullable
    public TrackKey<com.wendify.rewatch.timeline.Xform> addMoveKeyHere(Actor a, @Nullable com.wendify.rewatch.timeline.Xform at) {
        long t = Math.round(session.timeMs());
        com.wendify.rewatch.timeline.Xform place = at != null ? at : com.wendify.rewatch.timeline.MoveBlend.at(a.move().keys(), t);
        if (place == null) {
            return null;
        }
        beginEdit(a.move().at(t) != null ? "Update move key" : "Add move key");
        TrackKey<com.wendify.rewatch.timeline.Xform> k = a.move().set(t, place);
        selectActor(a.id, k.id);
        changed();
        return k;
    }

    /**
     * Puts a clip on the actor's Animation lane from the playhead, as ordinary keys, replacing the pose keys inside
     * the clip's span. Returns the first key's id.
     */
    public int insertClip(Actor a, com.wendify.rewatch.timeline.Clips.Clip clip, double width, double height, boolean limbs,
            com.wendify.rewatch.timeline.Clips.Side from) {
        return insertClipAt(a, clip, Math.round(session.timeMs()), width, height, limbs, from);
    }

    public int insertClipAt(Actor a, com.wendify.rewatch.timeline.Clips.Clip clip, long start, double width, double height, boolean limbs,
            com.wendify.rewatch.timeline.Clips.Side from) {
        com.wendify.rewatch.timeline.PoseBlend.Frame f = com.wendify.rewatch.timeline.PoseBlend.at(a.pose().keys(), start);
        com.wendify.rewatch.timeline.Pose startPose = null;
        TrackKey<com.wendify.rewatch.timeline.Pose> before = a.pose().before(start);
        if (f != null && before != null) {
            startPose = before.value;
        }
        java.util.List<com.wendify.rewatch.timeline.Clips.Step> steps = com.wendify.rewatch.timeline.Clips.build(clip, startPose, width, height, limbs, from);
        long end = start + steps.get(steps.size() - 1).offsetMs();
        beginEdit("Clip: " + clip.id());
        a.pose().keys().stream().filter(k -> k.timeMs >= start && k.timeMs <= end).map(k -> k.id).toList()
                .forEach(a.pose()::remove);
        int first = -1;
        for (com.wendify.rewatch.timeline.Clips.Step st : steps) {
            TrackKey<com.wendify.rewatch.timeline.Pose> k = a.pose().set(start + st.offsetMs(), st.pose());
            k.easing = st.easing();
            if (first < 0) {
                first = k.id;
            }
        }
        selectActor(a.id, first);
        changed();
        return first;
    }

    /**
     * Moves a voice line, taking its speaker's mouth keys inside the line along (so lip sync stays on the words).
     * Call inside an edit.
     */
    public void moveVoice(com.wendify.rewatch.timeline.VoiceLine v, long newStart) {
        long delta = newStart - v.startMs;
        if (delta == 0) {
            return;
        }
        Actor speaker = v.speaker(timeline());
        if (speaker != null) {
            long from = v.startMs, to = v.endMs();
            java.util.List<TrackKey<com.wendify.rewatch.timeline.MouthShape>> moving = speaker.mouth().keys().stream()
                    .filter(k -> k.timeMs >= from && k.timeMs <= to).toList();
            // Keys already where the line lands give way to the moving ones.
            long newFrom = newStart, newTo = newStart + v.lengthMs;
            speaker.mouth().keys().stream().filter(k -> !moving.contains(k) && k.timeMs >= newFrom && k.timeMs <= newTo)
                    .map(k -> k.id).toList().forEach(speaker.mouth()::remove);
            for (TrackKey<com.wendify.rewatch.timeline.MouthShape> k : moving) {
                k.timeMs = Math.max(0, k.timeMs + delta);
            }
            speaker.mouth().sort();
        }
        v.startMs = newStart;
        changed();
    }

    /** Adds a look key at the playhead (null look: hand the head back to the game). */
    public TrackKey<com.wendify.rewatch.timeline.Look> addLookKeyHere(Actor a, @Nullable com.wendify.rewatch.timeline.Look look) {
        long t = Math.round(session.timeMs());
        beginEdit("Add look key");
        TrackKey<com.wendify.rewatch.timeline.Look> k = a.look().set(t, look);
        selectActor(a.id, k.id);
        changed();
        return k;
    }

    /** Adds a mouth key at the playhead: open when the mouth is closed there, else closed. */
    public TrackKey<com.wendify.rewatch.timeline.MouthShape> addMouthKeyHere(Actor a) {
        long t = Math.round(session.timeMs());
        com.wendify.rewatch.timeline.MouthShape now = a.mouthAt(t);
        beginEdit("Add mouth key");
        TrackKey<com.wendify.rewatch.timeline.MouthShape> k = a.mouth().set(t, now == null || now == com.wendify.rewatch.timeline.MouthShape.CLOSED
                ? com.wendify.rewatch.timeline.MouthShape.OPEN : com.wendify.rewatch.timeline.MouthShape.CLOSED);
        k.easing = com.wendify.rewatch.timeline.Easing.HOLD;
        selectActor(a.id, k.id);
        changed();
        return k;
    }

    /**
     * Fills the mouth lane with talking from the playhead for a while (a varied, natural-looking pattern), replacing
     * the mouth keys in that stretch; ends closed.
     */
    public void addTalking(Actor a, long durationMs, long seed) {
        long start = Math.round(session.timeMs());
        long end = start + durationMs;
        beginEdit("Talk");
        a.mouth().keys().stream().filter(k -> k.timeMs >= start && k.timeMs <= end).map(k -> k.id).toList()
                .forEach(a.mouth()::remove);
        java.util.Random rnd = new java.util.Random(seed);
        com.wendify.rewatch.timeline.MouthShape last = null;
        long t = start;
        while (t < end) {
            double r = rnd.nextDouble();
            com.wendify.rewatch.timeline.MouthShape s = r < 0.32 ? com.wendify.rewatch.timeline.MouthShape.HALF
                    : r < 0.62 ? com.wendify.rewatch.timeline.MouthShape.OPEN : r < 0.76 ? com.wendify.rewatch.timeline.MouthShape.ROUND
                    : com.wendify.rewatch.timeline.MouthShape.CLOSED;
            if (s != last) {
                a.mouth().set(t, s).easing = com.wendify.rewatch.timeline.Easing.HOLD;
                last = s;
            }
            // Syllables of 80 to 180 ms, with an occasional pause between words.
            t += 80 + rnd.nextInt(100) + (s == com.wendify.rewatch.timeline.MouthShape.CLOSED && rnd.nextDouble() < 0.4 ? 150 : 0);
        }
        a.mouth().set(end, com.wendify.rewatch.timeline.MouthShape.CLOSED).easing = com.wendify.rewatch.timeline.Easing.HOLD;
        changed();
    }

    /**
     * Writes lip-sync mouth keys for a voice line onto its speaker's Mouth lane, replacing the mouth keys the line
     * covers. Key times are relative to the start of the file.
     */
    public int lipSync(com.wendify.rewatch.timeline.VoiceLine v, Actor speaker, java.util.List<com.wendify.rewatch.timeline.LipSync.Key> keys) {
        beginEdit("Lip sync");
        return writeLipSync(v, speaker, keys);
    }

    /**
     * Lip syncs a line onto its speaker with the line's own settings (and speech filter), from the decoded file.
     * {@code undoStep} false keeps it inside the edit already open (a slider being dragged). Returns the key count, or
     * -1 when the line has no speaker or its file cannot be read.
     */
    public int lipSyncLine(com.wendify.rewatch.timeline.VoiceLine v, boolean undoStep) {
        Actor who = v.speaker(timeline());
        com.wendify.rewatch.timeline.WavReader.Audio audio = com.wendify.rewatch.actor.VoiceAssets.load(v);
        if (who == null || audio == null) {
            return -1;
        }
        float[] mono = audio.mono();
        if (v.voiceFilter) {
            mono = com.wendify.rewatch.timeline.LipSync.voiceBand(mono, audio.sampleRate());
        }
        java.util.List<com.wendify.rewatch.timeline.LipSync.Key> keys =
                com.wendify.rewatch.timeline.LipSync.analyse(mono, audio.sampleRate(), v.lipSettings());
        if (undoStep) {
            beginEdit("Lip sync");
        }
        v.lipSynced = true;
        return writeLipSync(v, who, keys);
    }

    /** Removes the mouth keys a line covers from an actor (its speaker before a change). */
    public void clearLineMouth(com.wendify.rewatch.timeline.VoiceLine v, Actor a) {
        long from = v.startMs, to = v.endMs();
        a.mouth().keys().stream().filter(k -> k.timeMs >= from && k.timeMs <= to).map(k -> k.id).toList()
                .forEach(a.mouth()::remove);
    }

    private int writeLipSync(com.wendify.rewatch.timeline.VoiceLine v, Actor speaker, java.util.List<com.wendify.rewatch.timeline.LipSync.Key> keys) {
        long from = v.startMs, to = v.endMs();
        clearLineMouth(v, speaker);
        int n = 0;
        for (com.wendify.rewatch.timeline.LipSync.Key k : keys) {
            long at = v.startMs + k.timeMs() - v.trimStartMs;
            if (at < from || at > to) {
                continue;
            }
            speaker.mouth().set(at, k.shape()).easing = com.wendify.rewatch.timeline.Easing.HOLD;
            n++;
        }
        speaker.mouth().set(to, com.wendify.rewatch.timeline.MouthShape.CLOSED).easing = com.wendify.rewatch.timeline.Easing.HOLD;
        changed();
        return n;
    }

    /** Adds a hide (or show) key at the playhead, the opposite of what is there now. */
    public TrackKey<Boolean> addHideKeyHere(Actor a) {
        long t = Math.round(session.timeMs());
        boolean hide = !a.hiddenAt(t);
        beginEdit(hide ? "Hide entity" : "Show entity");
        TrackKey<Boolean> k = a.hidden().set(t, hide);
        k.easing = com.wendify.rewatch.timeline.Easing.HOLD;
        selectActor(a.id, k.id);
        changed();
        return k;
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

    /**
     * Turns on the path view: the screen shows the camera path at the playhead whether paused, scrubbing or playing
     * (playing follows the speed track). Play and pause stay as they are.
     */
    public void startPreview() {
        if (!timeline().keyframes().isEmpty()) {
            previewing = true;
        }
    }

    /** Back to the free camera (left where the path had it). */
    public void stopPreview() {
        if (previewing) {
            previewing = false;
            session.camera().release();
            session.setSpeed(1.0);
        }
    }

    /** Every client tick: while the path view plays, follows the speed track. */
    public void tick() {
        if (previewing && timeline().keyframes().isEmpty()) {
            stopPreview();
        }
        if (previewing && !session.isPaused()) {
            session.setSpeed(timeline().speedAt(session.timeMs()));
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
            String json = TimelineJson.write(new TimelineJson.Project(timelines, active));
            backupOldFormat(json);
            Files.writeString(file, json, StandardCharsets.UTF_8);
            dirty = false;
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not save {}", file.getFileName(), e);
        }
    }

    /**
     * The first time a 0.1 timeline is saved with actors in it, keeps the old file beside it (.bak): ReWatch 0.1 would
     * drop the actors if it saved the file again, so the user can go back.
     */
    private void backupOldFormat(String json) {
        if (!(json.contains("\"actors\"") || json.contains("\"voices\"")) || !Files.exists(file)) {
            return;
        }
        try {
            String old = Files.readString(file, StandardCharsets.UTF_8);
            Path bak = file.resolveSibling(RecordingFiles.baseName(session.file()) + RecordingFiles.TIMELINE_BACKUP_SUFFIX);
            if (!old.contains("\"actors\"") && !old.contains("\"voices\"") && !Files.exists(bak)) {
                Files.writeString(bak, old, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not back up {}", file.getFileName(), e);
        }
    }

    public boolean isDirty() {
        return dirty;
    }

    public static Minecraft mc() {
        return Minecraft.getInstance();
    }
}
