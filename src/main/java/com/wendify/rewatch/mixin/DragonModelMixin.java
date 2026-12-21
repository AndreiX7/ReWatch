package com.wendify.rewatch.mixin;

import com.wendify.rewatch.actor.DebugActors;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.jetbrains.annotations.Nullable;

/**
 * The dragon's real jaw as its talking mouth: the dragon sets its jaw angle from its wing beat inside renderToBuffer
 * (the first xRot it writes there); while it is "talking" that angle comes from the mouth shape instead.
 * Phase 0 only; the fully poseable dragon gets its own draw path in phase 8.
 */
@Mixin(targets = "net.minecraft.client.renderer.entity.EnderDragonRenderer$DragonModel")
public abstract class DragonModelMixin {
    @Shadow
    @Nullable
    private EnderDragon entity;

    @Redirect(method = "renderToBuffer", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/model/geom/ModelPart;xRot:F", opcode = org.objectweb.asm.Opcodes.PUTFIELD,
            ordinal = 0))
    private void rewatch$jaw(ModelPart jaw, float vanilla) {
        if (entity != null && !DebugActors.isEmpty() && DebugActors.mouth(entity) != DebugActors.MouthMode.OFF) {
            jaw.xRot = DebugActors.talkingShape().jawAngle();
        } else {
            jaw.xRot = vanilla;
        }
    }
}
