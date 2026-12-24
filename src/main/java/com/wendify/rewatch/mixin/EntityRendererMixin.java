package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.wendify.rewatch.actor.ActorDirector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A body that is drawn somewhere else (pinned, or moved by its pose) takes the light of the place where it is seen. */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {
    @ModifyExpressionValue(method = "getPackedLightCoords", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;getLightProbePosition(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 rewatch$lightWhereItIsSeen(Vec3 own, Entity entity, float partialTick) {
        return ActorDirector.isEmpty() ? own : ActorDirector.lightProbe(entity, partialTick, own);
    }
}
