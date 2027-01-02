package com.wendify.rewatch.replay;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The land around the camera of a replay. A recording holds the land around the recorded player, and the game drops it
 * as they move on; but the camera is somewhere else, often behind. So land stays a good way longer in a replay. And the
 * far land of Distant Horizons, which leaves out a circle around the camera as wide as the view distance, is told how
 * far the land really reaches from there, or a strip in between would be drawn by neither.
 */
public final class ReplayLand {
    /** How many chunks farther than while recording land is kept. */
    static final int EXTRA = 16;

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
            return new ClientboundSetChunkCacheRadiusPacket(radius.getRadius() + EXTRA);
        }
        if (level == null) {
            return packet;
        }
        ClientChunkCache.Storage storage = level.getChunkSource().storage;
        if (packet instanceof ClientboundForgetLevelChunkPacket forget) {
            return keeps(storage.viewCenterX, storage.viewCenterZ, storage.chunkRadius, forget.pos().x, forget.pos().z) ? null : packet;
        }
        if (packet instanceof ClientboundSetChunkCacheCenterPacket center) {
            // Now, while the game still finds it: it looks for land only around the centre.
            List<ChunkPos> left = new ArrayList<>();
            for (int i = 0; i < storage.chunks.length(); i++) {
                LevelChunk chunk = storage.chunks.get(i);
                if (chunk != null && !keeps(center.getX(), center.getZ(), storage.chunkRadius, chunk.getPos().x, chunk.getPos().z)) {
                    left.add(chunk.getPos());
                }
            }
            left.forEach(unload);
        }
        return packet;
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
}
