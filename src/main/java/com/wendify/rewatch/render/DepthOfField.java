package com.wendify.rewatch.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Focus;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Lens;
import com.wendify.rewatch.timeline.Timeline;
import java.io.IOException;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Depth of field for replays: blurs what is out of focus, from the depth buffer, once the world is drawn (before the
 * HUD). Shown live while editing (it can be turned off) and always in exported videos, except 360° ones, which have no
 * single focus.
 */
public final class DepthOfField {
    /** Samples per pixel: enough to look smooth while editing, more for the final video. */
    private static final int LIVE_SAMPLES = 96;
    private static final int EXPORT_SAMPLES = 320;
    /** The largest blur radius, as a share of the picture's height. */
    private static final double MAX_BLUR = 0.02;
    private static final double PICK_RANGE = 512;

    @Nullable
    private static ShaderInstance shader;
    @Nullable
    private static TextureTarget scratch;
    private static Lens frameLens = Lens.SHARP;
    private static boolean warned;

    /** The last frame's view, for turning a point on the screen into a ray into the world. */
    @Nullable
    private static Matrix4f lastInverseViewProjection;
    @Nullable
    private static Vec3 lastCameraPosition;

    private DepthOfField() {
    }

    public static void registerShader(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath(ReWatch.MOD_ID, "dof"), DefaultVertexFormat.POSITION), s -> shader = s);
    }

    // ------------------------------------------------------------------ which lens this frame uses

    /** Sets the lens for the frame about to be drawn. */
    public static void setFrameLens(Lens lens) {
        frameLens = lens == null ? Lens.SHARP : lens;
    }

    /** The lens along a timeline at a replay time, for a camera at this pose. */
    public static Lens lensAlong(Timeline timeline, double replayMs, CameraPose pose, ReplaySession session, float partialTick) {
        return Lens.along(timeline.keyframes(), replayMs, k -> targetDistance(k, pose, session, partialTick));
    }

    /** The free camera's lens. */
    public static Lens liveLens(ReplaySession session, CameraPose pose, float partialTick) {
        Focus f = session.camera().focus();
        double target = f != null && f.mode() == Focus.Mode.TARGET ? distanceTo(f.target(), null, pose, session, partialTick) : Double.NaN;
        return Lens.of(f, target);
    }

    /** How far a keyframe's focus target is from the camera: its own target, else what the keyframe looks at. */
    private static double targetDistance(Keyframe k, CameraPose pose, ReplaySession session, float partialTick) {
        if (k.focus == null || k.focus.mode() != Focus.Mode.TARGET) {
            return Double.NaN;
        }
        if (k.focus.target() != null) {
            return distanceTo(k.focus.target(), null, pose, session, partialTick);
        }
        return k.lookAt == null ? Double.NaN : distanceTo(k.lookAt.entity(), k.lookAt, pose, session, partialTick);
    }

    private static double distanceTo(@Nullable UUID entity, @Nullable Keyframe.Target point, CameraPose pose,
                                     ReplaySession session, float partialTick) {
        double[] at = entity == null ? null : session.locate(entity, partialTick);
        if (at == null && point != null) {
            at = new double[] {point.x(), point.y(), point.z()};
        }
        if (at == null) {
            return Double.NaN;
        }
        double dx = at[0] - pose.x(), dy = at[1] - pose.y(), dz = at[2] - pose.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // ------------------------------------------------------------------ drawing

    /** Whether the blur shows while editing (it always shows in exported videos). */
    public static boolean livePreview() {
        return ReWatchConfig.DOF_PREVIEW.get();
    }

    public static void setLivePreview(boolean on) {
        ReWatchConfig.DOF_PREVIEW.set(on);
        ReWatchConfig.DOF_PREVIEW.save();
    }

    /** At the end of the world pass: remembers the view for picking, then blurs. */
    public static void afterLevel(RenderLevelStageEvent event) {
        Matrix4f viewProjection = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        lastInverseViewProjection = viewProjection.invert(new Matrix4f());
        lastCameraPosition = event.getCamera().getPosition();

        ReplaySession session = ReplaySession.current();
        if (session == null || !session.isLoaded() || frameLens.sharp() || shader == null) {
            return;
        }
        boolean exporting = ExportJob.isRunning();
        if (exporting ? ExportJob.isSpherical() : !livePreview()) {
            return;
        }
        try {
            draw(event.getProjectionMatrix(), exporting ? EXPORT_SAMPLES : LIVE_SAMPLES);
        } catch (RuntimeException e) {
            if (!warned) {
                warned = true;
                ReWatch.LOGGER.warn("Depth of field could not be drawn", e);
            }
        }
    }

    private static void draw(Matrix4f projection, int samples) {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc.getMainRenderTarget();
        int w = main.width, h = main.height;
        if (scratch == null) {
            scratch = new TextureTarget(w, h, false, Minecraft.ON_OSX);
        } else if (scratch.width != w || scratch.height != h) {
            scratch.resize(w, h, Minecraft.ON_OSX);
        }
        ShaderInstance s = shader;
        // Vertical field of view from the projection (zoom, and anything else that changed it this frame).
        double fov = Math.toDegrees(2 * Math.atan(1 / projection.m11()));
        double maxBlur = Math.max(1, MAX_BLUR * h);
        s.setSampler("SceneSampler", main.getColorTextureId());
        s.setSampler("DepthSampler", main.getDepthTextureId());
        s.safeGetUniform("InvProj").set(projection.invert(new Matrix4f()));
        s.safeGetUniform("TexelSize").set(1F / w, 1F / h);
        s.safeGetUniform("FocusFixed").set((float) frameLens.fixedInverse());
        s.safeGetUniform("FocusCentre").set((float) frameLens.centreWeight());
        // The shader works in blur radii: half the blur circle's diameter.
        s.safeGetUniform("BlurScale").set((float) (frameLens.blurScale(fov, h) / 2));
        s.safeGetUniform("MaxBlur").set((float) maxBlur);
        s.safeGetUniform("RadiusStep").set((float) Math.max(0.25, maxBlur * maxBlur / (2.0 * samples)));

        scratch.bindWrite(true);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.setShader(() -> s);
        BufferBuilder quad = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        quad.addVertex(0, 0, 0);
        quad.addVertex(1, 0, 0);
        quad.addVertex(1, 1, 0);
        quad.addVertex(0, 1, 0);
        BufferUploader.drawWithShader(quad.buildOrThrow());

        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, scratch.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, main.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        main.bindWrite(true);
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
    }

    // ------------------------------------------------------------------ click to focus

    /** What a point on the screen shows: how far away it is, and the entity there if any. */
    public record Pick(double distance, @Nullable Entity entity) {
    }

    /**
     * Looks into the world through a point of the last frame.
     *
     * @param fx from the left edge, 0 to 1
     * @param fy from the top edge, 0 to 1
     */
    @Nullable
    public static Pick pick(double fx, double fy) {
        Minecraft mc = Minecraft.getInstance();
        Matrix4f inverse = lastInverseViewProjection;
        Vec3 from = lastCameraPosition;
        if (inverse == null || from == null || mc.level == null) {
            return null;
        }
        Vector4f far = inverse.transform(new Vector4f((float) (fx * 2 - 1), (float) (1 - fy * 2), 1, 1));
        Vec3 dir = new Vec3(far.x / far.w, far.y / far.w, far.z / far.w).normalize();
        Vec3 to = from.add(dir.scale(PICK_RANGE));
        BlockHitResult block = mc.level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                CollisionContext.empty()));
        double reach = block.getType() == HitResult.Type.MISS ? PICK_RANGE : block.getLocation().distanceTo(from);
        Vec3 end = from.add(dir.scale(reach));
        Entity self = mc.player;
        EntityHitResult entity = self == null ? null : ProjectileUtil.getEntityHitResult(self, from, end,
                new AABB(from, end).inflate(1), e -> e != self && !e.isSpectator() && e.isPickable(), reach * reach);
        if (entity != null) {
            return new Pick(entity.getLocation().distanceTo(from), entity.getEntity());
        }
        return block.getType() == HitResult.Type.MISS ? null : new Pick(reach, null);
    }
}
