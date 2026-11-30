package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.wendify.rewatch.render.ExportJob;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * While exporting, the game renders at the video's size, which is not the window's. Instead of the plain copy to the
 * window (which would show the frame in a corner), the frame is scaled to fit the window with black bars.
 *
 * <p>A wrap rather than a redirect, so other mods changing the same call still work alongside ReWatch.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftBlitMixin {
    @WrapOperation(method = "runTick", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen(II)V"))
    private void rewatch$letterbox(RenderTarget target, int width, int height, Operation<Void> original) {
        if (!ExportJob.isRunning() || !ExportJob.showFitted(target)) {
            original.call(target, width, height);
        }
    }
}
