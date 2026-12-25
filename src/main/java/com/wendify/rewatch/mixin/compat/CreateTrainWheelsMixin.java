package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.CreateWheels;
import com.wendify.rewatch.replay.ReplaySession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the cars of a train rolling smoothly in a replay while track breaks behind them, see {@link CreateWheels}. */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.trains.entity.CarriageSyncData", remap = false)
public abstract class CreateTrainWheelsMixin {
    @Inject(method = "apply", at = @At("HEAD"), require = 0)
    private void rewatch$beforeNewGoal(@Coerce Object entity, @Coerce Object carriage, CallbackInfo ci) {
        rewatch$keepOnTrack(carriage);
    }

    @Inject(method = "approach", at = @At("HEAD"), require = 0)
    private void rewatch$beforeRolling(@Coerce Object entity, @Coerce Object carriage, float part, CallbackInfo ci) {
        rewatch$keepOnTrack(carriage);
    }

    @Unique
    private void rewatch$keepOnTrack(Object carriage) {
        if (ReplaySession.current() != null) {
            CreateWheels.keepOnTrack(carriage, this);
        }
    }
}
