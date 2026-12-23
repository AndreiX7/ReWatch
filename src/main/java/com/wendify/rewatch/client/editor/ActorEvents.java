package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.timeline.Clips.Clip;
import com.wendify.rewatch.actor.EventScanner;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.Actor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jetbrains.annotations.Nullable;

/**
 * Suggested moments for actors (hits, falls, deaths...), found by scanning the open recording once in the background.
 * They are only shown as marks on actor rows: nothing is added until the user picks a clip for one.
 */
final class ActorEvents {
    @Nullable
    private static ReplaySession scanned;
    @Nullable
    private static CompletableFuture<List<EventScanner.Event>> pending;
    private static Map<UUID, List<EventScanner.Event>> byEntity = Map.of();

    private ActorEvents() {
    }

    /** Starts the scan for this replay if it has not run yet. Cheap to call every frame. */
    static void ensure(ReplaySession session) {
        if (scanned == session) {
            if (pending != null && pending.isDone()) {
                try {
                    Map<UUID, List<EventScanner.Event>> map = new HashMap<>();
                    for (EventScanner.Event e : pending.getNow(List.of())) {
                        com.wendify.rewatch.ReWatch.LOGGER.debug("Event {} at {} ms on {} ({}): {}", e.kind(), e.timeMs(), e.entityType(),
                                e.entityUuid(), e.detail());
                        if (e.entityUuid() != null && e.kind() != EventScanner.Kind.SWING) {
                            map.computeIfAbsent(e.entityUuid(), u -> new ArrayList<>()).add(e);
                        }
                    }
                    byEntity = map;
                } catch (RuntimeException ex) {
                    byEntity = Map.of();
                }
                pending = null;
            }
            return;
        }
        scanned = session;
        byEntity = Map.of();
        try {
            pending = EventScanner.scanCurrentReplay();
        } catch (RuntimeException ex) {
            pending = null;
        }
    }

    /** The replay closed: let go of it, or its whole world stays in memory until the next one opens. */
    static void clear() {
        scanned = null;
        pending = null;
        byEntity = Map.of();
    }

    static List<EventScanner.Event> forActor(Actor a) {
        return a.kind == Actor.Kind.RECORDED ? byEntity.getOrDefault(a.entity, List.of()) : List.of();
    }

    static int color(EventScanner.Kind kind) {
        return switch (kind) {
            case DEATH -> Theme.DANGER;
            case ARROW_HIT, HURT, KNOCKBACK -> Theme.IMPACT;
            case FALL, BIG_FALL -> Theme.WARNING;
            default -> Theme.TEXT_DIM;
        };
    }

    /** For a directional clip: where the hit came from (knockback gives where it was pushed to). */
    @Nullable
    static Float fromYaw(EventScanner.Event e) {
        if (!e.hasDirection()) {
            return null;
        }
        return e.kind() == EventScanner.Kind.KNOCKBACK ? (e.yaw() + 180) % 360 : e.yaw();
    }

    /** The clips that fit an event best, best first: the clip menu lists them above the rest. */
    static java.util.List<Clip> suggested(EventScanner.Kind kind) {
        return switch (kind) {
            case ARROW_HIT -> java.util.List.of(Clip.FALL_FLAT, Clip.FLINCH);
            case KNOCKBACK -> java.util.List.of(Clip.KNOCKED_BACK, Clip.FLINCH);
            case HURT -> java.util.List.of(Clip.FLINCH, Clip.KNOCKED_BACK);
            case DEATH -> java.util.List.of(Clip.DEATH_FALL, Clip.FALL_FLAT);
            case FALL -> java.util.List.of(Clip.KNEEL, Clip.GET_UP);
            case BIG_FALL -> java.util.List.of(Clip.FALL_FLAT, Clip.GET_UP);
            default -> java.util.List.of();
        };
    }
}
