package com.wendify.rewatch.mixin;

import com.wendify.rewatch.record.OwnSounds;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sounds the game plays for something the recording player did, which the server never sends back to them. */
@Mixin(ClientLevel.class)
public abstract class OwnSoundsMixin {
    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/player/Player;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
            at = @At("HEAD"))
    private void rewatch$atPosition(Player player, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source,
            float volume, float pitch, long seed, CallbackInfo ci) {
        OwnSounds.atPosition(player, x, y, z, sound, source, volume, pitch, seed);
    }

    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
            at = @At("HEAD"))
    private void rewatch$atEntity(Player player, Entity entity, Holder<SoundEvent> sound, SoundSource source, float volume,
            float pitch, long seed, CallbackInfo ci) {
        OwnSounds.atEntity(player, entity, sound, source, volume, pitch, seed);
    }
}
