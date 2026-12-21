package com.wendify.rewatch.render;

import static org.junit.jupiter.api.Assertions.*;

import com.wendify.rewatch.render.RenderQueue.Job;
import com.wendify.rewatch.render.RenderQueue.Run;
import com.wendify.rewatch.render.RenderQueue.Status;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RenderQueueTest {
    private static RenderQueue queue(String... names) {
        RenderQueue q = new RenderQueue();
        for (int i = 0; i < names.length; i++) {
            q.add(new Job(names[i], "Main", 0, i * 1000L, i * 1000L + 500));
        }
        return q;
    }

    private static List<String> names(RenderQueue q) {
        return q.jobs().stream().map(j -> j.name).toList();
    }

    @Test
    void moveAndRemove() {
        RenderQueue q = queue("a", "b", "c");
        assertTrue(q.move(2, -1));
        assertEquals(List.of("a", "c", "b"), names(q));
        assertFalse(q.move(0, -1));
        assertFalse(q.move(2, 1));
        assertTrue(q.move(0, 1));
        assertEquals(List.of("c", "a", "b"), names(q));
        q.remove(1);
        assertEquals(List.of("c", "b"), names(q));
        q.remove(7); // out of range: nothing
        assertEquals(2, q.size());
    }

    @Test
    void outputNamesNeverCollide() {
        Set<String> onDisk = Set.of("Clip.mp4", "Clip (2).mp4");
        List<String> out = RenderQueue.outputNames(Arrays.asList("Clip", "Clip", "Other", "other", " ", null), "Rec", ".mp4",
                onDisk::contains);
        assertEquals(List.of("Clip (3).mp4", "Clip (4).mp4", "Other.mp4", "other (2).mp4", "Rec.mp4", "Rec (2).mp4"), out);
    }

    @Test
    void outputNamesForFolders() {
        List<String> out = RenderQueue.outputNames(List.of("Shot", "Shot"), "x", "", n -> false);
        assertEquals(List.of("Shot", "Shot (2)"), out);
    }

    @Test
    void resolveTabByIndexThenName() {
        Job j = new Job("x", "Shot 2", 1, 0, 10);
        assertEquals(1, RenderQueue.resolveTimeline(j, List.of("Main", "Shot 2")));
        // Moved: found by name.
        assertEquals(0, RenderQueue.resolveTimeline(j, List.of("Shot 2", "Main")));
        // Two of the same name: the one at the saved index wins.
        assertEquals(1, RenderQueue.resolveTimeline(j, List.of("Shot 2", "Shot 2")));
        // Gone.
        assertEquals(-1, RenderQueue.resolveTimeline(j, List.of("Main")));
    }

    @Test
    void runGoesThroughEveryJobAndAFailureDoesNotStopIt() {
        RenderQueue q = queue("a", "b", "c");
        Run run = new Run(q);
        q.clear(); // the run has its own copy
        assertEquals(3, run.size());
        assertEquals(-1, run.current());

        assertEquals("a", run.next().job.name);
        assertEquals(Status.RUNNING, run.currentResult().status);
        assertThrows(IllegalStateException.class, run::next);
        run.end(Status.DONE, null, 100);

        assertEquals("b", run.next().job.name);
        run.end(Status.FAILED, "ffmpeg died", 50);

        assertEquals("c", run.next().job.name);
        assertFalse(run.isOver());
        run.end(Status.DONE, null, 25);

        assertNull(run.next());
        assertTrue(run.isOver());
        assertEquals(2, run.count(Status.DONE));
        assertEquals(1, run.count(Status.FAILED));
        assertEquals("ffmpeg died", run.results().get(1).message);
        assertEquals(175, run.totalMs());
    }

    @Test
    void cancelSkipsTheRest() {
        Run run = new Run(queue("a", "b", "c", "d"));
        run.next();
        run.end(Status.DONE, null, 10);
        run.next();
        run.end(Status.CANCELLED, null, 5);
        assertNull(run.next());
        assertTrue(run.isOver());
        assertEquals(List.of(Status.DONE, Status.CANCELLED, Status.SKIPPED, Status.SKIPPED),
                run.results().stream().map(r -> r.status).toList());
    }

    @Test
    void stopWhileRunningLetsTheJobEnd() {
        Run run = new Run(queue("a", "b"));
        run.next();
        run.stop();
        assertEquals(Status.RUNNING, run.results().get(0).status);
        assertEquals(Status.SKIPPED, run.results().get(1).status);
        run.end(Status.DONE, null, 1);
        assertNull(run.next());
        assertTrue(run.isOver());
    }

    @Test
    void endNeedsARunningJobAndAnEndState() {
        Run run = new Run(queue("a"));
        assertThrows(IllegalStateException.class, () -> run.end(Status.DONE, null, 0));
        run.next();
        assertThrows(IllegalArgumentException.class, () -> run.end(Status.SKIPPED, null, 0));
        assertThrows(IllegalArgumentException.class, () -> run.end(Status.PENDING, null, 0));
    }

    @Test
    void emptyRunIsOverAtOnce() {
        Run run = new Run(new RenderQueue());
        assertNull(run.next());
        assertTrue(run.isOver());
    }

    @Test
    void jsonRoundTripAndBrokenEntries() {
        RenderQueue q = new RenderQueue();
        q.add(new Job("Intro", "Main", 0, 1000, 5000));
        q.add(new Job("Fight \"close\"", "Shot 2", 1, 6000, 9000));
        RenderQueue back = RenderQueue.fromJson(q.toJson());
        assertEquals(2, back.size());
        Job j = back.get(1);
        assertEquals("Fight \"close\"", j.name);
        assertEquals("Shot 2", j.timelineName);
        assertEquals(1, j.timelineIndex);
        assertEquals(6000, j.inMs);
        assertEquals(9000, j.outMs);

        String json = "{\"jobs\":[{\"timeline\":\"Main\",\"in\":0,\"out\":10},{\"in\":5},{\"timeline\":\"A\",\"in\":9,\"out\":3}]}";
        RenderQueue odd = RenderQueue.fromJson(json);
        assertEquals(1, odd.size());
        assertEquals("", odd.get(0).name);
        assertEquals(-1, odd.get(0).timelineIndex);
        assertTrue(RenderQueue.fromJson("[]").isEmpty());
    }
}
