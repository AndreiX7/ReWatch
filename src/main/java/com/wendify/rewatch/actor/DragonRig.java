package com.wendify.rewatch.actor;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.wendify.rewatch.timeline.Pose;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

/**
 * The Ender Dragon's own draw path, so every part can be posed. The game animates the dragon entirely inside
 * {@code DragonModel.renderToBuffer}: it re-poses one neck part and draws it five times for the neck and twelve times
 * for the tail, so a part tree cannot reach single segments. This class works out the game's own angles for every
 * segment and part of the frame first (same maths, same order, so an unkeyed bone looks exactly as in vanilla), then
 * lays each key on top, then chains the neck and tail segments from the final angles and draws everything in the
 * game's order.
 *
 * <p>Angle conventions (degrees in the key, about the part's own X, Y and Z as the game applies them):
 * <ul>
 *   <li>Neck and tail segments, and the head, are not nested in the game: each segment's angles are absolute in the
 *       model, and the next segment starts where this one ends. So turning {@code neck_3} kinks only that segment;
 *       use {@link #spreadChain} to bend a whole chain smoothly.</li>
 *   <li>Tail segments are measured from "straight back": a tail key of 0, 0, 0 lays the segment straight out behind
 *       (the game's own half turn is added after the key).</li>
 *   <li>{@code body} turns the body, wings and legs together, and the neck and tail with them, about the middle of
 *       the body (the game's own lean is a roll of the body group alone).</li>
 *   <li>Wings, legs and their tips and feet are nested parts, so turning a wing carries its tip.</li>
 * </ul>
 */
public final class DragonRig {
    public static final int NECK = 5;
    public static final int TAIL = 12;

    private static final List<String> BONES;
    private static final Set<String> BONE_SET;

    static {
        List<String> b = new ArrayList<>();
        b.add("body");
        for (int i = 1; i <= NECK; i++) {
            b.add("neck_" + i);
        }
        b.add("head");
        b.add("jaw");
        for (int i = 1; i <= TAIL; i++) {
            b.add("tail_" + i);
        }
        for (String side : new String[] {"left", "right"}) {
            b.add(side + "_wing");
            b.add(side + "_wing_tip");
        }
        for (String leg : new String[] {"left_front", "right_front", "left_hind", "right_hind"}) {
            b.add(leg + "_leg");
            b.add(leg + "_leg_tip");
            b.add(leg + "_foot");
        }
        BONES = Collections.unmodifiableList(b);
        BONE_SET = Collections.unmodifiableSet(new LinkedHashSet<>(b));
    }

    /** Where the body turns, in the model's own units (blocks, Y down): the middle of the body's height, 8px back. */
    private static final float PIVOT_Y = 1.0F, PIVOT_Z = 0.5F;
    private static final float DEG = Mth.DEG_TO_RAD;

    private DragonRig() {
    }

    /** Every bone name, in the order a bone list should show them. */
    public static List<String> bones() {
        return BONES;
    }

    public static boolean isBone(String name) {
        return BONE_SET.contains(name);
    }

    /** Whether any of these bones is one of the dragon's (so the dragon must take our draw path). */
    public static boolean posesAny(Map<String, Pose.Bone> bones) {
        for (String n : bones.keySet()) {
            if (BONE_SET.contains(n)) {
                return true;
            }
        }
        return false;
    }

    /** The dragon model's parts (the model keeps them private; the mixin hands them over). */
    public record Parts(ModelPart head, ModelPart neck, ModelPart jaw, ModelPart body,
                        ModelPart leftWing, ModelPart leftWingTip, ModelPart rightWing, ModelPart rightWingTip,
                        ModelPart leftFrontLeg, ModelPart leftFrontLegTip, ModelPart leftFrontFoot,
                        ModelPart rightFrontLeg, ModelPart rightFrontLegTip, ModelPart rightFrontFoot,
                        ModelPart leftHindLeg, ModelPart leftHindLegTip, ModelPart leftHindFoot,
                        ModelPart rightHindLeg, ModelPart rightHindLegTip, ModelPart rightHindFoot) {
        ModelPart[] all() {
            return new ModelPart[] {head, neck, jaw, body, leftWing, leftWingTip, rightWing, rightWingTip,
                    leftFrontLeg, leftFrontLegTip, leftFrontFoot, rightFrontLeg, rightFrontLegTip, rightFrontFoot,
                    leftHindLeg, leftHindLegTip, leftHindFoot, rightHindLeg, rightHindLegTip, rightHindFoot};
        }
    }

