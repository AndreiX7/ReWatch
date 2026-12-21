package com.wendify.rewatch.render;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import org.jetbrains.annotations.Nullable;

/**
 * A list of exports to render one after another: each names a timeline tab, a replay time range and an output name.
 * The video settings (size, frame rate, encoder, quality) are shared by the whole queue and come from the export
 * screen when the queue starts. Saved beside the recording as {@code <name>.queue.json} (see {@link #toJson()}).
 *
 * <p>Pure: no Minecraft, so the ordering, naming and run bookkeeping can be unit tested.
 */
public final class RenderQueue {
    /** One queued export. The tab is found by name first, then by its index when it was added. */
    public static final class Job {
        public String name;
        public String timelineName;
        public int timelineIndex;
        public long inMs;
        public long outMs;

        public Job(String name, String timelineName, int timelineIndex, long inMs, long outMs) {
            this.name = name;
            this.timelineName = timelineName;
            this.timelineIndex = timelineIndex;
            this.inMs = inMs;
            this.outMs = outMs;
        }

        public Job copy() {
            return new Job(name, timelineName, timelineIndex, inMs, outMs);
        }

        public long lengthMs() {
            return Math.max(0, outMs - inMs);
        }
    }

    private final List<Job> jobs = new ArrayList<>();

    public List<Job> jobs() {
        return java.util.Collections.unmodifiableList(jobs);
    }

    public int size() {
        return jobs.size();
    }

    public boolean isEmpty() {
        return jobs.isEmpty();
    }

    public Job get(int i) {
        return jobs.get(i);
    }

    public void add(Job job) {
        jobs.add(job);
    }

    public void remove(int i) {
        if (i >= 0 && i < jobs.size()) {
            jobs.remove(i);
        }
    }

    public void clear() {
        jobs.clear();
    }

    /** Moves a job one place up (delta -1) or down (+1); returns false if it is already at that end. */
    public boolean move(int i, int delta) {
        int j = i + delta;
        if (i < 0 || i >= jobs.size() || j < 0 || j >= jobs.size()) {
            return false;
        }
        Job a = jobs.get(i);
        jobs.set(i, jobs.get(j));
        jobs.set(j, a);
        return true;
    }

    /**
     * Which of the project's tabs a job renders: the one at its saved index if the name still matches, else the first
     * tab with that name, else -1 (the tab was deleted or renamed).
     */
    public static int resolveTimeline(Job job, List<String> tabNames) {
        if (job.timelineIndex >= 0 && job.timelineIndex < tabNames.size() && tabNames.get(job.timelineIndex).equals(job.timelineName)) {
            return job.timelineIndex;
        }
        return tabNames.indexOf(job.timelineName);
    }

    // ------------------------------------------------------------------ output names

    /**
     * File names for every job, none overwriting another or an existing file: a name already taken (by an earlier job
     * or on disk) gets " (2)", " (3)" ... before the extension, as a single export does. Blank names use the fallback.
     *
     * @param ext ".mp4", or "" for a folder of PNG frames
     * @param exists whether a file of that full name (with extension) is already there
     */
    public static List<String> outputNames(List<String> bases, String fallback, String ext, Predicate<String> exists) {
        List<String> out = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        for (String raw : bases) {
            String base = raw == null || raw.isBlank() ? fallback : raw.trim();
            String name = base + ext;
            for (int n = 2; taken.contains(name.toLowerCase(Locale.ROOT)) || exists.test(name); n++) {
                name = base + " (" + n + ")" + ext;
            }
            taken.add(name.toLowerCase(Locale.ROOT));
            out.add(name);
        }
        return out;
    }

    // ------------------------------------------------------------------ a run

    public enum Status {
        PENDING, RUNNING, DONE, FAILED, CANCELLED, SKIPPED;

        public boolean finished() {
            return this != PENDING && this != RUNNING;
        }
    }

    /** What happened to one job of a run. */
    public static final class Result {
        public final Job job;
        public Status status = Status.PENDING;
        /** The output file's name, once known. */
        @Nullable
        public String output;
        @Nullable
        public String message;
        public long tookMs;

