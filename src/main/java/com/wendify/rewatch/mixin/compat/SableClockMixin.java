package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.replay.ReplaySession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** In a replay, ships are shown at the tick the replay's own clock says, not at a guess of how fast the server runs. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.network.client.ClientSableInterpolationState", remap = false)
public abstract class SableClockMixin {
    @Inject(method = "tick", at = @At("HEAD"), require = 0)
    private void rewatch$nextTick(CallbackInfo ci) {
        ReplaySession session = ReplaySession.current();
        if (session != null) {
            session.advanceShips();
        }
    }

    @Inject(method = "getTickPointer", at = @At("HEAD"), cancellable = true, require = 0)
    private void rewatch$replayTick(CallbackInfoReturnable<Double> cir) {
        ReplaySession session = ReplaySession.current();
        if (session != null && !Double.isNaN(session.shipTick())) {
            cir.setReturnValue(session.shipTick());
        }
    }
}
