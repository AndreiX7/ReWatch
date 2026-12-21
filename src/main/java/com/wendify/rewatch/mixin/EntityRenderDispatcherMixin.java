package com.wendify.rewatch.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wendify.rewatch.actor.ActorDirector;
import com.wendify.rewatch.actor.DebugActors;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Actors at the dispatcher: hidden ones are not drawn (nor culled into view), pinned ones are always drawn (their
 * drawn place is not their bounding box) and moved to their pin, and entities that a living-entity renderer does not
 * draw (the Ender Dragon, modded renderers) get their whole-body pose here.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Shadow
    public abstract <T extends Entity> EntityRenderer<? super T> getRenderer(T entity);

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void rewatch$cull(E entity, Frustum frustum, double camX, double camY, double camZ,
            CallbackInfoReturnable<Boolean> cir) {
        if (ActorDirector.isEmpty()) {
            return;
        }
        if (ActorDirector.hidden(entity)) {
            cir.setReturnValue(false);
        } else if (ActorDirector.pinned(entity)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void rewatch$hide(E entity, double x, double y, double z, float yaw, float partialTick,
            PoseStack poseStack, MultiBufferSource buffer, int light, CallbackInfo ci) {
        if (!ActorDirector.isEmpty() && ActorDirector.hidden(entity)) {
            ci.cancel();
        }
    }

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private <E extends Entity> void rewatch$beforeRenderer(E entity, double x, double y, double z, float yaw,
            float partialTick, PoseStack poseStack, MultiBufferSource buffer, int light, CallbackInfo ci) {
        boolean living = getRenderer(entity) instanceof LivingEntityRenderer<?, ?>;
        if (!ActorDirector.isEmpty()) {
            ActorDirector.beforeRenderer(entity, partialTick, poseStack, living);
        }
        if (!DebugActors.isEmpty() && !living) {
            DebugActors.applyRootOther(entity, poseStack);
        }
    }
}
