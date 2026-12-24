package com.wendify.rewatch.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Lets a replay play faster than real time. The game follows a tick rate below 20 a second, but never runs its own
 * ticks shorter than 50 ms, so without this every speed above 1x played at 1x.
 */
@Mixin(Minecraft.class)
public abstract class FastPlaybackMixin {
    @Shadow
    public ClientLevel level;

    @ModifyReturnValue(method = "getTickTargetMillis", at = @At("RETURN"))
    private float rewatch$fastPlayback(float millis) {
        if (level == null || !ReplaySession.isActive() || !level.tickRateManager().runsNormally()) {
            return millis;
        }
        return Math.min(millis, level.tickRateManager().millisecondsPerTick());
    }
}
