package com.wendify.rewatch.mixin;

import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Minecraft treats a player as a spectator (flying through blocks, no collisions, no "inside a block" overlay) only if
 * the player list says so. The replay camera is not in the recorded player list, so without this it would bump into
 * blocks like a normal player.
 */
@Mixin(AbstractClientPlayer.class)
public abstract class ClientPlayerSpectatorMixin {
    @Inject(method = "isSpectator", at = @At("HEAD"), cancellable = true)
    private void rewatch$cameraIsSpectator(CallbackInfoReturnable<Boolean> cir) {
        if (ReplaySession.isActive() && (Object) this == Minecraft.getInstance().player) {
            cir.setReturnValue(true);
        }
    }
}
