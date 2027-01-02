package com.wendify.rewatch.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.wendify.rewatch.replay.ReplayLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Keeps the fade into Distant Horizons' land near the view distance in a replay (see {@link ReplayLand}). */
@Pseudo
@Mixin(targets = {
        "com.seibel.distanthorizons.common.render.openGl.postProcessing.fade.GlDhVanillaFadeShader",
        "com.seibel.distanthorizons.common.render.openGl.postProcessing.fade.GlDhVanillaFadeShader_neoforge"
}, remap = false)
public abstract class DistantHorizonsFadeMixin {
    @ModifyExpressionValue(method = "onApplyUniforms", at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/core/util/RenderUtil;getNearClipPlaneInBlocks()F", remap = false), remap = false, require = 0)
    private float rewatch$whereItWas(float changed) {
        return ReplayLand.ownFarLandFrom(changed);
    }
}
