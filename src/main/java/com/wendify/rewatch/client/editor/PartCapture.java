package com.wendify.rewatch.client.editor;

import com.mojang.blaze3d.vertex.PoseStack;
import com.wendify.rewatch.actor.DragonRig;
import com.wendify.rewatch.actor.Rigs;
import com.wendify.rewatch.mixin.ModelPartAccessor;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Where each posable part of one entity (the one the posing gizmo is on) was drawn this frame: the matrix its
 * {@code ModelPart.render} started from (entity transform and parent chain included, camera-relative, world axes), the
 * part's own pivot, angles and scale at that moment, and its boxes. Recorded from {@code ModelPart.render}'s head
 * while that entity's model draws in the world pass; nothing is recorded for any other entity or outside the world
 * pass (GUI previews of the same entity draw later and are ignored). The first draw of a bone in a frame wins, so
 * layers that draw the model again (eyes, the dragon's eye pass) do not move it.
 *
 * <p>Render thread only. The hooks here are for the mixins; the editor goes through {@link PartGizmo}.
 */
public final class PartCapture {
    /** One bone's draw this frame. */
    static final class Shot {
        int frame = -1;
        /** The pose stack's matrix when the part's render began (its parent's frame). */
        final Matrix4f parent = new Matrix4f();
        float x, y, z, xRot, yRot, zRot, xScale, yScale, zScale;
        @Nullable List<ModelPart.Cube> cubes;
        /** The dragon's body bone: it turns the whole dragon about the middle of the body, not the part's pivot. */
        boolean dragonBody;
    }

    /** True while the target's model is drawing: the only cost every other ModelPart.render pays is this check. */
    public static boolean active;

    @Nullable private static Entity target;
    private static boolean inLevel;
    private static int frame;
    private static int capturedEntityId = Integer.MIN_VALUE;

    /** The part-to-bone map of the model drawing now (identity keyed). */
    @Nullable private static Map<ModelPart, String> names;
    /** The dragon's neck part, drawn 5 times for the neck and 12 for the tail; null for other models. */
    @Nullable private static ModelPart dragonNeck;
    private static int dragonNeckDraws;

    private static final Map<String, Shot> SHOTS = new HashMap<>();
    private static final Map<EntityModel<?>, Map<ModelPart, String>> MODEL_NAMES = new WeakHashMap<>();
    private static final Map<DragonRig.Parts, Map<ModelPart, String>> DRAGON_NAMES = new WeakHashMap<>();
    private static final String[] NECK_NAMES = new String[DragonRig.NECK + DragonRig.TAIL];

    static {
        for (int i = 0; i < DragonRig.NECK; i++) {
            NECK_NAMES[i] = "neck_" + (i + 1);
        }
        for (int i = 0; i < DragonRig.TAIL; i++) {
            NECK_NAMES[DragonRig.NECK + i] = "tail_" + (i + 1);
        }
    }

    private PartCapture() {
    }

    // ------------------------------------------------------------------ frame and target

    static void setTarget(@Nullable Entity e) {
        target = e;
        if (e == null) {
            active = false;
        }
    }

    /** The world pass begins (after the sky, before any entity): a new frame of shots. */
    public static void beginLevel() {
        frame++;
        inLevel = true;
    }

    /** Entities are done: stop listening (also covers a render that threw before it could end its capture). */
    public static void endEntities() {
        inLevel = false;
        end();
    }

    /** Whether this entity's draw should be recorded. */
    public static boolean wants(Entity e) {
        return inLevel && e != null && e == target;
    }

    // ------------------------------------------------------------------ hooks

    /** A living entity's model is about to draw (called after setupAnim and the actor pose). */
    public static void beginLiving(Entity e, EntityModel<?> model) {
        if (!wants(e) || model == null) {
            return;
        }
        Map<ModelPart, String> m = MODEL_NAMES.get(model);
        if (m == null) {
            m = new IdentityHashMap<>();
            for (Map.Entry<String, ModelPart> b : Rigs.parts(model).entrySet()) {
                m.putIfAbsent(b.getValue(), b.getKey());
            }
            MODEL_NAMES.put(model, m);
        }
        start(e, m, null);
    }

    /** The dragon's model is about to draw. */
    public static void beginDragon(Entity e, DragonRig.Parts p) {
        if (!wants(e) || p == null) {
            return;
        }
        Map<ModelPart, String> m = DRAGON_NAMES.get(p);
        if (m == null) {
            m = new IdentityHashMap<>();
            m.put(p.head(), "head");
            m.put(p.jaw(), "jaw");
            m.put(p.body(), "body");
            m.put(p.leftWing(), "left_wing");
            m.put(p.leftWingTip(), "left_wing_tip");
            m.put(p.rightWing(), "right_wing");
            m.put(p.rightWingTip(), "right_wing_tip");
            m.put(p.leftFrontLeg(), "left_front_leg");
            m.put(p.leftFrontLegTip(), "left_front_leg_tip");
            m.put(p.leftFrontFoot(), "left_front_foot");
            m.put(p.rightFrontLeg(), "right_front_leg");
            m.put(p.rightFrontLegTip(), "right_front_leg_tip");
            m.put(p.rightFrontFoot(), "right_front_foot");
            m.put(p.leftHindLeg(), "left_hind_leg");
            m.put(p.leftHindLegTip(), "left_hind_leg_tip");
            m.put(p.leftHindFoot(), "left_hind_foot");
            m.put(p.rightHindLeg(), "right_hind_leg");
            m.put(p.rightHindLegTip(), "right_hind_leg_tip");
            m.put(p.rightHindFoot(), "right_hind_foot");
            DRAGON_NAMES.put(p, m);
        }
        start(e, m, p.neck());
    }

    private static void start(Entity e, Map<ModelPart, String> m, @Nullable ModelPart neck) {
        if (capturedEntityId != e.getId()) {
            capturedEntityId = e.getId();
            for (Shot s : SHOTS.values()) {
                s.frame = -1;
            }
        }
        names = m;
        dragonNeck = neck;
        dragonNeckDraws = 0;
        active = true;
    }

    /** The model is done drawing. */
    public static void end() {
        active = false;
        names = null;
        dragonNeck = null;
    }

    /** From {@code ModelPart.render}'s head while {@link #active}. Mirrors vanilla's own early outs. */
    public static void onPartRender(ModelPart part, PoseStack poseStack) {
        Map<ModelPart, String> m = names;
        if (m == null) {
            return;
        }
        String name;
        if (part == dragonNeck) {
            int i = dragonNeckDraws++;
            name = i < NECK_NAMES.length ? NECK_NAMES[i] : null;
        } else {
            name = m.get(part);
        }
        if (name == null || !part.visible) {
            return;
        }
        List<ModelPart.Cube> cubes = ((ModelPartAccessor) (Object) part).rewatch$cubes();
        if (cubes.isEmpty() && part.children.isEmpty()) {
            return;
        }
        Shot s = SHOTS.get(name);
        if (s == null) {
            s = new Shot();
            SHOTS.put(name, s);
        } else if (s.frame == frame) {
            return; // drawn already this frame (a layer drawing the model again)
        }
        s.frame = frame;
        s.parent.set(poseStack.last().pose());
        s.x = part.x;
        s.y = part.y;
        s.z = part.z;
        s.xRot = part.xRot;
        s.yRot = part.yRot;
        s.zRot = part.zRot;
        s.xScale = part.xScale;
        s.yScale = part.yScale;
        s.zScale = part.zScale;
        s.cubes = part.skipDraw ? List.of() : cubes;
        s.dragonBody = dragonNeck != null && "body".equals(name);
    }

    // ------------------------------------------------------------------ reading

    /** The bone's shot from the latest frame, if this entity drew it then. */
    @Nullable
    static Shot shot(Entity e, String bone) {
        if (e == null || bone == null || e.getId() != capturedEntityId) {
            return null;
        }
        Shot s = SHOTS.get(bone);
        return s != null && s.frame == frame ? s : null;
    }

    /** Every bone name with a shot this frame for e (live view; do not keep). */
    static Collection<Map.Entry<String, Shot>> shots(Entity e) {
        if (e == null || e.getId() != capturedEntityId) {
            return List.of();
        }
        return SHOTS.entrySet();
    }

    static boolean current(Shot s) {
        return s != null && s.frame == frame;
    }
}
