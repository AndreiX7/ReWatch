package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.CreateTrainPace;
import com.wendify.rewatch.replay.ReplaySession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps a train car rolling in a replay when it is uncoupled, see {@link CreateTrainPace#keepWheels}. */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.trains.entity.CarriageContraptionEntity", remap = false)
public abstract class CreateTrainCarMixin {
    @Inject(method = "bindCarriage", at = @At("RETURN"), require = 0)
    private void rewatch$keepWheels(CallbackInfo ci) {
        if (ReplaySession.current() != null) {
            CreateTrainPace.keepWheels(this);
        }
    }
}
