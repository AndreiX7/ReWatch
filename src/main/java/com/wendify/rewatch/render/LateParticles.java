package com.wendify.rewatch.render;

import org.jetbrains.annotations.Nullable;

/**
 * Puts off a replay's solid particles (firework sparks, flames, water drops) until the entities are drawn, while a
 * shader pack is in use.
 *
 * <p>NeoForge draws these particles right after the entities. Iris collects all entities and draws them a moment later,
 * so by then nothing hides a spark behind a player or a display. Most packs paint the entity over it, but packs that keep
 * see-through things in a picture of their own (Photon) lay that picture on top, and the spark shows through.
 */
public final class LateParticles {
    private static boolean shaderFrame;
    @Nullable
    private static Runnable waiting;

    private LateParticles() {
    }

    /** A shader pack starts drawing the world, and will call {@link #draw} once the entities are there. */
    public static void beginShaderFrame() {
        shaderFrame = true;
        waiting = null;
    }

    /** Keeps the particles for later; false when they have to be drawn now. */
    public static boolean keep(Runnable particles) {
        if (!shaderFrame) {
            return false;
        }
        waiting = particles;
        return true;
    }

    /** Draws what was kept. Called again before the see-through particles, in case the pack never got to it. */
    public static void draw() {
        shaderFrame = false;
        Runnable particles = waiting;
        waiting = null;
        if (particles != null) {
            particles.run();
        }
    }
}
