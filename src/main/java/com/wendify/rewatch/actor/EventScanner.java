package com.wendify.rewatch.actor;

import com.wendify.rewatch.format.RecordingReader;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.ProtocolInfo;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds moments in a recording that an actor might want a clip for (hits, arrow hits, knockback, deaths, falls,
 * explosions, swings). These are only <em>suggestions</em> for the editor's event markers: nothing here touches the
 * timeline.
 *
 * <p>The scan reads the recording's packet stream from a file of its own on a background thread, so it never blocks
 * the game and does not disturb the replay that is playing. Only the few packet kinds that matter are decoded (see
 * {@link EventScannerPackets}); the analysis itself is {@link EventScannerCore}.
 */
public final class EventScanner {
    private static final Logger LOGGER = LoggerFactory.getLogger("ReWatch/EventScanner");
    private static final AtomicInteger THREADS = new AtomicInteger();

    private EventScanner() {
    }

    public enum Kind {
        /** Any damage that is not one of the more specific kinds below. */
        HURT,
        /** Hit by an arrow, spectral arrow or trident (from a damage event, or "probable" from an arrow vanishing next to it). */
        ARROW_HIT,
        /** Pushed by a hit (a motion packet right after damage). */
        KNOCKBACK,
        /** Death (entity event 3, the player's combat kill, or "probably died": removed right after a hit). */
        DEATH,
        /** Fall damage, with the height in the detail when it could be measured. */
        FALL,
        /** A fall of {@value EventScannerCore#BIG_FALL_BLOCKS} blocks or more, or a deadly one. */
        BIG_FALL,
        /** An explosion; not tied to an entity ({@code entityId} -1). */
        EXPLOSION,
        /** An arm swing (attack, use, place). */
        SWING
    }

    /**
     * One suggested event.
     *
     * @param timeMs      when, in recording milliseconds
     * @param entityId    the entity's id in the recording (-1 for {@link Kind#EXPLOSION}); ids can be reused after a
     *                    dimension change, so match actors by {@code entityUuid}
     * @param entityUuid  null when the entity was never introduced by an add-entity packet
     * @param detail      a short human-readable note ("arrow by skeleton", "fell 12.5 blocks")
     * @param entityType  registry id of the entity type ("minecraft:player"), null when unknown
     * @param yaw         a world direction in Minecraft yaw degrees [0, 360) (0 = towards +Z, 90 = towards -X), NaN when
     *                    unknown. For HURT / ARROW_HIT: the direction the hit came <em>from</em>, seen from the entity.
     *                    For KNOCKBACK: the direction the entity was pushed towards.
     * @param sourceUuid  who did it (attacker, or the shooter of the arrow), when known
     */
    public record Event(long timeMs, Kind kind, int entityId, @Nullable UUID entityUuid, String detail,
                        @Nullable String entityType, float yaw, @Nullable UUID sourceUuid) {
        public Event(long timeMs, Kind kind, int entityId, @Nullable UUID entityUuid, String detail) {
            this(timeMs, kind, entityId, entityUuid, detail, null, Float.NaN, null);
        }

        public boolean hasDirection() {
            return !Float.isNaN(yaw);
        }

        Event with(Kind newKind, String newDetail) {
            return new Event(timeMs, newKind, entityId, entityUuid, newDetail, entityType, yaw, sourceUuid);
        }
    }

    /**
     * Scans the replay that is open now. Call on the render thread (it reads the replay's play protocol there); the
     * scan itself runs in the background. Fails the future if no replay is in the play phase.
     */
    public static CompletableFuture<List<Event>> scanCurrentReplay() {
        com.wendify.rewatch.replay.ReplaySession session = com.wendify.rewatch.replay.ReplaySession.current();
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (session == null || listener == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("No replay is open"));
        }
        ProtocolInfo<?> protocol = listener.getConnection().getInboundProtocol();
        return scan(session.file(), protocol);
    }

    /**
     * Scans a recording file in the background. {@code playProtocol} must be a clientbound PLAY protocol bound to the
     * recording's registries (the replay connection's inbound protocol while the replay is in the world). The future
     * can be cancelled; the scan then stops at the next packet.
     */
    public static CompletableFuture<List<Event>> scan(Path recording, ProtocolInfo<?> playProtocol) {
        if (playProtocol.id() != ConnectionProtocol.PLAY) {
            return CompletableFuture.failedFuture(new IllegalStateException("Need the play protocol, not " + playProtocol.id()));
        }
        CompletableFuture<List<Event>> future = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            long started = System.nanoTime();
            try (RecordingReader reader = new RecordingReader(recording)) {
                List<Event> events = EventScannerPackets.scan(reader, playProtocol, future::isDone);
                LOGGER.info("Found {} events in {} in {} ms", events.size(), recording.getFileName(),
                        (System.nanoTime() - started) / 1_000_000);
                future.complete(events);
            } catch (Throwable t) {
                LOGGER.warn("Scanning {} for events failed", recording.getFileName(), t);
                future.completeExceptionally(t);
            }
        }, "ReWatch event scan #" + THREADS.incrementAndGet());
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY + 1);
        thread.start();
        return future;
    }
}
