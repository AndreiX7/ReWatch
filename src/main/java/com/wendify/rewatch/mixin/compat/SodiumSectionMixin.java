package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.compat.LandSection;
import com.wendify.rewatch.replay.ReplayLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/** Lets {@link SodiumGapMixin} ask where a piece of Sodium's land is. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSection", remap = false)
public abstract class SodiumSectionMixin implements LandSection {
    @Shadow(remap = false)
    public abstract int getChunkX();

    @Shadow(remap = false)
    public abstract int getChunkY();

    @Shadow(remap = false)
    public abstract int getChunkZ();

    @Override
    public boolean rewatch$isHidden() {
        return ReplayLand.isHidden(getChunkX(), getChunkY(), getChunkZ());
    }
}
