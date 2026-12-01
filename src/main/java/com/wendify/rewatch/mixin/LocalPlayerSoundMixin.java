package com.wendify.rewatch.mixin;

import com.wendify.rewatch.record.OwnSounds;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The recording player's own body sounds: footsteps, splashes, eating, hurting... */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerSoundMixin {
    @Inject(method = "playSound(Lnet/minecraft/sounds/SoundEvent;FF)V", at = @At("HEAD"))
    private void rewatch$ownSound(SoundEvent sound, float volume, float pitch, CallbackInfo ci) {
        OwnSounds.ofPlayer((LocalPlayer) (Object) this, sound, volume, pitch);
    }
}
