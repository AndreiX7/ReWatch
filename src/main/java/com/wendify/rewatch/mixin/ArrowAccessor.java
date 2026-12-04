package com.wendify.rewatch.mixin;

import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Whether an arrow is stuck in a block (the game keeps this to itself in 1.21.1). */
@Mixin(AbstractArrow.class)
public interface ArrowAccessor {
    @Accessor("inGround")
    boolean rewatch$inGround();
}
