package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wendify.rewatch.render.ExportJob;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.FogRenderer;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The fog turns orange when looking towards a rising or setting sun. A 360° frame is six views looking different ways,
 * so each would get a different fog colour and the seams would show. While a 360° video renders, all six use the
 * camera's heading instead.
 *
 * <p>A wrap rather than a redirect, so other mods changing the same call still work alongside ReWatch.
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    @WrapOperation(method = "setupColor", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;getLookVector()Lorg/joml/Vector3f;"))
    private static Vector3f rewatch$sameFogForAllViews(Camera camera, Operation<Vector3f> original) {
        Vector3f look = ExportJob.fogLook();
        return look != null ? look : original.call(camera);
    }
}
