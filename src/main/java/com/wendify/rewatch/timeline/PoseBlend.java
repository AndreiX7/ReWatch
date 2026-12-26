package com.wendify.rewatch.timeline;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * The pose an Animation lane gives at a moment. Before the first key the entity is as recorded; between keys the pose
 * blends with the left key's easing; after the last key it holds (a key with no pose hands back to the game). A part
 * named in only one of two keys fades in or out across the segment, and a "no pose" key on one side blends to or from
 * the game's own animation. Pure maths, no Minecraft.
 */
public final class PoseBlend {
    private PoseBlend() {
    }

    /**
     * A resolved pose for one frame.
     *
     * @param pinFrom where the pin starts (null: the entity's own place), and pinTo where it ends; pinU how far along
     * @param weight  how much of the root and bones applies (1 except while blending from or to "no pose")
     */
    public record Frame(Pose.Root root, Map<String, Pose.Bone> bones, @Nullable Pose.Pin pinFrom,
                        @Nullable Pose.Pin pinTo, double pinU, boolean freeze) {
        public boolean pinned() {
            return pinFrom != null || pinTo != null;
        }

        /**
         * Whether the body can be drawn outside the entity's own bounding box: pinned, bigger, moved, or tipped over.
         * Turned on the spot, smaller, or with only its limbs posed it stays (nearly) inside.
         */
        public boolean leavesItsBox() {
            return pinned() || root.scale() > 1 || root.x() != 0 || root.y() != 0 || root.z() != 0
                    || root.pitch() != 0 || root.roll() != 0;
        }
    }

    /** The pose at a time, or null where the entity is left as recorded. */
    @Nullable
    public static Frame at(List<TrackKey<Pose>> keys, double timeMs) {
        if (keys.isEmpty() || timeMs < keys.getFirst().timeMs - 0.5) {
            return null;
        }
        int i = 0;
        for (int j = 1; j < keys.size(); j++) {
            // A held key may give way half a millisecond early, so a cut shows at its own rounded time. A blend may not:
            // in strong slow motion that is a visible jump.
            double early = keys.get(j - 1).easing == Easing.HOLD ? 0.5 : 0;
            if (keys.get(j).timeMs <= timeMs + early) {
                i = j;
            }
        }
        TrackKey<Pose> a = keys.get(i);
        TrackKey<Pose> b = i + 1 < keys.size() ? keys.get(i + 1) : null;
        if (b == null || a.easing == Easing.HOLD) {
            return a.value == null ? null : whole(a.value);
        }
        double u = a.blend(timeMs, b.timeMs);
        if (a.value == null && b.value == null) {
            return null;
        }
        return blend(a.value, b.value, u);
    }

    /** One key's pose on its own, as it shows while that key holds (its pin and freeze included). */
    public static Frame whole(Pose p) {
        return new Frame(p.root(), p.bones(), p.pin(), p.pin(), 1, p.freeze());
    }

    /** Blends two poses (either may be null for "the game's own animation"). */
    public static Frame blend(@Nullable Pose a, @Nullable Pose b, double u) {
        Pose.Root ra = a == null ? Pose.Root.IDENTITY : a.root();
        Pose.Root rb = b == null ? Pose.Root.IDENTITY : b.root();
        Pose.Root root = ra.lerp(rb, u);

        Map<String, Pose.Bone> ba = a == null ? Map.of() : a.bones();
        Map<String, Pose.Bone> bb = b == null ? Map.of() : b.bones();
        Set<String> names = new LinkedHashSet<>(ba.keySet());
        names.addAll(bb.keySet());
        Map<String, Pose.Bone> bones = new LinkedHashMap<>();
        for (String n : names) {
            Pose.Bone x = ba.get(n), y = bb.get(n);
            Pose.Bone out;
            if (x != null && y != null && x.mode() == y.mode()) {
                out = new Pose.Bone(lerp(x.x(), y.x(), u), lerp(x.y(), y.y(), u), lerp(x.z(), y.z(), u), x.mode(),
                        lerp(x.weight(), y.weight(), u));
            } else if (x != null && y != null) {
                // Mode changes mid-way: switch at the middle.
                out = u < 0.5 ? x : y;
            } else if (x != null) {
                out = new Pose.Bone(x.x(), x.y(), x.z(), x.mode(), x.weight() * (1 - u));
            } else {
                out = new Pose.Bone(y.x(), y.y(), y.z(), y.mode(), y.weight() * u);
            }
            if (out.weight() > 1e-4) {
                bones.put(n, out);
            }
        }
        Pose.Pin pa = a == null ? null : a.pin();
        Pose.Pin pb = b == null ? null : b.pin();
        boolean freeze = a != null ? a.freeze() || (b != null && b.freeze() && u > 0) : b != null && b.freeze() && u > 0;
        return new Frame(root, bones, pa, pb, u, freeze);
    }

    /**
     * Where to draw a pinned entity: blends from the pin it starts at (or its own place) to where it ends (or its own
     * place), so stepping into or out of a pinned pose glides instead of jumping. Returns {x, y, z, bodyYaw or NaN}.
     */
    public static double[] pinPlace(Frame f, double ownX, double ownY, double ownZ, float ownYaw) {
        double[] from = f.pinFrom() == null ? new double[] {ownX, ownY, ownZ, ownYaw}
                : new double[] {f.pinFrom().x(), f.pinFrom().y(), f.pinFrom().z(), f.pinFrom().yaw()};
        double[] to = f.pinTo() == null ? new double[] {ownX, ownY, ownZ, ownYaw}
                : new double[] {f.pinTo().x(), f.pinTo().y(), f.pinTo().z(), f.pinTo().yaw()};
        double u = f.pinU();
        double yaw = from[3] + PathEvaluator.wrapDegrees(to[3] - from[3]) * u;
        return new double[] {lerp(from[0], to[0], u), lerp(from[1], to[1], u), lerp(from[2], to[2], u), yaw};
    }

    /**
     * How far from its own place a body is drawn: its pin, and the root pose's shift in the body's own frame (feet,
     * Y up, facing -Z). Returns {x, y, z} in the world.
     */
    public static double[] drawnOffset(Frame f, double ownX, double ownY, double ownZ, float ownYaw) {
        double x = 0, y = 0, z = 0, yaw = ownYaw;
        if (f.pinned()) {
            double[] at = pinPlace(f, ownX, ownY, ownZ, ownYaw);
            x = at[0] - ownX;
            y = at[1] - ownY;
            z = at[2] - ownZ;
            yaw = at[3];
        }
        double a = Math.toRadians(180 - yaw), sin = Math.sin(a), cos = Math.cos(a);
        double rx = f.root().x(), rz = -f.root().z();
        return new double[] {x + rx * cos + rz * sin, y + f.root().y(), z - rx * sin + rz * cos};
    }

    private static double lerp(double a, double b, double u) {
        return a + (b - a) * u;
    }
}
