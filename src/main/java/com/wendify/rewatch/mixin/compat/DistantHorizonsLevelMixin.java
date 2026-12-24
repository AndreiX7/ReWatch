package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.DistantHorizonsLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Finds the level Distant Horizons works on, for {@link DistantHorizonsLand}. */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.level.ClientLevelModule", remap = false)
public abstract class DistantHorizonsLevelMixin {
    @Inject(method = "clientTick", at = @At("HEAD"), remap = false, require = 0)
    private void rewatch$levelTicked(CallbackInfo ci) {
        DistantHorizonsLand.levelTicked(this);
    }
}
