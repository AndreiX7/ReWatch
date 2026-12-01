package com.wendify.rewatch.timeline;

import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Where a lens focuses and how wide its aperture is. With no focus set (null wherever a {@code Focus} is optional),
 * everything is sharp.
 *
 * @param mode     how the focus distance is found
 * @param distance focus distance in blocks (one block is one metre); used by {@link Mode#MANUAL}, and as the fallback
 *                 when a target cannot be found
 * @param fStop    aperture as an f-number: small numbers (f/1.4) blur a lot, large ones (f/16) keep more in focus
 * @param target   the entity {@link Mode#TARGET} keeps in focus
 */
public record Focus(Mode mode, double distance, float fStop, @Nullable UUID target) {
    public enum Mode {
        /** A fixed distance. */
        MANUAL("manual"),
        /** Follows an entity, staying in focus as it or the camera moves. */
        TARGET("target"),
        /** Whatever is in the middle of the picture, like a camera's autofocus. */
        CENTER("center");

        private final String id;

        Mode(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static Mode byId(String id) {
            for (Mode m : values()) {
                if (m.id.equals(id)) {
                    return m;
                }
            }
            return MANUAL;
        }
    }

    public static final double MIN_DISTANCE = 0.1;
    public static final double MAX_DISTANCE = 4096;
    public static final float MIN_F_STOP = 0.7F;
    public static final float MAX_F_STOP = 64F;
    public static final float DEFAULT_F_STOP = 2.8F;
    public static final double DEFAULT_DISTANCE = 5;

    public Focus {
        distance = Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, Double.isFinite(distance) ? distance : DEFAULT_DISTANCE));
        fStop = Math.max(MIN_F_STOP, Math.min(MAX_F_STOP, Float.isFinite(fStop) ? fStop : DEFAULT_F_STOP));
    }

    public static Focus manual(double distance) {
        return new Focus(Mode.MANUAL, distance, DEFAULT_F_STOP, null);
    }

    public Focus withMode(Mode mode) {
        return new Focus(mode, distance, fStop, target);
    }

    public Focus withDistance(double distance) {
        return new Focus(mode, distance, fStop, target);
    }

    public Focus withFStop(float fStop) {
        return new Focus(mode, distance, fStop, target);
    }

    public Focus withTarget(@Nullable UUID target) {
        return new Focus(mode, distance, fStop, target);
    }
}
