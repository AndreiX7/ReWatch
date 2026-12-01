package com.wendify.rewatch.mixin;

import com.wendify.rewatch.record.OwnSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Marks sounds that came from the server, so they are not taken for the player's own (they are recorded already). */
@Mixin(ClientPacketListener.class)
public abstract class ServerSoundPacketMixin {
    @Inject(method = "handleSoundEvent", at = @At("HEAD"))
    private void rewatch$soundStart(ClientboundSoundPacket packet, CallbackInfo ci) {
        // On the network thread the handler only hands itself over to the game thread.
        if (Minecraft.getInstance().isSameThread()) {
            OwnSounds.handlingServerSound(true);
        }
    }

    @Inject(method = "handleSoundEvent", at = @At("RETURN"))
    private void rewatch$soundEnd(ClientboundSoundPacket packet, CallbackInfo ci) {
        OwnSounds.handlingServerSound(false);
    }

    @Inject(method = "handleSoundEntityEvent", at = @At("HEAD"))
    private void rewatch$entitySoundStart(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
        if (Minecraft.getInstance().isSameThread()) {
            OwnSounds.handlingServerSound(true);
        }
    }

    @Inject(method = "handleSoundEntityEvent", at = @At("RETURN"))
    private void rewatch$entitySoundEnd(ClientboundSoundEntityPacket packet, CallbackInfo ci) {
        OwnSounds.handlingServerSound(false);
    }
}
