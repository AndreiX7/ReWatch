package com.wendify.rewatch.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wendify.rewatch.actor.DebugActors;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Actor poses on living entities, applied while drawing and undone in the same call: the whole-body transform right
 * after the renderer's own body rotation (so the name tag stays upright), the limb poses right after vanilla's
 * setupAnim (so they win over vanilla and over mods that animate there), and every touched part put back at the end.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, M extends EntityModel<T>> {
    @Shadow
    protected M model;

    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;setupRotations(Lnet/minecraft/world/entity/LivingEntity;Lcom/mojang/blaze3d/vertex/PoseStack;FFFF)V", shift = At.Shift.AFTER))
    private void rewatch$rootPose(T entity, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
            int light, CallbackInfo ci) {
        if (!DebugActors.isEmpty()) {
            DebugActors.applyRoot(entity, poseStack);
        }
    }

    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Lnet/minecraft/world/entity/Entity;FFFFF)V", shift = At.Shift.AFTER))
    private void rewatch$partPose(T entity, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
            int light, CallbackInfo ci) {
        if (!DebugActors.isEmpty()) {
            DebugActors.applyParts(entity, model);
        }
    }

    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("TAIL"))
    private void rewatch$restore(T entity, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
            int light, CallbackInfo ci) {
        DebugActors.restoreParts();
    }
}
