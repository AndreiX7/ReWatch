package com.wendify.rewatch.replay;

import com.mojang.authlib.GameProfile;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.client.Environment;
import com.wendify.rewatch.compat.CreateRails;
import com.wendify.rewatch.compat.DistantHorizonsSupport;
import com.wendify.rewatch.compat.Ships;
import com.wendify.rewatch.format.PacketRecord;
import com.wendify.rewatch.format.RecordingMeta;
import com.wendify.rewatch.format.RecordingReader;
import com.wendify.rewatch.record.PacketCodec;
import com.wendify.rewatch.record.PacketTap;
import com.wendify.rewatch.record.WorldSnapshot;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.wendify.rewatch.timeline.AnchorHistory;
import com.wendify.rewatch.timeline.PathEvaluator;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.SectionPos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.multiplayer.CommonListenerCookie;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.server.ServerLinks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.jetbrains.annotations.Nullable;

/**
 * A recording being watched. The recorded packets are fed, at the recorded pace, into the game's own networking code
 * through a fake in-memory connection, so the vanilla client (and every mod's network handlers) rebuild the world
 * exactly as they did when it was recorded. The viewer is a spectator camera that the recording knows nothing about.
 * <p>
 * Time is the replay's own time in milliseconds. Every client tick that is not paused advances it by 50 ms, and the
 * game's tick rate is scaled to make playback faster or slower. Seeking forward skips ahead quickly; seeking backwards
 * restores the nearest world snapshot taken earlier (see {@link SnapshotStore}) and skips ahead from there.
 */
public final class ReplaySession {
    public static final double MIN_SPEED = 0.05;
    public static final double MAX_SPEED = 16.0;
    public static final double TICK_MS = 50.0;
    /** How far back from a seek target sounds are played, so the moment arrived at sounds alive. */
    private static final long SOUND_MARGIN_MS = 250;

    @Nullable
    private static ReplaySession current;

    private final Minecraft mc;
    private final Path file;
    private final RecordingReader reader;
    private final RecordingMeta meta;
    private final Connection connection;
    private final EmbeddedChannel channel;
    private final SnapshotStore snapshots = new SnapshotStore();
    private final RailHistory rails = new RailHistory();
    private boolean handingOverModMessage;
    /** Land being unloaded on purpose, not because the recorded player went on. */
    private boolean unloading;
    private final ShipClock shipClock = new ShipClock();
    /** The tick of the server's ship counter being shown, or NaN. */
    private double shipTick = Double.NaN;
    /** Everything recorded up to this time has been handed over. */
    private double deliveredMs;
    /** While skipping ahead, ships take in their movement this often, or it would pile up. */
    private static final double SHIPS_EVERY_MS = 5000;
    private final ReplayCamera camera;
    private EvenShips packets;
    @Nullable
    private PacketRecord lookahead;
    private long recordsRead;
    private double timeMs;
    private boolean paused;
    /** The time the latest handed-over seek goes to, until it has run (NaN otherwise). */
    private double seekTarget = Double.NaN;
    private double speed = 1.0;
    private boolean loaded;
    private boolean placeCamera = true;
    private boolean closing;
    private boolean showChat = true;
    private boolean fastForwarding;
    /** While a seek plays the stretch before its target: sounds from too long before it stay silent. */
    private boolean muted;
    private int deliveryDepth;
    private long decodeErrors;
    private long handlingErrors;
    /** The snapshot of the very start, while it is packed and after. */
    @Nullable
    private CompletableFuture<Void> openingSnapshot;
    private double lastSnapshotMs = Double.NEGATIVE_INFINITY;
    /**
     * The replay time each entity's position last came from the recording (when it appeared or the server placed it).
     * Arrows, dropped items and the like move by themselves between those; skipping ahead does not run the game's
     * ticks, so they are moved on afterwards (see {@link #catchUp}).
     */
    private final it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap placedAt = new it.unimi.dsi.fastutil.ints.Int2DoubleOpenHashMap();
    private final RecordedServer recordedServer = new RecordedServer();
    /** The replay time of the packet being handed over. */
    private double deliveringMs;
    /** How this server tells its game time, once it has. */
    @Nullable
    private ServerClock.Message timeMessage;
    @Nullable
    private CompletableFuture<ServerClock> serverClock;
    /** Seek requested from the UI; applied at the next tick. */
    private double pendingSeek = Double.NaN;
    /** While the world is being emptied for a snapshot: everything goes, flying arrows included. */
    private boolean clearing;
    /** The terrain sections the recording has changed so far; drawn once more after each jump. */
    private final ChangedSections changedSections = new ChangedSections();
    /** Quiet time of the terrain builder before a jump counts as drawn. */
    private static final long TERRAIN_QUIET_MS = 300;
    private boolean terrainStale;
    private long terrainQuietSince;
    private int seekTasks;

