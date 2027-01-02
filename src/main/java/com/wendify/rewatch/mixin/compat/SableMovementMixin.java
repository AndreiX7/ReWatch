package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.record.Recorder;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Where ships are goes around the game's connection: straight to the client in singleplayer, over UDP on a server. Both
 * ways end here. Only when neither works is it sent like everything else, and that does not come through this method.
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.network.packets.ClientboundSableSnapshotDualPacket", remap = false)
public abstract class SableMovementMixin {
    @Inject(method = "handleClient(Lnet/minecraft/world/level/Level;)V", at = @At("HEAD"), require = 0)
    private void rewatch$record(Level level, CallbackInfo ci) {
        Recorder.onSideMessage((CustomPacketPayload) this);
    }
}
