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
import org.jetbrains.annotations.Nullable;

/**
 * Works out, once per rendered frame, what every actor of the timeline looks like at that frame's replay time, so the
 * render hooks only look an entity up by id. Everything is derived from the timeline and the time: nothing is written
 * into recorded entities except for the length of their own render call, so seeking and snapshots never see it.
 */
public final class ActorDirector {
    /** One actor at this frame. */
    public record Resolved(Actor actor, @Nullable PoseBlend.Frame pose, boolean hidden) {
    }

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
        ClientLevel level = Minecraft.getInstance().level;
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
            if (hidden || pose != null) {
                FRAME.put(e.getId(), new Resolved(a, pose, hidden));
            }
        }
        if (log) {
            lastLog = System.currentTimeMillis();
        }
    }

    public static void clear() {
        FRAME.clear();
    }

    public static boolean isEmpty() {
        return FRAME.isEmpty();
    }

    @Nullable
    public static Resolved get(Entity e) {
        return FRAME.isEmpty() ? null : FRAME.get(e.getId());
    }

    public static boolean hidden(Entity e) {
        Resolved r = get(e);
        return r != null && r.hidden();
    }

    /** Whether the entity is drawn somewhere other than its own place, so frustum culling must not drop it. */
    public static boolean pinned(Entity e) {
        Resolved r = get(e);
        return r != null && r.pose() != null && r.pose().pinned();
    }

    // ------------------------------------------------------------------ render hooks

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
        if (r != null && r.pose() != null && !r.pose().bones().isEmpty()) {
            Rigs.apply(e, model, r.pose().bones());
        }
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
