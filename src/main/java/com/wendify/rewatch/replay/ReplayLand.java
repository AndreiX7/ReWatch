package com.wendify.rewatch.replay;

import com.wendify.rewatch.compat.DistantHorizonsSupport;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The land around the camera of a replay. A recording holds the land around the recorded player, and the game drops it
 * as they move on; but the camera is somewhere else, often behind. So land stays a good way longer in a replay, and the
 * land in view of the camera as long as it is there. And the
 * far land of Distant Horizons, which leaves out a circle around the camera as wide as the view distance, is told how
 * far the land really reaches from there, or a strip in between would be drawn by neither.
 */
public final class ReplayLand {
    /** How many chunks farther than while recording land is kept. */
    static final int EXTRA = 16;
    /** How many chunks away from the recorded player land around the camera is still kept. */
    static final int FARTHEST = 256;
    /** The game itself keeps this many chunks more than the view distance. */
    private static final int MARGIN = 3;
    /** The place for land grows in steps, as everything is moved over each time. */
    private static final int STEP = 16;

    /** Around the recorded player land is kept this many chunks far. */
    private static int around = 2 + MARGIN + EXTRA;
    /** Counts the changes to which land is there. */
    private static int version;

    private static long reachFrame = Long.MIN_VALUE;
    private static double reachX, reachZ;
    private static float reach;

    private ReplayLand() {
    }

    /**
     * Changes what the recording says about which land to keep.
     *
     * @param unload takes a piece of land out of the world
     * @return the message to hand over, or null for none
     */
    @Nullable
    static Packet<?> filter(Packet<?> packet, @Nullable ClientLevel level, Consumer<ChunkPos> unload) {
        if (packet instanceof ClientboundSetChunkCacheRadiusPacket radius) {
            around = Math.max(2, radius.getRadius() + EXTRA) + MARGIN;
            // Never less room than there is: the game would forget the land outside without taking it out of the world.
            int room = level == null ? around : Math.max(around, level.getChunkSource().storage.chunkRadius);
            return new ClientboundSetChunkCacheRadiusPacket(room - MARGIN);
        }
        if (level == null) {
            return packet;
        }
        if (packet instanceof ClientboundLevelChunkWithLightPacket land) {
            version++;
            LOWEST.remove(ChunkPos.asLong(land.getX(), land.getZ()));
            return packet;
        }
        ClientChunkCache.Storage storage = level.getChunkSource().storage;
        if (packet instanceof ClientboundForgetLevelChunkPacket forget) {
            int x = forget.pos().x, z = forget.pos().z;
            return keeps(storage.viewCenterX, storage.viewCenterZ, around, x, z) || inView(x, z) ? null : gone(packet);
        }
        if (packet instanceof ClientboundSetChunkCacheCenterPacket center) {
            // Now, while the game still finds it: it looks for land only around the centre.
            List<ChunkPos> left = new ArrayList<>();
            int room = storage.chunkRadius;
            for (int i = 0; i < storage.chunks.length(); i++) {
                LevelChunk chunk = storage.chunks.get(i);
                if (chunk == null) {
                    continue;
                }
                int x = chunk.getPos().x, z = chunk.getPos().z;
                if (keeps(center.getX(), center.getZ(), around, x, z)) {
                    continue;
                }
                if (inView(x, z) && keeps(center.getX(), center.getZ(), FARTHEST, x, z)) {
                    room = Math.max(room, Math.max(Math.abs(x - center.getX()), Math.abs(z - center.getZ())));
                } else {
                    left.add(chunk.getPos());
                }
            }
            if (!left.isEmpty()) {
                version++;
            }
            left.forEach(unload);
            if (room > storage.chunkRadius) {
                level.getChunkSource().updateViewRadius(room + STEP - MARGIN);
            }
        }
        return packet;
    }

    private static Packet<?> gone(Packet<?> packet) {
        version++;
        return packet;
    }