    /**
     * Draws the dragon in place of {@code DragonModel.renderToBuffer}, with the bones laid over the game's motion.
     *
     * @param partialTick the model's stored partial tick
     * @param jawBase     the jaw angle to treat as the game's own (radians), e.g. a talking mouth; null for the wing
     *                    beat's
     */
    public static void render(Parts p, EnderDragon dragon, float partialTick, Map<String, Pose.Bone> bones,
                              @Nullable Float jawBase, PoseStack poseStack, VertexConsumer buffer, int light,
                              int overlay, int color) {
        ModelPart[] all = p.all();
        PartPose[] saved = new PartPose[all.length];
        for (int i = 0; i < all.length; i++) {
            saved[i] = all[i].storePose();
        }
        try {
            draw(p, dragon, partialTick, bones, jawBase, poseStack, buffer, light, overlay, color);
        } finally {
            // Angles the game never writes (a wing tip's pitch, a leg's yaw) must not leak into the next vanilla draw.
            for (int i = 0; i < all.length; i++) {
                all[i].loadPose(saved[i]);
            }
        }
    }

    private static void draw(Parts p, EnderDragon e, float a, Map<String, Pose.Bone> bones, @Nullable Float jawBase,
                             PoseStack ps, VertexConsumer buf, int light, int overlay, int color) {
        // ---------------------------------------------------------------- the game's own motion for this frame
        float flap = Mth.lerp(a, e.oFlapTime, e.flapTime);
        float jawGame = jawBase != null ? jawBase
                : (float) (Math.sin((double) (flap * (float) (Math.PI * 2))) + 1.0) * 0.2F;
        float bob = (float) (Math.sin((double) (flap * (float) (Math.PI * 2) - 1.0F)) + 1.0);
        bob = (bob * bob + bob * 2.0F) * 0.05F;

        double[] neckRef = e.getLatencyPos(6, a);
        float lean = Mth.wrapDegrees((float) (e.getLatencyPos(5, a)[0] - e.getLatencyPos(10, a)[0]));
        float heading = Mth.wrapDegrees((float) (e.getLatencyPos(5, a)[0] + (double) (lean / 2.0F)));
        float phase = flap * (float) (Math.PI * 2);

        ps.pushPose();
        ps.translate(0.0F, bob - 2.0F, -3.0F);
        ps.mulPose(Axis.XP.rotationDegrees(bob * 2.0F));

        // Body: the game rolls the body group by the lean; a key turns the whole dragon by the difference.
        float leanRoll = -lean * 1.5F * DEG;
        float[] body = pose(bones.get("body"), 0, 0, leanRoll);
        float dx = body[0], dy = body[1], dz = body[2] - leanRoll;
        boolean bodyTurned = dx != 0 || dy != 0 || dz != 0;
        if (bodyTurned) {
            ps.translate(0.0F, PIVOT_Y, PIVOT_Z);
            ps.mulPose(new Quaternionf().rotationZYX(dz, dy, dx));
            ps.translate(0.0F, -PIVOT_Y, -PIVOT_Z);
        }

        // ---------------------------------------------------------------- neck, then head
        ModelPart neck = p.neck();
        float px = 0.0F, py = 20.0F, pz = -12.0F;
        for (int i = 0; i < NECK; i++) {
            double[] seg = e.getLatencyPos(5 - i, a);
            float sway = (float) Math.cos((double) ((float) i * 0.45F + phase)) * 0.15F;
            float gy = Mth.wrapDegrees((float) (seg[0] - neckRef[0])) * (float) (Math.PI / 180.0) * 1.5F;
            float gx = sway + e.getHeadPartYOffset(i, neckRef, seg) * (float) (Math.PI / 180.0) * 1.5F * 5.0F;
            float gz = -Mth.wrapDegrees((float) (seg[0] - (double) heading)) * (float) (Math.PI / 180.0) * 1.5F;
            set(neck, pose(bones.get("neck_" + (i + 1)), gx, gy, gz));
            neck.x = px;
            neck.y = py;
            neck.z = pz;
            py += Mth.sin(neck.xRot) * 10.0F;
            pz -= Mth.cos(neck.yRot) * Mth.cos(neck.xRot) * 10.0F;
            px -= Mth.sin(neck.yRot) * Mth.cos(neck.xRot) * 10.0F;
            neck.render(ps, buf, light, overlay, color);
        }

        ModelPart head = p.head();
        head.x = px;
        head.y = py;
        head.z = pz;
        double[] headPos = e.getLatencyPos(0, a);
        float hy = Mth.wrapDegrees((float) (headPos[0] - neckRef[0])) * (float) (Math.PI / 180.0);
        float hx = Mth.wrapDegrees(e.getHeadPartYOffset(6, neckRef, headPos)) * (float) (Math.PI / 180.0) * 1.5F * 5.0F;
        float hz = -Mth.wrapDegrees((float) (headPos[0] - (double) heading)) * (float) (Math.PI / 180.0);
        set(head, pose(bones.get("head"), hx, hy, hz));
        set(p.jaw(), pose(bones.get("jaw"), jawGame, 0, 0));
        head.render(ps, buf, light, overlay, color);

        // ---------------------------------------------------------------- body, wings and legs (the leaning group)
        ps.pushPose();
        ps.translate(0.0F, 1.0F, 0.0F);
        ps.mulPose(Axis.ZP.rotationDegrees(-lean * 1.5F));
        ps.translate(0.0F, -1.0F, 0.0F);
        set(p.body(), 0, 0, 0);
        p.body().render(ps, buf, light, overlay, color);

        float wx = 0.125F - (float) Math.cos((double) phase) * 0.2F;
        float wy = -0.25F;
        float wz = -((float) (Math.sin((double) phase) + 0.125)) * 0.8F;
        float tipZ = (float) (Math.sin((double) (phase + 2.0F)) + 0.5) * 0.75F;
        set(p.leftWing(), pose(bones.get("left_wing"), wx, wy, wz));
        set(p.leftWingTip(), pose(bones.get("left_wing_tip"), 0, 0, tipZ));
        set(p.rightWing(), pose(bones.get("right_wing"), wx, -wy, -wz));
        set(p.rightWingTip(), pose(bones.get("right_wing_tip"), 0, 0, -tipZ));

        side(bones, "left", bob, p.leftWing(), p.leftFrontLeg(), p.leftFrontLegTip(), p.leftFrontFoot(),
                p.leftHindLeg(), p.leftHindLegTip(), p.leftHindFoot(), ps, buf, light, overlay, color);
        side(bones, "right", bob, p.rightWing(), p.rightFrontLeg(), p.rightFrontLegTip(), p.rightFrontFoot(),
                p.rightHindLeg(), p.rightHindLegTip(), p.rightHindFoot(), ps, buf, light, overlay, color);
        ps.popPose();

        // ---------------------------------------------------------------- tail
        float curl = -Mth.sin(phase) * 0.0F;
        px = 0.0F;
        py = 10.0F;
        pz = 60.0F;
        double[] tailRef = e.getLatencyPos(11, a);
        for (int j = 0; j < TAIL; j++) {
            double[] seg = e.getLatencyPos(12 + j, a);
            curl += Mth.sin((float) j * 0.45F + phase) * 0.05F;
            float gx = curl + (float) (seg[1] - tailRef[1]) * (float) (Math.PI / 180.0) * 1.5F * 5.0F;
            float gz = Mth.wrapDegrees((float) (seg[0] - (double) heading)) * (float) (Math.PI / 180.0) * 1.5F;
            Pose.Bone key = bones.get("tail_" + (j + 1));
            if (key == null) {
                // Exactly the game's sum, so an unkeyed segment matches vanilla to the bit.
                neck.yRot = (Mth.wrapDegrees((float) (seg[0] - tailRef[0])) * 1.5F + 180.0F) * (float) (Math.PI / 180.0);
                neck.xRot = gx;
                neck.zRot = gz;
            } else {
                // Keys measure the tail from straight back; the half turn goes on after the key.
                float gy = Mth.wrapDegrees((float) (seg[0] - tailRef[0])) * 1.5F * (float) (Math.PI / 180.0);
                float[] r = pose(key, gx, gy, gz);
                neck.xRot = r[0];
                neck.yRot = r[1] + Mth.PI;
                neck.zRot = r[2];
            }
            neck.x = px;
            neck.y = py;
            neck.z = pz;
            py += Mth.sin(neck.xRot) * 10.0F;
            pz -= Mth.cos(neck.yRot) * Mth.cos(neck.xRot) * 10.0F;
            px -= Mth.sin(neck.yRot) * Mth.cos(neck.xRot) * 10.0F;
            neck.render(ps, buf, light, overlay, color);
        }

        ps.popPose();
    }

