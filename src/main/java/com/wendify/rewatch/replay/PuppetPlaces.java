package com.wendify.rewatch.replay;

import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.MoveBlend;
import com.wendify.rewatch.timeline.PathEvaluator;
import com.wendify.rewatch.timeline.Timeline;
import com.wendify.rewatch.timeline.TrackKey;
import com.wendify.rewatch.timeline.Xform;
import java.util.List;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Where a puppet is, straight from its Move lane: exact at any replay time, whether or not its entity exists then.
 * Answers in the same shape as the recorded entities' {@code AnchorHistory}: anchors are {x, y, z, yaw, pitch} with y
 * at half the entity's height and the yaw the way the body faces (pitch 0, as for every living entity); a located
 * place is {x, y, z} at half height.
 */
public final class PuppetPlaces {
    /** As {@code AnchorHistory}: the smoothing window is sampled at this many points. */
    private static final int SMOOTH_STEPS = 9;

    private PuppetPlaces() {
    }

    /** The puppet actor with this entity UUID in the timeline, or null (no timeline, not an actor, a recorded one). */
    @Nullable
    public static Actor puppet(@Nullable Timeline timeline, @Nullable UUID entity) {
        if (timeline == null || entity == null) {
            return null;
        }
        for (Actor a : timeline.actors()) {
            if (a.kind == Actor.Kind.PUPPET && entity.equals(a.entity)) {
                return a;
            }
        }
        return null;
    }

    /** Where it is at a time, {x, y, z} with y at half its height; null when its Move lane is empty. */
    @Nullable
    public static double[] locate(List<TrackKey<Xform>> keys, double timeMs, double halfHeight) {
        Xform p = MoveBlend.at(keys, timeMs);
        return p == null ? null : new double[] {p.x(), p.y() + halfHeight, p.z()};
    }

    /**
     * Its anchor at a time, with height and heading averaged over the last {@code smoothing} seconds the way recorded
     * entities' anchors are (horizontal position is never averaged); null when its Move lane is empty.
     */
    @Nullable
    public static double[] anchor(List<TrackKey<Xform>> keys, double timeMs, double smoothing, double halfHeight) {
        Xform now = MoveBlend.at(keys, timeMs);
        if (now == null) {
            return null;
        }
        if (smoothing <= 0) {
            return new double[] {now.x(), now.y() + halfHeight, now.z(), now.yaw(), 0};
        }
        double y = 0, yaw = 0;
        for (int i = 0; i < SMOOTH_STEPS; i++) {
            double t = timeMs - smoothing * 1000 * i / (SMOOTH_STEPS - 1);
            Xform s = MoveBlend.at(keys, t);
            if (s == null) {
                s = now;
            }
            y += s.y();
            yaw += now.yaw() + PathEvaluator.wrapDegrees(s.yaw() - now.yaw());
        }
        return new double[] {now.x(), y / SMOOTH_STEPS + halfHeight, now.z(), yaw / SMOOTH_STEPS, 0};
    }
}