    /** Whether the camera could see land at a place. */
    private static boolean inView(int x, int z) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        return keeps(Mth.floor(camera.x / 16), Mth.floor(camera.z / 16), mc.options.getEffectiveRenderDistance() + 2, x, z);
    }

    /** The view distance a snapshot of the world tells: in a replay without the room that was added to it. */
    public static int recordedRadius(int radius) {
        return ReplaySession.current() == null ? radius : around - MARGIN - EXTRA;
    }

    /** Whether a snapshot of the world takes in land: in a replay not when it is only kept for the camera. */
    public static boolean isRecorded(ClientChunkCache.Storage storage, int x, int z) {
        return ReplaySession.current() == null || keeps(storage.viewCenterX, storage.viewCenterZ, around, x, z);
    }

    /** Whether the game finds land at a place around a centre. */
    static boolean keeps(int centerX, int centerZ, int radius, int x, int z) {
        return Math.abs(x - centerX) <= radius && Math.abs(z - centerZ) <= radius;
    }

    /** How far the land reaches from the camera in every direction, in blocks, but at most {@code most}; for a replay. */
    public static float reach(float most) {
        ReplaySession session = ReplaySession.current();
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (session == null || !session.isLoaded() || level == null) {
            return most;
        }
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        long frame = (long) session.playedMs();
        if (frame != reachFrame || camera.x != reachX || camera.z != reachZ) {
            reachFrame = frame;
            reachX = camera.x;
            reachZ = camera.z;
            ClientChunkCache.Storage storage = level.getChunkSource().storage;
            reach = (float) reach(camera.x, camera.z, 32, (x, z) -> {
                if (!keeps(storage.viewCenterX, storage.viewCenterZ, storage.chunkRadius, x, z)) {
                    return false;
                }
                LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
                return chunk != null && !chunk.isEmpty();
            });
        }
        return Math.min(most, reach);
    }

    private static float farLandFrom = Float.NaN;

    /**
     * Where Distant Horizons starts to draw, for a replay. It leaves out a circle 16 blocks wider than that, which has
     * to end well before the land does.
     *
     * @param own what it worked out itself
     */
    public static float farLandFrom(float own) {
        farLandFrom = own;
        return Math.min(own, Math.max(1, 0.8F * reach((own + 16) / 0.8F) - 16));
    }

    /**
     * The same for the distance at which Distant Horizons fades the game's own picture into its land. In a replay that
     * stays near the view distance: it would also come closer with a fast camera, and take a ship or a player with it.
     */
    public static float ownFarLandFrom(float changed) {
        ReplaySession session = ReplaySession.current();
        if (session == null || !session.isLoaded() || Float.isNaN(farLandFrom)) {
            return changed;
        }
        return Math.max(farLandFrom, 0.9F * 16 * Minecraft.getInstance().options.getEffectiveRenderDistance());
    }

    interface Land {
        boolean isThere(int chunkX, int chunkZ);
    }

    /** The distance to the nearest place without land, looking up to {@code chunks} away. */
    static double reach(double x, double z, int chunks, Land land) {
        int cx = Mth.floor(x / 16), cz = Mth.floor(z / 16);
        double nearest = chunks * 16;
        for (int ring = 0; ring <= chunks && (ring - 1) * 16 < nearest; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                // Only the edge of the square: the inside was looked at before.
                for (int dz = -ring; dz <= ring; dz += Math.abs(dx) == ring || ring == 0 ? 1 : 2 * ring) {
                    if (!land.isThere(cx + dx, cz + dz)) {
                        double awayX = Math.max(0, Math.max((cx + dx) * 16 - x, x - (cx + dx + 1) * 16));
                        double awayZ = Math.max(0, Math.max((cz + dz) * 16 - z, z - (cz + dz + 1) * 16));
                        nearest = Math.min(nearest, Math.sqrt(awayX * awayX + awayZ * awayZ));
                    }
                }
            }
        }
        return nearest;
    }

    /** The sections up to which land is hidden, by chunk. */
    private static volatile Long2IntMap hidden = Long2IntMaps.EMPTY_MAP;
    /** The lowest place of the surface, by chunk. */
    private static final Long2IntMap LOWEST = new Long2IntOpenHashMap();
    private static ClientLevel hiddenIn;
    private static int hiddenVersion, hiddenX, hiddenZ, hiddenChunks;

    /**
     * Before the game looks for the land in view. Where land is missing between the camera and land farther away, that
     * land's caves are in plain view. Distant Horizons fills the gap with its own ground, but shader packs draw the
     * game's own land over it, however far behind it is: the caves shine through. So what lies under the surface there
     * is left out.
     */
    public static void look() {
        ReplaySession session = ReplaySession.current();
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (session == null || !session.isLoaded() || level == null || !DistantHorizonsSupport.installed()) {
            hidden = Long2IntMaps.EMPTY_MAP;
            hiddenIn = null;
            LOWEST.clear();
            return;
        }
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        int x = Mth.floor(camera.x / 16), z = Mth.floor(camera.z / 16), chunks = 2 * mc.options.getEffectiveRenderDistance() + 8;
        if (level != hiddenIn) {
            LOWEST.clear();
        } else if (version == hiddenVersion && x == hiddenX && z == hiddenZ && chunks == hiddenChunks) {
            return;
        }
        hiddenIn = level;
        hiddenVersion = version;
        hiddenX = x;
        hiddenZ = z;
        hiddenChunks = chunks;
        ClientChunkCache land = level.getChunkSource();
        Long2IntMap now = new Long2IntOpenHashMap();
        LongList behind = behindGaps(x, z, chunks, (cx, cz) -> land.getChunk(cx, cz, false) != null);
        // With shader packs Sodium draws all land there is. Farther away nobody can look into a cave.
        for (int i = 0; i < land.storage.chunks.length(); i++) {
            LevelChunk chunk = land.storage.chunks.get(i);
            if (chunk != null && !keeps(x, z, chunks, chunk.getPos().x, chunk.getPos().z)) {
                behind.add(chunk.getPos().toLong());
            }
        }
        for (long at : behind) {
            int cx = ChunkPos.getX(at), cz = ChunkPos.getZ(at), ground = Integer.MAX_VALUE;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    LevelChunk chunk = land.getChunk(cx + dx, cz + dz, false);
                    if (chunk != null) {
                        ground = Math.min(ground, LOWEST.computeIfAbsent(chunk.getPos().toLong(), key -> lowestSurface(chunk)));
                    }
                }
            }
            now.put(at, sectionsBelow(ground));
        }
        hidden = now;
    }

    /** Whether a section is under the surface of land that is seen through a gap, see {@link #look}. */
    public static boolean isHidden(int sectionX, int sectionY, int sectionZ) {
        Long2IntMap now = hidden;
        if (now.isEmpty()) {
            return false;
        }
        long at = ChunkPos.asLong(sectionX, sectionZ);
        return now.containsKey(at) && sectionY < now.get(at);
    }

    private static int lowestSurface(LevelChunk chunk) {
        int lowest = Integer.MAX_VALUE;
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                lowest = Math.min(lowest, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z));
            }
        }
        return lowest;
    }

    /** The first section that is not wholly under a surface whose lowest block is at a height. */
    static int sectionsBelow(int ground) {
        return Math.floorDiv(ground, 16);
    }

    /** The land up to {@code chunks} away with a gap on the straight way to it. */
    static LongList behindGaps(int x, int z, int chunks, Land land) {
        LongList behind = new LongArrayList();
        int side = 2 * chunks + 1;
        boolean[] clear = new boolean[side * side];
        for (int ring = 0; ring <= chunks; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz += Math.abs(dx) == ring || ring == 0 ? 1 : 2 * ring) {
                    boolean before = true;
                    if (ring > 0) {
                        int nearerX = (int) Math.round(dx * (ring - 1) / (double) ring), nearerZ = (int) Math.round(dz * (ring - 1) / (double) ring);
                        before = clear[(nearerX + chunks) * side + nearerZ + chunks];
                    }
                    boolean there = land.isThere(x + dx, z + dz);
                    clear[(dx + chunks) * side + dz + chunks] = before && there;
                    if (there && !before) {
                        behind.add(ChunkPos.asLong(x + dx, z + dz));
                    }
                }
            }
        }
        return behind;
    }
}
