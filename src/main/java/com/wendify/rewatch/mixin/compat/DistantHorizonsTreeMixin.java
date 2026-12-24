package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.DistantHorizonsLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes after each pass over the far land what is still being loaded, for {@link DistantHorizonsLand}. */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.render.QuadTree.LodQuadTree", remap = false)
public abstract class DistantHorizonsTreeMixin {
    @Inject(method = "updateAllRenderSections", at = @At("RETURN"), remap = false, require = 0)
    private void rewatch$passDone(CallbackInfo ci) {
        DistantHorizonsLand.passDone(this);
    }
}
