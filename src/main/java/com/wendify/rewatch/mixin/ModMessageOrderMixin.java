package com.wendify.rewatch.mixin;

import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.client.Minecraft;
import net.minecraft.util.thread.ReentrantBlockableEventLoop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mod messages ask the game to handle them on its main thread. A replay hands its packets over from inside a task of that
 * thread, where such a request would wait until the task is done: a jump would play seconds of the world before the first
 * mod message of that stretch counts. So they are handled on the spot, in the order they were recorded.
 */
@Mixin(ReentrantBlockableEventLoop.class)
public abstract class ModMessageOrderMixin {
    @Inject(method = "scheduleExecutables", at = @At("HEAD"), cancellable = true)
    private void rewatch$onTheSpot(CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof Minecraft mc && ReplaySession.isHandingOverModMessage() && mc.isSameThread()) {
            cir.setReturnValue(false);
        }
    }
}