    /** One side's legs (the game's fixed stance, bobbing with the wing beat) and its wing, drawn wing first. */
    private static void side(Map<String, Pose.Bone> bones, String s, float bob, ModelPart wing,
                             ModelPart frontLeg, ModelPart frontLegTip, ModelPart frontFoot,
                             ModelPart hindLeg, ModelPart hindLegTip, ModelPart hindFoot,
                             PoseStack ps, VertexConsumer buf, int light, int overlay, int color) {
        set(hindLeg, pose(bones.get(s + "_hind_leg"), 1.0F + bob * 0.1F, 0, 0));
        set(hindLegTip, pose(bones.get(s + "_hind_leg_tip"), 0.5F + bob * 0.1F, 0, 0));
        set(hindFoot, pose(bones.get(s + "_hind_foot"), 0.75F + bob * 0.1F, 0, 0));
        set(frontLeg, pose(bones.get(s + "_front_leg"), 1.3F + bob * 0.1F, 0, 0));
        set(frontLegTip, pose(bones.get(s + "_front_leg_tip"), -0.5F - bob * 0.1F, 0, 0));
        set(frontFoot, pose(bones.get(s + "_front_foot"), 0.75F + bob * 0.1F, 0, 0));
        wing.render(ps, buf, light, overlay, color);
        frontLeg.render(ps, buf, light, overlay, color);
        hindLeg.render(ps, buf, light, overlay, color);
    }

