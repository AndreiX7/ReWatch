package com.wendify.rewatch.compat;

import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.timeline.Attach;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import io.netty.buffer.Unpooled;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Position;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector2i;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Flying ships of Sable (Create Aeronautics). Their blocks are kept apart from the world's, and only the server knows
 * how to send them; here they are put into the same messages from what the client has. Everything of Sable is looked up
 * by name once: without it, or if it has changed, there are simply no ships, and nothing else is affected.
 */
public final class Ships {
    private static final String SABLE = "dev.ryanhcode.sable.";
    private static final String TIME_MESSAGE = "sable:snapshot_info_packet";
    private static final boolean SABLE_LOADED = ModList.get() != null && ModList.get().isLoaded("sable");
    @Nullable
    private static final Access ACCESS = find();
    private static boolean failed;

    private Ships() {
    }

    /** The parts of Sable used here. */
    private static final class Access {
        final Method container, ships, origin, interpolation, containerTick, pointer;
        final Method id, name, pose, plot, finalized, interpolator, sampleAt;
        final Method chunks, chunk, bounds;
        final Field plotPos, buffer, newestTick, hasTick, stopped, interpolationTick, shownTick, shownTickBefore, messageTick;
        final Method entryTick, entryPose;
        final Object helper;
        final Method poseBefore, turn, lowX, lowY, lowZ, highX, highY, highZ;
        final Method standsOn, shipAt, amongShips, toShip, fromShip, gone, worldBounds, inBounds, stick, stickTo;
        final Constructor<?> newPose, copyPose, copyBounds, start, end, remove, time, movement, place;

        Access() throws ReflectiveOperationException {
            Class<?> containers = type("api.sublevel.SubLevelContainer"), clientContainer = type("api.sublevel.ClientSubLevelContainer");
            Class<?> ship = type("sublevel.ClientSubLevel"), levelPlot = type("sublevel.plot.LevelPlot");
            Class<?> state = type("network.client.ClientSableInterpolationState");
            Class<?> samples = type("network.client.SubLevelSnapshotInterpolator"), sample = type("network.client.SubLevelSnapshotInterpolator$Snapshot");
            Class<?> poseRead = type("companion.math.Pose3dc"), poseType = type("companion.math.Pose3d");
            Class<?> boundsRead = type("companion.math.BoundingBox3ic"), boundsType = type("companion.math.BoundingBox3i");
            Class<?> info = type("network.packets.ClientboundSableSnapshotInfoDualPacket");

            container = method(containers, "getContainer", Level.class);
            ships = method(containers, "getAllSubLevels");
            origin = method(containers, "getOrigin");
            interpolation = method(clientContainer, "getInterpolation");
            containerTick = method(clientContainer, "tick");
            pointer = method(state, "getTickPointer");
            newestTick = field(state, "mostRecentTick");
            hasTick = field(state, "receivedFirstUpdate");
            stopped = field(state, "stopped");
            interpolationTick = field(state, "interpolationTick");
            shownTick = field(state, "mostRecentInterpolationTick");
            shownTickBefore = field(state, "lastInterpolationTick");

            id = method(ship, "getUniqueId");
            name = method(ship, "getName");
            pose = method(ship, "logicalPose");
            poseBefore = method(ship, "lastPose");
            turn = method(poseRead, "orientation");
            lowX = method(boundsRead, "minX");
            lowY = method(boundsRead, "minY");
            lowZ = method(boundsRead, "minZ");
            highX = method(boundsRead, "maxX");
            highY = method(boundsRead, "maxY");
            highZ = method(boundsRead, "maxZ");
            plot = method(ship, "getPlot");
            finalized = method(ship, "isFinalized");
            interpolator = method(ship, "getInterpolator");
            sampleAt = method(samples, "getSampleAt", double.class, poseType);
            buffer = field(samples, "buffer");
            entryTick = method(sample, "gameTick");
            entryPose = method(sample, "pose");

            plotPos = field(levelPlot, "plotPos");
            chunks = method(levelPlot, "getLoadedChunks");
            bounds = method(levelPlot, "getBoundingBox");
            chunk = method(type("sublevel.plot.PlotChunkHolder"), "getChunk");

            Class<?> companion = type("companion.SableCompanion");
            helper = companion.getField("INSTANCE").get(null);
            standsOn = method(companion, "getTrackingSubLevel", Entity.class);
            amongShips = method(companion, "isInPlotGrid", Level.class, Position.class);
            toShip = method(poseRead, "transformPositionInverse", Vec3.class);
            fromShip = method(poseRead, "transformPosition", Vec3.class);
            shipAt = method(companion, "getContaining", Level.class, Position.class);
            gone = method(ship, "isRemoved");
            worldBounds = method(ship, "boundingBox");
            inBounds = method(type("companion.math.BoundingBox3dc"), "contains", double.class, double.class, double.class);
            Class<?> sticks = type("mixinterface.entity.entities_stick_sublevels.EntityStickExtension");
            stick = method(sticks, "sable$setPlotPosition", Vec3.class);
            stickTo = method(sticks, "sable$plotLerpTo", Vec3.class, int.class);

            newPose = constructor(poseType);
            copyPose = constructor(poseType, poseRead);
            copyBounds = constructor(boundsType, boundsRead);
            start = constructor(type("network.packets.tcp.ClientboundStartTrackingSubLevelPacket"), long.class, java.util.UUID.class,
                    poseRead, poseType, boundsRead, String.class, int.class);
            end = constructor(type("network.packets.tcp.ClientboundFinalizeSubLevelPacket"), long.class);
            remove = constructor(type("network.packets.tcp.ClientboundStopTrackingSubLevelPacket"), long.class);
            time = constructor(info, int.class, int.class, boolean.class);
            messageTick = field(info, "gameTick");
            movement = constructor(type("network.packets.ClientboundSableSnapshotDualPacket"), int.class, List.class);
            place = constructor(type("network.packets.ClientboundSableSnapshotDualPacket$Entry"), long.class, poseType,
                    Vector3fc.class, Vector3fc.class);
        }

