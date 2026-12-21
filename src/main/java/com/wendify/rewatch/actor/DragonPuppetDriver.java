package com.wendify.rewatch.actor;

import com.wendify.rewatch.timeline.MoveBlend;
import com.wendify.rewatch.timeline.TrackKey;
import com.wendify.rewatch.timeline.Xform;
import java.util.List;
import java.util.function.DoubleFunction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.jetbrains.annotations.Nullable;

/**
 * Keeps an Ender Dragon puppet alive-looking without ticking it: its neck and tail follow its own path (the renderer
 * bends them along the dragon's recent headings and heights, which vanilla records each tick), and its wings beat.
 * A dragon's body faces the opposite way to its yaw, so a puppet is turned round to face its Move keys.
 */
final class DragonPuppetDriver {
    /** One wing beat every this many milliseconds (vanilla's cruising beat). */
    static final double FLAP_MS = 500;

    private DragonPuppetDriver() {
    }

    /** The yaw a dragon entity needs so its head faces {@code yaw}. */
    static float entityYaw(float yaw) {
        return Mth.wrapDegrees(yaw + 180);
    }

    static void drive(EnderDragon d, List<TrackKey<Xform>> keys, double replayMs, float partial) {
        float yaw = d.getYRot();
        double y = d.getY();
        fill(d.positions, t -> MoveBlend.at(keys, t), replayMs, partial, yaw, y);
        d.posPointer = d.positions.length - 1;
        float flap = (float) (replayMs / FLAP_MS);
        d.oFlapTime = flap;
        d.flapTime = flap;
    }

    /**
     * Fills the history ring so that, read at {@code partial}, slot k is where the dragon was k ticks before
     * {@code renderMs}. The pointer must then be the last slot. Vanilla reads slot (pointer - k) blended toward the
     * older slot by {@code 1 - partial}, so slots are sampled from {@code renderMs + (1 - partial) * 50} back.
     */
    static void fill(double[][] positions, DoubleFunction<@Nullable Xform> at, double renderMs, float partial, float fallbackYaw,
            double fallbackY) {
        int n = positions.length;
        double newest = renderMs + (1 - partial) * 50;
        for (int k = 0; k < n; k++) {
            Xform x = at.apply(newest - k * 50.0);
            double[] slot = positions[n - 1 - k];
            slot[0] = x == null ? fallbackYaw : entityYaw(x.yaw());
            slot[1] = x == null ? fallbackY : x.y();
            slot[2] = 0;
        }
    }
}
