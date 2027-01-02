package com.wendify.rewatch.mixin;

import com.wendify.rewatch.render.SoundCapture;
import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While a video is exported, sounds are written down for the video's soundtrack instead of being played. While a replay
 * jumps to another moment, the sounds of the stretch before it are left out.
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {
    @Shadow
    @Final
    private SoundManager soundManager;

    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void rewatch$capture(SoundInstance sound, CallbackInfo ci) {
        if (ReplaySession.isMuted()) {
            ci.cancel();
            return;
        }
        if (SoundCapture.isActive()) {
            SoundCapture.onPlay((SoundEngine) (Object) this, soundManager, sound);
            ci.cancel();
        }
    }

    /** Whoever keeps a sound going asks this, and starts it anew if it is not: one written down counts as playing. */
    @Inject(method = "isActive", at = @At("HEAD"), cancellable = true)
    private void rewatch$captured(SoundInstance sound, CallbackInfoReturnable<Boolean> cir) {
        if (SoundCapture.isActive()) {
            cir.setReturnValue(SoundCapture.isPlaying(sound));
        }
    }

    /** Far-off explosions and thunder, which the game plays a little later. */
    @Inject(method = "playDelayed", at = @At("HEAD"), cancellable = true)
    private void rewatch$muteDelayed(SoundInstance sound, int delay, CallbackInfo ci) {
        if (ReplaySession.isMuted()) {
            ci.cancel();
        }
    }
}
