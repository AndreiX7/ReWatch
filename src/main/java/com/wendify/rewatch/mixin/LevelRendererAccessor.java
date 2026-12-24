package com.wendify.rewatch.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.server.level.BlockDestructionProgress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The search for the land in view, for an export to wait for. */
@Mixin(LevelRenderer.class)
public interface LevelRendererAccessor {
    @Accessor("sectionOcclusionGraph")
    SectionOcclusionGraph rewatch$sectionOcclusionGraph();

    /** The cracks of blocks being broken, by who breaks them. */
    @Accessor("destroyingBlocks")
    Int2ObjectMap<BlockDestructionProgress> rewatch$destroyingBlocks();
}
