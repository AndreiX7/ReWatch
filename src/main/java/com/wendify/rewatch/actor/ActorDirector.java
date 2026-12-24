package com.wendify.rewatch.actor;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.wendify.rewatch.timeline.Actor;
import com.wendify.rewatch.timeline.Pose;
import com.wendify.rewatch.timeline.PoseBlend;
import com.wendify.rewatch.timeline.Timeline;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.model.EntityModel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Works out, once per rendered frame, what every actor of the timeline looks like at that frame's replay time, so the
 * render hooks only look an entity up by id. Everything is derived from the timeline and the time: nothing is written
 * into recorded entities except for the length of their own render call, so seeking and snapshots never see it.
 */
public final class ActorDirector {
    /** One actor at this frame. */
    public record Resolved(Actor actor, @Nullable PoseBlend.Frame pose, boolean hidden,
                           @Nullable com.wendify.rewatch.timeline.MouthShape mouth,
                           @Nullable com.wendify.rewatch.timeline.Look look) {
    }

    /** The timeline being drawn (for look targets), and the frame's partial tick. */
    @Nullable
    private static Timeline frameTimeline;

    private static final Int2ObjectOpenHashMap<Resolved> FRAME = new Int2ObjectOpenHashMap<>();
    /** The global eye toggle: off shows the replay as recorded. */
    public static boolean showEdits = true;
    private static final boolean DEBUG = Boolean.getBoolean("rewatch.debugActors");
    private static long lastLog;

    private ActorDirector() {
    }

    /** Resolves every actor for the frame about to be drawn (or clears it when there is no timeline). */
    public static void applyFrame(@Nullable Timeline timeline, double replayMs) {
        FRAME.clear();
        frameTimeline = timeline;
        ClientLevel level = Minecraft.getInstance().level;
        PuppetDirector.sync(level, timeline, replayMs);
        if (timeline == null || level == null || !showEdits || timeline.actors().isEmpty()) {
            return;
        }
        boolean log = DEBUG && System.currentTimeMillis() - lastLog > 2000;
        for (Actor a : timeline.actors()) {
            if (!a.visible) {
                continue;
            }
            Entity e = level.getEntities().get(a.entity);
            if (e == null) {
                continue;
            }
            if (DEBUG && System.currentTimeMillis() - lastLog > 2000) {
                com.wendify.rewatch.ReWatch.LOGGER.info("[actors] {} -> id {} {} at {} pose {}", a.name, e.getId(),
                        e.getClass().getSimpleName(), replayMs, PoseBlend.at(a.pose().keys(), replayMs));
            }
            boolean hidden = a.kind == Actor.Kind.RECORDED && a.hiddenAt(replayMs);
            PoseBlend.Frame pose = PoseBlend.at(a.pose().keys(), replayMs);
            com.wendify.rewatch.timeline.MouthShape mouth = a.mouthAt(replayMs);
            com.wendify.rewatch.timeline.Look look = a.lookAt(replayMs);
            if (hidden || pose != null || mouth != null || look != null) {
                FRAME.put(e.getId(), new Resolved(a, pose, hidden, mouth, look));
            }
        }
        if (log) {
            lastLog = System.currentTimeMillis();
        }
    }

    public static void clear() {
        FRAME.clear();
        frameTimeline = null;
        borrowed = null;
        PuppetDirector.clear();
    }

    public static boolean isEmpty() {
        return ghost == null && FRAME.isEmpty();
    }

    @Nullable
    public static Resolved get(Entity e) {
        if (ghost != null && e == ghostOf) {
            return ghost;
        }
        return FRAME.isEmpty() ? null : FRAME.get(e.getId());
    }

    // The onion skin's ghost: for the length of one ghost draw, this entity resolves to the given pose instead.
    @Nullable private static Entity ghostOf;
    @Nullable private static Resolved ghost;

    /**
     * Makes {@link #get} answer with a ghost pose for one entity until {@link #endGhost()} (no mouth, no look: just
     * the key's pose). Render thread only; for the onion skin's draws.
     */
    public static void beginGhost(Entity e, PoseBlend.Frame pose) {
        Resolved real = FRAME.isEmpty() ? null : FRAME.get(e.getId());
        ghostOf = e;
        ghost = new Resolved(real == null ? null : real.actor(), pose, false, null, null);
    }

    public static void endGhost() {
        ghostOf = null;
        ghost = null;
    }

    /** The mouth to draw on an entity this frame, or null. */
    @Nullable
    public static Resolved mouth(Entity e) {
        Resolved r = get(e);
        return r != null && r.mouth() != null ? r : null;
    }

