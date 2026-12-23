package com.wendify.rewatch.mixin;

import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * NeoForge's configuration listener keeps its own connection type, set only when the server's channel query arrives.
 * Playback sets the channels up itself (the query is not replayed), so it marks the listener as a finished NeoForge
 * connection here; otherwise NeoForge takes the replay for a vanilla server, refuses mods with required channels
 * (Create and many others) and decodes modded data the vanilla way. When the configuration ends, playback sets the type
 * of the recorded server instead, because the world's packets must be read the way that server wrote them.
 */
@Mixin(ClientConfigurationPacketListenerImpl.class)
public interface ClientConfigurationAccessor {
    @Accessor(value = "connectionType", remap = false)
    void rewatch$setConnectionType(ConnectionType type);

    @Accessor(value = "initializedConnection", remap = false)
    void rewatch$setInitializedConnection(boolean initialized);
}
