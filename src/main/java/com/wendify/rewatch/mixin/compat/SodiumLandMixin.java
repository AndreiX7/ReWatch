package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.SodiumLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sodium goes over the land a limited number of times per frame, with a limited number of new pieces each time. After a
 * cut to much unseen land some can be left, which Sodium does not report. Iris skips this method in its shadow pass, so
 * only the camera's own view counts.
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager", remap = false)
public abstract class SodiumLandMixin {
    @Shadow(remap = false)
    public abstract boolean needsUpdate();

    @Inject(method = "uploadChunks", at = @At("RETURN"), remap = false, require = 0)
    private void rewatch$landLeft(CallbackInfo ci) {
        SodiumLand.setPending(needsUpdate());
    }
}
