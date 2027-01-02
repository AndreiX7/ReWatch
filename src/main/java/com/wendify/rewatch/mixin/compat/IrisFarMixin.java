package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.replay.ReplayLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Shader packs leave out Distant Horizons' land up to the view distance, where they expect the game's own. In a replay
 * that can end sooner (see {@link ReplayLand}), so they are told how far it really reaches.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CameraUniforms", remap = false)
public abstract class IrisFarMixin {
    @Inject(method = "getRenderDistanceInBlocks", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private static void rewatch$asFarAsThereIsLand(CallbackInfoReturnable<Integer> cir) {
        int most = cir.getReturnValueI();
        int reach = Math.max(16, (int) ReplayLand.reach(most));
        if (reach < most) {
            cir.setReturnValue(reach);
        }
    }
}
