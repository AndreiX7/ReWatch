package com.wendify.rewatch.record;

import com.mojang.blaze3d.platform.NativeImage;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.format.PacketRecord;
import com.wendify.rewatch.format.RecordingMeta;
import com.wendify.rewatch.format.RecordingWriter;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.world.level.storage.LevelResource;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.internal.versions.neoforge.NeoForgeVersion;
import org.jetbrains.annotations.Nullable;

/**
 * One recording in progress. Start with {@link #start}, stop with {@link #stop}. Packets arrive from the network
 * thread through {@link PacketTap}; the recording player's own movement is added every client tick.
 */
public final class Recorder {
    private enum State { STARTING, RECORDING, STOPPED }

    @Nullable
    private static volatile Recorder active;

    private final Minecraft mc;
    private final Connection connection;
    private final RecordingWriter writer;
    private final boolean singleplayer;
    private final boolean recordChat;
    private final SelfPlayerSynth self = new SelfPlayerSynth();
    private final List<PacketRecord> pending = new ArrayList<>();
    private volatile State state = State.STARTING;
    private volatile long startNanos;
    private volatile long pausedMs;
    private volatile long pauseStartedMs = -1;
    private long skipped;
    private int ticks;
    private boolean thumbnailWanted;
    @Nullable
    private byte[] thumbnail;

    private Recorder(Minecraft mc, Connection connection, RecordingWriter writer, boolean singleplayer) {
        this.mc = mc;
        this.connection = connection;
        this.writer = writer;
        this.singleplayer = singleplayer;
        this.recordChat = ReWatchConfig.RECORD_CHAT.get();
    }

    @Nullable
    public static Recorder active() {
        return active;
    }

    public static boolean isRecording() {
        Recorder r = active;
        return r != null && r.state != State.STOPPED;
    }