        long plotOf(Object in, Object ship) throws ReflectiveOperationException {
            Vector2i first = (Vector2i) origin.invoke(in);
            ChunkPos at = (ChunkPos) plotPos.get(plot.invoke(ship));
            return ChunkPos.asLong(at.x - first.x, at.z - first.y);
        }
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(SABLE + name, false, Ships.class.getClassLoader());
    }

    private static Method method(Class<?> in, String name, Class<?>... parameters) throws NoSuchMethodException {
        Method method = in.getMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static Field field(Class<?> in, String name) throws NoSuchFieldException {
        Field field = in.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Constructor<?> constructor(Class<?> of, Class<?>... parameters) throws NoSuchMethodException {
        Constructor<?> constructor = of.getDeclaredConstructor(parameters);
        constructor.setAccessible(true);
        return constructor;
    }

    @Nullable
    private static Access find() {
        if (!SABLE_LOADED) {
            return null;
        }
        try {
            return new Access();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            ReWatch.LOGGER.warn("This version of Sable is not supported: recordings and replays will have no flying ships", e);
            return null;
        }
    }

    public static boolean present() {
        return ACCESS != null;
    }

    private static void failed(String what, Throwable error) {
        if (!failed) {
            failed = true;
            ReWatch.LOGGER.warn("Flying ships: could not {}", what, error);
        }
    }

    private static Packet<?> message(Object payload) {
        return new ClientboundCustomPayloadPacket((CustomPacketPayload) payload);
    }

    /** The messages that make the ships of this world appear as they are now. A ship that cannot be read is left out. */
    public static List<Packet<?>> capture(ClientLevel level) {
        List<Packet<?>> out = new ArrayList<>();
        if (ACCESS == null) {
            return out;
        }
        try {
            Object container = ACCESS.container.invoke(null, level);
            if (container == null) {
                return out;
            }
            Object state = ACCESS.interpolation.invoke(container);
            double shown = (double) ACCESS.pointer.invoke(state);
            List<?> ships = (List<?>) ACCESS.ships.invoke(container);
            for (Object ship : ships) {
                try {
                    out.addAll(captureShip(level, container, ship, (int) Math.floor(shown)));
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    failed("read a ship", e);
                }
            }
            // Last: a ship that appears while the counter is known is put where other ships are in time, not at its own place.
            if (ACCESS.hasTick.getBoolean(state)) {
                out.add(message(ACCESS.time.newInstance(50, (int) ACCESS.newestTick.getDouble(state), ACCESS.stopped.getBoolean(state))));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("read the ships", e);
        }
        return out;
    }

    private static List<Packet<?>> captureShip(ClientLevel level, Object container, Object ship, int shown) throws ReflectiveOperationException {
        List<Packet<?>> out = new ArrayList<>();
        long plot = ACCESS.plotOf(container, ship);
        Object blocks = ACCESS.plot.invoke(ship);
        Object samples = ACCESS.interpolator.invoke(ship);
        List<?> known = new ArrayList<>((List<?>) ACCESS.buffer.get(samples));
        int tick = shown;
        // Copies: the messages are written on another thread.
        Object pose = ACCESS.copyPose.newInstance(ACCESS.pose.invoke(ship)), before = pose;
        if (!known.isEmpty()) {
            int newest = (int) ACCESS.entryTick.invoke(known.get(known.size() - 1));
            if (newest >= shown) {
                pose = ACCESS.newPose.newInstance();
                ACCESS.sampleAt.invoke(samples, (double) tick, pose);
                before = ACCESS.newPose.newInstance();
                ACCESS.sampleAt.invoke(samples, (double) tick - 1, before);
            } else {
                // At rest: its last place twice, or Sable would move it on a little.
                tick = newest;
            }
        }
        Object bounds = ACCESS.copyBounds.newInstance(ACCESS.bounds.invoke(blocks));
        out.add(message(ACCESS.start.newInstance(plot, ACCESS.id.invoke(ship), before, pose, bounds, ACCESS.name.invoke(ship), tick)));
        for (Object holder : (java.util.Collection<?>) ACCESS.chunks.invoke(blocks)) {
            out.add(new ClientboundLevelChunkWithLightPacket((LevelChunk) ACCESS.chunk.invoke(holder), level.getLightEngine(), null, null));
        }
        if ((boolean) ACCESS.finalized.invoke(ship)) {
            out.add(message(ACCESS.end.newInstance(plot)));
        }
        // Where it goes next has arrived already and will not be sent again.
        for (Object entry : known) {
            int at = (int) ACCESS.entryTick.invoke(entry);
            if (at > tick) {
                Object place = ACCESS.place.newInstance(plot, ACCESS.copyPose.newInstance(ACCESS.entryPose.invoke(entry)), new Vector3f(), new Vector3f());
                out.add(message(ACCESS.movement.newInstance(at, List.of(place))));
            }
        }
        return out;
    }

    /**
     * The ship someone is on: the one they stand on or sit in, or else the one they were last on for as long as they
     * are still inside it. Sable does not count a person who has just stood up, or who flies through the cabin, as being
     * on it; saved in the open world they would be left behind by a ship that moves.
     *
     * @param last what this gave before, or null
     */
    @Nullable
    public static Object shipOf(Entity entity, @Nullable Object last) {
        if (ACCESS == null) {
            return null;
        }
        try {
            Object ship = ACCESS.standsOn.invoke(ACCESS.helper, entity);
            if (ship == null && entity.getVehicle() != null) {
                ship = ACCESS.shipAt.invoke(ACCESS.helper, entity.level(), entity.getVehicle().position());
            }
            if (ship == null && last != null && !(boolean) ACCESS.gone.invoke(last)
                    && (boolean) ACCESS.inBounds.invoke(ACCESS.worldBounds.invoke(last), entity.getX(), entity.getY(), entity.getZ())) {
                ship = last;
            }
            return ship;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("find who is aboard", e);
            return null;
        }
    }

    /**
     * The position of an entity the way the server sends it: of someone on a ship, their place on it. So they go along
     * with the ship, instead of being put where they were a moment ago on something that has moved on.
     */
    public static Vec3 sentPosition(Entity entity, @Nullable Object ship) {
        if (ACCESS != null && ship != null) {
            try {
                return (Vec3) ACCESS.toShip.invoke(ACCESS.pose.invoke(ship), entity.position());
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                failed("find the place of someone aboard", e);
            }
        }
        return entity.position();
    }

    /** Where on its ship a rider sits, or null if what they ride is not on one. */
    @Nullable
    public static Vec3 seatOf(Entity rider) {
        Entity vehicle = rider.getVehicle();
        if (ACCESS == null || vehicle == null) {
            return null;
        }
        try {
            Object ship = ACCESS.shipAt.invoke(ACCESS.helper, vehicle.level(), vehicle.position());
            if (ship == null) {
                return null;
            }
            // They were seated where the ship was a tick ago.
            vehicle.positionRider(rider);
            return (Vec3) ACCESS.toShip.invoke(ACCESS.pose.invoke(ship), rider.position());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("find a seat", e);
            return null;
        }
    }

    /** Puts someone on a ship at once, where they then go along with it. */
    public static void putAboard(Entity entity, Vec3 place) {
        if (ACCESS != null) {
            try {
                ACCESS.stick.invoke(entity, place);
                ACCESS.stickTo.invoke(entity, place, 0);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                failed("keep someone aboard", e);
            }
        }
    }

    /** Where a place on a ship is in the world; any other place is given back as it is. */
    public static Vec3 toWorld(Level level, Vec3 at) {
        if (ACCESS != null) {
            try {
                Object ship = ACCESS.shipAt.invoke(ACCESS.helper, level, at);
                if (ship != null) {
                    return (Vec3) ACCESS.fromShip.invoke(ACCESS.pose.invoke(ship), at);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                failed("find a place on a ship", e);
            }
        }
        return at;
    }

    /** Whether the server's last position of an entity is a place on a ship while the entity itself is in the world. */
    public static boolean isAboard(Entity entity) {
        if (ACCESS == null) {
            return false;
        }
        try {
            return (boolean) ACCESS.amongShips.invoke(ACCESS.helper, entity.level(), entity.getPositionCodec().decode(0, 0, 0))
                    && !(boolean) ACCESS.amongShips.invoke(ACCESS.helper, entity.level(), entity.position());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("find who is aboard", e);
            return false;
        }
    }

    /**
     * A ship as it is drawn.
     *
     * @param id     what Sable knows it by, the same in every recording of this world
     * @param name   the name it was given, or empty
     * @param middle the middle of its blocks, in the world
     * @param turn   how it is turned from how it was built
     * @param size   its blocks' length along each axis, as it was built
     */
    public record Ship(UUID id, String name, Vec3 middle, Quaterniond turn, Vec3 size) {
        /** How far it is from a point to its nearest side; 0 inside. */
        public double distanceTo(Vec3 at) {
            Vector3d in = turn.transformInverse(new Vector3d(at.x - middle.x, at.y - middle.y, at.z - middle.z));
            double x = Math.max(0, Math.abs(in.x) - size.x / 2), y = Math.max(0, Math.abs(in.y) - size.y / 2);
            return Math.sqrt(x * x + y * y + Math.pow(Math.max(0, Math.abs(in.z) - size.z / 2), 2));
        }

        public double volume() {
            return size.x * size.y * size.z;
        }
    }

    /** Every ship of this world that has blocks. */
    public static List<Ship> all(ClientLevel level, float partialTick) {
        List<Ship> out = new ArrayList<>();
        try {
            for (Object ship : in(level)) {
                Ship known = describe(ship, partialTick);
                if (known != null) {
                    out.add(known);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("list the ships", e);
        }
        return out;
    }

    /** One ship, or null if it is not in this world (now). */
    @Nullable
    public static Ship byId(ClientLevel level, UUID id, float partialTick) {
        try {
            Object ship = find(level, id);
            return ship == null ? null : describe(ship, partialTick);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("find a ship", e);
            return null;
        }
    }

    /** The ship this place among the ships' blocks belongs to, or null for a place in the open world. */
    @Nullable
    public static UUID idAt(Level level, Vec3 at) {
        if (ACCESS == null) {
            return null;
        }
        try {
            Object ship = ACCESS.shipAt.invoke(ACCESS.helper, level, at);
            return ship == null ? null : (UUID) ACCESS.id.invoke(ship);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("find a place on a ship", e);
            return null;
        }
    }

    /** The middle of a ship's blocks, as a place on the ship, or null if it is not here or has none. */
    @Nullable
    public static Vec3 middleOf(ClientLevel level, UUID id) {
        try {
            Object ship = find(level, id);
            Object bounds = ship == null ? null : ACCESS.bounds.invoke(ACCESS.plot.invoke(ship));
            Vec3 size = bounds == null ? Vec3.ZERO : size(bounds);
            return size.x <= 0 ? null : corner(bounds).add(size.scale(0.5));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("find the middle of a ship", e);
            return null;
        }
    }

    /**
     * Where a place on a ship is, as camera anchors {x, y, z, yaw, pitch, roll}: at the tick before, and at this one.
     * The ship is drawn on its way from the one to the other. Null if it is not here.
     */
    @Nullable
    public static double[][] anchors(ClientLevel level, UUID id, Vec3 place) {
        try {
            Object ship = find(level, id);
            return ship == null ? null : new double[][] {
                    anchor(ACCESS.poseBefore.invoke(ship), place), anchor(ACCESS.pose.invoke(ship), place)};
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("follow a ship", e);
            return null;
        }
    }

    private static double[] anchor(Object pose, Vec3 place) throws ReflectiveOperationException {
        Vec3 at = (Vec3) ACCESS.fromShip.invoke(pose, place);
        return Attach.anchor(at.x, at.y, at.z, (Quaterniondc) ACCESS.turn.invoke(pose));
    }

    static List<?> in(ClientLevel level) throws ReflectiveOperationException {
        Object container = ACCESS == null ? null : ACCESS.container.invoke(null, level);
        return container == null ? List.of() : (List<?>) ACCESS.ships.invoke(container);
    }

    @Nullable
    private static Object find(ClientLevel level, UUID id) throws ReflectiveOperationException {
        for (Object ship : in(level)) {
            if (id.equals(ACCESS.id.invoke(ship))) {
                return ship;
            }
        }
        return null;
    }

    @Nullable
    private static Ship describe(Object ship, float partialTick) throws ReflectiveOperationException {
        Object bounds = ACCESS.bounds.invoke(ACCESS.plot.invoke(ship));
        Vec3 size = bounds == null ? Vec3.ZERO : size(bounds);
        if (size.x <= 0 || size.y <= 0 || size.z <= 0) {
            return null;
        }
        Vec3 middle = corner(bounds).add(size.scale(0.5));
        Object before = ACCESS.poseBefore.invoke(ship), now = ACCESS.pose.invoke(ship);
        Vec3 from = (Vec3) ACCESS.fromShip.invoke(before, middle), to = (Vec3) ACCESS.fromShip.invoke(now, middle);
        Quaterniond turn = new Quaterniond((Quaterniondc) ACCESS.turn.invoke(before)).slerp((Quaterniondc) ACCESS.turn.invoke(now), partialTick);
        String name = (String) ACCESS.name.invoke(ship);
        return new Ship((UUID) ACCESS.id.invoke(ship), name == null ? "" : name, from.lerp(to, partialTick), turn, size);
    }

    private static Vec3 corner(Object bounds) throws ReflectiveOperationException {
        return new Vec3((int) ACCESS.lowX.invoke(bounds), (int) ACCESS.lowY.invoke(bounds), (int) ACCESS.lowZ.invoke(bounds));
    }

    private static Vec3 size(Object bounds) throws ReflectiveOperationException {
        return new Vec3((int) ACCESS.highX.invoke(bounds) + 1, (int) ACCESS.highY.invoke(bounds) + 1, (int) ACCESS.highZ.invoke(bounds) + 1)
                .subtract(corner(bounds));
    }

    /** The message that puts an entity somewhere. */
    public static ClientboundTeleportEntityPacket teleport(Entity entity, Vec3 at) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(entity.getId());
            buf.writeDouble(at.x);
            buf.writeDouble(at.y);
            buf.writeDouble(at.z);
            buf.writeByte((byte) Mth.floor(entity.getYRot() * 256.0F / 360.0F));
            buf.writeByte((byte) Mth.floor(entity.getXRot() * 256.0F / 360.0F));
            buf.writeBoolean(entity.onGround());
            if (SABLE_LOADED) {
                // Sable adds to this message whether the entity is part of a ship.
                buf.writeBoolean(false);
            }
            return ClientboundTeleportEntityPacket.STREAM_CODEC.decode(buf);
        } finally {
            buf.release();
        }
    }

    /** The messages that take every ship out of this world. */
    public static List<Packet<?>> removal(ClientLevel level) {
        List<Packet<?>> out = new ArrayList<>();
        if (ACCESS == null) {
            return out;
        }
        try {
            Object container = ACCESS.container.invoke(null, level);
            if (container != null) {
                for (Object ship : (List<?>) ACCESS.ships.invoke(container)) {
                    out.add(message(ACCESS.remove.newInstance(ACCESS.plotOf(container, ship))));
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("take the ships away", e);
        }
        return out;
    }

    /** Forgets how far the server's ship counter was: Sable never goes back to an earlier tick by itself. */
    public static void forgetTime(ClientLevel level) {
        if (ACCESS == null) {
            return;
        }
        try {
            Object container = ACCESS.container.invoke(null, level);
            if (container != null) {
                Object state = ACCESS.interpolation.invoke(container);
                ACCESS.newestTick.setDouble(state, -1);
                ACCESS.hasTick.setBoolean(state, false);
                ACCESS.stopped.setBoolean(state, true);
                ACCESS.interpolationTick.setDouble(state, 0);
                ACCESS.shownTick.setDouble(state, 0);
                ACCESS.shownTickBefore.setDouble(state, 0);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("set their clock back", e);
        }
    }

    /** One tick of the ships. The game does this outside the world's own tick. */
    public static void tick(ClientLevel level) {
        if (ACCESS == null) {
            return;
        }
        try {
            Object container = ACCESS.container.invoke(null, level);
            if (container != null) {
                ACCESS.containerTick.invoke(container);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed("move the ships", e);
        }
    }

    /** @return the server's ship counter in this message, or -1 if it does not tell it */
    public static int tickIn(Packet<?> packet) {
        if (ACCESS == null || !(packet instanceof ClientboundCustomPayloadPacket custom)
                || !custom.payload().type().id().toString().equals(TIME_MESSAGE)) {
            return -1;
        }
        try {
            return ACCESS.messageTick.getInt(custom.payload());
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed("read their clock", e);
            return -1;
        }
    }
}