    private ReplaySession(Minecraft mc, Path file, RecordingReader reader) throws IOException {
        this.mc = mc;
        this.file = file;
        this.reader = reader;
        this.meta = reader.meta();
        this.packets = new EvenShips(reader.openPackets(), Ships.present());
        this.camera = new ReplayCamera(this);
        this.connection = new Connection(PacketFlow.CLIENTBOUND);
        this.channel = new EmbeddedChannel(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(Channel ch) {
                Connection.configureInMemoryPipeline(ch.pipeline(), PacketFlow.CLIENTBOUND);
                connection.configurePacketHandler(ch.pipeline());
                // Everything the client tries to send goes nowhere: there is no server.
                ch.pipeline().addBefore("packet_handler", "rewatch_sink", new ChannelOutboundHandlerAdapter() {
                    @Override
                    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                        if (msg instanceof Packet<?> || msg instanceof io.netty.buffer.ByteBuf) {
                            ReferenceCountUtil.release(msg);
                            promise.setSuccess();
                        } else {
                            // Protocol changes travel down the pipeline as messages too; let them reach their handlers.
                            ctx.write(msg, promise);
                        }
                    }
                });
            }
        });
    }

    @Nullable
    public static ReplaySession current() {
        return current;
    }

    public static boolean isActive() {
        return current != null;
    }

    /** The profile the camera joins with: never one of the recorded players. */
    private static GameProfile cameraProfile() {
        return new GameProfile(UUID.nameUUIDFromBytes("rewatch:camera".getBytes()), "ReWatch");
    }

    /** Opens a recording and starts loading its world. Shows the loading screen; the world appears when it is ready. */
    public static void open(Minecraft mc, Path file) throws IOException {
        if (current != null) {
            throw new IllegalStateException("A replay is already open");
        }
        RecordingReader reader = new RecordingReader(file);
        ReplaySession session;
        try {
            session = new ReplaySession(mc, file, reader);
        } catch (IOException | RuntimeException e) {
            reader.close();
            throw e;
        }
        current = session;
        session.start();
    }

    private void start() {
        PacketTap.ignore(connection);
        NetworkRegistry.configureMockConnection(connection);
        mc.setScreen(new ReplayLoadingScreen(this));
        clearCracks();
        CommonListenerCookie cookie = new CommonListenerCookie(cameraProfile(),
                mc.getTelemetryManager().createWorldSessionManager(false, null, null),
                ClientRegistryLayer.createRegistryAccess().compositeAccess(), FeatureFlags.DEFAULT_FLAGS, null, null,
                null, Map.of(), null, false, Map.of(), ServerLinks.EMPTY, ConnectionType.NEOFORGE);
        ClientConfigurationPacketListenerImpl listener = new ClientConfigurationPacketListenerImpl(mc, connection, cookie);
        // The channels are set up above, as a NeoForge server would have negotiated them; tell the listener so. It learns
        // the recorded server's real type when the configuration ends (see deliver).
        ((com.wendify.rewatch.mixin.ClientConfigurationAccessor) listener).rewatch$setConnectionType(ConnectionType.NEOFORGE);
        ((com.wendify.rewatch.mixin.ClientConfigurationAccessor) listener).rewatch$setInitializedConnection(true);
        connection.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, listener);
        connection.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
        mc.pendingConnection = connection;
        ReWatch.LOGGER.info("Opening replay {} ({} ms, {} packets)", file.getFileName(), meta.durationMs, meta.packetCount);
    }

    // ------------------------------------------------------------------ accessors

    public Path file() {
        return file;
    }

    public RecordingMeta meta() {
        return meta;
    }

    public ReplayCamera camera() {
        return camera;
    }

    public long durationMs() {
        return Math.max(1, meta.durationMs);
    }

    /** Current replay time in milliseconds. */
    public double timeMs() {
        if (!Double.isNaN(pendingSeek)) {
            return pendingSeek;
        }
        // A seek handed over but not yet carried out: show where it is going, not where the replay was.
        return Double.isNaN(seekTarget) ? timeMs : seekTarget;
    }

    /** The replay time the world is at. During a seek that is not {@link #timeMs}, which tells where it is going. */
    public double playedMs() {
        return timeMs;
    }

    public boolean isLoaded() {
        return loaded;
    }

    public boolean isPaused() {
        return paused;
    }

    public double speed() {
        return speed;
    }

    public long decodeErrors() {
        return decodeErrors;
    }

    public int snapshotCount() {
        return snapshots.size();
    }

    public boolean showChat() {
        return showChat;
    }

    public void setShowChat(boolean show) {
        showChat = show;
    }

    public Connection connection() {
        return connection;
    }

    /**
     * Whether a packet that fails can be left out: once the recorded world is there, the replay goes on without it. What
     * mods sent while joining can go before that already: some of it only makes sense on a real connection. So can the
     * changes of a boss bar: recordings up to 1.0.1 that began during a boss fight do not hold the bar itself.
     */
    public boolean canLeaveOut(Connection from, Packet<?> packet, PacketListener listener) {
        return from == connection && !closing && (loaded || packet instanceof ClientboundBossEventPacket
                || packet instanceof ClientboundCustomPayloadPacket && listener.protocol() == ConnectionProtocol.PLAY);
    }

    /** A packet failed while it was handled. */
    public void leftOut(Packet<?> packet, Throwable error) {
        if (handlingErrors++ < 20) {
            String what = packet instanceof ClientboundCustomPayloadPacket custom ? custom.payload().type().id().toString()
                    : packet.type().id().toString();
            ReWatch.LOGGER.warn("Left out a recorded message that failed at {} ms: {}", Math.round(timeMs), what, error);
        }
    }

    /** How many recorded packets failed while they were handled. */
    public long handlingErrors() {
        return handlingErrors;
    }

    /** True while the replay is skipping ahead. */
    public boolean isFastForwarding() {
        return fastForwarding;
    }

    /** True while sounds must not be heard: a seek is rebuilding a moment from before the one it goes to. */
    public static boolean isMuted() {
        return current != null && current.muted;
    }

    /** True while a recorded message of a mod is being handled. */
    public static boolean isHandingOverModMessage() {
        return current != null && current.handingOverModMessage;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
        applyTickRate();
    }

    public void togglePaused() {
        if (paused && timeMs >= durationMs() - 1 && Double.isNaN(pendingSeek)) {
            // Play at the end starts over.
            seek(0);
        }
        setPaused(!paused);
    }

    public void setSpeed(double speed) {
        this.speed = Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed));
        applyTickRate();
    }

    /** True from a seek request until the world has caught up with it. */
    public boolean isSeeking() {
        return !Double.isNaN(pendingSeek) || fastForwarding || seekTasks > 0;
    }

    /** Jumps to a replay time (applied at the next tick). */
    public void seek(double targetMs) {
        pendingSeek = Math.max(0, Math.min(durationMs(), targetMs));
    }

    /** True when the game is showing a menu that should stop the replay clock. */
    private boolean menuPauses() {
        return mc.screen != null && mc.screen.isPauseScreen();
    }

    private void applyTickRate() {
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        level.tickRateManager().setTickRate((float) (20.0 * speed));
        level.tickRateManager().setFrozen(paused || menuPauses() || !loaded);
        camera.applyFlySpeed();
    }

    // ------------------------------------------------------------------ ticking

    /** Start of every client tick. */
    public void tick() {
        if (closing) {
            return;
        }
        refreshTerrain();
        channel.runPendingTasks();
        channel.releaseOutbound();
        if (!loaded) {
            // Configuration and the opening world state: everything stamped at time zero.
            scheduleUpTo(0);
            if (mc.level != null && mc.player != null && !(mc.screen instanceof ReplayLoadingScreen)) {
                mc.tell(this::finishLoading);
            }
            return;
        }
        applyTickRate();
        if (!Double.isNaN(pendingSeek)) {
            double target = pendingSeek;
            pendingSeek = Double.NaN;
            seekTarget = target;
            seekTasks++;
            mc.tell(() -> {
                try {
                    doSeek(target);
                } finally {
                    seekTasks--;
                    if (seekTasks == 0) {
                        seekTarget = Double.NaN;
                    }
                }
            });
            return;
        }
        if (paused || menuPauses()) {
            return;
        }
        if (timeMs >= durationMs()) {
            setPaused(true);
            return;
        }
        timeMs = Math.min(durationMs(), timeMs + TICK_MS);
        double target = timeMs;
        if (com.wendify.rewatch.render.ExportJob.isRunning()) {
            // Exporting: the world must be up to date before this frame renders, so no waiting for the next frame.
            deliverUpTo(target, false, false);
        } else {
            mc.tell(() -> deliverUpTo(target, false, false));
            maybeSnapshot();
        }
    }

    private void finishLoading() {
        if (loaded || mc.level == null || mc.player == null) {
            return;
        }
        loaded = true;
        timeMs = 0;
        camera.onWorldReady();
        captureSnapshot(true);
        lastSnapshotMs = 0;
        applyTickRate();
        ReWatch.LOGGER.info("Replay {} loaded", file.getFileName());
    }

    private void scheduleUpTo(double target) {
        if (deliveryDepth > 0) {
            return;
        }
        mc.tell(() -> deliverUpTo(target, false, false));
    }

    /**
     * Hands every recorded packet stamped at or before {@code target} to the client.
     *
     * @param quiet leave out sounds and particles (they would all play at once)
     */
    private void deliverUpTo(double target, boolean fastForward, boolean quiet) {
        if (closing) {
            return;
        }
        deliveryDepth++;
        boolean wasFast = fastForwarding;
        fastForwarding = fastForward;
        double shipsAt = deliveredMs;
        try {
            while (true) {
                if (lookahead == null) {
                    lookahead = packets.next();
                    if (lookahead == null) {
                        break;
                    }
                }
                if (lookahead.timeMs() > target) {
                    break;
                }
                if (fastForward && quiet && Ships.present() && mc.level != null && lookahead.timeMs() - shipsAt >= SHIPS_EVERY_MS) {
                    shipsAt = deliveredMs = lookahead.timeMs();
                    Ships.tick(mc.level);
                }
                PacketRecord record = lookahead;
                lookahead = null;
                recordsRead++;
                deliveringMs = record.timeMs();
                if (CreateRails.changedBy(deliver(record, quiet))) {
                    rails.note(recordsRead, record);
                }
                if (closing) {
                    break;
                }
            }
        } catch (IOException e) {
            ReWatch.LOGGER.error("Reading replay {} failed", file.getFileName(), e);
        } finally {
            deliveredMs = target;
            fastForwarding = wasFast;
            deliveryDepth--;
        }
    }

    /** @return the packet as it was recorded, or null if it could not be read */
    @Nullable
    private Packet<?> deliver(PacketRecord record, boolean quiet) {
        ProtocolInfo<?> protocol = connection.getInboundProtocol();
        if (protocol == null) {
            return null;
        }
        boolean config = protocol.id() == ConnectionProtocol.CONFIGURATION;
        if ((record.phase() == PacketRecord.PHASE_CONFIGURATION) != config) {
            // The stream and the connection disagree about the phase (a damaged file): skip until they agree again.
            decodeErrors++;
            return null;
        }
        Packet<?> packet;
        ByteBuf buf = Unpooled.wrappedBuffer(record.data());
        try {
            packet = decode(protocol, buf);
        } catch (Throwable t) {
            if (decodeErrors++ < 20) {
                ReWatch.LOGGER.warn("Skipping a packet that could not be read: {}", t.toString());
            }
            return null;
        } finally {
            buf.release();
        }
        if (config) {
            // The world's packets are read the way the recorded server wrote them. Not told any earlier: NeoForge would
            // take the replay for a vanilla server and refuse mods with required channels.
            ConnectionType type = recordedServer.note(packet);
            if (type != null && connection.getPacketListener() instanceof com.wendify.rewatch.mixin.ClientConfigurationAccessor listener) {
                listener.rewatch$setConnectionType(type);
                if (!type.isNeoForge()) {
                    // A NeoForge server sent its settings, which are in the recording. For any other, NeoForge loads the
                    // default ones on joining; without them the first ticking entity crashes the game.
                    net.neoforged.fml.config.ConfigTracker.INSTANCE.loadDefaultServerConfigs();
                }
                ReWatch.LOGGER.debug("The recorded server's connection type: {}", type);
            }
        }
        ServerClock.Message time = ServerClock.Message.of(packet, record.data());
        if (time != null && time.isBetterThan(timeMessage)) {
            timeMessage = time;
            serverClock = null;
        }
        deliverPacket(packet, quiet);
        return packet;
    }

    /**
     * The recorded server's clock, or null if the recording has none (yet). Finding it means reading the whole recording,
     * which takes seconds for a long one, so that happens in the background; only an export waits for it.
     */
    @Nullable
    public ServerClock serverClock() {
        if (serverClock == null) {
            if (timeMessage == null) {
                return null;
            }
            ServerClock.Message message = timeMessage;
            serverClock = CompletableFuture.supplyAsync(() -> readClock(message));
        }
        if (!serverClock.isDone() && !com.wendify.rewatch.render.ExportJob.isRunning()) {
            return null;
        }
        ServerClock clock = serverClock.join();
        return clock.isEmpty() ? null : clock;
    }

    private ServerClock readClock(ServerClock.Message message) {
        try {
            return ServerClock.read(reader, message);
        } catch (IOException | RuntimeException e) {
            if (!closing) {
                ReWatch.LOGGER.warn("Could not read the server's clock of {}", file.getFileName(), e);
            }
            return new ServerClock(new double[0], new double[0]);
        }
    }

    /** The ships are about to take their next tick. */
    public void advanceShips() {
        shipTick = shipClock.pointer(deliveredMs);
    }

    /** The tick of the server's ship counter that is shown, or NaN when the recording has not told any. */
    public double shipTick() {
        return shipTick;
    }

    private void forgetShipTime() {
        shipClock.reset();
        shipTick = Double.NaN;
    }

    /** The replay time of the message that is being handed over. */
    public double deliveringMs() {
        return deliveringMs;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Packet<?> decode(ProtocolInfo<?> protocol, ByteBuf buf) {
        return (Packet<?>) ((StreamCodec) protocol.codec()).decode(buf);
    }

    /** Filters a packet and hands it to the connection as if it had just arrived from a server. */
    void deliverPacket(Packet<?> raw, boolean quiet) {
        Packet<?> packet = PacketFilter.filter(raw, quiet, placeCamera, showChat);
        if (packet != null && !unloading) {
            packet = ReplayLand.filter(packet, mc.level, this::unload);
        }
        if (packet == null) {
            return;
        }
        if (packet instanceof ClientboundPlayerPositionPacket) {
            placeCamera = false;
        }
        if (packet instanceof ClientboundRespawnPacket) {
            camera.onRespawn();
            changedSections.clear();
            // Every dimension counts its ships' ticks by itself.
            forgetShipTime();
        }
        if (packet instanceof ClientboundLoginPacket login) {
            DistantHorizonsSupport.prepare(meta, login.commonPlayerSpawnInfo());
        } else if (packet instanceof ClientboundRespawnPacket respawn) {
            DistantHorizonsSupport.prepare(meta, respawn.commonPlayerSpawnInfo());
        }
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundAddEntityPacket add) {
            makeRoomForRecorded(add.getId());
        } else if (packet instanceof net.minecraft.network.protocol.game.ClientboundAddExperienceOrbPacket orb) {
            makeRoomForRecorded(orb.getId());
        }
        if (packet instanceof ClientboundRemoveEntitiesPacket remove && !clearing) {
            packet = keepFlyingArrows(remove);
            if (packet == null) {
                return;
            }
        }
        if (changesBlocks(packet)) {
            changedSections.note(packet);
            if (fastForwarding) {
                settleLight();
            }
        }
        net.minecraft.world.entity.projectile.AbstractArrow heldBack = arrowHeldBack(packet);
        LocalPlayer player = mc.player;
        Vec3 velocity = player == null ? null : player.getDeltaMovement();
        java.util.Map<Entity, java.util.Optional<Vec3>> riders = ridersOf(packet);
        try {
            Packet<?> delivered = packet;
            handingOverModMessage = packet instanceof ClientboundCustomPayloadPacket;
            Environment.withRecorded(() -> channel.writeInbound(delivered));
        } catch (Throwable t) {
            if (decodeErrors++ < 20) {
                ReWatch.LOGGER.warn("A replayed {} failed: {}", packet.getClass().getSimpleName(), t.toString());
            }
        }
        handingOverModMessage = false;
        riders.forEach(ReplaySession::stoodUp);
        if (packet instanceof ClientboundLoginPacket login) {
            // Goes through the filter above, which widens it.
            deliverPacket(new net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket(login.chunkRadius()), quiet);
        }
        int ship = Ships.tickIn(packet);
        if (ship >= 0) {
            shipClock.note(deliveringMs, ship);
        }
        notePlaced(packet);
        if (heldBack != null && !heldBack.isRemoved()) {
            heldBack.setDeltaMovement(arrowSpeeds.get(heldBack.getId()));
        }
        // Explosions push "the player": the camera must not be blown away.
        if (packet instanceof ClientboundExplodePacket && mc.player != null && velocity != null) {
            mc.player.setDeltaMovement(velocity);
        }
        channel.releaseOutbound();
    }

    /**
     * A recorded entity is about to be added with an id in the puppets' range. Adding it would silently replace a puppet
     * that holds that id (or whose multipart entity has a part there), so the puppet goes first; the puppet director
     * sees it gone and makes it again on another block of ids next frame.
     */
    private void makeRoomForRecorded(int id) {
        ClientLevel level = mc.level;
        if (level == null || !com.wendify.rewatch.actor.PuppetIds.inRange(id)) {
            return;
        }
        Entity there = level.getEntity(id);
        if (there instanceof net.neoforged.neoforge.entity.PartEntity<?> part) {
            there = part.getParent();
        }
        if (there == null || there == mc.player || !isPuppet(there)) {
            return;
        }
        level.removeEntity(there.getId(), Entity.RemovalReason.DISCARDED);
        ReWatch.LOGGER.debug("A recorded entity took id {}; moved puppet {} out of its way", id, there.getUUID());
    }

    /** Whether an entity is one of the timeline's puppets (by its UUID, so a recorded entity in the range is not). */
    private boolean isPuppet(Entity e) {
        return puppetActor(e.getUUID()) != null;
    }

    /** The puppet actor with this UUID in the timeline being edited (or exported), or null. */
    @Nullable
    private com.wendify.rewatch.timeline.Actor puppetActor(UUID id) {
        if (!loaded || closing || current != this) {
            return null;
        }
        com.wendify.rewatch.client.editor.EditorState editor = com.wendify.rewatch.client.editor.EditorState.currentOrNull();
        return editor == null ? null : PuppetPlaces.puppet(editor.timeline(), id);
    }

    /** Who rides what a message is about to empty or remove, each with their place on a flying ship, if it is on one. */
    private java.util.Map<Entity, java.util.Optional<Vec3>> ridersOf(Packet<?> packet) {
        ClientLevel level = mc.level;
        int[] vehicles = packet instanceof net.minecraft.network.protocol.game.ClientboundSetPassengersPacket seats ? new int[] {seats.getVehicle()}
                : packet instanceof ClientboundRemoveEntitiesPacket remove ? remove.getEntityIds().toIntArray() : null;
        if (level == null || vehicles == null) {
            return java.util.Map.of();
        }
        java.util.Map<Entity, java.util.Optional<Vec3>> riders = new java.util.HashMap<>();
        for (int id : vehicles) {
            Entity vehicle = level.getEntity(id);
            if (vehicle != null) {
                for (Entity rider : vehicle.getPassengers()) {
                    riders.put(rider, java.util.Optional.ofNullable(Ships.seatOf(rider)));
                }
            }
        }
        return riders;
    }

    /**
     * Someone who was riding may have got off. Each time a rider turns, the game sets them gliding to where they were
     * then. The seat holds them, but once off it they would glide there, to somewhere a fast ride left long ago.
     */
    private static void stoodUp(Entity rider, java.util.Optional<Vec3> onShip) {
        if (rider.isPassenger() || rider.isRemoved()) {
            return;
        }
        rider.lerpTo(rider.getX(), rider.getY(), rider.getZ(), rider.lerpTargetYRot(), rider.lerpTargetXRot(), 1);
        onShip.ifPresent(place -> Ships.putAboard(rider, place));
    }

    /** Really takes a piece of land out of the world. */
    private void unload(net.minecraft.world.level.ChunkPos at) {
        boolean before = unloading;
        unloading = true;
        try {
            deliverPacket(new ClientboundForgetLevelChunkPacket(at), true);
        } finally {
            unloading = before;
        }
    }

    private static boolean changesBlocks(Packet<?> packet) {
        return packet instanceof net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
                || packet instanceof net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
                || packet instanceof ClientboundExplodePacket;
    }

    /**
     * Lays down the light that came with the chunks. The game does that a few chunks per frame, and a seek draws none: the
     * old light would arrive after blocks have changed and leave a fresh crater as dark as the rock that was there.
     */
    private void settleLight() {
        ClientLevel level = mc.level;
        if (level == null || level.isLightUpdateQueueEmpty()) {
            return;
        }
        while (!level.isLightUpdateQueueEmpty()) {
            level.pollLightUpdates();
        }
        level.getLightEngine().runLightUpdates();
    }

    /**
     * A server stops sending an arrow once it is out of the recording player's range (64 blocks by default), and the
     * recording then removes it mid-air. Arrows still in flight and not about to hit anything are kept instead: the
     * game moves them on by itself (drag, gravity, sticking into blocks), so they finish their flight and a camera
     * attached to one follows it to where it lands. Returns the packet without those arrows, or null if none are left.
     */
    @Nullable
    private ClientboundRemoveEntitiesPacket keepFlyingArrows(ClientboundRemoveEntitiesPacket remove) {
        ClientLevel level = mc.level;
        if (level == null) {
            return remove;
        }
        IntArrayList gone = new IntArrayList();
        for (int id : remove.getEntityIds()) {
            if (level.getEntity(id) instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow && stillFlying(level, arrow)) {
                keptArrows.add(arrow.getUUID());
            } else {
                gone.add(id);
            }
        }
        if (gone.size() == remove.getEntityIds().size()) {
            return remove;
        }
        return gone.isEmpty() ? null : new ClientboundRemoveEntitiesPacket(gone);
    }

    /** The last speed the server gave each arrow, by entity id. */
    private final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Vec3> arrowSpeeds = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    /**
     * Keeps a just-fired arrow's flight right. The server sends the arrow's speed, and its first position update, saying
     * it has not moved yet, often lands a tick later in the recording. By then the game has already moved the arrow one
     * tick (slowing it and pulling it down). The update puts it back at the start but leaves it with the slowed speed,
     * so it falls too fast until the server corrects it a second later, when it jumps up about a block (a bend in the
     * flight and a jolt for a camera on it). Returns the arrow whose server speed must be given back after such an
     * update, or null.
     */
    @Nullable
    private net.minecraft.world.entity.projectile.AbstractArrow arrowHeldBack(Packet<?> packet) {
        ClientLevel level = mc.level;
        if (level == null) {
            return null;
        }
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket motion) {
            if (level.getEntity(motion.getId()) instanceof net.minecraft.world.entity.projectile.AbstractArrow) {
                arrowSpeeds.put(motion.getId(), new Vec3(motion.getXa(), motion.getYa(), motion.getZa()));
            }
            return null;
        }
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundMoveEntityPacket move && move.hasPosition()
                && move.getXa() == 0 && move.getYa() == 0 && move.getZa() == 0
                && move.getEntity(level) instanceof net.minecraft.world.entity.projectile.AbstractArrow arrow
                && !((com.wendify.rewatch.mixin.ArrowAccessor) arrow).rewatch$inGround() && arrowSpeeds.containsKey(arrow.getId())) {
            return arrow;
        }
        return null;
    }

    /** Arrows kept flying after the server stopped sending them (by UUID, so snapshots that bring them back count too). */
    private final java.util.Set<UUID> keptArrows = new java.util.HashSet<>();

    /** Whether this arrow is one the replay keeps flying on its own: it cannot hurt anything here, so a hit ends it. */
    public boolean isKeptArrow(Entity arrow) {
        return keptArrows.contains(arrow.getUUID());
    }

    private boolean stillFlying(ClientLevel level, net.minecraft.world.entity.projectile.AbstractArrow arrow) {
        Vec3 v = arrow.getDeltaMovement();
        if (arrow.isRemoved() || arrow.isPassenger() || ((com.wendify.rewatch.mixin.ArrowAccessor) arrow).rewatch$inGround()
                || v.lengthSqr() < 0.01) {
            return false;
        }
        // Removed because it hit something (and was used up) rather than because it went out of range: whatever it is
        // about to fly into over the next couple of ticks.
        net.minecraft.world.phys.AABB reach = arrow.getBoundingBox().expandTowards(v.scale(2)).inflate(1.0);
        return level.getEntities(arrow, reach, e -> e != mc.player && e.isPickable() && !e.isSpectator()).isEmpty();
    }

    // ------------------------------------------------------------------ seeking and snapshots

    private void doSeek(double target) {
        if (closing || !loaded) {
            return;
        }
        long started = net.minecraft.Util.getMillis();
        double left = timeMs;
        double from = SeekPlan.rebuildFrom(target);
        if (target < timeMs) {
            SnapshotStore.Snapshot snapshot = snapshots.latestAtOrBefore(from);
            if (snapshot == null && openingSnapshot != null) {
                // Just opened: the first snapshot is still being packed in the background.
                openingSnapshot.join();
                snapshot = snapshots.latestAtOrBefore(from);
            }
            if (snapshot == null) {
                ReWatch.LOGGER.warn("No snapshot before {} ms; cannot seek backwards", (long) from);
                return;
            }
            restore(snapshot);
            clearParticles();
        }
        if (timeMs < from) {
            double skippedFrom = timeMs;
            deliverUpTo(from, true, true);
            timeMs = from;
            catchUp(skippedFrom, from);
            // Only now: a firework that went off in the skipped part has just left its sparks behind.
            clearParticles();
        }
        playUpTo(target);
        terrainStale = true;
        terrainQuietSince = 0;
        ReWatch.LOGGER.debug("Went from {} to {} ms in {} ms", (long) left, (long) target, net.minecraft.Util.getMillis() - started);
    }

    /**
     * Once the terrain has come to rest after a jump, draws the sections the recording changes a second time (see
     * {@link ChangedSections}). Called every tick, and every frame while an export waits.
     *
     * @return whether that is still to come
     */
    public boolean refreshTerrain() {
        if (!terrainStale || mc.level == null) {
            return false;
        }
        long now = net.minecraft.Util.getMillis();
        if (isSeeking() || !mc.levelRenderer.hasRenderedAllSections()) {
            terrainQuietSince = 0;
        } else if (terrainQuietSince == 0) {
            terrainQuietSince = now;
        } else if (now - terrainQuietSince >= TERRAIN_QUIET_MS) {
            terrainStale = false;
            changedSections.all().forEach(section -> mc.levelRenderer.setSectionDirty(SectionPos.x(section),
                    SectionPos.y(section), SectionPos.z(section)));
            ReWatch.LOGGER.debug("Drew {} changed sections again after a jump", changedSections.all().size());
        }
        return terrainStale;
    }

    /**
     * The cracks of blocks being broken. The game keeps them apart from the world and only drops them after 20 seconds,
     * so they would stay through a jump, and pass between a replay and the player's own world.
     */
    private void clearCracks() {
        for (int breaker : ((com.wendify.rewatch.mixin.LevelRendererAccessor) mc.levelRenderer).rewatch$destroyingBlocks().keySet().toIntArray()) {
            mc.levelRenderer.destroyBlockProgress(breaker, net.minecraft.core.BlockPos.ZERO, -1);
        }
    }

    /** Smoke, sparks and the like from the moment being left. */
    private void clearParticles() {
        // The game empties its particles when it is given a level.
        mc.particleEngine.setLevel(mc.level);
    }

    /**
     * Plays from the current time to {@code target} in one go, without drawing: the packets and the game's own ticks,
     * in the order playing has them. See {@link SeekPlan}.
     */
    private void playUpTo(double target) {
        // Playing hands packets over after the game's tick, exporting before it (see tick()).
        boolean packetsFirst = com.wendify.rewatch.render.ExportJob.isRunning();
        double[] steps = SeekPlan.steps(timeMs, target);
        boolean wasFast = fastForwarding;
        fastForwarding = true;
        try {
            muted = target - timeMs > SOUND_MARGIN_MS;
            if (packetsFirst) {
                tickWorld();
            }
            for (double time : steps) {
                muted = time < target - SOUND_MARGIN_MS;
                if (!packetsFirst) {
                    tickWorld();
                }
                deliverUpTo(time, true, false);
                timeMs = time;
                if (packetsFirst) {
                    tickWorld();
                }
                if (closing) {
                    return;
                }
            }
            muted = false;
            deliverUpTo(target, true, false);
            timeMs = target;
            showNewDisplays();
            settleLight();
        } finally {
            muted = false;
            fastForwarding = wasFast;
        }
    }

    /** One game tick of the replayed world, without the camera, and also while the replay is paused. */
    private void tickWorld() {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            return;
        }
        net.minecraft.world.TickRateManager clock = level.tickRateManager();
        boolean frozen = clock.isFrozen();
        clock.setFrozen(false);
        // A change only counts from the clock's own tick on.
        clock.tick();
        try {
            Ships.tick(level);
            List<Entity> entities = new ArrayList<>();
            level.entitiesForRendering().forEach(entities::add);
            for (Entity e : entities) {
                if (e != mc.player && !e.isRemoved() && !e.isPassenger()
                        && !com.wendify.rewatch.actor.PuppetIds.isPuppet(e)) {
                    tickEntity(level, e);
                }
            }
            level.tickBlockEntities();
            level.tick(() -> true);
            level.animateTick(mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ());
            mc.particleEngine.tick();
        } catch (Throwable t) {
            ReWatch.LOGGER.debug("A tick of a seek failed", t);
        } finally {
            clock.setFrozen(frozen);
            clock.tick();
        }
    }

    private static boolean tickEntity(ClientLevel level, Entity e) {
        try {
            level.tickNonPassenger(e);
            return true;
        } catch (Throwable t) {
            ReWatch.LOGGER.debug("Could not move {} on after a seek", e, t);
            return false;
        }
    }

    /** Text, item and block displays are only drawn after their first tick, which never comes while paused. */
    private void showNewDisplays() {
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        for (Entity e : level.entitiesForRendering()) {
            if (e instanceof net.minecraft.world.entity.Display display && display.renderState() == null) {
                display.tick();
            }
        }
    }

    /** Notes when a packet put an entity somewhere, for {@link #catchUp}. */
    private void notePlaced(Packet<?> packet) {
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundAddEntityPacket add) {
            placedAt.put(add.getId(), deliveringMs);
        } else if (packet instanceof net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket teleport) {
            placedAt.put(teleport.getId(), deliveringMs);
        } else if (packet instanceof net.minecraft.network.protocol.game.ClientboundMoveEntityPacket move && move.hasPosition()
                && mc.level != null) {
            Entity e = move.getEntity(mc.level);
            if (e != null) {
                placedAt.put(e.getId(), deliveringMs);
            }
        }
    }

    /**
     * After skipping from {@code from} to {@code target}: things the game moves by itself (arrows, thrown items,
     * dropped items, falling blocks, lit TNT) stood still while the recording was skipped through, so they are now
     * behind where they were. Each is run through the ticks it missed since the recording last placed it.
     */
    private void catchUp(double from, double target) {
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        List<Entity> movers = new ArrayList<>();
        for (Entity e : level.entitiesForRendering()) {
            if ((e instanceof net.minecraft.world.entity.projectile.Projectile || e instanceof net.minecraft.world.entity.item.ItemEntity
                    || e instanceof net.minecraft.world.entity.item.FallingBlockEntity
                    || e instanceof net.minecraft.world.entity.item.PrimedTnt) && !e.isPassenger()
                    && !com.wendify.rewatch.actor.PuppetIds.isPuppet(e)) {
                movers.add(e);
            }
        }
        for (Entity e : movers) {
            double since = Math.max(from, placedAt.getOrDefault(e.getId(), from));
            int missed = (int) Math.min(100, Math.round((target - since) / TICK_MS));
            AnchorHistory history = anchors.get(e.getUUID());
            if (history != null && missed > 0) {
                // Where it was seen while it was behind is wrong: it is seen again from here.
                history.forgetFrom((long) Math.floor(since / TICK_MS));
            }
            for (int i = 0; i < missed && !e.isRemoved(); i++) {
                if (!tickEntity(level, e)) {
                    break;
                }
            }
        }
    }

    private void restore(SnapshotStore.Snapshot snapshot) {
        List<Packet<?>> content = snapshot.decode(connection.getInboundProtocol());
        if (content == null) {
            return;
        }
        clearWorld(content);
        placedAt.clear();
        deliveringMs = deliveredMs = snapshot.timeMs();
        if (!rails.isEmpty()) {
            CreateRails.clear();
            for (PacketRecord record : rails.upTo(snapshot.recordsRead())) {
                deliver(record, true);
            }
        }
        for (Packet<?> packet : content) {
            if (packet instanceof ClientboundLoginPacket || packet instanceof ClientboundPlayerPositionPacket) {
                continue;
            }
            deliverPacket(packet, true);
        }
        turnBodies(snapshot.bodyYaws());
        try {
            packets.close();
            packets = new EvenShips(reader.openPackets(), Ships.present());
            lookahead = null;
            recordsRead = 0;
            while (recordsRead < snapshot.recordsRead()) {
                if (packets.next() == null) {
                    break;
                }
                recordsRead++;
            }
        } catch (IOException e) {
            ReWatch.LOGGER.error("Could not reopen replay {}", file.getFileName(), e);
        }
        timeMs = snapshot.timeMs();
        lastSnapshotMs = snapshot.timeMs();
    }

    /**
     * The way every player's and mob's body faces. The game works it out from their steps and head turns and never sends
     * it: an entity that has just been added faces the way it looks, and one standing still would stay like that.
     */
    private Int2FloatMap bodyYaws() {
        Int2FloatMap yaws = new Int2FloatOpenHashMap();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof LivingEntity living && e != mc.player && !com.wendify.rewatch.actor.PuppetIds.isPuppet(e)) {
                yaws.put(e.getId(), living.yBodyRot);
            }
        }
        return yaws;
    }

    /** Turns the bodies back once a snapshot's entities are there, see {@link #bodyYaws}. */
    private void turnBodies(Int2FloatMap yaws) {
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        for (Int2FloatMap.Entry yaw : yaws.int2FloatEntrySet()) {
            if (level.getEntity(yaw.getIntKey()) instanceof LivingEntity living) {
                living.yBodyRot = living.yBodyRotO = yaw.getFloatValue();
            }
        }
    }

    /** Empties the world (keeping the camera) so a snapshot can be laid down on a clean slate. */
    private void clearWorld(List<Packet<?>> snapshot) {
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        clearCracks();
        ClientboundLoginPacket login = null;
        for (Packet<?> p : snapshot) {
            if (p instanceof ClientboundLoginPacket l) {
                login = l;
                break;
            }
        }
        if (login != null && !login.commonPlayerSpawnInfo().dimension().equals(level.dimension())) {
            // A different dimension: a respawn there gives a brand new, empty level.
            deliverPacket(new ClientboundRespawnPacket(login.commonPlayerSpawnInfo(), (byte) 0), true);
            return;
        }
        arrowSpeeds.clear();
        IntArrayList ids = new IntArrayList();
        for (Entity e : level.entitiesForRendering()) {
            if (e != mc.player) {
                ids.add(e.getId());
            }
        }
        if (!ids.isEmpty()) {
            clearing = true;
            try {
                deliverPacket(new ClientboundRemoveEntitiesPacket(ids), true);
            } finally {
                clearing = false;
            }
        }
        // After the entities: some of them live on a ship.
        for (Packet<?> ship : Ships.removal(level)) {
            deliverPacket(ship, true);
        }
        Ships.forgetTime(level);
        forgetShipTime();
        var storage = level.getChunkSource().storage;
        for (int i = 0; i < storage.chunks.length(); i++) {
            LevelChunk chunk = storage.chunks.get(i);
            if (chunk != null) {
                unload(chunk.getPos());
            }
        }
        if (mc.getConnection() != null) {
            List<UUID> profiles = new ArrayList<>();
            for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
                if (mc.player == null || !info.getProfile().getId().equals(mc.player.getUUID())) {
                    profiles.add(info.getProfile().getId());
                }
            }
            if (!profiles.isEmpty()) {
                deliverPacket(new ClientboundPlayerInfoRemovePacket(profiles), true);
            }
        }
        for (PlayerTeam team : new ArrayList<>(level.getScoreboard().getPlayerTeams())) {
            deliverPacket(ClientboundSetPlayerTeamPacket.createRemovePacket(team), true);
        }
        // The game's "stop raining" sets the rain to full strength and leaves it to later messages to fade it out, so the
        // levels are cleared here too. A snapshot taken in the rain brings its own.
        deliverPacket(new ClientboundGameEventPacket(ClientboundGameEventPacket.STOP_RAINING, 0), true);
        deliverPacket(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, 0), true);
        deliverPacket(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, 0), true);
    }

    private void maybeSnapshot() {
        int interval = ReWatchConfig.SNAPSHOT_INTERVAL_SECONDS.get();
        if (interval <= 0 || fastForwarding) {
            return;
        }
        if (timeMs - lastSnapshotMs >= interval * 1000.0 && snapshots.latestAtOrBefore(timeMs) != null
                && timeMs - snapshots.latestAtOrBefore(timeMs).timeMs() >= interval * 1000.0) {
            double at = timeMs;
            // After this tick's packets are in. In fast playback only the last tick of a frame gets here in time.
            mc.tell(() -> {
                if (Math.abs(timeMs - at) < 1) {
                    lastSnapshotMs = at;
                    captureSnapshot(false);
                }
            });
        }
    }

    private void captureSnapshot(boolean permanent) {
        ProtocolInfo<?> protocol = connection.getInboundProtocol();
        if (mc.level == null || protocol == null || protocol.id() != ConnectionProtocol.PLAY) {
            return;
        }
        try {
            // Puppets are not part of the recording: they come back from the timeline after a restore.
            List<Packet<?>> content = new ArrayList<>();
            Environment.withRecorded(() -> content.addAll(
                    WorldSnapshot.capture(mc, e -> !com.wendify.rewatch.actor.PuppetIds.isPuppet(e))));
            Int2FloatMap bodies = bodyYaws();
            long read = recordsRead;
            double at = timeMs;
            // Encoding and compressing happen in the background; chunk data is already copied into the packets.
            CompletableFuture<Void> packed = CompletableFuture
                    .runAsync(() -> snapshots.add(SnapshotStore.encode(protocol, content, bodies, at, read, permanent)))
                    .exceptionally(t -> {
                        ReWatch.LOGGER.warn("Could not keep a replay snapshot", t);
                        return null;
                    });
            if (permanent) {
                openingSnapshot = packed;
            }
        } catch (Throwable t) {
            ReWatch.LOGGER.warn("Could not take a replay snapshot", t);
        }
    }

    // ------------------------------------------------------------------ closing

    /** Leaves the replay and returns to the given screen. */
    public void close(@Nullable net.minecraft.client.gui.screens.Screen next) {
        if (closing) {
            return;
        }
        closing = true;
        try {
            if (mc.level != null) {
                mc.level.disconnect();
            } else {
                connection.disconnect(Component.translatable("rewatch.replay.closed"));
            }
            mc.disconnect();
        } finally {
            cleanup();
        }
        mc.setScreen(next);
    }

    /** After the game disconnected from the replay by any route. */
    public void cleanup() {
        closing = true;
        if (current == this) {
            current = null;
        }
        PacketTap.ignore(null);
        clearCracks();
        camera.reset();
        try {
            packets.close();
            reader.close();
        } catch (IOException ignored) {
        }
        channel.close();
        snapshots.clear();
    }

    /** Where attached-to entities were at each tick, for smoothing and for holding the camera after they are gone. */
    private final Map<UUID, AnchorHistory> anchors = new java.util.HashMap<>();

    /** Finds entities for camera paths at this frame: where they are now, and their recorded anchors. */
    public PathEvaluator.EntityLocator locator(float partialTick) {
        return new PathEvaluator.EntityLocator() {
            @Override
            public double[] locate(UUID entity) {
                return ReplaySession.this.locate(entity, partialTick);
            }

            @Override
            public double[] anchor(UUID entity, double timeMs, double smoothing) {
                return ReplaySession.this.anchor(entity, timeMs, smoothing);
            }

            @Override
            public double[] anchorSeen(UUID entity, double timeMs, double smoothing) {
                return ReplaySession.this.anchorSeen(entity, timeMs, smoothing);
            }
        };
    }

    /**
     * An entity's anchor {x, y, z, yaw, pitch} at a replay time, smoothed over that many seconds. While the entity is
     * in the world its current tick is recorded first; once it is gone, the last place it was seen is kept.
     */
    @Nullable
    public double[] anchor(UUID id, double timeMs, double smoothing) {
        com.wendify.rewatch.timeline.Actor puppet = puppetActor(id);
        if (puppet != null) {
            // Puppets go where the timeline says, exactly, at any time (also before their entity exists).
            return PuppetPlaces.anchor(puppet.move().keys(), timeMs, smoothing, puppetHalfHeight(puppet));
        }
        AnchorHistory history = anchors.get(id);
        ClientLevel level = mc.level;
        Entity e = level == null ? null : level.getEntities().get(id);
        if (e != null && !e.isRemoved() && Double.isNaN(pendingSeek) && !fastForwarding) {
            if (history == null) {
                history = new AnchorHistory();
                anchors.put(id, history);
            }
            observe(e, history);
        } else if (e == null && level != null && Ships.present() && Double.isNaN(pendingSeek) && !fastForwarding) {
            history = observeShip(level, id, history);
        }
        return history == null ? null : history.at(AnchorHistory.onTicks(timeMs, this.timeMs), smoothing);
    }

    /** An entity's anchor at a replay time, only when it was seen then (null when that moment is not known yet). */
    @Nullable
    public double[] anchorSeen(UUID id, double timeMs, double smoothing) {
        com.wendify.rewatch.timeline.Actor puppet = puppetActor(id);
        if (puppet != null) {
            // A puppet's place is known at every time, seen or not.
            return PuppetPlaces.anchor(puppet.move().keys(), timeMs, smoothing, puppetHalfHeight(puppet));
        }
        double[] anchor = anchor(id, timeMs, smoothing);
        AnchorHistory history = anchors.get(id);
        return history != null && history.saw(AnchorHistory.onTicks(timeMs, this.timeMs)) ? anchor : null;
    }

    /** The place on each followed ship the camera is held to: its middle when first seen, also if it loses blocks later. */
    private final Map<UUID, Vec3> shipPlaces = new java.util.HashMap<>();
    /** The replay time each followed ship was last looked at: it only moves from tick to tick. */
    private final Map<UUID, Double> shipsSeenAt = new java.util.HashMap<>();

    /** As {@link #observe}, for a flying ship: where it is at the current tick and the one before, and how it is turned. */
    @Nullable
    private AnchorHistory observeShip(ClientLevel level, UUID id, @Nullable AnchorHistory history) {
        long tick = Math.round(this.timeMs / TICK_MS);
        Double seen = shipsSeenAt.put(id, this.timeMs);
        if (history != null && history.has(tick) && (paused || seen != null && seen == this.timeMs)) {
            return history;
        }
        Vec3 place = shipPlaces.get(id);
        if (place == null) {
            place = Ships.middleOf(level, id);
            if (place == null) {
                return history;
            }
            shipPlaces.put(id, place);
        }
        double[][] at = Ships.anchors(level, id, place);
        if (at == null) {
            return history;
        }
        if (history == null) {
            history = new AnchorHistory();
            anchors.put(id, history);
        }
        history.put(tick - 1, at[0]);
        history.put(tick, at[1]);
        return history;
    }

    /** Records an entity's anchor at the current tick and the one before (its previous position). */
    private void observe(Entity e, AnchorHistory history) {
        long tick = Math.round(this.timeMs / TICK_MS);
        double half = e.getBbHeight() * 0.5;
        double x = e.getX(), y = e.getY() + half, z = e.getZ();
        double xo = e.xo, yo = e.yo + half, zo = e.zo;
        // A rider goes where the seat goes. What the recording says of them is only how they turn, and with it comes the
        // place they were at then, which a fast ship or train has long left.
        Vec3 target = e.isPassenger() ? e.position()
                : Ships.toWorld(e.level(), new Vec3(e.lerpTargetX(), e.lerpTargetY(), e.lerpTargetZ()));
        double tx = target.x, ty = target.y + half, tz = target.z;
        if (paused && history.has(tick)) {
            return;
        }
        if (Math.abs(tx - x) + Math.abs(ty - y) + Math.abs(tz - z) > 2) {
            // Not caught up with the recording (just placed): entities only move to where
            // the recording has them as they tick, so take that place. What playing recorded is never replaced.
            if (!history.has(tick)) {
                double[] near = history.raw(tick * TICK_MS);
                double[] own = ownHeading(e);
                double heading = near != null ? near[3] : own[0];
                double tilt = near != null ? near[4] : own[1];
                if (e instanceof LivingEntity || e instanceof net.minecraft.world.entity.vehicle.Boat) {
                    heading = e.lerpTargetYRot();
                } else if (e instanceof net.minecraft.world.entity.projectile.Projectile) {
                    // Arrows: the way the game draws them.
                    heading = own[0];
                    tilt = own[1];
                } else {
                    // Minecarts, arrows: the way they are moving, as when playing (their own rotation differs).
                    Vec3 v = e.getDeltaMovement();
                    double horizontal = Math.sqrt(v.x * v.x + v.z * v.z);
                    if (horizontal > 1e-3) {
                        heading = Math.toDegrees(Math.atan2(-v.x, v.z));
                    }
                    if (e instanceof net.minecraft.world.entity.projectile.Projectile && (horizontal > 1e-3 || Math.abs(v.y) > 1e-3)) {
                        tilt = -Math.toDegrees(Math.atan2(v.y, horizontal));
                    }
                }
                history.put(tick, new double[] {tx, ty, tz, heading, tilt});
            }
            return;
        }
        double yaw, yawOld, pitch = 0, pitchOld = 0;
        // True when the old turn is known exactly (the game keeps it), not worked out.
        boolean exact = false;
        if (e instanceof LivingEntity living) {
            // Players and mobs: the way the body faces (the head turns on its own).
            yaw = living.yBodyRot;
            yawOld = living.yBodyRotO;
            exact = true;
        } else if (e instanceof net.minecraft.world.entity.vehicle.Boat) {
            yaw = e.getYRot();
            yawOld = e.yRotO;
            exact = true;
        } else {
            // Minecarts, arrows and the rest: the way they move; held while they stand still (an arrow that hit).
            double[] before = history.raw((tick - 1) * TICK_MS);
            double dx = x - xo, dy = y - yo, dz = z - zo, horizontal = Math.sqrt(dx * dx + dz * dz);
            boolean projectile = e instanceof net.minecraft.world.entity.projectile.Projectile;
            double[] own = ownHeading(e);
            yaw = before != null ? before[3] : own[0];
            pitch = before != null ? before[4] : own[1];
            if (projectile) {
                // Arrows and the like: exactly the way the game draws them, so a camera mounted on one holds it still.
                // (Their position is snapped to the server's now and then, which would jolt a heading worked out from
                // how far they moved.)
                yaw = PathEvaluator.wrapDegrees(-e.getYRot());
                pitch = -e.getXRot();
                pitchOld = -e.xRotO;
                yawOld = yaw + PathEvaluator.wrapDegrees(-e.yRotO - yaw);
                exact = true;
            } else {
                if (horizontal > 1e-3) {
                    yaw = Math.toDegrees(Math.atan2(-dx, dz));
                }
                pitch = 0;
                yawOld = yaw;
                pitchOld = pitch;
            }
        }
        // The game draws the entity moving from its old place and turn to its new ones over this tick. The old place is
        // not always where it was seen last tick: the recording may have just put it somewhere (a server correction),
        // so take the old place and turn the game uses, and the camera stays exactly on what is drawn.
        double[] before = history.raw((tick - 1) * TICK_MS);
        if (!history.has(tick - 1) || exact) {
            history.put(tick - 1, new double[] {xo, yo, zo, yawOld, pitchOld});
        } else if (before != null) {
            history.put(tick - 1, new double[] {xo, yo, zo, before[3], before[4]});
        }
        history.put(tick, new double[] {x, y, z, yaw, pitch});
    }

    /**
     * The way an entity faces by its own rotation, as {heading, tilt} in the camera's terms: for when it is not moving
     * (paused, or an arrow that has hit). Arrows and other projectiles keep their rotation the other way round from
     * everything else: their yaw is measured the opposite way and their pitch is up-positive.
     */
    static double[] ownHeading(Entity e) {
        if (e instanceof net.minecraft.world.entity.projectile.Projectile) {
            return new double[] {PathEvaluator.wrapDegrees(-e.lerpTargetYRot()), -e.lerpTargetXRot()};
        }
        return new double[] {e.lerpTargetYRot(), 0};
    }

    /** Where an entity is right now, eye-level excluded; for look-at and follow shots. */
    @Nullable
    public double[] locate(UUID id, float partialTick) {
        ClientLevel level = mc.level;
        if (level == null) {
            return null;
        }
        com.wendify.rewatch.timeline.Actor puppet = puppetActor(id);
        if (puppet != null) {
            // The moment being drawn, as the actors are placed for it (end of the last tick to end of this one).
            if (puppet.puppet != null && puppet.puppet.dimension() != null
                    && !puppet.puppet.dimension().equals(level.dimension().location().toString())) {
                return null;
            }
            return PuppetPlaces.locate(puppet.move().keys(), timeMs() - TICK_MS + partialTick * TICK_MS,
                    puppetHalfHeight(puppet));
        }
        Entity e = level.getEntities().get(id);
        if (e == null) {
            Ships.Ship ship = Ships.byId(level, id, partialTick);
            return ship == null ? null : new double[] {ship.middle().x, ship.middle().y, ship.middle().z};
        }
        Vec3 p = e.getPosition(partialTick);
        return new double[] {p.x, p.y + e.getBbHeight() * 0.5, p.z};
    }

    /** Half a puppet's height, the height its anchor sits at: its entity's if it is in the world, else its type's. */
    private double puppetHalfHeight(com.wendify.rewatch.timeline.Actor puppet) {
        ClientLevel level = mc.level;
        Entity e = level == null ? null : level.getEntities().get(puppet.entity);
        if (e != null && !e.isRemoved()) {
            return e.getBbHeight() * 0.5;
        }
        if (puppet.puppet == null) {
            return 0.9;
        }
        double height = net.minecraft.world.entity.EntityType.byString(puppet.puppet.type())
                .map(t -> (double) t.getDimensions().height()).orElse(1.8);
        return height * (puppet.puppet.baby() && !puppet.puppet.isPlayer() ? 0.5 : 1.0) * 0.5;
    }

    public static String formatTime(double ms) {
        long total = (long) Math.max(0, ms);
        long minutes = total / 60000;
        long seconds = (total / 1000) % 60;
        long millis = total % 1000;
        return String.format("%02d:%02d.%03d", minutes, seconds, millis);
    }
}
