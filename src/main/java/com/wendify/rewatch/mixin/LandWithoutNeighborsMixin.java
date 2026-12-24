package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.wendify.rewatch.render.ExportJob;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Land at the edge of what was recorded has no neighbor there. The game does not build such a piece, but when it is in
 * view it starts on it in every frame and drops it again, so an export would wait for it without end. While exporting
 * it is left alone; it stays marked, and is built once its neighbors are there.
 */
@Mixin(LevelRenderer.class)
public abstract class LandWithoutNeighborsMixin {
    @ModifyExpressionValue(method = "compileSections", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;isDirty()Z"))
    private boolean rewatch$onlyWhatCanBeBuilt(boolean dirty, @Local SectionRenderDispatcher.RenderSection section) {
        return dirty && (!ExportJob.isRunning() || section.hasAllNeighbors());
    }
}
