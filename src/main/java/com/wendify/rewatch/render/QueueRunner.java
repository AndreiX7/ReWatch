package com.wendify.rewatch.render;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.client.editor.EditorState;
import com.wendify.rewatch.client.editor.QueueSummaryScreen;
import com.wendify.rewatch.format.RecordingFiles;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Timeline;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * Renders a {@link RenderQueue} job after job with one set of video settings. For each job it makes the job's tab the
 * editor's active one and sets that tab's range to the job's, starts an {@link ExportJob}, and moves on when the export
 * tells it that it ended (a failed job is recorded and the queue goes on; a cancelled one stops it). At the end the
 * user's tab and every tab's range are put back and the summary screen opens.
 */
public final class QueueRunner {
    @Nullable
    private static QueueRunner running;

    private final Minecraft mc = Minecraft.getInstance();
    private final EditorState editor;
    private final RenderQueue.Run run;
    private final List<String> outputs;
    private final ExportSettings settings;
    private final ExportSettings.Encoder encoder;
    @Nullable
    private final Path ffmpeg;
    private final Path folder;
    /** What is put back at the end: the user's tab and every tab's own range. */
    private final int savedActive;
    private final List<Timeline> savedTabs = new ArrayList<>();
    private final List<Long[]> savedRanges = new ArrayList<>();
    private long jobStarted;

    private QueueRunner(EditorState editor, RenderQueue queue, ExportSettings settings, ExportSettings.Encoder encoder,
            @Nullable Path ffmpeg, Path folder, String fallbackName) {
        this.editor = editor;
        this.run = new RenderQueue.Run(queue);
        this.settings = settings;
        this.encoder = encoder;
        this.ffmpeg = ffmpeg;
        this.folder = folder;
        String ext = encoder == ExportSettings.Encoder.PNG ? "" : ".mp4";
        List<String> bases = new ArrayList<>();
        for (RenderQueue.Job j : queue.jobs()) {
            bases.add(RecordingFiles.sanitize(j.name.isBlank() ? fallbackName + " - " + j.timelineName : j.name.trim()));
        }
        this.outputs = RenderQueue.outputNames(bases, RecordingFiles.sanitize(fallbackName), ext,
                name -> Files.exists(folder.resolve(name)));
        this.savedActive = editor.activeIndex();
        for (Timeline t : editor.timelines()) {
            savedTabs.add(t);
            savedRanges.add(new Long[] {t.inMs, t.outMs});
        }
    }

    public static boolean isRunning() {
        return running != null;
    }

    /** Stops the queue: the job rendering now is cancelled and the rest are skipped. */
    public static void stopAll() {
        if (running != null) {
            running.run.stop();
            ExportJob.cancelRunning();
        }
    }

    /** Starts rendering the queue; the export screen closes as the first job begins. */
    public static void start(RenderQueue queue, ExportSettings settings, ExportSettings.Encoder encoder, @Nullable Path ffmpeg,
            Path folder, String fallbackName) {
        if (running != null || ExportJob.isRunning()) {
            throw new IllegalStateException("An export is already running");
        }
        if (queue.isEmpty()) {
            throw new IllegalStateException("The queue is empty");
        }
        EditorState editor = EditorState.get();
        // Saved first, so nothing the queue changes for a moment can end up in the file.
        editor.saveNow();
        QueueRunner r = new QueueRunner(editor, queue, settings, encoder, ffmpeg, folder, fallbackName);
        running = r;
        r.next();
    }

    private void next() {
        RenderQueue.Result job;
        while ((job = run.next()) != null) {
            jobStarted = Util.getMillis();
            int index = run.current();
            job.output = outputs.get(index);
            if (ReplaySession.current() != editor.session() || !editor.session().isLoaded()) {
                run.end(RenderQueue.Status.FAILED, "The replay was closed", 0);
                run.stop();
                continue;
            }
            List<String> names = editor.timelines().stream().map(t -> t.name).toList();
            int tab = RenderQueue.resolveTimeline(job.job, names);
            if (tab < 0) {
                run.end(RenderQueue.Status.FAILED,
                        Component.translatable("rewatch.export.queue.no_tab", job.job.timelineName).getString(), 0);
                continue;
            }
            editor.showForExport(tab);
            Timeline t = editor.timeline();
            t.inMs = job.job.inMs;
            t.outMs = job.job.outMs;
            String label = Component.translatable("rewatch.export.queue.progress", index + 1, run.size()).getString();
            try {
                ExportJob.start(settings, encoder, folder.resolve(job.output), ffmpeg, label, this::ended);
                return; // ended() carries on
            } catch (Exception e) {
                ReWatch.LOGGER.error("Could not start queued export {}", job.output, e);
                restoreRange(tab);
                run.end(RenderQueue.Status.FAILED, String.valueOf(e.getMessage()), Util.getMillis() - jobStarted);
            }
        }
        finishAll();
    }

    private void ended(ExportJob.Outcome outcome, @Nullable Path output, @Nullable String message) {
        RenderQueue.Result r = run.currentResult();
        if (r == null || r.status != RenderQueue.Status.RUNNING) {
            return;
        }
        if (output != null) {
            r.output = output.getFileName().toString();
        }
        restoreRange(editor.activeIndex());
        run.end(switch (outcome) {
            case DONE -> RenderQueue.Status.DONE;
            case FAILED -> RenderQueue.Status.FAILED;
            case CANCELLED -> RenderQueue.Status.CANCELLED;
        }, message, Util.getMillis() - jobStarted);
        next();
    }

    /** Puts a tab's own range back after its job. */
    private void restoreRange(int tab) {
        if (tab < 0 || tab >= editor.timelines().size()) {
            return;
        }
        Timeline t = editor.timelines().get(tab);
        int i = savedTabs.indexOf(t);
        if (i >= 0) {
            t.inMs = savedRanges.get(i)[0];
            t.outMs = savedRanges.get(i)[1];
        }
    }

    private void finishAll() {
        running = null;
        for (int i = 0; i < savedTabs.size(); i++) {
            savedTabs.get(i).inMs = savedRanges.get(i)[0];
            savedTabs.get(i).outMs = savedRanges.get(i)[1];
        }
        editor.showForExport(savedActive);
        ReWatch.LOGGER.info("Render queue finished: {} done, {} failed, {} cancelled, {} skipped",
                run.count(RenderQueue.Status.DONE), run.count(RenderQueue.Status.FAILED),
                run.count(RenderQueue.Status.CANCELLED), run.count(RenderQueue.Status.SKIPPED));
        if (ReplaySession.isActive()) {
            mc.setScreen(new QueueSummaryScreen(run, folder));
        }
    }

    // ------------------------------------------------------------------ the saved queue

    /** The recording's saved queue, or an empty one. */
    public static RenderQueue load(Path recording) {
        Path file = RecordingFiles.queueFile(recording);
        if (Files.exists(file)) {
            try {
                return RenderQueue.fromJson(Files.readString(file, StandardCharsets.UTF_8));
            } catch (Exception e) {
                ReWatch.LOGGER.warn("Could not read {}", file.getFileName(), e);
            }
        }
        return new RenderQueue();
    }

    /** Saves the queue beside the recording; an empty queue removes the file. */
    public static void save(Path recording, RenderQueue queue) {
        Path file = RecordingFiles.queueFile(recording);
        try {
            if (queue.isEmpty()) {
                Files.deleteIfExists(file);
            } else {
                Files.writeString(file, queue.toJson(), StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            ReWatch.LOGGER.warn("Could not save {}", file.getFileName(), e);
        }
    }
}
