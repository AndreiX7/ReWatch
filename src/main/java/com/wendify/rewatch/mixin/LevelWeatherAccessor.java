package com.wendify.rewatch.mixin;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The thunder as the server sent it; the game's own getter mixes in the rain. */
@Mixin(Level.class)
public interface LevelWeatherAccessor {
    @Accessor("thunderLevel")
    float rewatch$thunderLevel();
}
