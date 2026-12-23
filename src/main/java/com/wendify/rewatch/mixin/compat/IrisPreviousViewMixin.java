package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.render.ExportJob;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Shader packs carry clouds, light and smoothing over from the frame before, by working out where each point was on the
 * screen then. In a 360° export every view looks a quarter turn away from the one before. What lay behind that one is
 * mirrored into its picture by this sum, and packs took over the wrong piece (seen as holes in Photon's clouds). While
 * such views render, the previous camera sees every point off the screen, which packs handle as "nothing to carry
 * over". Applied only when Iris is installed; if a later version changes this code, the mixin is skipped.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.MatrixUniforms$Previous", remap = false)
public abstract class IrisPreviousViewMixin {
    @Inject(method = "get()Lorg/joml/Matrix4fc;", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private void rewatch$nothingCarriedOver(CallbackInfoReturnable<Matrix4fc> cir) {
        if (ExportJob.viewsJump()) {
            cir.setReturnValue(new Matrix4f(ExportJob.OFF_SCREEN));
        }
    }
}
