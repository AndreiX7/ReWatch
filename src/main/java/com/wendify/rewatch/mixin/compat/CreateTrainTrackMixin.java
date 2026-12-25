package com.wendify.rewatch.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.wendify.rewatch.replay.ReplaySession;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A train looks up which rail network it is on every tenth tick only. When the track behind it is cut, it stops until
 * then and jumps ahead after. In a replay it looks every tick.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.trains.entity.CarriageContraptionEntity", remap = false)
public abstract class CreateTrainTrackMixin {
    @ModifyExpressionValue(method = "tickContraption", require = 0, at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lcom/simibubi/create/content/trains/entity/CarriageContraptionEntity;tickCount:I"))
    private int rewatch$everyTick(int ticks) {
        return ReplaySession.current() == null ? ticks : 0;
    }
}
