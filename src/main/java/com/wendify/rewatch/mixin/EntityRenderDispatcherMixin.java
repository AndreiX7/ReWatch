package com.wendify.rewatch.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wendify.rewatch.actor.DebugActors;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Whole-body poses for entities that a living-entity renderer does not draw (the Ender Dragon, modded renderers):
 * applied on the dispatcher's pose stack just before the renderer is called, inside the dispatcher's own push/pop.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Shadow
    public abstract <T extends Entity> EntityRenderer<? super T> getRenderer(T entity);

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private <E extends Entity> void rewatch$rootPoseOther(E entity, double x, double y, double z, float yaw,
            float partialTick, PoseStack poseStack, MultiBufferSource buffer, int light, CallbackInfo ci) {
        if (!DebugActors.isEmpty() && !(getRenderer(entity) instanceof LivingEntityRenderer<?, ?>)) {
            DebugActors.applyRootOther(entity, poseStack);
        }
    }
}
