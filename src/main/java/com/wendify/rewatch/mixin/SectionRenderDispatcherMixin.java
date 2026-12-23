package com.wendify.rewatch.mixin;

import com.wendify.rewatch.render.PendingLand;
import net.minecraft.client.renderer.SectionBufferBuilderPool;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.util.thread.ProcessorMailbox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells an export whether land is still being built (see {@link PendingLand}). */
@Mixin(SectionRenderDispatcher.class)
public abstract class SectionRenderDispatcherMixin implements PendingLand {
    @Shadow
    @Final
    private SectionBufferBuilderPool bufferPool;
    @Shadow
    @Final
    private ProcessorMailbox<Runnable> mailbox;

    /** Every piece being built holds one of the buffers; this many are free when none is. */
    @Unique
    private int rewatch$allBuffers;
    /** Work was handed out since the last time asked, so it cannot be in the picture yet. */
    @Unique
    private boolean rewatch$handedOut;

    @Inject(method = "schedule", at = @At("HEAD"))
    private void rewatch$handedOut(CallbackInfo ci) {
        rewatch$handedOut = true;
    }

    @Override
    public boolean rewatch$pending() {
        boolean handedOut = rewatch$handedOut;
        rewatch$handedOut = false;
        int free = bufferPool.getFreeBufferCount();
        rewatch$allBuffers = Math.max(rewatch$allBuffers, free);
        return handedOut || mailbox.size() > 0 || free < rewatch$allBuffers;
    }
}
