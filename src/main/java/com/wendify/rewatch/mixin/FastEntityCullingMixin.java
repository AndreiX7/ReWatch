package com.wendify.rewatch.mixin;

import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The game leaves out entities that are outside the view, judged by where they are at the end of the tick, but draws
 * them on the way there from where the tick began. A camera riding a fast arrow looks at the drawn place while the end
 * of the tick is several blocks ahead, out of view: the arrow would blink, once a tick. In a replay the whole way counts.
 */
@Mixin(Entity.class)
public abstract class FastEntityCullingMixin {
    @Inject(method = "getBoundingBoxForCulling", at = @At("RETURN"), cancellable = true)
    private void rewatch$wholeWay(CallbackInfoReturnable<AABB> cir) {
        Entity self = (Entity) (Object) this;
        if (ReplaySession.current() == null || !self.level().isClientSide) {
            return;
        }
        double dx = self.xOld - self.getX(), dy = self.yOld - self.getY(), dz = self.zOld - self.getZ();
        if (dx != 0 || dy != 0 || dz != 0) {
            cir.setReturnValue(cir.getReturnValue().expandTowards(dx, dy, dz));
        }
    }
}