    // ------------------------------------------------------------------ maths (no Minecraft state)

    /**
     * The game's angles for a part with a key laid over them (or unchanged without one).
     *
     * @return {x, y, z} in radians
     */
    static float[] pose(@Nullable Pose.Bone key, float gx, float gy, float gz) {
        if (key == null) {
            return new float[] {gx, gy, gz};
        }
        return new float[] {
                RigMath.blend(gx, key.x(), key.mode(), key.weight()),
                RigMath.blend(gy, key.y(), key.mode(), key.weight()),
                RigMath.blend(gz, key.z(), key.mode(), key.weight())};
    }

    private static void set(ModelPart part, float[] r) {
        set(part, r[0], r[1], r[2]);
    }

    private static void set(ModelPart part, float x, float y, float z) {
        part.xRot = x;
        part.yRot = y;
        part.zRot = z;
    }

    /** {@link #spreadChain(String, int, Pose.Bone, double)} with an even spread. */
    public static Map<String, Pose.Bone> spreadChain(String prefix, int count, Pose.Bone total) {
        return spreadChain(prefix, count, total, 1);
    }

    /**
     * Spreads one turn along a chain of segments ({@code neck}, 5 or {@code tail}, 12), so the chain bends smoothly
     * and its last segment ends up at {@code total}. Segments are absolute in the dragon's model, so segment
     * {@code i} (from 1) gets {@code total * (i / count)^falloff}: falloff 1 bends evenly, above 1 keeps the root
     * straighter and curls the end, below 1 bends near the root.
     *
     * @return {@code prefix_1 .. prefix_count}, all with the total's mode and weight
     */
    public static Map<String, Pose.Bone> spreadChain(String prefix, int count, Pose.Bone total, double falloff) {
        Map<String, Pose.Bone> out = new LinkedHashMap<>();
        double f = falloff > 0 ? falloff : 1;
        for (int i = 1; i <= count; i++) {
            double c = Math.pow((double) i / count, f);
            out.put(prefix + "_" + i,
                    new Pose.Bone(total.x() * c, total.y() * c, total.z() * c, total.mode(), total.weight()));
        }
        return out;
    }
}
