package com.wendify.rewatch.actor;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wendify.rewatch.client.Keybinds;
import com.wendify.rewatch.timeline.MouthShape;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Phase 0 spike (debug only, not saved): pose the entity under the crosshair with a hard-coded "fall flat" and make
 * it "talk" with a cycling pixel mouth, to judge the look and prove the render hooks before the real actor system is
 * built. J cycles the pose (off, on its back, face down), U cycles the mouth (off, half pixels, skin pixels, over the
 * hat layer). Everything is applied while drawing and undone straight after, so the recording is never changed.
 */
public final class DebugActors {
    public enum Fall { OFF, BACK, FACE_DOWN }
    public enum MouthMode { OFF, HALF_PIXELS, SKIN_PIXELS, OVER_HAT }

    private static final class State {
        Fall fall = Fall.OFF;
        long fallStart;
        MouthMode mouth = MouthMode.OFF;
    }

    private static final Int2ObjectOpenHashMap<State> STATES = new Int2ObjectOpenHashMap<>();
    private static final long FALL_NANOS = 550_000_000L;

    /** Parts changed for the entity being drawn right now; put back when its render call ends. */
    private static final List<ModelPart> touched = new ArrayList<>();
    private static final List<PartPose> saved = new ArrayList<>();

    private DebugActors() {
    }

    public static boolean isEmpty() {
        return STATES.isEmpty();
    }

    // ---------------------------------------------------------------- keys

    public static void handleKeys(Minecraft mc) {
        while (Keybinds.DEBUG_POSE.consumeClick()) {
            Entity target = pick(mc);
            if (target == null) {
                say(mc, "No entity in view");
                continue;
            }
            State s = STATES.computeIfAbsent(target.getId(), id -> new State());
            s.fall = Fall.values()[(s.fall.ordinal() + 1) % Fall.values().length];
            s.fallStart = System.nanoTime();
            cleanup(target.getId(), s);
            say(mc, "Pose " + s.fall + ": " + target.getName().getString());
        }
        while (Keybinds.DEBUG_MOUTH.consumeClick()) {
            Entity target = pick(mc);
            if (target == null) {
                say(mc, "No entity in view");
                continue;
            }
            State s = STATES.computeIfAbsent(target.getId(), id -> new State());
            s.mouth = MouthMode.values()[(s.mouth.ordinal() + 1) % MouthMode.values().length];
            cleanup(target.getId(), s);
            say(mc, "Mouth " + s.mouth + ": " + target.getName().getString());
        }
    }

    private static void cleanup(int id, State s) {
        if (s.fall == Fall.OFF && s.mouth == MouthMode.OFF) {
            STATES.remove(id);
        }
    }

