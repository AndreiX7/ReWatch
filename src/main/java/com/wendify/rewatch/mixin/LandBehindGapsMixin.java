package com.wendify.rewatch.mixin;

import com.wendify.rewatch.replay.ReplayLand;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leaves out caves that are seen through missing land in a replay (see {@link ReplayLand#look}). */
@Mixin(LevelRenderer.class)
public abstract class LandBehindGapsMixin {
    @Shadow
    @Final
    private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;

    // Sodium replaces the method, and has a mixin of its own.
    @Inject(method = "applyFrustum", at = @At("TAIL"), require = 0)
    private void rewatch$noCaves(CallbackInfo ci) {
        ReplayLand.look();
        visibleSections.removeIf(section -> {
            BlockPos at = section.getOrigin();
            return ReplayLand.isHidden(SectionPos.blockToSectionCoord(at.getX()), SectionPos.blockToSectionCoord(at.getY()),
                    SectionPos.blockToSectionCoord(at.getZ()));
        });
    }
}
