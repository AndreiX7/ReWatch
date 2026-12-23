package com.wendify.rewatch.mixin;

import com.wendify.rewatch.render.PendingLand;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells an export whether the search for the land in view is still going on (see {@link PendingLand}). */
@Mixin(SectionOcclusionGraph.class)
public abstract class SectionOcclusionGraphMixin implements PendingLand {
    @Shadow
    private boolean needsFullUpdate;
    @Shadow
    @Nullable
    private Future<?> fullUpdateTask;
    @Shadow
    @Final
    private AtomicBoolean needsFrustumUpdate;

    /** Whether the game itself draws the land; Sodium never updates this graph. */
    @Unique
    private boolean rewatch$used;
    /** Something the search has to go on from since it last ran: a finished piece of land, a new chunk. */
    @Unique
    private volatile boolean rewatch$news;

    @Inject(method = "update", at = @At("HEAD"))
    private void rewatch$searching(CallbackInfo ci) {
        rewatch$used = true;
        rewatch$news = false;
    }

    @Inject(method = {"onSectionCompiled", "onChunkLoaded"}, at = @At("RETURN"))
    private void rewatch$news(CallbackInfo ci) {
        rewatch$news = true;
    }

    @Override
    public boolean rewatch$pending() {
        return rewatch$used && (needsFullUpdate || fullUpdateTask != null && !fullUpdateTask.isDone()
                || needsFrustumUpdate.get() || rewatch$news);
    }
}
