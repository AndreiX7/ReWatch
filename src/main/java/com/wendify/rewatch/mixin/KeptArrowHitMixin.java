package com.wendify.rewatch.mixin;

import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * An arrow the replay keeps flying after the server stopped sending it (see ReplaySession.keepFlyingArrows) hits mobs
 * only on this client, where nothing can be hurt: the game would bounce it back, sending a falling arrow upward. It is
 * taken as the hit it would have been, and the arrow goes, as it does when it sticks in a mob.
 */
@Mixin(AbstractArrow.class)
public abstract class KeptArrowHitMixin {
    @Inject(method = "onHitEntity", at = @At("HEAD"), cancellable = true)
    private void rewatch$keptArrowHits(EntityHitResult result, CallbackInfo ci) {
        AbstractArrow arrow = (AbstractArrow) (Object) this;
        ReplaySession session = ReplaySession.current();
        if (arrow.level().isClientSide && session != null && session.isKeptArrow(arrow)) {
            arrow.discard();
            ci.cancel();
        }
    }
}
