package com.wendify.rewatch.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wendify.rewatch.actor.ActorDirector;
import com.wendify.rewatch.actor.DebugActors;
import com.wendify.rewatch.actor.DragonRig;
import com.wendify.rewatch.timeline.Pose;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The dragon's draw call. When the dragon is an actor with any dragon bone keyed this frame, {@link DragonRig} draws
 * it instead (the game's motion for every bone not keyed, the keys on top); otherwise vanilla runs untouched.
 *
 * <p>Also the dragon's real jaw as its debug talking mouth: vanilla sets the jaw angle from its wing beat inside
 * renderToBuffer (the first xRot it writes there); while it is "talking" that angle comes from the mouth shape.
 */
@Mixin(targets = "net.minecraft.client.renderer.entity.EnderDragonRenderer$DragonModel")
public abstract class DragonModelMixin {
    @Shadow
    @Nullable
    private EnderDragon entity;
    @Shadow
    private float a;

    @Shadow @Final private ModelPart head;
    @Shadow @Final private ModelPart neck;
    @Shadow @Final private ModelPart jaw;
    @Shadow @Final private ModelPart body;
    @Shadow @Final private ModelPart leftWing;
    @Shadow @Final private ModelPart leftWingTip;
    @Shadow @Final private ModelPart leftFrontLeg;
    @Shadow @Final private ModelPart leftFrontLegTip;
    @Shadow @Final private ModelPart leftFrontFoot;
    @Shadow @Final private ModelPart leftRearLeg;
    @Shadow @Final private ModelPart leftRearLegTip;
    @Shadow @Final private ModelPart leftRearFoot;
    @Shadow @Final private ModelPart rightWing;
    @Shadow @Final private ModelPart rightWingTip;
    @Shadow @Final private ModelPart rightFrontLeg;
    @Shadow @Final private ModelPart rightFrontLegTip;
    @Shadow @Final private ModelPart rightFrontFoot;
    @Shadow @Final private ModelPart rightRearLeg;
    @Shadow @Final private ModelPart rightRearLegTip;
    @Shadow @Final private ModelPart rightRearFoot;

    @Unique
    private DragonRig.Parts rewatch$parts;

    @Inject(method = "renderToBuffer", at = @At("HEAD"), cancellable = true, require = 0)
    private void rewatch$posed(PoseStack poseStack, VertexConsumer buffer, int light, int overlay, int color,
                               CallbackInfo ci) {
        if (entity == null) {
            return;
        }
        if (com.wendify.rewatch.client.editor.PartCapture.wants(entity)) {
            com.wendify.rewatch.client.editor.PartCapture.beginDragon(entity, rewatch$parts());
        }
        ActorDirector.Resolved r = ActorDirector.get(entity);
        if (r == null || r.pose() == null) {
            return;
        }
        Map<String, Pose.Bone> bones = r.pose().bones();
        if (bones.isEmpty() || !DragonRig.posesAny(bones)) {
            return;
        }
        DragonRig.render(rewatch$parts(), entity, a, bones, rewatch$debugJaw(), poseStack, buffer, light, overlay,
                color);
        rewatch$endCapture();
        ci.cancel();
    }

    @Inject(method = "renderToBuffer", at = @At("TAIL"), require = 0)
    private void rewatch$drawn(PoseStack poseStack, VertexConsumer buffer, int light, int overlay, int color,
                               CallbackInfo ci) {
        rewatch$endCapture();
    }

    @Unique
    private static void rewatch$endCapture() {
        if (com.wendify.rewatch.client.editor.PartCapture.active) {
            com.wendify.rewatch.client.editor.PartCapture.end();
        }
    }

    @Unique
    private DragonRig.Parts rewatch$parts() {
        if (rewatch$parts == null) {
            rewatch$parts = new DragonRig.Parts(head, neck, jaw, body, leftWing, leftWingTip, rightWing, rightWingTip,
                    leftFrontLeg, leftFrontLegTip, leftFrontFoot, rightFrontLeg, rightFrontLegTip, rightFrontFoot,
                    leftRearLeg, leftRearLegTip, leftRearFoot, rightRearLeg, rightRearLegTip, rightRearFoot);
        }
        return rewatch$parts;
    }

    @Redirect(method = "renderToBuffer", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/model/geom/ModelPart;xRot:F", opcode = org.objectweb.asm.Opcodes.PUTFIELD,
            ordinal = 0))
    private void rewatch$jaw(ModelPart jaw, float vanilla) {
        Float talking = rewatch$debugJaw();
        jaw.xRot = talking != null ? talking : vanilla;
    }

    /** The debug talking mouth's jaw angle, or null when this dragon is not talking. */
    @Unique
    @Nullable
    private Float rewatch$debugJaw() {
        if (entity != null && !com.wendify.rewatch.actor.ActorDirector.isEmpty()) {
            com.wendify.rewatch.actor.ActorDirector.Resolved r = com.wendify.rewatch.actor.ActorDirector.mouth(entity);
            if (r != null) {
                return r.mouth().jawAngle();
            }
        }
        if (entity != null && !DebugActors.isEmpty() && DebugActors.mouth(entity) != DebugActors.MouthMode.OFF) {
            return DebugActors.talkingShape().jawAngle();
        }
        return null;
    }
}
