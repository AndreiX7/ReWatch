package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.LandSection;
import com.wendify.rewatch.replay.ReplayLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Leaves out caves that are seen through missing land in a replay, with Sodium (see {@link ReplayLand#look}). */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.occlusion.OcclusionCuller", remap = false)
public abstract class SodiumGapMixin {
    @Inject(method = "findVisible", at = @At("HEAD"), remap = false, require = 0)
    private void rewatch$look(CallbackInfo ci) {
        ReplayLand.look();
    }

    @Inject(method = "isSectionVisible", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void rewatch$noCaves(@Coerce Object section, @Coerce Object viewport, float distance, CallbackInfoReturnable<Boolean> cir) {
        if (section instanceof LandSection land && land.rewatch$isHidden()) {
            cir.setReturnValue(false);
        }
    }
}
