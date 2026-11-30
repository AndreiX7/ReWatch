package com.wendify.rewatch.mixin;

import com.wendify.rewatch.record.PacketTap;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sees every decoded packet the client receives, before it is handled, so it can be recorded. */
@Mixin(Connection.class)
public abstract class ConnectionMixin {
    @Inject(method = "channelRead0", at = @At("HEAD"))
    private void rewatch$tap(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
        PacketTap.onReceive((Connection) (Object) this, packet);
    }
}
