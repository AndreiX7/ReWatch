package com.wendify.rewatch.mixin.compat;

import com.wendify.rewatch.replay.ReplayLand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * With the camera where there is no land, Sodium draws everything in view, caves included, as it cannot tell what hides
 * what from there. Leaves the caves out in a replay (see {@link ReplayLand#look}).
 */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.lists.TreeSectionCollector", remap = false)
public abstract class SodiumOutsideMixin {
    @Inject(method = "<init>", at = @At("RETURN"), remap = false, require = 0)
    private void rewatch$look(CallbackInfo ci) {
        ReplayLand.look();
    }

    @Inject(method = "visit(III)V", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void rewatch$noCaves(int x, int y, int z, CallbackInfo ci) {
        if (ReplayLand.isHidden(x, y, z)) {
            ci.cancel();
        }
    }
}
