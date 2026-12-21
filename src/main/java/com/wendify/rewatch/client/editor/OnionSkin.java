package com.wendify.rewatch.client.editor;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.wendify.rewatch.ReWatch;
import com.wendify.rewatch.actor.ActorDirector;
import com.wendify.rewatch.mixin.CompositeRenderTypeAccessor;
import com.wendify.rewatch.mixin.CompositeStateAccessor;
import com.wendify.rewatch.mixin.TextureStateShardInvoker;
import com.wendify.rewatch.render.ExportJob;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.OnionKeys;
import com.wendify.rewatch.timeline.Pose;
import com.wendify.rewatch.timeline.PoseBlend;
import com.wendify.rewatch.timeline.TrackKey;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Onion skin for posing: two faint ghosts of the posed actor, a blue one in the pose of the previous pose key and an
 * orange one in the pose of the next, drawn where the entity is now (each key's own root offset and pin still apply,
 * as they do for the pose itself).
 *
 * <p>Each ghost is the entity's own renderer run once more with {@link ActorDirector} answering the ghost pose, into a
 * buffer wrapper that swaps every textured entity render type for a translucent, tinted one that tests depth but never
 * writes it (so the real entity, drawn already, is never hidden, and the depth of field does not see the ghosts).
 * Shadows, fire and hitboxes are not drawn (the dispatcher is bypassed); name tags, glints, leads and other
 * non-entity-format geometry are dropped.
 *
 * <p>Drawn at AFTER_ENTITIES, after {@link PartCapture} has stopped listening, so the gizmo's parts stay those of the
 * real entity. Never drawn while exporting, while the camera preview plays, or with the GUI hidden (F1).
 * Render thread only.
 */
public final class OnionSkin {
    /** The editor must call {@link #update} every frame; after this long without a call the ghosts go away. */
    private static final long STALE_NS = 500_000_000L;
    /** Tints, multiplied into the model's own colours (RGB). */
    public static final int BEFORE_TINT = 0x6EA8FF;
    public static final int AFTER_TINT = 0xFFA850;
    /** How opaque a ghost is. */
    private static final float ALPHA = 0.45F;

    @Nullable private static Entity entity;
    @Nullable private static Pose before, after;
    private static long updatedAt;
    private static boolean warned;

    private static final Map<RenderType, RenderType> GHOST_OF = new IdentityHashMap<>();
    private static final Map<ResourceLocation, RenderType> BY_TEXTURE = new HashMap<>();
    /** Stands in GHOST_OF for render types the ghost does not draw. */
    private static final RenderType SKIP = RenderType.lines();

    private OnionSkin() {
    }

    // ------------------------------------------------------------------ API

    /**
     * Called by the editor every frame while the onion skin is on: the entity being posed and the poses to ghost
     * (either may be null for no ghost on that side). Null entity = draw nothing.
     */
    public static void update(@Nullable Entity e, @Nullable Pose previous, @Nullable Pose next) {
        entity = e;
        before = e == null ? null : previous;
        after = e == null ? null : next;
        updatedAt = System.nanoTime();
    }

    /**
     * The same from the actor's pose keys and the playhead: ghosts the nearest key strictly before and strictly
     * after it, none for a side whose nearest key is "no pose" (see {@link OnionKeys}).
     */
    public static void update(@Nullable Entity e, @Nullable List<TrackKey<Pose>> poseKeys, double timeMs) {
        if (e == null || poseKeys == null) {
            update(null, null, null);
            return;
        }
        OnionKeys.Around<Pose> a = OnionKeys.around(poseKeys, timeMs);
        update(e, a.before() == null ? null : a.before().value, a.after() == null ? null : a.after().value);
    }

    /** Turns the ghosts off now (they also go away on their own once the editor stops calling update). */
    public static void clear() {
        update(null, null, null);
    }

    // ------------------------------------------------------------------ drawing

    /** At AFTER_ENTITIES (after PartCapture's window has closed). */
    public static void afterEntities(RenderLevelStageEvent event) {
        Entity e = entity;
        if (e == null) {
            return;
        }
        if (System.nanoTime() - updatedAt > STALE_NS) {
            clear();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || ExportJob.isRunning() || !ReplaySession.isActive() || !ActorDirector.showEdits
                || EditorState.get().isPreviewing()) {
            return;
        }
        if (e.isRemoved() || e.level() != mc.level || (before == null && after == null)) {
            return;
        }
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 cam = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        buffers.endLastBatch();
        if (before != null) {
            draw(mc, e, before, BEFORE_TINT, partialTick, cam, buffers);
        }
        if (after != null) {
            draw(mc, e, after, AFTER_TINT, partialTick, cam, buffers);
        }
        buffers.endLastBatch();
    }

