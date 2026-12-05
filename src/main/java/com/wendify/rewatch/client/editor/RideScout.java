package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.mixin.ArrowAccessor;
import com.wendify.rewatch.replay.ReplaySession;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import org.jetbrains.annotations.Nullable;

/**
 * Finds where a shot ends, for the keyframe that rides it: plays the replay on quickly from the keyframe, watching the
 * projectile until it sticks into a block or is gone, then goes back. The end is only known by watching, because the
 * game itself moves arrows between what the recording says (and the replay keeps some flying on its own).
 */
final class RideScout {
    static final double SPEED = 8;
    /** The longest flight followed; a shot still going after this ends here. */
    static final double MAX_MS = 60_000;

    /** Where the shot ended: its time, and the projectile's anchor then. */
    record Result(double endMs, @Nullable double[] anchor) {
    }

    final int keyframeId;
    final UUID entity;
    final long startMs;
    private final double smoothing;
    private final boolean wasPaused;
    private final double wasSpeed;
    private double lastSeenMs = Double.NaN;
    private boolean started;

    RideScout(int keyframeId, UUID entity, double smoothing, long startMs, ReplaySession session) {
        this.keyframeId = keyframeId;
        this.entity = entity;
        this.smoothing = smoothing;
        this.startMs = startMs;
        this.wasPaused = session.isPaused();
        this.wasSpeed = session.speed();
    }

    /** Whether attaching to this entity looks for where its flight ends. */
    static boolean rides(Entity e) {
        return e instanceof Projectile;
    }

    /** Every client tick: plays on and watches. Returns where the shot ended once that is known, else null. */
    @Nullable
    Result tick(ReplaySession session) {
        if (session.isSeeking()) {
            return null;
        }
        if (!started) {
            started = true;
            session.setSpeed(SPEED);
            session.setPaused(false);
        }
        double now = session.timeMs();
        Minecraft mc = Minecraft.getInstance();
        Entity e = mc.level == null ? null : mc.level.getEntities().get(entity);
        if (e == null || e.isRemoved()) {
            double end = Double.isNaN(lastSeenMs) ? startMs : lastSeenMs;
            return new Result(end, session.anchor(entity, end, smoothing));
        }
        // Seen here and now: also what the camera follows afterwards.
        double[] anchor = session.anchor(entity, now, smoothing);
        lastSeenMs = now;
        boolean stuck = e instanceof AbstractArrow arrow && ((ArrowAccessor) arrow).rewatch$inGround();
        if (stuck || now - startMs >= MAX_MS || now >= session.durationMs() - 1) {
            return new Result(now, anchor);
        }
        return null;
    }

    /** Puts the replay back as it was: at the keyframe, with its own speed and pause. */
    void restore(ReplaySession session) {
        session.setSpeed(wasSpeed);
        session.setPaused(wasPaused);
        session.seek(startMs);
    }
}
