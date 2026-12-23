package com.wendify.rewatch.replay;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.network.payload.ModdedNetworkQueryPayload;
import org.jetbrains.annotations.Nullable;

/**
 * Tells from the recorded configuration packets whether the server ran NeoForge. NeoForge writes some data differently
 * on such a connection (potions with custom effects carry one more field), so playback must read it the same way.
 */
final class RecordedServer {
    private boolean neoForge;

    /**
     * Call with every configuration packet, before it is handled.
     *
     * @return the connection type to read the coming play packets with when this packet ends the phase, else null
     */
    @Nullable
    ConnectionType note(Packet<?> packet) {
        // The same sign the game itself goes by: only a NeoForge server asks for the client's channels.
        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof ModdedNetworkQueryPayload) {
            neoForge = true;
        }
        if (!(packet instanceof ClientboundFinishConfigurationPacket)) {
            return null;
        }
        ConnectionType type = neoForge ? ConnectionType.NEOFORGE : ConnectionType.OTHER;
        // A proxy can send the player on to another server, which starts a new configuration phase.
        neoForge = false;
        return type;
    }
}
