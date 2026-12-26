package com.wendify.rewatch.replay;

import com.wendify.rewatch.format.PacketRecord;
import com.wendify.rewatch.format.PacketStream;
import com.wendify.rewatch.format.RecordingReader;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.network.VarLong;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.neoforged.neoforge.network.payload.ClientboundCustomSetTimePayload;
import org.jetbrains.annotations.Nullable;

/**
 * Which tick the recorded server was at, by replay time. Messages do not arrive evenly: a busy server sends some late
 * and the next ones close together. The server tells its game time once a second; evened out over a few seconds this
 * gives a clock that runs smoothly.
 */
public final class ServerClock {
    /** How far around a moment the clock is evened out. */
    private static final double WINDOW_MS = 6000;
    private static final double TICK_MS = 50;
    /** A server whose clock is this many ticks beside the evened-out one was lagging, not just a little late. */
    private static final double LAG_TICKS = 4;

    private final double[] times;
    private final double[] ticks;
    /** The times at which the server lagged. */
    private final double[] lags;

    /**
     * @param times when the server's game time arrived, in order
     * @param ticks the game time that arrived
     */
    ServerClock(double[] times, double[] ticks) {
        this.times = times;
        this.ticks = ticks;
        this.lags = IntStream.range(0, times.length).filter(i -> Math.abs(at(times[i]) - ticks[i]) > LAG_TICKS)
                .mapToDouble(i -> times[i]).toArray();
    }

    /**
     * How the server tells its game time: what stands in front of it in the message, and how the number is written.
     * NeoForge servers have their own message for it.
     */
    record Message(byte[] start, boolean packed) {
        /** @return null if the packet does not tell the time */
        @Nullable
        static Message of(Packet<?> packet, byte[] data) {
            if (packet instanceof ClientboundSetTimePacket) {
                return new Message(Arrays.copyOf(data, data.length - 2 * Long.BYTES), false);
            }
            if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ClientboundCustomSetTimePayload time) {
                int behind = VarLong.getByteSize(time.gameTime()) + VarLong.getByteSize(time.dayTime()) + 1 + 2 * Float.BYTES;
                return new Message(Arrays.copyOf(data, data.length - behind), true);
            }
            return null;
        }

        /** NeoForge servers send one plain message while a player joins, and only their own kind after that. */
        boolean isBetterThan(@Nullable Message other) {
            return other == null || packed && !other.packed;
        }

        /** @return the game time, or -1 for another message */
        long time(byte[] data) {
            if (data.length < start.length + Long.BYTES || !Arrays.equals(data, 0, start.length, start, 0, start.length)) {
                return -1;
            }
            ByteBuf buf = Unpooled.wrappedBuffer(data, start.length, data.length - start.length);
            return packed ? VarLong.read(buf) : buf.readLong();
        }
    }

    static ServerClock read(RecordingReader reader, Message message) throws IOException {
        List<double[]> found = new ArrayList<>();
        try (PacketStream.Reader packets = reader.openPackets()) {
            PacketRecord record;
            while ((record = packets.next()) != null) {
                long tick = record.phase() == PacketRecord.PHASE_PLAY ? message.time(record.data()) : -1;
                // Everything from before the recording started arrives at once and says nothing about time.
                if (tick >= 0 && record.timeMs() > 0 && (found.isEmpty() || tick > found.getLast()[1])) {
                    found.add(new double[] {record.timeMs(), tick});
                }
            }
        }
        return new ServerClock(found.stream().mapToDouble(f -> f[0]).toArray(), found.stream().mapToDouble(f -> f[1]).toArray());
    }

    boolean isEmpty() {
        return times.length == 0;
    }

    /**
     * Whether the evened-out clock can be trusted at that time. A server that hangs or is frozen loses ticks or makes up
     * for them later, and the clock is wrong for as long as that is within the time it is evened out over.
     */
    public boolean isSteady(double timeMs) {
        int next = Arrays.binarySearch(lags, timeMs);
        if (next >= 0) {
            return false;
        }
        next = -next - 1;
        return (next == lags.length || lags[next] - timeMs >= WINDOW_MS) && (next == 0 || timeMs - lags[next - 1] >= WINDOW_MS);
    }

    /** The tick whose messages arrived at that time, as unevenly as they came. */
    public double arriving(double timeMs) {
        int after = Arrays.binarySearch(times, timeMs);
        if (after >= 0) {
            return ticks[after];
        }
        after = -after - 1;
        if (after == 0) {
            return ticks[0] + (timeMs - times[0]) / TICK_MS;
        }
        if (after == times.length) {
            return ticks[after - 1] + (timeMs - times[after - 1]) / TICK_MS;
        }
        double part = (timeMs - times[after - 1]) / (times[after] - times[after - 1]);
        return ticks[after - 1] + part * (ticks[after] - ticks[after - 1]);
    }

    /** The tick at that time on the evened-out clock: a straight line through the times around it. */
    public double at(double timeMs) {
        double weight = 0;
        double time = 0;
        double tick = 0;
        int first = Arrays.binarySearch(times, timeMs - WINDOW_MS);
        first = first < 0 ? -first - 1 : first;
        int end = first;
        for (; end < times.length && times[end] < timeMs + WINDOW_MS; end++) {
            double w = weight(times[end] - timeMs);
            weight += w;
            time += w * (times[end] - timeMs);
            tick += w * (ticks[end] - ticks[first]);
        }
        if (end - first < 3) {
            return arriving(timeMs);
        }
        time /= weight;
        tick /= weight;
        double spread = 0;
        double both = 0;
        for (int i = first; i < end; i++) {
            double w = weight(times[i] - timeMs);
            double t = times[i] - timeMs - time;
            spread += w * t * t;
            both += w * t * (ticks[i] - ticks[first] - tick);
        }
        double perMs = spread < 1 ? 1 / TICK_MS : both / spread;
        return ticks[first] + tick - perMs * time;
    }

    private static double weight(double distanceMs) {
        double part = Math.abs(distanceMs) / WINDOW_MS;
        double w = 1 - part * part * part;
        return Math.max(w * w * w, 1e-9);
    }
}
