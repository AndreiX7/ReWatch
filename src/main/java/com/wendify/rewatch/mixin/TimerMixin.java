package com.wendify.rewatch.mixin;

import com.wendify.rewatch.render.ExportJob;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While a video is exported, the game's clock stops following real time: the export says how many ticks to run before
 * each frame and at which partial tick to draw it, so every frame shows exactly the moment it should.
 */
@Mixin(DeltaTracker.Timer.class)
public abstract class TimerMixin {
    @Shadow
    private float deltaTicks;
    @Shadow
    private float deltaTickResidual;
    @Shadow
    private float pausedDeltaTickResidual;
    @Shadow
    private long lastMs;

    @Inject(method = "advanceTime", at = @At("HEAD"), cancellable = true)
    private void rewatch$exportClock(long time, boolean advanceGameTime, CallbackInfoReturnable<Integer> cir) {
        if (!ExportJob.isRunning()) {
            return;
        }
        int ticks = ExportJob.ticksForFrame();
        float partial = ExportJob.partialTick();
        deltaTicks = ticks;
        deltaTickResidual = partial;
        pausedDeltaTickResidual = partial;
        // Real time keeps going meanwhile; when the export ends the clock should not try to catch up on it.
        lastMs = time;
        cir.setReturnValue(advanceGameTime ? ticks : 0);
    }
}