    private static void say(Minecraft mc, String text) {
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal("[ReWatch debug] " + text), true);
        }
    }

    /** The entity closest to the middle of the view, within a few degrees and 128 blocks. */
    private static Entity pick(Minecraft mc) {
        if (mc.level == null) {
            return null;
        }
        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 eye = camera.getPosition();
        Vec3 look = new Vec3(camera.getLookVector());
        Entity self = mc.getCameraEntity();
        Entity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == self || (e == mc.player && !camera.isDetached()) || !(e instanceof LivingEntity)) {
                continue;
            }
            AABB box = e.getBoundingBox();
            Vec3 to = box.getCenter().subtract(eye);
            double dist = to.length();
            if (dist > 128 || dist < 1.0E-3) {
                continue;
            }
            double angle = Math.acos(Math.max(-1, Math.min(1, to.dot(look) / dist)));
            double allowed = Math.atan2(Math.max(box.getXsize(), box.getYsize()) * 0.6, dist) + Math.toRadians(3);
            if (angle > allowed) {
                continue;
            }
            double score = angle / allowed + dist / 400;
            if (score < bestScore) {
                bestScore = score;
                best = e;
            }
        }
        // Nothing in view in third person (F5): yourself, so the player model can be tried outside replays too.
        if (best == null && camera.isDetached() && mc.player != null) {
            best = mc.player;
        }
        return best;
    }

    // ---------------------------------------------------------------- queries for the render hooks

    public static Fall fall(Entity e) {
        State s = STATES.get(e.getId());
        return s == null ? Fall.OFF : s.fall;
    }

    public static MouthMode mouth(Entity e) {
        State s = STATES.get(e.getId());
        return s == null ? MouthMode.OFF : s.mouth;
    }

    /** 0 to 1: how far the fall has gone, with a gravity ease-in and a small bounce at the end. */
    private static float fallProgress(State s) {
        float t = Math.min(1f, (System.nanoTime() - s.fallStart) / (float) FALL_NANOS);
        float fall = t * t;
        if (t >= 1f) {
            float after = (System.nanoTime() - s.fallStart - FALL_NANOS) / 1.0E9f;
            if (after < 0.25f) {
                fall = 1f - 0.06f * (float) Math.sin(after / 0.25f * Math.PI);
            }
        }
        return fall;
    }

    /** Talking pattern: a new mouth shape every 100 ms, from a fixed made-up "sentence" with pauses. */
    public static MouthShape talkingShape() {
        String sentence = "HOHOC HOH OHOC  CHOHOOH HC   HOHOHCOC HOOH   ";
        int i = (int) ((System.nanoTime() / 100_000_000L) % sentence.length());
        return switch (sentence.charAt(i)) {
            case 'H' -> MouthShape.HALF;
            case 'O' -> MouthShape.OPEN;
            case 'C' -> MouthShape.ROUND;
            default -> MouthShape.CLOSED;
        };
    }

    // ---------------------------------------------------------------- whole body (root) transform

    /**
     * Lie the body down. Called right after the renderer's own body rotation, so the pose stack is at the feet, Y up,
     * facing -Z: rotating about X tips the body over backwards (on its back) or forwards (face down), and the body is
     * lifted by half its depth so it rests on the ground instead of sinking into it.
     */
    public static void applyRoot(Entity entity, PoseStack poseStack) {
        State s = STATES.get(entity.getId());
        if (s == null || s.fall == Fall.OFF) {
            return;
        }
        float p = fallProgress(s);
        float lift = entity.getBbWidth() * 0.25f;
        poseStack.translate(0, lift * p, 0);
        float angle = 90f * p;
        poseStack.mulPose((s.fall == Fall.BACK ? Axis.XP : Axis.XN).rotationDegrees(angle));
    }

    /** For renderers that are not living-entity renderers (the Ender Dragon): roll it onto its side. */
    public static void applyRootOther(Entity entity, PoseStack poseStack) {
        State s = STATES.get(entity.getId());
        if (s == null || s.fall == Fall.OFF) {
            return;
        }
        float p = fallProgress(s);
        poseStack.translate(0, entity.getBbHeight() * 0.35f * p, 0);
        poseStack.mulPose(Axis.ZP.rotationDegrees((s.fall == Fall.BACK ? 90f : -90f) * p));
    }

    // ---------------------------------------------------------------- limbs

    /**
     * After vanilla's setupAnim: spread the arms and legs and turn the head, like someone knocked flat. Bipeds through
     * the HumanoidModel fields (head, body, arms and legs are siblings there), everything else through its own named
     * part tree, to prove the generic route.
     */
    public static void applyParts(LivingEntity entity, EntityModel<?> model) {
        State s = STATES.get(entity.getId());
        if (s == null || s.fall == Fall.OFF) {
            return;
        }
        float p = fallProgress(s);
        float side = s.fall == Fall.BACK ? 1f : -1f;
        if (model instanceof HumanoidModel<?> h) {
            set(h.head, p, 0.35f * side, 0.55f, 0.15f);
            set(h.rightArm, p, -0.25f, 0, 1.15f);
            set(h.leftArm, p, -0.1f, 0, -0.85f);
            set(h.rightLeg, p, 0.05f, 0, 0.28f);
            set(h.leftLeg, p, -0.12f, 0, -0.18f);
            remember(h.hat);
            h.hat.copyFrom(h.head);
            if (model instanceof PlayerModel<?> pm) {
                copy(pm.leftSleeve, h.leftArm);
                copy(pm.rightSleeve, h.rightArm);
                copy(pm.leftPants, h.leftLeg);
                copy(pm.rightPants, h.rightLeg);
                copy(pm.jacket, h.body);
            }
        } else if (model instanceof HierarchicalModel<?> hm) {
            hm.getAnyDescendantWithName("head").ifPresent(part -> add(part, 0.5f * side * p, 0.5f * p, 0));
            hm.getAnyDescendantWithName("right_head").ifPresent(part -> add(part, 0.4f * p, 0.6f * p, 0));
            hm.getAnyDescendantWithName("left_head").ifPresent(part -> add(part, -0.3f * p, -0.6f * p, 0));
            hm.getAnyDescendantWithName("right_arm").ifPresent(part -> add(part, 0, 0, 1.0f * p));
            hm.getAnyDescendantWithName("left_arm").ifPresent(part -> add(part, 0, 0, -1.0f * p));
        }
    }

    /** Override relative to vanilla: the pose blends from vanilla's own angles to the target as the fall goes. */
    private static void set(ModelPart part, float weight, float x, float y, float z) {
        remember(part);
        part.xRot += (x - part.xRot) * weight;
        part.yRot += (y - part.yRot) * weight;
        part.zRot += (z - part.zRot) * weight;
    }

    private static void add(ModelPart part, float x, float y, float z) {
        remember(part);
        part.xRot += x;
        part.yRot += y;
        part.zRot += z;
    }

    private static void copy(ModelPart to, ModelPart from) {
        remember(to);
        to.copyFrom(from);
    }

    private static void remember(ModelPart part) {
        touched.add(part);
        saved.add(part.storePose());
    }

    /** Put every touched part back, so the next entity sharing this model starts from vanilla. */
    public static void restoreParts() {
        for (int i = touched.size() - 1; i >= 0; i--) {
            touched.get(i).loadPose(saved.get(i));
        }
        touched.clear();
        saved.clear();
    }

    /** Forget everything (leaving a world or replay: entity ids are reused). */
    public static void clear() {
        STATES.clear();
    }
}
