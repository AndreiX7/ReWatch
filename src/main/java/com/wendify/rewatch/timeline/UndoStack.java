package com.wendify.rewatch.timeline;

import java.util.ArrayDeque;
import java.util.Deque;
import org.jetbrains.annotations.Nullable;

/**
 * Undo and redo for a timeline, by whole snapshots (timelines are small). Call {@link #push} with the state as it was
 * <em>before</em> each edit; {@link #undo} returns the state to restore.
 */
public final class UndoStack {
    private static final int LIMIT = 256;

    private record Entry(String json, String description) {
    }

    private final Deque<Entry> undo = new ArrayDeque<>();
    private final Deque<Entry> redo = new ArrayDeque<>();

    public void push(Timeline before, String description) {
        undo.push(new Entry(TimelineJson.writeOne(before), description));
        while (undo.size() > LIMIT) {
            undo.removeLast();
        }
        redo.clear();
    }

    public boolean canUndo() {
        return !undo.isEmpty();
    }

    public boolean canRedo() {
        return !redo.isEmpty();
    }

    @Nullable
    public String undoDescription() {
        return undo.isEmpty() ? null : undo.peek().description();
    }

    @Nullable
    public String redoDescription() {
        return redo.isEmpty() ? null : redo.peek().description();
    }

    /** Returns the timeline to switch to, or null when there is nothing to undo. */
    @Nullable
    public Timeline undo(Timeline current) {
        if (undo.isEmpty()) {
            return null;
        }
        Entry e = undo.pop();
        redo.push(new Entry(TimelineJson.writeOne(current), e.description()));
        return restore(e.json(), current);
    }

    @Nullable
    public Timeline redo(Timeline current) {
        if (redo.isEmpty()) {
            return null;
        }
        Entry e = redo.pop();
        undo.push(new Entry(TimelineJson.writeOne(current), e.description()));
        return restore(e.json(), current);
    }

    private static Timeline restore(String json, Timeline current) {
        Timeline t = TimelineJson.readOne(json);
        // Versions only ever grow, so caches keyed on the version never mistake the restored state for a cached one.
        while (t.version() <= current.version()) {
            t.touch();
        }
        return t;
    }

    public void clear() {
        undo.clear();
        redo.clear();
    }
}
