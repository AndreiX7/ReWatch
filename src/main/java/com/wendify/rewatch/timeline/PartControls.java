package com.wendify.rewatch.timeline;

import java.util.List;

/**
 * Plain-word sliders for a body part: what a beginner sees instead of X / Y / Z. Each turns one axis of the bone,
 * with a sign so "raise" and "out to the side" grow as the slider goes right.
 *
 * @param id   names the slider ({@code rewatch.part_control.<id>})
 * @param axis 0 X, 1 Y, 2 Z
 * @param sign slider value = sign × the bone's angle
 */
public record PartControls(String id, int axis, int sign, double min, double max) {
    public double toSlider(Pose.Bone b) {
        double v = b == null ? 0 : axis == 0 ? b.x() : axis == 1 ? b.y() : b.z();
        return sign * v;
    }

    public Pose.Bone apply(Pose.Bone b, double slider) {
        double v = sign * slider;
        return new Pose.Bone(axis == 0 ? v : b.x(), axis == 1 ? v : b.y(), axis == 2 ? v : b.z(), b.mode(), b.weight());
    }

    /** The sliders for a part, by its name; parts that aren't a head, body, arm or leg get tip / turn / roll. */
    public static List<PartControls> of(String bone) {
        boolean right = bone.startsWith("right_"), left = bone.startsWith("left_");
        int side = left ? -1 : 1;
        if (bone.equals("head")) {
            return List.of(new PartControls("look_down", 0, 1, -60, 60), new PartControls("turn_head", 1, 1, -80, 80),
                    new PartControls("tilt", 2, 1, -45, 45));
        }
        if (bone.equals("body")) {
            return List.of(new PartControls("lean_forward", 0, 1, -45, 90), new PartControls("twist", 1, 1, -60, 60),
                    new PartControls("lean_sideways", 2, 1, -45, 45));
        }
        if ((right || left) && bone.endsWith("_arm")) {
            return List.of(new PartControls("raise_forward", 0, -1, -60, 180),
                    new PartControls("out_to_side", 2, side, -30, 180), new PartControls("twist", 1, side, -90, 90));
        }
        if ((right || left) && bone.endsWith("_leg")) {
            return List.of(new PartControls("step_forward", 0, -1, -60, 110),
                    new PartControls("out_to_side", 2, side, -20, 70), new PartControls("twist", 1, side, -60, 60));
        }
        return List.of(new PartControls("tip", 0, 1, -180, 180), new PartControls("turn", 1, 1, -180, 180),
                new PartControls("roll", 2, 1, -180, 180));
    }
}
