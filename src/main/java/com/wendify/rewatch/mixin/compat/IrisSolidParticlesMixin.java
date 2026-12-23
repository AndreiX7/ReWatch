package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.render.LateParticles;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells {@link LateParticles} when a shader pack has drawn the entities: Iris then starts on the hand, before it lights
 * the picture. Applied only when Iris is installed; if a later version changes this code, particles draw as before.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public abstract class IrisSolidParticlesMixin {
    @Inject(method = "beginLevelRendering()V", at = @At("HEAD"), remap = false, require = 0)
    private void rewatch$beginFrame(CallbackInfo ci) {
        LateParticles.beginShaderFrame();
    }

    @Inject(method = "beginHand()V", at = @At("HEAD"), remap = false, require = 0)
    private void rewatch$entitiesDrawn(CallbackInfo ci) {
        LateParticles.draw();
    }
}
