package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.wendify.rewatch.actor.ActorDirector;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The game draws an entity only once the terrain at its feet has been built, and terrain is built when it is first seen.
 * A giant filling the picture while its feet never came into view would stay invisible, so a body whose pose takes it out
 * of its box does not wait for that.
 */
@Mixin(LevelRenderer.class)
public abstract class PosedBodyTerrainMixin {
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiled(Lnet/minecraft/core/BlockPos;)Z"), require = 0)
    private boolean rewatch$drawnElsewhere(LevelRenderer renderer, BlockPos pos, Operation<Boolean> original, @Local Entity entity) {
        return original.call(renderer, pos) || !ActorDirector.isEmpty() && ActorDirector.leavesItsBox(entity);
    }
}
