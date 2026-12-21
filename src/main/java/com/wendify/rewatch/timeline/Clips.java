package com.wendify.rewatch.timeline;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * Ready-made motions ("clips") that go onto an actor's Animation lane as ordinary pose keys, so every key can be
 * changed afterwards. A clip is made for a body: its size (to tip it over the right way) and whether it has arms and
 * legs to move; a hit or fall also takes the side the hit came from.
 */
public final class Clips {
    private Clips() {
    }

    public enum Clip {
        FLINCH(false),
        FALL_FLAT(true),
        KNOCKED_BACK(false),
        DEATH_FALL(true),
        KNEEL(true),
        GET_UP(false),
        SIT(true),
        WAVE(false),
        POINT(true),
        HANDS_UP(true),
        NOD(false),
        SHAKE_HEAD(false),
        LOOK_AROUND(false);

        /** True when the clip ends in a held pose (it does not hand the body back to the game). */
        public final boolean holds;

        Clip(boolean holds) {
            this.holds = holds;
        }

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        /** Clips that need arms (or legs). */
        public boolean needsLimbs() {
            return switch (this) {
                case KNEEL, SIT, WAVE, POINT, HANDS_UP -> true;
                default -> false;
            };
        }

        /** Clips that use where a hit came from. */
        public boolean directional() {
            return this == FLINCH || this == FALL_FLAT || this == KNOCKED_BACK || this == DEATH_FALL;
        }
    }

    static float wrap(float deg) {
        float d = deg % 360;
        if (d >= 180) {
            d -= 360;
        } else if (d < -180) {
            d += 360;
        }
        return d;
    }

    /** Where a hit came from, seen from the body. */
    public enum Side {
        FRONT, BACK, LEFT, RIGHT;

        /**
         * The side a world direction is on, from the body's yaw (both Minecraft yaw degrees). Minecraft yaw grows
         * clockwise seen from above, so +90 from the facing is the body's right.
         */
        public static Side of(float fromYaw, float bodyYaw) {
            float rel = wrap(fromYaw - bodyYaw);
            if (Math.abs(rel) <= 45) {
                return FRONT;
            }
            if (Math.abs(rel) >= 135) {
                return BACK;
            }
            return rel > 0 ? RIGHT : LEFT;
        }
    }

    /** One key of a clip: when (from the start), the pose (null: the game's own) and how it eases to the next. */
    public record Step(long offsetMs, @Nullable Pose pose, Easing easing) {
    }