    private static void draw(Minecraft mc, Entity e, Pose pose, int tint, float partialTick, Vec3 cam,
                             MultiBufferSource.BufferSource buffers) {
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        EntityRenderer<? super Entity> renderer = dispatcher.getRenderer(e);
        if (renderer == null) {
            return;
        }
        double x = Mth.lerp(partialTick, e.xOld, e.getX()) - cam.x;
        double y = Mth.lerp(partialTick, e.yOld, e.getY()) - cam.y;
        double z = Mth.lerp(partialTick, e.zOld, e.getZ()) - cam.z;
        float yaw = Mth.lerp(partialTick, e.yRotO, e.getYRot());
        int light = dispatcher.getPackedLightCoords(e, partialTick);
        boolean living = renderer instanceof LivingEntityRenderer<?, ?>;

        ActorDirector.beginGhost(e, PoseBlend.whole(pose));
        try {
            PoseStack poseStack = new PoseStack();
            Vec3 offset = renderer.getRenderOffset(e, partialTick);
            poseStack.translate(x + offset.x, y + offset.y, z + offset.z);
            // What the dispatcher hook does for the real draw: the pin, and the root pose of non-living renderers.
            ActorDirector.beforeRenderer(e, partialTick, poseStack, living);
            // Fully lit, so the tint reads even at night.
            renderer.render(e, yaw, partialTick, poseStack, new Ghost(buffers, tint), net.minecraft.client.renderer.LightTexture.FULL_BRIGHT);
        } catch (Throwable t) {
            // A renderer that throws mid-draw leaves borrowed state behind: put it back, and stop trying.
            com.wendify.rewatch.actor.Rigs.restore();
            if (e instanceof net.minecraft.world.entity.LivingEntity l) {
                ActorDirector.endLiving(l);
            }
            if (!warned) {
                warned = true;
                ReWatch.LOGGER.warn("Onion skin could not draw {}", e, t);
            }
            clear();
        } finally {
            ActorDirector.endGhost();
            if (PartCapture.active) {
                PartCapture.end();
            }
        }
    }

    // ------------------------------------------------------------------ render types

    /** The ghost type for a render type, or null when the ghost leaves that geometry out. */
    @Nullable
    private static RenderType ghostType(RenderType rt) {
        RenderType g = GHOST_OF.get(rt);
        if (g == null) {
            g = makeGhostType(rt);
            GHOST_OF.put(rt, g == null ? SKIP : g);
        }
        return g == SKIP ? null : g;
    }

    @Nullable
    private static RenderType makeGhostType(RenderType rt) {
        if (rt.format() != DefaultVertexFormat.NEW_ENTITY || rt.mode() != VertexFormat.Mode.QUADS
                || !((Object) rt instanceof CompositeRenderTypeAccessor composite)) {
            return null;
        }
        RenderStateShard.EmptyTextureStateShard tex =
                ((CompositeStateAccessor) (Object) composite.rewatch$state()).rewatch$textureState();
        Optional<ResourceLocation> loc = tex == null ? Optional.empty()
                : ((TextureStateShardInvoker) tex).rewatch$cutoutTexture();
        if (loc.isEmpty() || loc.get().getPath().endsWith("shadow.png")) {
            return null;
        }
        return BY_TEXTURE.computeIfAbsent(loc.get(), OnionSkin::translucent);
    }

    /** Entity-translucent, but depth tested without writing depth. */
    private static RenderType translucent(ResourceLocation texture) {
        return RenderType.create("rewatch_onion_skin", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1536,
                true, true,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setCullState(RenderStateShard.CULL)
                        .setLightmapState(RenderStateShard.LIGHTMAP)
                        .setOverlayState(RenderStateShard.OVERLAY)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .createCompositeState(false));
    }

    /** Hands out tinted ghost buffers in place of the renderer's own. */
    private record Ghost(MultiBufferSource to, int tint) implements MultiBufferSource {
        @Override
        public VertexConsumer getBuffer(RenderType rt) {
            RenderType g = ghostType(rt);
            return g == null ? Dropped.INSTANCE : new Tinted(to.getBuffer(g), tint >> 16 & 0xFF, tint >> 8 & 0xFF,
                    tint & 0xFF);
        }
    }

    /** Multiplies the tint into each vertex colour and fades it. */
    private record Tinted(VertexConsumer to, int r, int g, int b) implements VertexConsumer {
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            to.addVertex(x, y, z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            to.setColor(red * r / 255, green * g / 255, blue * b / 255, Math.round(alpha * ALPHA));
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            to.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            to.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            to.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            to.setNormal(x, y, z);
            return this;
        }
    }

    /** Swallows geometry the ghost leaves out. */
    private static final class Dropped implements VertexConsumer {
        static final Dropped INSTANCE = new Dropped();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }
    }
}
