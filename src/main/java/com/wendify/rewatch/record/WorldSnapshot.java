package com.wendify.rewatch.record;

import com.wendify.rewatch.replay.ReplayLand;
import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetDefaultSpawnPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.scores.PlayerTeam;

/**
 * Rebuilds, as packets, what the client currently knows about the world: used when a recording starts in the middle
 * of a session, where the server will not send it all again. The result is what a server would send to a joining
 * player (login, chunks, entities, players, time, weather, border), followed by the recording player's own entity.
 * Modded client-only state that never travels in vanilla packets cannot be rebuilt and starts empty.
 */
public final class WorldSnapshot {
    private WorldSnapshot() {
    }

    public static List<Packet<?>> capture(Minecraft mc) {
        return capture(mc, e -> true);
    }

    /**
     * As {@link #capture(Minecraft)}, with only the entities {@code include} accepts (the replay leaves out its own
     * client-only puppets, which are re-created from the timeline). Rides and leashes to a left-out entity go too.
     */
    public static List<Packet<?>> capture(Minecraft mc, java.util.function.Predicate<Entity> include) {
        capturing = Thread.currentThread();
        try {
            return captureWorld(mc, include);
        } finally {
            capturing = null;
        }
    }

    /** The thread a snapshot is being taken on: the server of a singleplayer world builds the same packets on its own. */
    private static volatile Thread capturing;
    /** Kinds of things already reported as left out, so that a snapshot every few seconds does not fill the log. */
    private static final Set<Object> REPORTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static boolean isCapturing() {
        return Thread.currentThread() == capturing;
    }

    /** Something (mostly another mod's) failed when asked for its data; the snapshot goes on without that data. */
    public static void leftOut(Object type, Object where, Throwable error) {
        if (REPORTED.add(type)) {
            com.wendify.rewatch.ReWatch.LOGGER.warn("Snapshot: left out the data of {} at {}, which could not be read", type, where, error);
        }
    }

    private static List<Packet<?>> captureWorld(Minecraft mc, java.util.function.Predicate<Entity> include) {
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        ClientPacketListener connection = mc.getConnection();
        if (level == null || player == null || connection == null) {
            throw new IllegalStateException("Not in a world");
        }
        List<Packet<?>> out = new ArrayList<>();
        // Chunk light arrives in a queue the renderer works through a little each frame; finish it first, or chunks
        // that arrived moments ago would be captured without their light and replay dark.
        for (int i = 0; i < 10_000 && !level.isLightUpdateQueueEmpty(); i++) {
            level.pollLightUpdates();
        }
        level.getChunkSource().getLightEngine().runLightUpdates();

        CommonPlayerSpawnInfo spawn = new CommonPlayerSpawnInfo(level.dimensionTypeRegistration(), level.dimension(),
                level.getBiomeManager().biomeZoomSeed, mc.gameMode.getPlayerMode(), mc.gameMode.getPreviousPlayerMode(),
                level.isDebug(), level.getLevelData().isFlat, player.getLastDeathLocation(), player.getPortalCooldown());
        out.add(new ClientboundLoginPacket(player.getId(), level.getLevelData().isHardcore(), connection.levels(), 20,
                ReplayLand.recordedRadius(connection.serverChunkRadius), connection.serverSimulationDistance, player.isReducedDebugInfo(),
                player.shouldShowDeathScreen(), player.getDoLimitedCrafting(), spawn, false));

        // Tab list, so player entities can be created and have skins.
        List<ClientboundPlayerInfoUpdatePacket.Entry> entries = new ArrayList<>();
        for (PlayerInfo info : connection.getOnlinePlayers()) {
            entries.add(new ClientboundPlayerInfoUpdatePacket.Entry(info.getProfile().getId(), info.getProfile(),
                    connection.getListedOnlinePlayers().contains(info), info.getLatency(), info.getGameMode(),
                    info.getTabListDisplayName(), null));
        }
        if (!entries.isEmpty()) {
            ClientboundPlayerInfoUpdatePacket infos = new ClientboundPlayerInfoUpdatePacket(EnumSet.of(
                    ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                    ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
                    ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
                    ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY,
                    ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), List.of());
            infos.entries = entries;
            out.add(infos);
        }
        for (PlayerTeam team : level.getScoreboard().getPlayerTeams()) {
            out.add(ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true));
        }