    /**
     * Builds a clip.
     *
     * @param start   the pose the body has where the clip starts (null: the game's own); the clip begins there
     * @param width   body width in blocks
     * @param height  body height in blocks
     * @param limbs   whether the body has biped arms and legs
     * @param from    the side a hit came from (FRONT when unknown)
     */
    public static List<Step> build(Clip clip, @Nullable Pose start, double width, double height, boolean limbs, Side from) {
        List<Step> s = new ArrayList<>();
        boolean upright = height > width * 1.3;
        // A hit from the front pushes the body backwards: lean (pitch +) and fall onto its back.
        double lean = switch (from) {
            case FRONT -> 1;
            case BACK -> -1;
            default -> 0;
        };
        double roll = switch (from) {
            case LEFT -> 1;
            case RIGHT -> -1;
            default -> 0;
        };
        Pose stand = start;
        switch (clip) {
            case FLINCH -> {
                s.add(new Step(0, stand, Easing.EASE_OUT_QUAD));
                s.add(new Step(90, pose(new Pose.Root(14 * lean, 0, 10 * roll, 0, 0, 0, 1), limbs ? flinchBones() : Map.of()),
                        Easing.EASE_IN_OUT));
                s.add(new Step(420, null, Easing.SMOOTH));
            }
            case KNOCKED_BACK -> {
                s.add(new Step(0, stand, Easing.EASE_OUT_QUAD));
                s.add(new Step(120, pose(new Pose.Root(26 * lean, 0, 18 * roll, 0, 0, 0, 1), limbs ? flinchBones() : Map.of()),
                        Easing.EASE_IN_OUT));
                s.add(new Step(380, pose(new Pose.Root(-6 * lean, 0, -4 * roll, 0, 0, 0, 1), Map.of()), Easing.EASE_IN_OUT));
                s.add(new Step(700, null, Easing.SMOOTH));
            }
            case FALL_FLAT, DEATH_FALL -> {
                Pose.Root down = lying(from, width, height, upright);
                s.add(new Step(0, stand, Easing.EASE_OUT_QUAD));
                long stagger = clip == Clip.DEATH_FALL ? 260 : 110;
                s.add(new Step(stagger, pose(new Pose.Root(16 * lean, 0, 12 * roll, 0, 0, 0, 1), limbs ? flinchBones() : Map.of()),
                        Easing.EASE_IN_QUAD));
                long hit = stagger + (clip == Clip.DEATH_FALL ? 520 : 380);
                Map<String, Pose.Bone> limp = limbs ? limpBones() : Map.of();
                s.add(new Step(hit, pose(down, limp), Easing.BOUNCE_OUT));
                // A small bounce settles it; the last key holds.
                s.add(new Step(hit + 160, pose(down, limp), Easing.HOLD));
            }
            case KNEEL -> {
                Map<String, Pose.Bone> b = new LinkedHashMap<>();
                b.put("right_leg", Pose.Bone.of(-90, 0, 0));
                b.put("left_leg", Pose.Bone.of(0, 0, 0));
                s.add(new Step(0, stand, Easing.EASE_IN_OUT));
                s.add(new Step(450, pose(new Pose.Root(0, 0, 0, 0, -height * 0.19, 0, 1), b), Easing.HOLD));
            }
            case SIT -> {
                Map<String, Pose.Bone> b = new LinkedHashMap<>();
                b.put("right_leg", Pose.Bone.of(-81, 18, 0));
                b.put("left_leg", Pose.Bone.of(-81, -18, 0));
                s.add(new Step(0, stand, Easing.EASE_IN_OUT));
                s.add(new Step(500, pose(new Pose.Root(0, 0, 0, 0, -height * 0.3, 0, 1), b), Easing.HOLD));
            }
            case GET_UP -> {
                s.add(new Step(0, stand, Easing.EASE_IN_OUT_QUAD));
                s.add(new Step(900, null, Easing.SMOOTH));
            }
            case WAVE -> {
                s.add(new Step(0, stand, Easing.EASE_OUT));
                for (int i = 0; i < 3; i++) {
                    s.add(new Step(220 + i * 360L, arm(stand, "right_arm", -160, 0, -25), Easing.EASE_IN_OUT));
                    s.add(new Step(400 + i * 360L, arm(stand, "right_arm", -160, 0, 25), Easing.EASE_IN_OUT));
                }
                s.add(new Step(1500, null, Easing.SMOOTH));
            }
            case POINT -> {
                s.add(new Step(0, stand, Easing.EASE_OUT_QUAD));
                Pose p = arm(stand, "right_arm", -90, 0, 0);
                s.add(new Step(280, p.withBone("head", new Pose.Bone(0, 0, 0, Pose.Mode.ADDITIVE, 1)), Easing.HOLD));
            }
            case HANDS_UP -> {
                Pose p = arm(arm(stand, "right_arm", -175, 0, -10), "left_arm", -175, 0, 10);
                s.add(new Step(0, stand, Easing.BACK_OUT));
                s.add(new Step(300, p, Easing.HOLD));
            }
            case NOD -> {
                s.add(new Step(0, stand, Easing.EASE_IN_OUT));
                s.add(new Step(180, head(stand, 22, 0), Easing.EASE_IN_OUT));
                s.add(new Step(360, head(stand, -4, 0), Easing.EASE_IN_OUT));
                s.add(new Step(540, head(stand, 18, 0), Easing.EASE_IN_OUT));
                s.add(new Step(760, null, Easing.SMOOTH));
            }
            case SHAKE_HEAD -> {
                s.add(new Step(0, stand, Easing.EASE_IN_OUT));
                for (int i = 0; i < 3; i++) {
                    s.add(new Step(150 + i * 300L, head(stand, 0, -28), Easing.EASE_IN_OUT));
                    s.add(new Step(300 + i * 300L, head(stand, 0, 28), Easing.EASE_IN_OUT));
                }
                s.add(new Step(1150, null, Easing.SMOOTH));
            }
            case LOOK_AROUND -> {
                s.add(new Step(0, stand, Easing.EASE_IN_OUT));
                s.add(new Step(500, head(stand, -5, -55), Easing.EASE_IN_OUT));
                s.add(new Step(1300, head(stand, -5, -55), Easing.EASE_IN_OUT));
                s.add(new Step(1900, head(stand, 5, 55), Easing.EASE_IN_OUT));
                s.add(new Step(2700, head(stand, 5, 55), Easing.EASE_IN_OUT));
                s.add(new Step(3200, null, Easing.SMOOTH));
            }
        }
        return s;
    }

    /** Lying after a fall, away from the hit. */
    static Pose.Root lying(Side from, double width, double height, boolean upright) {
        if (!upright) {
            // Low bodies roll over onto their side.
            return new Pose.Root(0, 0, from == Side.RIGHT ? -90 : 90, 0, width / 2, 0, 1);
        }
        return switch (from) {
            case FRONT -> Pose.onBack(width);
            case BACK -> Pose.faceDown(width);
            case LEFT -> Pose.onSide(width);
            case RIGHT -> new Pose.Root(0, 0, -90, 0, width / 2, 0, 1);
        };
    }

    private static Pose pose(Pose.Root root, Map<String, Pose.Bone> bones) {
        return new Pose(root, bones, null, false);
    }

    private static Map<String, Pose.Bone> flinchBones() {
        Map<String, Pose.Bone> b = new LinkedHashMap<>();
        b.put("head", new Pose.Bone(-18, 0, 0, Pose.Mode.ADDITIVE, 1));
        b.put("right_arm", new Pose.Bone(-25, 0, 20, Pose.Mode.ADDITIVE, 1));
        b.put("left_arm", new Pose.Bone(-25, 0, -20, Pose.Mode.ADDITIVE, 1));
        return b;
    }

    private static Map<String, Pose.Bone> limpBones() {
        Map<String, Pose.Bone> b = new LinkedHashMap<>();
        b.put("head", Pose.Bone.of(-8, 15, 0));
        b.put("right_arm", Pose.Bone.of(0, 0, 35));
        b.put("left_arm", Pose.Bone.of(-15, 0, -20));
        b.put("right_leg", Pose.Bone.of(0, 0, 8));
        b.put("left_leg", Pose.Bone.of(-12, 0, -6));
        b.put("body", Pose.Bone.of(0, 0, 0));
        return b;
    }

    private static Pose base(@Nullable Pose p) {
        return p == null ? Pose.NEUTRAL : p;
    }

    private static Pose arm(@Nullable Pose p, String bone, double x, double y, double z) {
        return base(p).withBone(bone, Pose.Bone.of(x, y, z));
    }

    private static Pose head(@Nullable Pose p, double x, double y) {
        return base(p).withBone("head", new Pose.Bone(x, y, 0, Pose.Mode.ADDITIVE, 1));
    }
}
