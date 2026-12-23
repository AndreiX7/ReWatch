package com.wendify.rewatch.timeline;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * One-click whole-body poses for the beginner posing panel, plus mirroring. Bone angles follow the game's models
 * (degrees on xRot / yRot / zRot): a negative X raises an arm or leg forward, a positive Z swings the right arm or leg
 * out to its side (negative Z for the left), and the other way round once an arm is raised overhead. Lying poses turn the whole body with a root from {@link Pose}.
 */
public final class PoseLibrary {
    private PoseLibrary() {
    }

    public enum Entry {
        STAND, SIT, KNEEL, WAVE, POINT, HANDS_UP, T_POSE, CHEER, SHRUG, ON_BACK, FACE_DOWN, ON_SIDE;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        /** Whether it only makes sense on a body with arms and legs. */
        public boolean needsLimbs() {
            return switch (this) {
                case STAND, ON_BACK, FACE_DOWN, ON_SIDE -> false;
                default -> true;
            };
        }
    }

    private static final String[] LIMBS = {"head", "body", "right_arm", "left_arm", "right_leg", "left_leg"};

    /**
     * The pose, for a body of this size, keeping {@code keep}'s pin. Every limb is set (so nothing of the game's own
     * motion shows through) and the walk is frozen.
     */
    public static Pose build(Entry e, double width, double height, @Nullable Pose keep) {
        Map<String, Pose.Bone> b = new LinkedHashMap<>();
        for (String limb : LIMBS) {
            b.put(limb, Pose.Bone.of(0, 0, 0));
        }
        Pose.Root root = Pose.Root.IDENTITY;
        Pose.Root[] lying = Pose.presets(width, height);
        switch (e) {
            case STAND -> {
            }
            case SIT -> {
                b.put("right_leg", Pose.Bone.of(-81, 18, 0));
                b.put("left_leg", Pose.Bone.of(-81, -18, 0));
                b.put("right_arm", Pose.Bone.of(-35, 0, 5));
                b.put("left_arm", Pose.Bone.of(-35, 0, -5));
                root = new Pose.Root(0, 0, 0, 0, -height * 0.3, 0, 1);
            }
            case KNEEL -> {
                b.put("right_leg", Pose.Bone.of(-90, 0, 0));
                b.put("right_arm", Pose.Bone.of(-20, 0, 5));
                root = new Pose.Root(0, 0, 0, 0, -height * 0.19, 0, 1);
            }
            case WAVE -> {
                b.put("right_arm", Pose.Bone.of(-160, 0, -20));
                b.put("head", Pose.Bone.of(-5, 0, 0));
            }
            case POINT -> b.put("right_arm", Pose.Bone.of(-90, 0, 0));
            case HANDS_UP -> {
                b.put("right_arm", Pose.Bone.of(-175, 0, -10));
                b.put("left_arm", Pose.Bone.of(-175, 0, 10));
            }
            case T_POSE -> {
                b.put("right_arm", Pose.Bone.of(0, 0, 90));
                b.put("left_arm", Pose.Bone.of(0, 0, -90));
            }
            case CHEER -> {
                b.put("right_arm", Pose.Bone.of(-150, 0, -30));
                b.put("left_arm", Pose.Bone.of(-150, 0, 30));
                b.put("head", Pose.Bone.of(-20, 0, 0));
            }
            case SHRUG -> {
                b.put("right_arm", Pose.Bone.of(-30, 0, 40));
                b.put("left_arm", Pose.Bone.of(-30, 0, -40));
                b.put("head", Pose.Bone.of(0, 0, 12));
            }
            case ON_BACK -> root = lying[1];
            case FACE_DOWN -> root = lying[2];
            case ON_SIDE -> root = lying[3];
        }
        return new Pose(root, b, keep == null ? null : keep.pin(), true);
    }

    /** The bone on the other side ("left_arm" for "right_arm"), or the same name for a middle part. */
    public static String otherSide(String bone) {
        if (bone.contains("right")) {
            return bone.replace("right", "left");
        }
        if (bone.contains("left")) {
            return bone.replace("left", "right");
        }
        return bone;
    }

    /** Mirrors a pose left to right: sides swap, and every turn about the up and front axes reverses. */
    public static Pose mirror(Pose p) {
        Map<String, Pose.Bone> out = new LinkedHashMap<>();
        for (Map.Entry<String, Pose.Bone> en : p.bones().entrySet()) {
            Pose.Bone b = en.getValue();
            out.put(otherSide(en.getKey()), new Pose.Bone(b.x(), -b.y(), -b.z(), b.mode(), b.weight()));
        }
        Pose.Root r = p.root();
        Pose.Root root = new Pose.Root(r.pitch(), -r.yaw(), -r.roll(), -r.x(), r.y(), r.z(), r.scale());
        return new Pose(root, out, p.pin(), p.freeze());
    }
}
