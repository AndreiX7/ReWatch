package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * An error while a packet is handled ends the connection. For a server that is right; in a replay it would close the
 * whole recording because one message, mostly another mod's, does not fit after a jump. There it is left out instead.
 */
@Mixin(Connection.class)
public abstract class ReplayPacketGuardMixin {
    @WrapOperation(method = "channelRead0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/Connection;genericsFtw(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;)V"))
    private void rewatch$leaveOutFailing(Packet<?> packet, PacketListener listener, Operation<Void> handle) {
        ReplaySession session = ReplaySession.current();
        if (session == null || !session.canLeaveOut((Connection) (Object) this, packet, listener)) {
            handle.call(packet, listener);
            return;
        }
        try {
            handle.call(packet, listener);
        } catch (Exception | LinkageError e) {
            session.leftOut(packet, e);
        }
    }
}
