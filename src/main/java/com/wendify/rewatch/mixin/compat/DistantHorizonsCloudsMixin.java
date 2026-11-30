package com.wendify.rewatch.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wendify.rewatch.compat.DistantHorizonsSupport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Distant Horizons moves its clouds by the computer's clock. In a replay they follow the replay's time instead, so
 * they stand still when the replay is paused and move the same way in every export. Applied only when Distant
 * Horizons is installed; if a later version changes this code, the mixin is skipped rather than failing.
 */
@Pseudo
@Mixin(targets = "com.seibel.distanthorizons.core.render.renderer.CloudRenderHandler", remap = false)
public abstract class DistantHorizonsCloudsMixin {
    @WrapOperation(method = "preRender", at = @At(value = "INVOKE", target = "Ljava/lang/System;currentTimeMillis()J"),
            remap = false, require = 0)
    private long rewatch$replayClock(Operation<Long> original) {
        return DistantHorizonsSupport.cloudClockMs(original.call());
    }
}
