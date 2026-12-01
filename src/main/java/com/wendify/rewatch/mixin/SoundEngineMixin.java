package com.wendify.rewatch.mixin;

import com.wendify.rewatch.render.SoundCapture;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While a video is exported, sounds are written down for the video's soundtrack instead of being played. */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {
    @Shadow
    @Final
    private SoundManager soundManager;

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void rewatch$capture(SoundInstance sound, CallbackInfo ci) {
        if (SoundCapture.isActive()) {
            SoundCapture.onPlay((SoundEngine) (Object) this, soundManager, sound);
            ci.cancel();
        }
    }
}