    public static boolean hidden(Entity e) {
        Resolved r = get(e);
        return r != null && r.hidden();
    }

    /** Whether the entity's body is drawn outside its own bounding box, so culling by that box must not drop it. */
    public static boolean leavesItsBox(Entity e) {
        Resolved r = get(e);
        return r != null && r.pose() != null && r.pose().leavesItsBox();
    }

    // ------------------------------------------------------------------ render hooks

    /** Where to measure the light for an entity: at the place where its pose draws it, not where it was recorded. */
    public static Vec3 lightProbe(Entity e, float partialTick, Vec3 own) {
        Resolved r = get(e);
        if (r == null || r.pose() == null || !r.pose().leavesItsBox()) {
            return own;
        }
        float yaw = e instanceof LivingEntity l ? Mth.rotLerp(partialTick, l.yBodyRotO, l.yBodyRot) : e.getYRot();
        double[] d = PoseBlend.drawnOffset(r.pose(), Mth.lerp(partialTick, e.xo, e.getX()),
                Mth.lerp(partialTick, e.yo, e.getY()), Mth.lerp(partialTick, e.zo, e.getZ()), yaw);
        return own.add(d[0], d[1], d[2]);
    }

    /** Dispatcher, just before the renderer is called: move a pinned entity, and pose non-living renderers. */
    public static void beforeRenderer(Entity e, float partialTick, PoseStack poseStack, boolean livingRenderer) {
        Resolved r = get(e);
        if (r == null || r.pose() == null) {
            return;
        }
        PoseBlend.Frame f = r.pose();
        if (f.pinned()) {
            double ox = Mth.lerp(partialTick, e.xo, e.getX());
            double oy = Mth.lerp(partialTick, e.yo, e.getY());
            double oz = Mth.lerp(partialTick, e.zo, e.getZ());
            double[] at = PoseBlend.pinPlace(f, ox, oy, oz, e.getYRot());
            poseStack.translate(at[0] - ox, at[1] - oy, at[2] - oz);
        }
        if (!livingRenderer && !f.root().isIdentity()) {
            float yaw = e.getYRot();
            poseStack.mulPose(Axis.YP.rotationDegrees(-yaw));
            root(poseStack, f.root());
            poseStack.mulPose(Axis.YP.rotationDegrees(yaw));
        }
    }

    /** Living renderer, after its body turn: the whole-body pose in the body's own frame (feet, Y up, facing -Z). */
    public static void rootPose(LivingEntity e, PoseStack poseStack) {
        Resolved r = get(e);
        if (DEBUG && e instanceof net.minecraft.world.entity.player.Player && System.currentTimeMillis() % 2000 < 20) {
            com.wendify.rewatch.ReWatch.LOGGER.info("[actors] render player id {} resolved {}", e.getId(), r != null);
        }
        if (r != null && r.pose() != null && !r.pose().root().isIdentity()) {
            root(poseStack, r.pose().root());
        }
    }

    private static void root(PoseStack poseStack, Pose.Root root) {
        poseStack.translate(root.x(), root.y(), -root.z());
        if (root.yaw() != 0) {
            poseStack.mulPose(Axis.YP.rotationDegrees((float) root.yaw()));
        }
        if (root.pitch() != 0) {
            poseStack.mulPose(Axis.XP.rotationDegrees((float) root.pitch()));
        }
        if (root.roll() != 0) {
            poseStack.mulPose(Axis.ZP.rotationDegrees((float) root.roll()));
        }
        if (root.scale() != 1) {
            float s = (float) Math.max(0.01, root.scale());
            poseStack.scale(s, s, s);
        }
    }

    /** Living renderer, after vanilla's setupAnim: the part poses (phase 2 rigs). */
    public static void partPose(LivingEntity e, EntityModel<?> model) {
        Resolved r = get(e);
        if (r == null) {
            return;
        }
        java.util.Map<String, Pose.Bone> bones = r.pose() == null ? java.util.Map.of() : r.pose().bones();
        if (r.look() != null) {
            Pose.Bone head = lookBone(e, r.look());
            if (head != null) {
                java.util.Map<String, Pose.Bone> with = new java.util.LinkedHashMap<>(bones);
                // The look turns the head first; a posed head (additive) still rides on top.
                Pose.Bone posed = with.get("head");
                with.put("head", head);
                if (posed != null && posed.mode() == Pose.Mode.ADDITIVE) {
                    with.put("head", new Pose.Bone(head.x() + posed.x() * posed.weight(), head.y() + posed.y() * posed.weight(),
                            head.z() + posed.z() * posed.weight(), Pose.Mode.OVERRIDE, head.weight()));
                } else if (posed != null) {
                    with.put("head", posed);
                }
                bones = with;
            }
        }
        if (!bones.isEmpty()) {
            Rigs.apply(e, model, bones);
        }
    }

