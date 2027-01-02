package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.replay.ReplayLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Distant Horizons starts drawing where the game's own land ends, which in a replay can be closer (see {@link ReplayLand}). */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.util.RenderUtil", remap = false)
public abstract class DistantHorizonsNearMixin {
    @Inject(method = "getNearClipPlaneInBlocks", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private static void rewatch$fromWhereLandEnds(CallbackInfoReturnable<Float> cir) {
        float own = cir.getReturnValueF();
        float from = ReplayLand.farLandFrom(own);
        if (from < own) {
            cir.setReturnValue(from);
        }
    }
}
