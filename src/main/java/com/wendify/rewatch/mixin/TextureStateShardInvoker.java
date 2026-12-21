package com.wendify.rewatch.mixin;

import java.util.Optional;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The texture a texture state binds (empty for none), for the onion skin. */
@Mixin(RenderStateShard.EmptyTextureStateShard.class)
public interface TextureStateShardInvoker {
    @Invoker("cutoutTexture")
    Optional<ResourceLocation> rewatch$cutoutTexture();
}