        Result(Job job) {
            this.job = job;
        }
    }

    /**
     * One pass through the queue: the jobs (copied, so editing the queue does not change a run), each job's status, and
     * which one is rendering. Jobs go PENDING, then RUNNING, then DONE / FAILED / CANCELLED; cancelling stops the run and
     * marks the jobs not yet started SKIPPED. A failed job does not stop the run.
     */
    public static final class Run {
        private final List<Result> results = new ArrayList<>();
        private int current = -1;
        private boolean stopped;

        public Run(RenderQueue queue) {
            for (Job j : queue.jobs) {
                results.add(new Result(j.copy()));
            }
        }

        public List<Result> results() {
            return java.util.Collections.unmodifiableList(results);
        }

        public int size() {
            return results.size();
        }

        /** The running job's index, or -1 before the first and after the last. */
        public int current() {
            return current;
        }

        @Nullable
        public Result currentResult() {
            return current >= 0 && current < results.size() ? results.get(current) : null;
        }

        /** Starts the next job and returns it, or null when the run is over. */
        @Nullable
        public Result next() {
            Result now = currentResult();
            if (now != null && now.status == Status.RUNNING) {
                throw new IllegalStateException("Job " + (current + 1) + " is still running");
            }
            if (stopped) {
                current = -1;
                return null;
            }
            current++;
            if (current >= results.size()) {
                current = -1;
                return null;
            }
            Result r = results.get(current);
            r.status = Status.RUNNING;
            return r;
        }

        /** Ends the running job: DONE or FAILED carry on to the next job, CANCELLED stops the run. */
        public void end(Status status, @Nullable String message, long tookMs) {
            Result r = currentResult();
            if (r == null || r.status != Status.RUNNING) {
                throw new IllegalStateException("No job is running");
            }
            if (!status.finished() || status == Status.SKIPPED) {
                throw new IllegalArgumentException("A job ends as done, failed or cancelled, not " + status);
            }
            r.status = status;
            r.message = message;
            r.tookMs = tookMs;
            if (status == Status.CANCELLED) {
                stop();
            }
        }

        /** Stops after the running job: everything not started yet is skipped. */
        public void stop() {
            stopped = true;
            for (Result r : results) {
                if (r.status == Status.PENDING) {
                    r.status = Status.SKIPPED;
                }
            }
        }

        public boolean isOver() {
            return results.stream().allMatch(r -> r.status.finished());
        }

        public int count(Status status) {
            return (int) results.stream().filter(r -> r.status == status).count();
        }

        public long totalMs() {
            return results.stream().mapToLong(r -> r.tookMs).sum();
        }
    }

    // ------------------------------------------------------------------ saving

    public String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonArray list = new JsonArray();
        for (Job j : jobs) {
            JsonObject o = new JsonObject();
            o.addProperty("name", j.name);
            o.addProperty("timeline", j.timelineName);
            o.addProperty("timelineIndex", j.timelineIndex);
            o.addProperty("in", j.inMs);
            o.addProperty("out", j.outMs);
            list.add(o);
        }
        root.add("jobs", list);
        return new GsonBuilder().setPrettyPrinting().create().toJson(root);
    }

    /** Reads a saved queue; unknown or broken entries are left out rather than failing the whole file. */
    public static RenderQueue fromJson(String json) {
        RenderQueue q = new RenderQueue();
        JsonElement parsed = JsonParser.parseString(json);
        if (!parsed.isJsonObject() || !parsed.getAsJsonObject().has("jobs")) {
            return q;
        }
        for (JsonElement e : parsed.getAsJsonObject().getAsJsonArray("jobs")) {
            try {
                JsonObject o = e.getAsJsonObject();
                long in = o.get("in").getAsLong(), out = o.get("out").getAsLong();
                if (out <= in) {
                    continue;
                }
                q.add(new Job(o.has("name") ? o.get("name").getAsString() : "", o.get("timeline").getAsString(),
                        o.has("timelineIndex") ? o.get("timelineIndex").getAsInt() : -1, in, out));
            } catch (RuntimeException ignored) {
                // a hand-edited entry that does not make sense
            }
        }
        return q;
    }
}
