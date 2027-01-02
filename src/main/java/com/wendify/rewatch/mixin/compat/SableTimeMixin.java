package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.record.Recorder;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The ship counter that goes with the places (see {@link SableMovementMixin}), unless it came over the connection. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotInfoDualPacket", remap = false)
public abstract class SableTimeMixin {
    @Unique
    private boolean rewatch$overConnection;

    @Inject(method = "handle", at = @At("HEAD"), require = 0)
    private void rewatch$alreadyRecorded(CallbackInfo ci) {
        rewatch$overConnection = true;
    }

    @Inject(method = "handleClient(Lnet/minecraft/world/level/Level;)V", at = @At("HEAD"), require = 0)
    private void rewatch$record(Level level, CallbackInfo ci) {
        if (!rewatch$overConnection) {
            Recorder.onSideMessage((CustomPacketPayload) this);
        }
    }
}
