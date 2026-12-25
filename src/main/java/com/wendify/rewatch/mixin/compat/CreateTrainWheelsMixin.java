package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.CreateTrainPace;
import com.wendify.rewatch.compat.CreateWheels;
import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the cars of a train rolling smoothly in a replay: also while track breaks behind them, see {@link CreateWheels},
 * and when the server's messages came unevenly, see {@link CreateTrainPace}.
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.content.trains.entity.CarriageSyncData", remap = false)
public abstract class CreateTrainWheelsMixin {
    @Inject(method = "apply", at = @At("HEAD"), require = 0)
    private void rewatch$beforeNewGoal(@Coerce Entity entity, @Coerce Object carriage, CallbackInfo ci) {
        if (ReplaySession.current() != null) {
            CreateWheels.keepOnTrack(carriage, this);
            CreateTrainPace.beforeNewGoal(carriage, this);
        }
    }

    @Inject(method = "apply", at = @At("RETURN"), require = 0)
    private void rewatch$afterNewGoal(@Coerce Entity entity, @Coerce Object carriage, CallbackInfo ci) {
        ReplaySession replay = ReplaySession.current();
        if (replay != null) {
            CreateTrainPace.afterNewGoal(entity, carriage, this, entity.getType().updateInterval(), replay.serverClock(), replay.deliveringMs());
        }
    }

    @Inject(method = "approach", at = @At("HEAD"), require = 0)
    private void rewatch$beforeRolling(@Coerce Entity entity, @Coerce Object carriage, float part, CallbackInfo ci) {
        ReplaySession replay = ReplaySession.current();
        if (replay != null) {
            CreateWheels.keepOnTrack(carriage, this);
            CreateTrainPace.beforeRolling(entity, this, part, replay.serverClock(), replay.playedMs());
        }
    }
}
