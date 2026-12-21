package com.wendify.rewatch.timeline;

/**
 * A Look key: whom the actor's head turns to from here (the camera, or another actor), and how much (0..1). A key
 * with no Look hands the head back to the game. Between keys the amount blends; the target switches at a key.
 */
public record Look(Target target, int actorId, double weight) {
    public enum Target {
        CAMERA, ACTOR;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        public static Target byId(String id) {
            return "actor".equals(id) ? ACTOR : CAMERA;
        }
    }

    public static Look camera() {
        return new Look(Target.CAMERA, -1, 1);
    }

    public Look withWeight(double w) {
        return new Look(target, actorId, w);
    }
}
