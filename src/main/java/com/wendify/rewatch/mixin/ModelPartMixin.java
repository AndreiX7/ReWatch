package com.wendify.rewatch.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wendify.rewatch.client.editor.PartCapture;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The part posing gizmo's capture: where each part of the posed actor starts drawing. Costs one static field read per
 * part draw when nothing is being captured. Applied early (low priority number) so a mod that cancels part drawing at
 * the head to draw parts its own way still lets this run first.
 */
@Mixin(value = ModelPart.class, priority = 500)
public abstract class ModelPartMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At("HEAD"))
    private void rewatch$capture(PoseStack poseStack, VertexConsumer buffer, int light, int overlay, int color,
                                 CallbackInfo ci) {
        if (PartCapture.active) {
            PartCapture.onPartRender((ModelPart) (Object) this, poseStack);
        }
    }
}
