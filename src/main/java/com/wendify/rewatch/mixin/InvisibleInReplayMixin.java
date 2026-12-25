package com.wendify.rewatch.mixin;

import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Spectators see invisible bodies as ghosts, and the replay camera is a spectator. Whoever was invisible in the game
 * (an invisibility potion, an armor stand that only carries a hat) has to stay invisible in the replay and in videos.
 */
@Mixin(Entity.class)
public abstract class InvisibleInReplayMixin {
    @Inject(method = "isInvisibleTo", at = @At("HEAD"), cancellable = true)
    private void rewatch$noGhosts(Player viewer, CallbackInfoReturnable<Boolean> cir) {
        Entity self = (Entity) (Object) this;
        if (self.level().isClientSide && ReplaySession.isActive()) {
            cir.setReturnValue(self.isInvisible());
        }
    }
}
