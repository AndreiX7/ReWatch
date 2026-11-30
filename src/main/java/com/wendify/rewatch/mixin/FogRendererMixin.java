package com.wendify.rewatch.mixin;

import com.wendify.rewatch.render.ExportJob;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.FogRenderer;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The fog turns orange when looking towards a rising or setting sun. A 360° frame is six views looking different ways,
 * so each would get a different fog colour and the seams would show. While a 360° video renders, all six use the
 * camera's heading instead.
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    @Redirect(method = "setupColor", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;getLookVector()Lorg/joml/Vector3f;"))
    private static Vector3f rewatch$sameFogForAllViews(Camera camera) {
        Vector3f look = ExportJob.fogLook();
        return look != null ? look : camera.getLookVector();
    }
}
