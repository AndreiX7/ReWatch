package com.wendify.rewatch.replay;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.record.PacketCodec;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import org.jetbrains.annotations.Nullable;

/**
 * World snapshots taken during playback, compressed in memory: seeking backwards restores the nearest one and skips
 * ahead from there instead of replaying from the start. The snapshot at time zero is kept for good; others are
 * thinned out when there are too many.
 */
final class SnapshotStore {
    private static final int MAX_SNAPSHOTS = 16;

    /** {@code bodyYaws}: the way each player's and mob's body faces, by entity id, which no packet carries. */
    record Snapshot(double timeMs, long recordsRead, byte[] compressed, Int2FloatMap bodyYaws, boolean permanent) {
        @Nullable
        @SuppressWarnings({"unchecked", "rawtypes"})
        List<Packet<?>> decode(@Nullable ProtocolInfo<?> protocol) {
            if (protocol == null) {
                return null;
            }
            List<Packet<?>> out = new ArrayList<>();
            try (DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(compressed)))) {
                int count = in.readInt();
                for (int i = 0; i < count; i++) {
                    byte[] data = new byte[in.readInt()];
                    in.readFully(data);
                    var buf = Unpooled.wrappedBuffer(data);
                    try {
                        out.add((Packet<?>) ((StreamCodec) protocol.codec()).decode(buf));
                    } catch (Throwable t) {
                        ReWatch.LOGGER.debug("Snapshot packet could not be read: {}", t.toString());
                    } finally {
                        buf.release();
                    }
                }
            } catch (IOException e) {
                ReWatch.LOGGER.warn("Snapshot could not be read", e);
                return null;
            }
            return out;
        }
    }

    private final List<Snapshot> snapshots = new ArrayList<>();

    static Snapshot encode(ProtocolInfo<?> protocol, List<Packet<?>> packets, Int2FloatMap bodyYaws, double timeMs,
            long recordsRead, boolean permanent) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(1 << 20);
        int written = 0;
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes, new Deflater(1), 1 << 16))) {
            List<byte[]> encoded = new ArrayList<>(packets.size());
            for (Packet<?> p : packets) {
                try {
                    encoded.add(PacketCodec.encode(protocol, p));
                } catch (Throwable t) {
                    ReWatch.LOGGER.debug("Snapshot: could not encode {}: {}", p.getClass().getSimpleName(), t.toString());
                }
            }
            out.writeInt(encoded.size());
            for (byte[] e : encoded) {
                out.writeInt(e.length);
                out.write(e);
                written++;
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        ReWatch.LOGGER.debug("Replay snapshot at {} ms: {} packets, {} KiB", (long) timeMs, written, bytes.size() / 1024);
        return new Snapshot(timeMs, recordsRead, bytes.toByteArray(), bodyYaws, permanent);
    }

    synchronized void add(Snapshot snapshot) {
        snapshots.removeIf(s -> Math.abs(s.timeMs() - snapshot.timeMs()) < 1);
        snapshots.add(snapshot);
        snapshots.sort(Comparator.comparingDouble(Snapshot::timeMs));
        // Too many: drop every other temporary one, so they stay spread over the whole replay.
        if (snapshots.size() > MAX_SNAPSHOTS) {
            List<Snapshot> kept = new ArrayList<>();
            int temporary = 0;
            for (Snapshot s : snapshots) {
                if (s.permanent() || temporary++ % 2 == 1 || s == snapshot) {
                    kept.add(s);
                }
            }
            snapshots.clear();
            snapshots.addAll(kept);
        }
    }

    @Nullable
    synchronized Snapshot latestAtOrBefore(double timeMs) {
        Snapshot best = null;
        for (Snapshot s : snapshots) {
            if (s.timeMs() <= timeMs + 0.5) {
                best = s;
            }
        }
        return best;
    }

    synchronized int size() {
        return snapshots.size();
    }

    synchronized void clear() {
        snapshots.clear();
    }
}
