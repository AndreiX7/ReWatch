package com.wendify.rewatch.mixin;

import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.replay.ReplaySession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Instant flying for the replay camera: it moves at full speed while a key is held and stops the moment it is let go,
 * instead of speeding up and drifting to a halt as creative flight does.
 * <p>
 * Just before the game moves the player, the speed is set so that this tick's step is exactly the step flying reaches
 * once it has settled: across, the game adds {@code a} (the key push) and keeps 91% each tick, so it settles at a step
 * of {@code a / 0.09}; up and down it adds {@code 3s} and keeps 60%, settling at a step of {@code 7.5s}.
 */
@Mixin(Player.class)
public abstract class CameraFlyingMixin {
    @Inject(method = "travel", at = @At("HEAD"))
    private void rewatch$instantFlying(Vec3 input, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if ((Object) this != mc.player || !ReplaySession.isActive() || !ReWatchConfig.CAMERA_INSTANT_STOP.get()) {
            return;
        }
        LocalPlayer player = mc.player;
        ReplaySession session = ReplaySession.current();
        if (!player.getAbilities().flying || player.isPassenger() || session == null || session.camera().forcedPose() != null) {
            return;
        }
        float speed = player.getAbilities().getFlyingSpeed() * (player.isSprinting() ? 2 : 1);
        // The key push across, as the game works it out (Entity.getInputVector).
        double ax = 0, az = 0;
        double ix = input.x, iz = input.z, length = Math.sqrt(ix * ix + iz * iz);
        if (length > 1e-4) {
            if (length > 1) {
                ix /= length;
                iz /= length;
            }
            double sin = Math.sin(Math.toRadians(player.getYRot())), cos = Math.cos(Math.toRadians(player.getYRot()));
            ax = (ix * cos - iz * sin) * speed;
            az = (iz * cos + ix * sin) * speed;
        }
        // The game adds the push again while moving, so leave it out here.
        double across = 1 / 0.09 - 1;
        int vertical = (player.input.jumping ? 1 : 0) - (player.input.shiftKeyDown ? 1 : 0);
        player.setDeltaMovement(ax * across, vertical * 7.5 * speed, az * across);
    }
}
