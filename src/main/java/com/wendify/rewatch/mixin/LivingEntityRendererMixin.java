package com.wendify.rewatch.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wendify.rewatch.actor.ActorDirector;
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
 * Actor poses on living entities, applied while drawing and undone in the same call: borrowed values (walk cycle,
 * body heading) at the start, the whole-body transform right after the renderer's own body rotation (so the name tag
 * stays upright; a running puppet's lean rides on it), the limb poses right after vanilla's setupAnim (so they win
 * over vanilla and over mods that animate there; a running puppet's wider arm swing goes first, under them), and
 * everything put back at the end.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, M extends EntityModel<T>> {
    private static final String RENDER = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V";

    @Shadow
    protected M model;

    @Inject(method = RENDER, at = @At("HEAD"))
    private void rewatch$begin(T entity, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
            int light, CallbackInfo ci) {
        if (!ActorDirector.isEmpty()) {
            ActorDirector.beginLiving(entity, partialTick);
        }
    }

    @Inject(method = RENDER, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;setupRotations(Lnet/minecraft/world/entity/LivingEntity;Lcom/mojang/blaze3d/vertex/PoseStack;FFFF)V", shift = At.Shift.AFTER))
    private void rewatch$rootPose(T entity, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
            int light, CallbackInfo ci) {
        if (!ActorDirector.isEmpty()) {
            ActorDirector.rootPose(entity, poseStack);
        }
        if (com.wendify.rewatch.actor.PuppetDirector.hasGait()) {
            com.wendify.rewatch.actor.PuppetDirector.gaitRoot(entity, model, poseStack);
        }
        if (!DebugActors.isEmpty()) {
            DebugActors.applyRoot(entity, poseStack);
        }
    }

    @Inject(method = RENDER, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Lnet/minecraft/world/entity/Entity;FFFFF)V", shift = At.Shift.AFTER))
    private void rewatch$partPose(T entity, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
            int light, CallbackInfo ci) {
        if (com.wendify.rewatch.actor.PuppetDirector.hasGait()) {
            com.wendify.rewatch.actor.PuppetDirector.gaitParts(entity, model);
        }
        if (!ActorDirector.isEmpty()) {
            ActorDirector.partPose(entity, model);
        }
        if (!DebugActors.isEmpty()) {
            DebugActors.applyParts(entity, model);
        }
        if (com.wendify.rewatch.client.editor.PartCapture.wants(entity)) {
            com.wendify.rewatch.client.editor.PartCapture.beginLiving(entity, model);
        }
    }

    @Inject(method = RENDER, at = @At("TAIL"))
    private void rewatch$restore(T entity, float yaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
            int light, CallbackInfo ci) {
        if (com.wendify.rewatch.client.editor.PartCapture.active) {
            com.wendify.rewatch.client.editor.PartCapture.end();
        }
        DebugActors.restoreParts();
        com.wendify.rewatch.actor.Rigs.restore();
        ActorDirector.endLiving(entity);
    }
}