        out.add(new ClientboundSetTimePacket(level.getGameTime(), level.getDayTime(),
                level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)));
        out.add(new ClientboundInitializeBorderPacket(level.getWorldBorder()));
        out.add(new ClientboundSetDefaultSpawnPositionPacket(level.getSharedSpawnPos(), level.getSharedSpawnAngle()));
        if (level.isRaining()) {
            out.add(new ClientboundGameEventPacket(ClientboundGameEventPacket.START_RAINING, 0));
            out.add(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, level.getRainLevel(1)));
            out.add(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, level.getThunderLevel(1)));
        }

        ClientChunkCache.Storage storage = level.getChunkSource().storage;
        out.add(new ClientboundSetChunkCacheCenterPacket(storage.viewCenterX, storage.viewCenterZ));
        out.add(new ClientboundGameEventPacket(ClientboundGameEventPacket.LEVEL_CHUNKS_LOAD_START, 0));
        out.add(new ClientboundPlayerPositionPacket(player.getX(), player.getY(), player.getZ(), player.getYRot(),
                player.getXRot(), Set.of(), 0));
        AtomicReferenceArray<LevelChunk> chunks = storage.chunks;
        for (int i = 0; i < chunks.length(); i++) {
            LevelChunk chunk = chunks.get(i);
            if (chunk != null && !chunk.isEmpty() && ReplayLand.isRecorded(storage, chunk.getPos().x, chunk.getPos().z)) {
                out.add(new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null));
            }
        }

        // Before the entities: some of them live on a ship.
        out.addAll(com.wendify.rewatch.compat.Ships.capture(level));

        // Blocks being broken right now, by others: the player's own cracks are never recorded, so nothing would end them.
        ((com.wendify.rewatch.mixin.LevelRendererAccessor) mc.levelRenderer).rewatch$destroyingBlocks().forEach((breaker, cracks) -> {
            if (breaker != player.getId()) {
                out.add(new net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket(breaker, cracks.getPos(), cracks.getProgress()));
            }
        });

        List<Entity> withPassengers = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == player || entity.isRemoved() || !include.test(entity)) {
                continue;
            }
            try {
                List<Packet<?>> packets = new ArrayList<>();
                packets.add(addEntity(entity));
                Packet<?> spawnData = complexSpawnData(entity);
                if (spawnData != null) {
                    packets.add(spawnData);
                }
                if (com.wendify.rewatch.compat.Ships.isAboard(entity)) {
                    // Its next steps count from its place on the ship.
                    packets.add(com.wendify.rewatch.compat.Ships.teleport(entity, entity.getPositionCodec().decode(0, 0, 0)));
                }
                packets.addAll(entityState(entity));
                out.addAll(packets);
            } catch (Exception | LinkageError e) {
                leftOut(entity.getType(), entity.blockPosition(), e);
                continue;
            }
            if (entity.getPassengers().stream().anyMatch(include)) {
                withPassengers.add(entity);
            }
        }
        for (Entity vehicle : withPassengers) {
            out.add(new ClientboundSetPassengersPacket(vehicle));
        }
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof Leashable leashable && leashable.getLeashHolder() != null
                    && include.test(entity) && include.test(leashable.getLeashHolder())) {
                out.add(new ClientboundSetEntityLinkPacket(entity, leashable.getLeashHolder()));
            }
        }
        // Boss bars already on the screen: the server only sends their changes from here on.
        for (BossEvent bar : mc.gui.getBossOverlay().events.values()) {
            out.add(ClientboundBossEventPacket.createAddPacket(bar));
        }
        return out;
    }

    /**
     * The extra spawn data a NeoForge server sends right after the spawn packet of an entity that has some (Create's
     * moving contraptions, for one); without it such entities would come back empty or not at all.
     */
    @org.jetbrains.annotations.Nullable
    public static Packet<?> complexSpawnData(Entity entity) {
        if (!(entity instanceof net.neoforged.neoforge.entity.IEntityWithComplexSpawn)) {
            return null;
        }
        try {
            return new net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket(
                    new net.neoforged.neoforge.network.payload.AdvancedAddEntityPayload(entity));
        } catch (RuntimeException e) {
            com.wendify.rewatch.ReWatch.LOGGER.warn("Could not capture the spawn data of {}", entity, e);
            return null;
        }
    }

    /** The packet a server would send to make this entity appear. */
    public static ClientboundAddEntityPacket addEntity(Entity entity) {
        int data = 0;
        if (entity instanceof FallingBlockEntity falling) {
            data = Block.getId(falling.getBlockState());
        } else if (entity instanceof FishingHook hook) {
            data = hook.getOwner() == null ? hook.getId() : hook.getOwner().getId();
        } else if (entity instanceof Projectile projectile) {
            data = projectile.getOwner() == null ? 0 : projectile.getOwner().getId();
        } else if (entity instanceof HangingEntity hanging) {
            data = hanging.getDirection().get3DDataValue();
        }
        if (entity instanceof BlockAttachedEntity attached) {
            return new ClientboundAddEntityPacket(entity, data, attached.getPos());
        }
        return new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), entity.getX(), entity.getY(), entity.getZ(),
                entity.getXRot(), entity.getYRot(), entity.getType(), data, entity.getDeltaMovement(), entity.getYHeadRot());
    }

    /** Synced data, equipment, attributes and effects of an entity that was just added. */
    public static List<Packet<?>> entityState(Entity entity) {
        List<Packet<?>> out = new ArrayList<>();
        List<SynchedEntityData.DataValue<?>> values = allValues(entity.getEntityData());
        if (!values.isEmpty()) {
            out.add(new ClientboundSetEntityDataPacket(entity.getId(), values));
        }
        if (entity instanceof LivingEntity living) {
            List<Pair<EquipmentSlot, ItemStack>> equipment = equipment(living);
            if (!equipment.isEmpty()) {
                out.add(new ClientboundSetEquipmentPacket(living.getId(), equipment));
            }
            if (!living.getAttributes().getSyncableAttributes().isEmpty()) {
                out.add(new ClientboundUpdateAttributesPacket(living.getId(), living.getAttributes().getSyncableAttributes()));
            }
            for (MobEffectInstance effect : living.getActiveEffects()) {
                out.add(new ClientboundUpdateMobEffectPacket(living.getId(), effect, false));
            }
        }
        return out;
    }

    public static List<Pair<EquipmentSlot, ItemStack>> equipment(LivingEntity living) {
        List<Pair<EquipmentSlot, ItemStack>> list = new ArrayList<>();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = living.getItemBySlot(slot);
            if (!stack.isEmpty()) {
                list.add(Pair.of(slot, stack.copy()));
            }
        }
        return list;
    }

    /** Every synced value, including those at their default (getNonDefaultValues would skip them). */
    public static List<SynchedEntityData.DataValue<?>> allValues(SynchedEntityData data) {
        List<SynchedEntityData.DataValue<?>> values = new ArrayList<>();
        for (SynchedEntityData.DataItem<?> item : data.itemsById) {
            if (item != null) {
                values.add(item.value());
            }
        }
        return values;
    }
}