    public static Path recordingsFolder() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("rewatch").resolve("recordings");
    }

    /** Starts recording the current world. Returns false (and tells the player why) when it cannot. */
    public static boolean start(Minecraft mc) {
        if (isRecording()) {
            return false;
        }
        ClientPacketListener listener = mc.getConnection();
        if (mc.level == null || mc.player == null || listener == null) {
            return false;
        }
        Connection connection = listener.getConnection();
        if (!PacketTap.configurationComplete(connection)) {
            toast(mc, "rewatch.toast.cannot_record", "rewatch.toast.cannot_record.no_config");
            return false;
        }
        boolean singleplayer = mc.hasSingleplayerServer();
        RecordingMeta meta = new RecordingMeta();
        String world = worldName(mc, singleplayer);
        meta.name = world + " " + new SimpleDateFormat("yyyy-MM-dd HH-mm-ss").format(new Date());
        meta.world = world;
        meta.singleplayer = singleplayer;
        if (singleplayer && mc.getSingleplayerServer() != null) {
            Path save = mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            meta.saveFolder = save.getFileName() == null ? null : save.getFileName().toString();
        }
        meta.startedAt = System.currentTimeMillis();
        meta.minecraftVersion = SharedConstants.getCurrentVersion().getName();
        meta.neoforgeVersion = NeoForgeVersion.getVersion();
        meta.rewatchVersion = ModList.get().getModContainerById(ReWatch.MOD_ID)
                .map(c -> c.getModInfo().getVersion().toString()).orElse("");
        ModList.get().getMods().forEach(m -> meta.mods.put(m.getModId(), m.getVersion().toString()));
        meta.recorderUuid = mc.player.getUUID().toString();
        meta.recorderName = mc.player.getGameProfile().getName();
        meta.recorderEntityId = mc.player.getId();
        meta.startedMidSession = true;
        RecordingWriter writer;
        try {
            writer = new RecordingWriter(recordingsFolder(), meta);
        } catch (IOException e) {
            ReWatch.LOGGER.error("Could not start recording", e);
            toast(mc, "rewatch.toast.cannot_record", "rewatch.toast.cannot_record.disk");
            return false;
        }
        Recorder recorder = new Recorder(mc, connection, writer, singleplayer);
        active = recorder;
        // Packets already waiting to be handled change the world before the snapshot is taken, so they must not be
        // recorded; packets arriving from now on are held until the snapshot is written, then follow it.
        mc.tell(recorder::writeOpening);
        return true;
    }

    private static String worldName(Minecraft mc, boolean singleplayer) {
        if (singleplayer && mc.getSingleplayerServer() != null) {
            return mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        ServerData server = mc.getCurrentServer();
        return server != null ? server.name : "Server";
    }

    private void writeOpening() {
        if (state != State.STARTING) {
            return;
        }
        try {
            writeOpeningNow();
        } catch (Exception | LinkageError e) {
            // Left like this it would look like a running recording with nothing in it.
            ReWatch.LOGGER.error("Could not start recording", e);
            abort("rewatch.toast.cannot_record.error");
        }
    }

    private void writeOpeningNow() {
        // What mods sent while joining, before this recording was there to hear it.
        List<byte[]> joinMessages = PacketTap.takeJoinMessages(connection);
        ProtocolInfo<?> protocol = connection.getInboundProtocol();
        if (mc.level == null || mc.player == null || protocol == null || protocol.id() != ConnectionProtocol.PLAY) {
            abort();
            return;
        }
        List<PacketRecord> config = PacketTap.configurationFor(connection);
        if (config == null) {
            abort();
            return;
        }
        config.forEach(writer::write);
        int encoded = 0;
        for (Packet<?> packet : WorldSnapshot.capture(mc)) {
            try {
                writer.write(new PacketRecord(0, PacketRecord.PHASE_PLAY, PacketCodec.encode(protocol, packet)));
                encoded++;
            } catch (Throwable t) {
                skipped++;
                ReWatch.LOGGER.warn("Snapshot: could not encode {}: {}", packet.getClass().getSimpleName(), t.toString());
            }
        }
        self.tick(mc.player, mc.level, protocol, bytes -> writer.write(new PacketRecord(0, PacketRecord.PHASE_PLAY, bytes)));
        joinMessages.forEach(bytes -> writer.write(new PacketRecord(0, PacketRecord.PHASE_PLAY, bytes)));
        synchronized (pending) {
            startNanos = System.nanoTime();
            pending.forEach(writer::write);
            pending.clear();
            state = State.RECORDING;
        }
        thumbnailWanted = true;
        ReWatch.LOGGER.info("Recording {} started ({} config packets, {} snapshot packets, {} mod messages from joining)",
                writer.name(), config.size(), encoded, joinMessages.size());
        toast(mc, "rewatch.toast.recording_started", null);
    }

    private void abort() {
        abort("rewatch.toast.cannot_record.not_ready");
    }

    private void abort(String reason) {
        state = State.STOPPED;
        active = null;
        // Nothing was recorded, so no empty recording may show up in the list.
        writer.finish(0, null, file -> file.toFile().delete());
        toast(mc, "rewatch.toast.cannot_record", reason);
    }

    boolean isFor(Connection connection) {
        return this.connection == connection && state != State.STOPPED;
    }

    /** Which packets are worth keeping. Keep-alives are meaningless in a replay; chat is optional. */
    boolean wants(Packet<?> packet) {
        if (packet instanceof ClientboundKeepAlivePacket || packet instanceof ClientboundPingPacket) {
            return false;
        }
        if (self.isEcho(packet)) {
            return false;
        }
        if (!recordChat) {
            return !(packet instanceof ClientboundPlayerChatPacket || packet instanceof ClientboundDisguisedChatPacket
                    || packet instanceof ClientboundSystemChatPacket chat && !chat.overlay());
        }
        return true;
    }

    void countSkipped() {
        skipped++;
    }

    /** From the network thread. */
    void onPacket(byte phase, byte[] bytes) {
        if (state == State.STARTING) {
            synchronized (pending) {
                if (state == State.STARTING) {
                    pending.add(new PacketRecord(0, phase, bytes));
                    return;
                }
            }
        }
        if (state == State.RECORDING) {
            writer.write(new PacketRecord(timeMs(), phase, bytes));
        }
    }

    /** A mod's message that did not come over the connection; written as if it had. Ignored in replays. */
    public static void onSideMessage(net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
        Recorder recorder = active;
        if (recorder != null && !com.wendify.rewatch.replay.ReplaySession.isActive()) {
            recorder.recordOwn(new net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket(payload));
        }
    }

    /** A packet made up on the client (the player's own sounds), written as if the server had sent it. */
    void recordOwn(Packet<?> packet) {
        ProtocolInfo<?> protocol = connection.getInboundProtocol();
        if (state != State.RECORDING || protocol == null || protocol.id() != ConnectionProtocol.PLAY) {
            return;
        }
        try {
            writer.write(new PacketRecord(timeMs(), PacketRecord.PHASE_PLAY, PacketCodec.encode(protocol, packet)));
        } catch (Throwable t) {
            if (skipped++ < 5) {
                ReWatch.LOGGER.warn("Could not record {}: {}", packet.getClass().getSimpleName(), t.toString());
            }
        }
    }

    /** Milliseconds of recording so far, not counting time the singleplayer game was paused. */
    public int timeMs() {
        if (startNanos == 0) {
            return 0;
        }
        long now = (System.nanoTime() - startNanos) / 1_000_000L;
        long pauseStart = pauseStartedMs;
        if (pauseStart >= 0) {
            now = pauseStart;
        }
        return (int) Math.max(0, now - pausedMs);
    }

    public String name() {
        return writer.name();
    }

    public long bytesWritten() {
        return writer.bytesWritten();
    }

    /** Every client tick (end of tick). */
    public void tick() {
        if (state != State.RECORDING) {
            return;
        }
        ticks++;
        if (singleplayer && ReWatchConfig.PAUSE_WITH_GAME.get()) {
            long raw = (System.nanoTime() - startNanos) / 1_000_000L;
            if (mc.isPaused()) {
                if (pauseStartedMs < 0) {
                    pauseStartedMs = raw;
                }
            } else if (pauseStartedMs >= 0) {
                pausedMs += raw - pauseStartedMs;
                pauseStartedMs = -1;
            }
            if (mc.isPaused()) {
                return;
            }
        }
        ProtocolInfo<?> protocol = connection.getInboundProtocol();
        if (mc.player != null && mc.level != null && protocol != null && protocol.id() == ConnectionProtocol.PLAY) {
            int time = timeMs();
            try {
                self.tick(mc.player, mc.level, protocol, bytes -> writer.write(new PacketRecord(time, PacketRecord.PHASE_PLAY, bytes)));
            } catch (Throwable t) {
                if (skipped++ < 5) {
                    ReWatch.LOGGER.warn("Could not record own player", t);
                }
            }
        }
        if (writer.failed()) {
            stop(false);
            toast(mc, "rewatch.toast.cannot_record", "rewatch.toast.cannot_record.disk");
        }
    }

    /** Called just before the HUD draws (the world is in the frame buffer): grabs a thumbnail once, early on. */
    public void maybeCaptureThumbnail() {
        if (!thumbnailWanted || ticks < 20) {
            return;
        }
        thumbnailWanted = false;
        try (NativeImage frame = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            thumbnail = Thumbnails.toPng(frame, 384, 216);
        } catch (Throwable t) {
            ReWatch.LOGGER.warn("Could not capture a thumbnail", t);
        }
    }

    public void addMarker(String name) {
        if (state == State.RECORDING) {
            writer.meta().markers.add(new RecordingMeta.MarkerEntry(timeMs(), name));
        }
    }

    public int markerCount() {
        return writer.meta().markers.size();
    }

    /** Ends the recording; the file is packed in the background and a toast says when it is saved. */
    public void stop(boolean announce) {
        if (state == State.STOPPED) {
            return;
        }
        state = State.STOPPED;
        active = null;
        writer.meta().skippedPackets = skipped;
        int duration = timeMs();
        writer.finish(duration, thumbnail, path -> {
            if (announce) {
                mc.execute(() -> toast(mc, "rewatch.toast.recording_saved", "rewatch.toast.recording_saved.body",
                        path.getFileName().toString()));
            }
        });
    }

    public static void stopActive(boolean announce) {
        Recorder r = active;
        if (r != null) {
            r.stop(announce);
        }
    }

    static void toast(Minecraft mc, String title, @Nullable String body, Object... args) {
        SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.translatable(title), body == null ? null : Component.translatable(body, args));
    }
}
