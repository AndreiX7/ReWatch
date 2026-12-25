package com.wendify.rewatch.record;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.format.PacketRecord;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import org.jetbrains.annotations.Nullable;

/**
 * Called for every packet the client receives (see {@code ConnectionMixin}), on the network thread.
 * <p>
 * It always keeps the configuration packets of the current connection (registries, tags, enabled features, mod
 * channel setup): a recording started mid-session needs them to rebuild the world later, and they are only sent when
 * joining. While a recording runs, it also hands every packet to the {@link Recorder}.
 * <p>
 * With auto-record on, it also keeps what mods send right after joining. On a fast server those messages are here before
 * the recording can start, and nothing else brings them back: Create, for one, sends its trains and tracks only once.
 */
public final class PacketTap {
    private static final Object LOCK = new Object();
    @Nullable
    private static volatile Connection ignored;
    @Nullable
    private static Connection cacheOwner;
    private static boolean cacheComplete;
    private static final List<byte[]> configCache = new ArrayList<>();
    private static final List<byte[]> joinMessages = new ArrayList<>();
    /** The connection whose join messages are still being kept. */
    @Nullable
    private static volatile Connection joining;
    private static long encodeFailures;

    private PacketTap() {
    }

    /** The playback connection is never recorded. */
    public static void ignore(@Nullable Connection connection) {
        ignored = connection;
    }

    public static void onReceive(Connection connection, Packet<?> packet) {
        if (connection.getReceiving() != PacketFlow.CLIENTBOUND || connection == ignored) {
            return;
        }
        ProtocolInfo<?> protocol = connection.getInboundProtocol();
        if (protocol == null) {
            return;
        }
        ConnectionProtocol phase = protocol.id();
        if (phase != ConnectionProtocol.CONFIGURATION && phase != ConnectionProtocol.PLAY) {
            return;
        }
        Recorder recorder = Recorder.active();
        boolean record = recorder != null && recorder.isFor(connection) && recorder.wants(packet);
        boolean cache = phase == ConnectionProtocol.CONFIGURATION;
        boolean keep = !record && !cache && connection == joining && packet instanceof ClientboundCustomPayloadPacket;
        if (!record && !cache && !keep) {
            return;
        }
        List<byte[]> encoded = encodeAll(protocol, packet);
        if (encoded.isEmpty()) {
            if (recorder != null && record) {
                recorder.countSkipped();
            }
            return;
        }
        if (cache) {
            synchronized (LOCK) {
                if (connection != cacheOwner || cacheComplete) {
                    configCache.clear();
                    cacheOwner = connection;
                    cacheComplete = false;
                }
                configCache.addAll(encoded);
                if (packet instanceof ClientboundFinishConfigurationPacket) {
                    cacheComplete = true;
                    joinMessages.clear();
                    joining = autoRecords(connection) ? connection : null;
                }
            }
        }
        if (keep) {
            synchronized (LOCK) {
                if (connection == joining) {
                    joinMessages.addAll(encoded);
                }
            }
        }
        if (record) {
            byte p = PacketCodec.phaseOf(protocol);
            for (byte[] bytes : encoded) {
                recorder.onPacket(p, bytes);
            }
        }
    }

    private static boolean autoRecords(Connection connection) {
        return connection.isMemoryConnection() ? ReWatchConfig.AUTO_RECORD_SINGLEPLAYER.get() : ReWatchConfig.AUTO_RECORD_MULTIPLAYER.get();
    }

    /** What mods sent between joining and now, in order. Nothing more is kept afterwards. */
    public static List<byte[]> takeJoinMessages(Connection connection) {
        synchronized (LOCK) {
            List<byte[]> out = connection == joining ? new ArrayList<>(joinMessages) : List.of();
            joinMessages.clear();
            joining = null;
            return out;
        }
    }

    private static List<byte[]> encodeAll(ProtocolInfo<?> protocol, Packet<?> packet) {
        List<byte[]> out = new ArrayList<>(1);
        try {
            if (packet instanceof BundlePacket<?> bundle) {
                for (Packet<?> sub : bundle.subPackets()) {
                    out.add(PacketCodec.encode(protocol, sub));
                }
            } else {
                out.add(PacketCodec.encode(protocol, packet));
            }
        } catch (Throwable t) {
            if (encodeFailures++ < 20) {
                ReWatch.LOGGER.warn("Could not record {}: {}", packet.getClass().getSimpleName(), t.toString());
            }
            out.clear();
        }
        return out;
    }

    /** The configuration packets of this connection as phase records at time 0, or null if it has none. */
    @Nullable
    public static List<PacketRecord> configurationFor(Connection connection) {
        synchronized (LOCK) {
            if (connection != cacheOwner || configCache.isEmpty()) {
                return null;
            }
            List<PacketRecord> out = new ArrayList<>(configCache.size());
            for (byte[] bytes : configCache) {
                out.add(new PacketRecord(0, PacketRecord.PHASE_CONFIGURATION, bytes));
            }
            return out;
        }
    }

    public static boolean configurationComplete(Connection connection) {
        synchronized (LOCK) {
            return connection == cacheOwner && cacheComplete;
        }
    }
}
