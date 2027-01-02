package com.wendify.rewatch.replay;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ClientboundStoreCookiePacket;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.cookie.ClientboundCookieRequestPacket;
import net.minecraft.network.protocol.game.ClientboundAwardStatsPacket;
import net.minecraft.network.protocol.game.ClientboundCommandSuggestionsPacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundCooldownPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundHorseScreenOpenPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.network.protocol.game.ClientboundOpenBookPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ClientboundPlaceGhostRecipePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatEndPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatEnterPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerLookAtPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRecipePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSelectAdvancementsTabPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTickingStatePacket;
import net.minecraft.network.protocol.game.ClientboundTickingStepPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.network.protocol.game.CommonPlayerSpawnInfo;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.network.payload.ModdedNetworkPayload;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import net.neoforged.neoforge.network.payload.ModdedNetworkSetupFailedPayload;
import org.jetbrains.annotations.Nullable;

/**
 * Decides what each recorded packet does in playback. The world is replayed as it was, but the viewer is a separate
 * spectator camera: everything addressed to the recording player personally (their health, inventory, screens,
 * game mode, teleports, death) is left out, and the login and respawn packets are rewritten so the camera joins as a
 * spectator with an entity id of its own.
 */
final class PacketFilter {
    /** The camera's entity id; far above anything a server hands out. */
    static final int CAMERA_ENTITY_ID = Integer.MAX_VALUE - 7;

    /** Messages of Sable that open a second connection to the server, or act on the player who receives them. */
    private static final java.util.Set<String> ABOUT_THE_PLAYER =
            java.util.Set.of("sable:udp_activation", "sable:freeze_player", "sable:enter_gizmo_mode");

    private PacketFilter() {
    }

    /**
     * @param fastForward true while skipping ahead: sounds and particles are left out (they would all play at once)
     * @param placeCamera true until the camera has been put somewhere: the next own-position packet is let through
     * @return the packet to deliver, or null to drop it
     */
    @Nullable
    static Packet<?> filter(Packet<?> packet, boolean fastForward, boolean placeCamera, boolean showChat) {
        // Never acted on in a replay.
        if (packet instanceof ClientboundKeepAlivePacket || packet instanceof ClientboundPingPacket
                || packet instanceof ClientboundDisconnectPacket || packet instanceof ClientboundTransferPacket
                || packet instanceof ClientboundResourcePackPushPacket || packet instanceof ClientboundResourcePackPopPacket
                || packet instanceof ClientboundStoreCookiePacket || packet instanceof ClientboundCookieRequestPacket) {
            return null;
        }
        // Mod channel negotiation: playback sets up every channel itself.
        if (packet instanceof ClientboundCustomPayloadPacket custom
                && (custom.payload() instanceof ModdedNetworkQueryPayload || custom.payload() instanceof ModdedNetworkPayload
                || custom.payload() instanceof ModdedNetworkSetupFailedPayload)) {
            return null;
        }
        if (packet instanceof ClientboundCustomPayloadPacket custom && ABOUT_THE_PLAYER.contains(custom.payload().type().id().toString())) {
            return null;
        }
        if (packet instanceof ClientboundLoginPacket login) {
            return new ClientboundLoginPacket(CAMERA_ENTITY_ID, false, login.levels(), login.maxPlayers(), login.chunkRadius(),
                    login.simulationDistance(), false, false, false, spectator(login.commonPlayerSpawnInfo()), false);
        }
        if (packet instanceof ClientboundRespawnPacket respawn) {
            return new ClientboundRespawnPacket(spectator(respawn.commonPlayerSpawnInfo()), respawn.dataToKeep());
        }
        if (packet instanceof ClientboundPlayerPositionPacket pos) {
            if (!placeCamera) {
                return null;
            }
            if (!pos.getRelativeArguments().isEmpty()) {
                return pos;
            }
            // Start a few blocks behind and above the recording player, looking at them, not inside their head.
            double yaw = Math.toRadians(pos.getYRot());
            double back = 3.5;
            double x = pos.getX() + Math.sin(yaw) * back;
            double z = pos.getZ() - Math.cos(yaw) * back;
            return new ClientboundPlayerPositionPacket(x, pos.getY() + 1.2, z, pos.getYRot(), 15F,
                    pos.getRelativeArguments(), pos.getId());
        }
        // About the recording player personally.
        if (packet instanceof ClientboundSetHealthPacket || packet instanceof ClientboundSetExperiencePacket
                || packet instanceof ClientboundPlayerAbilitiesPacket || packet instanceof ClientboundSetCarriedItemPacket
                || packet instanceof ClientboundContainerSetContentPacket || packet instanceof ClientboundContainerSetSlotPacket
                || packet instanceof ClientboundContainerSetDataPacket || packet instanceof ClientboundContainerClosePacket
                || packet instanceof ClientboundOpenScreenPacket || packet instanceof ClientboundOpenBookPacket
                || packet instanceof ClientboundOpenSignEditorPacket || packet instanceof ClientboundHorseScreenOpenPacket
                || packet instanceof ClientboundMerchantOffersPacket || packet instanceof ClientboundSetCameraPacket
                || packet instanceof ClientboundPlayerLookAtPacket || packet instanceof ClientboundPlayerCombatKillPacket
                || packet instanceof ClientboundPlayerCombatEnterPacket || packet instanceof ClientboundPlayerCombatEndPacket
                || packet instanceof ClientboundCooldownPacket || packet instanceof ClientboundAwardStatsPacket
                || packet instanceof ClientboundUpdateAdvancementsPacket || packet instanceof ClientboundSelectAdvancementsTabPacket
                || packet instanceof ClientboundRecipePacket || packet instanceof ClientboundPlaceGhostRecipePacket
                || packet instanceof ClientboundCommandSuggestionsPacket) {
            return null;
        }
        // Playback controls the clock.
        if (packet instanceof ClientboundTickingStatePacket || packet instanceof ClientboundTickingStepPacket) {
            return null;
        }
        if (packet instanceof ClientboundGameEventPacket event) {
            ClientboundGameEventPacket.Type type = event.getEvent();
            if (type == ClientboundGameEventPacket.CHANGE_GAME_MODE || type == ClientboundGameEventPacket.WIN_GAME
                    || type == ClientboundGameEventPacket.DEMO_EVENT || type == ClientboundGameEventPacket.ARROW_HIT_PLAYER
                    || type == ClientboundGameEventPacket.PUFFER_FISH_STING || type == ClientboundGameEventPacket.GUARDIAN_ELDER_EFFECT
                    || type == ClientboundGameEventPacket.NO_RESPAWN_BLOCK_AVAILABLE || type == ClientboundGameEventPacket.IMMEDIATE_RESPAWN) {
                return null;
            }
        }
        if (!showChat && (packet instanceof ClientboundPlayerChatPacket || packet instanceof ClientboundDisguisedChatPacket
                || packet instanceof ClientboundSystemChatPacket chat && !chat.overlay())) {
            return null;
        }
        if (fastForward && (packet instanceof ClientboundSoundPacket || packet instanceof ClientboundSoundEntityPacket
                || packet instanceof ClientboundLevelParticlesPacket || packet instanceof ClientboundLevelEventPacket
                || packet instanceof ClientboundExplodePacket)) {
            return null;
        }
        return packet;
    }

    static CommonPlayerSpawnInfo spectator(CommonPlayerSpawnInfo info) {
        return new CommonPlayerSpawnInfo(info.dimensionType(), info.dimension(), info.seed(), GameType.SPECTATOR,
                GameType.SPECTATOR, info.isDebug(), info.isFlat(), info.lastDeathLocation(), info.portalCooldown());
    }
}