    /** The head turn that looks at the look's target, relative to the body, as an override bone (degrees). */
    @Nullable
    private static Pose.Bone lookBone(LivingEntity e, com.wendify.rewatch.timeline.Look look) {
        Minecraft mc = Minecraft.getInstance();
        float pt = mc.getTimer().getGameTimeDeltaPartialTick(false);
        net.minecraft.world.phys.Vec3 target;
        if (look.target() == com.wendify.rewatch.timeline.Look.Target.CAMERA) {
            target = mc.gameRenderer.getMainCamera().getPosition();
        } else {
            Actor other = frameTimeline == null ? null : frameTimeline.actor(look.actorId());
            Entity oe = other == null || mc.level == null ? null : mc.level.getEntities().get(other.entity);
            if (oe == null) {
                return null;
            }
            target = oe.getEyePosition(pt);
        }
        net.minecraft.world.phys.Vec3 eye = e.getEyePosition(pt);
        Resolved r = get(e);
        if (r != null && r.pose() != null && r.pose().pinned()) {
            double[] at = PoseBlend.pinPlace(r.pose(), Mth.lerp(pt, e.xo, e.getX()), Mth.lerp(pt, e.yo, e.getY()),
                    Mth.lerp(pt, e.zo, e.getZ()), e.yBodyRot);
            eye = new net.minecraft.world.phys.Vec3(at[0], at[1] + e.getEyeHeight(), at[2]);
        }
        double dx = target.x - eye.x, dy = target.y - eye.y, dz = target.z - eye.z;
        double yaw = Math.toDegrees(Math.atan2(-dx, dz));
        double pitch = -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        double body = Mth.rotLerp(pt, e.yBodyRotO, e.yBodyRot);
        double rel = Mth.clamp(Mth.wrapDegrees(yaw - body), -80, 80);
        return new Pose.Bone(Mth.clamp(pitch, -70, 70), rel, 0, Pose.Mode.OVERRIDE, Math.max(0, Math.min(1, look.weight())));
    }

    // Saved around one living entity's render call.
    private static LivingEntity borrowed;
    private static float walkSpeedOld, walkSpeed, walkPos, bodyRot, bodyRotO, headRot, headRotO;

    /** Living renderer, at the start: freeze the walk cycle and turn the body to the pin's heading. */
    public static void beginLiving(LivingEntity e, float partialTick) {
        borrowed = null;
        Resolved r = get(e);
        if (r == null || r.pose() == null) {
            return;
        }
        PoseBlend.Frame f = r.pose();
        if (!f.freeze() && !f.pinned()) {
            return;
        }
        borrowed = e;
        walkSpeedOld = e.walkAnimation.speedOld;
        walkSpeed = e.walkAnimation.speed;
        walkPos = e.walkAnimation.position;
        bodyRot = e.yBodyRot;
        bodyRotO = e.yBodyRotO;
        headRot = e.yHeadRot;
        headRotO = e.yHeadRotO;
        if (f.freeze()) {
            e.walkAnimation.speedOld = 0;
            e.walkAnimation.speed = 0;
        }
        if (f.pinned()) {
            float own = Mth.rotLerp(partialTick, e.yBodyRotO, e.yBodyRot);
            double[] at = PoseBlend.pinPlace(f, e.getX(), e.getY(), e.getZ(), own);
            float turn = (float) (at[3] - own);
            e.yBodyRot = e.yBodyRotO = (float) at[3];
            e.yHeadRot = Mth.rotLerp(partialTick, e.yHeadRotO, e.yHeadRot) + turn;
            e.yHeadRotO = e.yHeadRot;
        }
    }

    /** Living renderer, at the end: put everything borrowed back. */
    public static void endLiving(LivingEntity e) {
        if (borrowed != e) {
            return;
        }
        e.walkAnimation.speedOld = walkSpeedOld;
        e.walkAnimation.speed = walkSpeed;
        e.walkAnimation.position = walkPos;
        e.yBodyRot = bodyRot;
        e.yBodyRotO = bodyRotO;
        e.yHeadRot = headRot;
        e.yHeadRotO = headRotO;
        borrowed = null;
    }
}
