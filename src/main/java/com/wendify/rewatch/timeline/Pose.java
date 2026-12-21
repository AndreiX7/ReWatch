package com.wendify.rewatch.timeline;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * One pose key's value on an actor's Animation lane: how the whole body is turned and moved (the root), how single
 * body parts are turned (bones, by the rig's names), whether the entity is pinned in place and whether its own walk
 * animation is frozen.
 *
 * @param root   whole-body transform, in the body's own frame at its feet
 * @param bones  per-part rotations; parts not named are left to the game
 * @param pin    where to draw the entity while this key is active (null: where the recording has it)
 * @param freeze stop the entity's own walking animation (legs keep still while it lies down)
 */
public record Pose(Root root, Map<String, Bone> bones, @Nullable Pin pin, boolean freeze) {
    public static final Pose NEUTRAL = new Pose(Root.IDENTITY, Map.of(), null, false);

    public Pose {
        bones = Map.copyOf(new LinkedHashMap<>(bones));
    }

    public Pose withRoot(Root r) {
        return new Pose(r, bones, pin, freeze);
    }

    public Pose withPin(@Nullable Pin p) {
        return new Pose(root, bones, p, freeze);
    }

    public Pose withFreeze(boolean f) {
        return new Pose(root, bones, pin, f);
    }

    public Pose withBones(Map<String, Bone> b) {
        return new Pose(root, b, pin, freeze);
    }

    public Pose withBone(String name, @Nullable Bone b) {
        Map<String, Bone> m = new LinkedHashMap<>(bones);
        if (b == null) {
            m.remove(name);
        } else {
            m.put(name, b);
        }
        return new Pose(root, m, pin, freeze);
    }

    /**
     * Whole-body transform: turns in degrees (pitch tips the body over backwards, yaw turns it, roll tips it onto its
     * side), then a move in blocks (x to the body's left, y up, z forward) and a uniform scale.
     */
    public record Root(double pitch, double yaw, double roll, double x, double y, double z, double scale) {
        public static final Root IDENTITY = new Root(0, 0, 0, 0, 0, 0, 1);

        public boolean isIdentity() {
            return equals(IDENTITY);
        }

        public Root lerp(Root o, double u) {
            return new Root(l(pitch, o.pitch, u), l(yaw, o.yaw, u), l(roll, o.roll, u), l(x, o.x, u), l(y, o.y, u),
                    l(z, o.z, u), l(scale, o.scale, u));
        }

        private static double l(double a, double b, double u) {
            return a + (b - a) * u;
        }
    }

    public enum Mode {
        /** Replaces the game's own angle for this part (blended by weight). */
        OVERRIDE,
        /** Adds to the game's own angle, so it rides on top of walking or looking around. */
        ADDITIVE;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        public static Mode byId(String id) {
            return "additive".equals(id) ? ADDITIVE : OVERRIDE;
        }
    }

    /** One body part's turn in degrees (about the part's own X, Y and Z, as the game applies them). */
    public record Bone(double x, double y, double z, Mode mode, double weight) {
        public static Bone of(double x, double y, double z) {
            return new Bone(x, y, z, Mode.OVERRIDE, 1);
        }
    }

    /** A place in the world and a body heading, captured when the key was made. */
    public record Pin(double x, double y, double z, float yaw) {
    }

    // ------------------------------------------------------------------ ready-made whole-body poses

    /**
     * Stand, on its back, face down and on its side, for a body of this size (width and height in blocks). Upright
     * bodies (players, zombies) tip over; low ones (pigs, spiders) roll over or sink onto their bellies.
     */
    public static Root[] presets(double width, double height) {
        if (height > width * 1.3) {
            return new Root[] {Root.IDENTITY, onBack(width), faceDown(width), onSide(width)};
        }
        return new Root[] {Root.IDENTITY, new Root(0, 0, 180, 0, height, 0, 1), new Root(0, 0, 0, 0, -height * 0.3, 0, 1),
                new Root(0, 0, 90, 0, width / 2, 0, 1)};
    }

    /** Lying on its back (feet where they were, body tipped over backwards), lifted by half the body's depth. */
    public static Root onBack(double depth) {
        return new Root(90, 0, 0, 0, depth / 2, 0, 1);
    }

    public static Root faceDown(double depth) {
        return new Root(-90, 0, 0, 0, depth / 2, 0, 1);
    }

    public static Root onSide(double width) {
        return new Root(0, 0, 90, 0, width / 2, 0, 1);
    }
}
