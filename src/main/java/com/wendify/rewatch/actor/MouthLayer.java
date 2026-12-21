package com.wendify.rewatch.actor;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.timeline.MouthShape;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Pixel mouth drawn just in front of the face, in the head's own space, so it turns, nods and lies down with the
 * head. It is an ordinary entity layer (no mixin): lighting, the hurt flash and shader packs treat it like the rest
 * of the entity. Phase 0 draws it on 8x8 humanoid heads (players, zombies, skeletons, piglins...).
 */
public final class MouthLayer<T extends LivingEntity, M extends HumanoidModel<T>> extends RenderLayer<T, M> {
    private static final ResourceLocation WHITE = ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "textures/entity/white.png");

    public MouthLayer(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void addLayers(EntityRenderersEvent.AddLayers event) {
        for (var skin : event.getSkins()) {
            EntityRenderer<?> r = event.getSkin(skin);
            if (r instanceof LivingEntityRenderer lr && lr.getModel() instanceof HumanoidModel) {
                lr.addLayer(new MouthLayer(lr));
            }
        }
        for (EntityType<?> type : event.getEntityTypes()) {
            EntityRenderer<?> r = event.getRenderer(type);
            if (r instanceof LivingEntityRenderer lr && lr.getModel() instanceof HumanoidModel) {
                lr.addLayer(new MouthLayer(lr));
            }
        }
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight, T entity, float limbSwing,
            float limbSwingAmount, float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        if (entity.isInvisible()) {
            return;
        }
        boolean half;
        boolean overHat;
        MouthShape shape;
        ActorDirector.Resolved actor = ActorDirector.isEmpty() ? null : ActorDirector.mouth(entity);
        if (actor != null) {
            shape = actor.mouth();
            half = actor.actor().mouthStyle.halfPixels();
            overHat = actor.actor().mouthStyle == com.wendify.rewatch.timeline.MouthStyle.OVER_HAT;
        } else {
            DebugActors.MouthMode mode = DebugActors.isEmpty() ? DebugActors.MouthMode.OFF : DebugActors.mouth(entity);
            if (mode == DebugActors.MouthMode.OFF) {
                return;
            }
            shape = DebugActors.talkingShape();
            half = mode != DebugActors.MouthMode.SKIN_PIXELS;
            overHat = mode == DebugActors.MouthMode.OVER_HAT;
        }
        // Face of the 8x8x8 head cube is at z = -4 px; the hat layer is inflated by 0.5 px.
        float z = overHat ? -4.55f : -4.03f;
        String[] rows = shape.rows(half);
        float cell = half ? 0.5f : 1f;
        // Anchor: skin pixel column 2, row 6 of the face (the usual mouth line), 4 skin pixels wide.
        float left = -4f + 2f;
        float top = -8f + 6f;

        poseStack.pushPose();
        getParentModel().getHead().translateAndRotate(poseStack);
        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vc = buffer.getBuffer(RenderType.entityCutoutNoCull(WHITE));
        int overlay = LivingEntityRenderer.getOverlayCoords(entity, 0f);
        MouthColors.Palette colors = MouthColors.of(getTextureLocation(entity));
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            for (int c = 0; c < row.length(); c++) {
                int color = switch (row.charAt(c)) {
                    case 'L' -> colors.lip();
                    case 'D' -> colors.inside();
                    case 'T' -> colors.teeth();
                    default -> 0;
                };
                if (color == 0) {
                    continue;
                }
                float x0 = (left + c * cell) / 16f, x1 = (left + (c + 1) * cell) / 16f;
                float y0 = (top + r * cell) / 16f, y1 = (top + (r + 1) * cell) / 16f;
                float zz = z / 16f;
                quad(vc, pose, x0, y0, x1, y1, zz, color, packedLight, overlay);
            }
        }
        poseStack.popPose();
    }

    private static void quad(VertexConsumer vc, PoseStack.Pose pose, float x0, float y0, float x1, float y1, float z,
            int color, int light, int overlay) {
        vertex(vc, pose, x0, y0, z, color, light, overlay);
        vertex(vc, pose, x0, y1, z, color, light, overlay);
        vertex(vc, pose, x1, y1, z, color, light, overlay);
        vertex(vc, pose, x1, y0, z, color, light, overlay);
    }

    private static void vertex(VertexConsumer vc, PoseStack.Pose pose, float x, float y, float z, int color, int light,
            int overlay) {
        vc.addVertex(pose, x, y, z).setColor(color).setUv(0.5f, 0.5f).setOverlay(overlay).setLight(light)
                .setNormal(pose, 0f, 0f, -1f);
    }
}
