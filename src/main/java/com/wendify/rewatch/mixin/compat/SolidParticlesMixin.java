package com.wendify.rewatch.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.wendify.rewatch.render.LateParticles;
import com.wendify.rewatch.replay.ReplaySession;
import java.util.function.Predicate;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Hands a replay's solid particles to {@link LateParticles}. Applied only when Iris is installed. */
@Mixin(LevelRenderer.class)
public abstract class SolidParticlesMixin {
    private static final String RENDER = "Lnet/minecraft/client/particle/ParticleEngine;render(Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;Ljava/util/function/Predicate;)V";

    // The three calls in renderLevel: 0 everything (Fabulous graphics, never with shaders), 1 solid, 2 see-through.
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = RENDER, ordinal = 1), require = 0)
    private void rewatch$solidParticles(ParticleEngine engine, LightTexture light, Camera camera, float partialTick,
            Frustum frustum, Predicate<ParticleRenderType> types, Operation<Void> original) {
        if (!ReplaySession.isActive()
                || !LateParticles.keep(() -> original.call(engine, light, camera, partialTick, frustum, types))) {
            original.call(engine, light, camera, partialTick, frustum, types);
        }
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = RENDER, ordinal = 2), require = 0)
    private void rewatch$seeThroughParticles(ParticleEngine engine, LightTexture light, Camera camera, float partialTick,
            Frustum frustum, Predicate<ParticleRenderType> types, Operation<Void> original) {
        LateParticles.draw();
        original.call(engine, light, camera, partialTick, frustum, types);
    }
}
