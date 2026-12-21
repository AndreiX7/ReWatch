package com.wendify.rewatch.client.editor;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * The posing gizmo: pick an actor's body part by pointing at it, and bend it by dragging one of three rotation rings
 * around its pivot (X red, Y green, Z blue), each ring turning the bone about the axis the game applies that angle
 * about: X about the part's own X after its Z and Y turns, Y about its Y after the Z turn, Z about its parent's Z.
 *
 * <p>Part geometry comes from {@link PartCapture}: where every posable part of the entity given to {@link #update}
 * was drawn in the latest world frame. Everything here works in that frame's camera-relative space (the camera at the
 * origin, world axes), the same space the entity was drawn in. Render thread only.
 */
public final class PartGizmo {
    /** How close (GUI pixels) the mouse must be to a ring to grab it. */
    private static final double RING_GRAB = 5;
    private static final int RING_SEGMENTS = 48;
    /** Smallest ring radius, in the part's own units (blocks before the entity's scale). */
    private static final double RING_MIN = 2 / 16.0;
    /** Ring radius for a part with no boxes of its own (a grouping bone). */
    private static final double RING_EMPTY = 4 / 16.0;
    /** The editor calls {@link #update} every frame; past this without a call, the gizmo hides. */
    private static final long STALE_NS = 500_000_000L;

    private static final int HOVER = 0x99E8ECF4;
    private static final int SELECTED = 0xFFFFFFFF;
    private static final int[] RING = {0xD0E5484D, 0xD04CC765, 0xD04C8DF0};
    private static final int[] RING_ACTIVE = {0xFFFF7A7E, 0xFF7DF096, 0xFF85B4FF};

    @Nullable private static Entity entity;
    @Nullable private static String hovered, selected;
    private static int activeRing = -1;
    private static long updatedAt;

    /** The latest world frame's view-projection (camera-relative world to clip), and its inverse. */
    private static final Matrix4f viewProj = new Matrix4f();
    private static final Matrix4f invViewProj = new Matrix4f();
    private static boolean haveView;

    // Scratch, reused (render thread only).
    private static final Matrix4f M = new Matrix4f();
    private static final Matrix4f INV = new Matrix4f();
    private static final Vector3f V = new Vector3f();
    private static final Vector3f W = new Vector3f();
    private static final Vector4f P = new Vector4f();
    private static final float[] CORNERS = new float[24];
    private static final double[] SX = new double[RING_SEGMENTS + 1];
    private static final double[] SY = new double[RING_SEGMENTS + 1];
    private static final boolean[] SOK = new boolean[RING_SEGMENTS + 1];

    private PartGizmo() {
    }

    // ------------------------------------------------------------------ API

    /**
     * Called by the editor every frame: which actor entity is being posed, the part under the mouse, the chosen part,
     * and the ring being dragged (-1 none, 0 X, 1 Y, 2 Z). Null entity = draw nothing.
     */
    public static void update(@Nullable Entity e, @Nullable String hoveredPart, @Nullable String selectedPart,
                              int ring) {
        entity = e;
        hovered = hoveredPart;
        selected = selectedPart;
        activeRing = ring;
        updatedAt = System.nanoTime();
        PartCapture.setTarget(e);
    }

    /** The posable part of e under the screen point (fractions 0..1 of the window), nearest to the camera; null if none. */
    @Nullable
    private static final float PAD = 0.5F;

    public static String partAt(Entity e, double fx, double fy) {
        if (e == null || !haveView || !ray(fx, fy, W)) {
            return null;
        }
        String best = null;
        double bestT = Double.POSITIVE_INFINITY;
        for (Map.Entry<String, PartCapture.Shot> entry : PartCapture.shots(e)) {
            PartCapture.Shot s = entry.getValue();
            if (!PartCapture.current(s) || s.cubes == null || s.cubes.isEmpty()) {
                continue;
            }
            boxMatrix(s, M);
            M.invert(INV);
            // The camera sits at the origin of this space.
            INV.transformPosition(V.set(0, 0, 0));
            float ox = V.x, oy = V.y, oz = V.z;
            INV.transformDirection(V.set(W));
            for (ModelPart.Cube c : s.cubes) {
                // Padded half a model pixel, so flat boxes (the dragon's wing membranes) can be hit too.
                double t = GizmoMath.rayBox(ox, oy, oz, V.x, V.y, V.z, c.minX - PAD, c.minY - PAD, c.minZ - PAD,
                        c.maxX + PAD, c.maxY + PAD, c.maxZ + PAD);
                if (t != GizmoMath.MISS && t < bestT) {
                    bestT = t;
                    best = entry.getKey();
                }
            }
        }
        return best;
    }

    /** Which of the selected part's three rings is under the screen point (within about 5 GUI pixels): -1 none, 0 X, 1 Y, 2 Z. */
    public static int ringAt(Entity e, String bone, double fx, double fy) {
        PartCapture.Shot s = PartCapture.shot(e, bone);
        if (s == null || !haveView) {
            return -1;
        }
        Minecraft mc = Minecraft.getInstance();
        double gw = mc.getWindow().getGuiScaledWidth(), gh = mc.getWindow().getGuiScaledHeight();
        double px = fx * gw, py = fy * gh;
        double radius = ringRadius(s);
        int best = -1;
        double bestD = RING_GRAB;
        for (int axis = 0; axis < 3; axis++) {
            ringFrame(s, axis, M);
            projectRing(M, axis, radius, gw, gh);
            if (edgeOn()) {
                // Seen edge-on a ring is a line across the part: it would steal clicks, and turning it jumps.
                continue;
            }
            for (int i = 0; i < RING_SEGMENTS; i++) {
                if (!SOK[i] || !SOK[i + 1]) {
                    continue;
                }
                double d = GizmoMath.segmentDistance(px, py, SX[i], SY[i], SX[i + 1], SY[i + 1]);
                if (d <= bestD) {
                    bestD = d;
                    best = axis;
                }
            }
        }
        return best;
    }

    /**
     * Degrees to add to that bone's axis for a mouse move along the ring from (fx0,fy0) to (fx1,fy1): the angle swept
     * around the ring's centre as seen on screen, with its sign matching the rotation direction about that axis.
     */
    public static double ringDrag(Entity e, String bone, int axis, double fx0, double fy0, double fx1, double fy1) {
        PartCapture.Shot s = PartCapture.shot(e, bone);
        if (s == null || !haveView || axis < 0 || axis > 2) {
            return 0;
        }
        Minecraft mc = Minecraft.getInstance();
        double gw = mc.getWindow().getGuiScaledWidth(), gh = mc.getWindow().getGuiScaledHeight();
        double radius = ringRadius(s);
        ringFrame(s, axis, M);
        double[] c = new double[2], q = new double[2], t = new double[2];
        if (!project(M, 0, 0, 0, gw, gh, c)) {
            return 0;
        }
        float[] qv = ringQ(axis), tv = ringT(axis);
        boolean okQ = project(M, (float) (qv[0] * radius), (float) (qv[1] * radius), (float) (qv[2] * radius), gw,
                gh, q);
        boolean okT = project(M, (float) (tv[0] * radius), (float) (tv[1] * radius), (float) (tv[2] * radius), gw,
                gh, t);
        if (!okQ || !okT) {
            return 0;
        }
        return GizmoMath.ringDragDegrees(c[0], c[1], q[0], q[1], t[0], t[1], fx0 * gw, fy0 * gh, fx1 * gw,
                fy1 * gh);
    }

    // ------------------------------------------------------------------ drawing

    /**
     * At the end of the world pass (after the depth of field and the grade, so the gizmo stays sharp): remembers the
     * view for picking, then draws the outlines and rings when {@code draw}.
     */
    public static void afterLevel(RenderLevelStageEvent event, boolean draw) {
        viewProj.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        viewProj.invert(invViewProj);
        haveView = true;

        Entity e = entity;
        if (e == null) {
            return;
        }
        if (System.nanoTime() - updatedAt > STALE_NS) {
            // The editor stopped asking: let go of the entity.
            entity = null;
            PartCapture.setTarget(null);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!draw || mc.options.hideGui || (hovered == null && selected == null)) {
            return;
        }

        Matrix4f oldProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting oldSorting = RenderSystem.getVertexSorting();
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.set(event.getModelViewMatrix());
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f(event.getProjectionMatrix()), VertexSorting.DISTANCE_TO_ORIGIN);
        try {
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            PartCapture.Shot hov = hovered != null && !hovered.equals(selected) ? PartCapture.shot(e, hovered) : null;
            if (hov != null) {
                VertexConsumer lines = buffers.getBuffer(Types.THIN);
                outline(lines, hov, HOVER);
                buffers.endBatch(Types.THIN);
            }
            PartCapture.Shot sel = selected != null ? PartCapture.shot(e, selected) : null;
            if (sel != null) {
                VertexConsumer lines = buffers.getBuffer(Types.NORMAL);
                outline(lines, sel, SELECTED);
                double radius = ringRadius(sel);
                for (int axis = 0; axis < 3; axis++) {
                    if (axis != activeRing) {
                        ring(lines, sel, axis, radius, RING[axis]);
                    }
                }
                buffers.endBatch(Types.NORMAL);
                if (activeRing >= 0 && activeRing <= 2) {
                    lines = buffers.getBuffer(Types.THICK);
                    ring(lines, sel, activeRing, radius, RING_ACTIVE[activeRing]);
                    buffers.endBatch(Types.THICK);
                }
            }
        } finally {
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(oldProjection, oldSorting);
        }
    }

    /** The twelve edges of each of the part's boxes. */
    private static void outline(VertexConsumer lines, PartCapture.Shot s, int color) {
        List<ModelPart.Cube> cubes = s.cubes;
        if (cubes == null || cubes.isEmpty()) {
            return;
        }
        boxMatrix(s, M);
        for (ModelPart.Cube c : cubes) {
            for (int i = 0; i < 8; i++) {
                M.transformPosition(V.set((i & 1) == 0 ? c.minX : c.maxX, (i & 2) == 0 ? c.minY : c.maxY,
                        (i & 4) == 0 ? c.minZ : c.maxZ));
                CORNERS[i * 3] = V.x;
                CORNERS[i * 3 + 1] = V.y;
                CORNERS[i * 3 + 2] = V.z;
            }
            for (int i = 0; i < 8; i++) {
                for (int bit = 1; bit <= 4; bit <<= 1) {
                    if ((i & bit) == 0) {
                        int j = i | bit;
                        line(lines, CORNERS[i * 3], CORNERS[i * 3 + 1], CORNERS[i * 3 + 2], CORNERS[j * 3],
                                CORNERS[j * 3 + 1], CORNERS[j * 3 + 2], color);
                    }
                }
            }
        }
    }

    private static void ring(VertexConsumer lines, PartCapture.Shot s, int axis, double radius, int color) {
        ringFrame(s, axis, M);
        float[] q = ringQ(axis), t = ringT(axis);
        float px = 0, py = 0, pz = 0;
        for (int i = 0; i <= RING_SEGMENTS; i++) {
            double a = i * (Math.PI * 2 / RING_SEGMENTS);
            float cs = (float) (Math.cos(a) * radius), sn = (float) (Math.sin(a) * radius);
            M.transformPosition(V.set(q[0] * cs + t[0] * sn, q[1] * cs + t[1] * sn, q[2] * cs + t[2] * sn));
            if (i > 0) {
                line(lines, px, py, pz, V.x, V.y, V.z, color);
            }
            px = V.x;
            py = V.y;
            pz = V.z;
        }
    }

    private static void line(VertexConsumer lines, float x0, float y0, float z0, float x1, float y1, float z1,
                             int color) {
        float nx = x1 - x0, ny = y1 - y0, nz = z1 - z0;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-6F) {
            return;
        }
        nx /= len;
        ny /= len;
        nz /= len;
        lines.addVertex(x0, y0, z0).setColor(color).setNormal(nx, ny, nz);
        lines.addVertex(x1, y1, z1).setColor(color).setNormal(nx, ny, nz);
    }

    // ------------------------------------------------------------------ geometry

    /** The part's box space: its parent's frame, then its pivot, turn and scale, in pixels (cube coordinates). */
    private static Matrix4f boxMatrix(PartCapture.Shot s, Matrix4f out) {
        out.set(s.parent).translate(s.x / 16F, s.y / 16F, s.z / 16F);
        if (s.xRot != 0 || s.yRot != 0 || s.zRot != 0) {
            out.rotateZYX(s.zRot, s.yRot, s.xRot);
        }
        if (s.xScale != 1 || s.yScale != 1 || s.zScale != 1) {
            out.scale(s.xScale, s.yScale, s.zScale);
        }
        return out.scale(1 / 16F);
    }

    /**
     * The frame a bone's axis turns in, centred on its pivot: Z in the parent's frame, Y after the part's Z turn, X
     * after its Z and Y turns (the game applies Z, then Y, then X). The dragon's body turns the whole dragon about the
     * middle of its body, so its rings sit there.
     */
    private static Matrix4f ringFrame(PartCapture.Shot s, int axis, Matrix4f out) {
        if (s.dragonBody) {
            return out.set(s.parent).translate(0, 1.0F, 0.5F);
        }
        out.set(s.parent).translate(s.x / 16F, s.y / 16F, s.z / 16F);
        if (axis <= 1) {
            out.rotateZ(s.zRot);
        }
        if (axis == 0) {
            out.rotateY(s.yRot);
        }
        return out;
    }

    /** Ring point at angle 0, and at a quarter turn the positive way about the axis (q, t, axis right-handed). */
    private static float[] ringQ(int axis) {
        return axis == 0 ? Q_X : axis == 1 ? Q_Y : Q_Z;
    }

    private static float[] ringT(int axis) {
        return axis == 0 ? T_X : axis == 1 ? T_Y : T_Z;
    }

    private static final float[] Q_X = {0, 1, 0}, T_X = {0, 0, 1};
    private static final float[] Q_Y = {0, 0, 1}, T_Y = {1, 0, 0};
    private static final float[] Q_Z = {1, 0, 0}, T_Z = {0, 1, 0};

    /** About 1.8 times the part's biggest box side across, in the ring frame's units. */
    private static double ringRadius(PartCapture.Shot s) {
        List<ModelPart.Cube> cubes = s.cubes;
        if (cubes == null || cubes.isEmpty()) {
            return RING_EMPTY;
        }
        double size = 0;
        for (ModelPart.Cube c : cubes) {
            size = Math.max(size, Math.abs(c.maxX - c.minX) * Math.abs(s.xScale));
            size = Math.max(size, Math.abs(c.maxY - c.minY) * Math.abs(s.yScale));
            size = Math.max(size, Math.abs(c.maxZ - c.minZ) * Math.abs(s.zScale));
        }
        return GizmoMath.ringRadius(size / 16, RING_MIN);
    }

    /** Whether the ring just projected looks like a thin line (its area under a quarter of a circle as wide). */
    private static boolean edgeOn() {
        double cx = 0, cy = 0;
        int n = 0;
        for (int i = 0; i < RING_SEGMENTS; i++) {
            if (!SOK[i]) {
                return false;
            }
            cx += SX[i];
            cy += SY[i];
            n++;
        }
        cx /= n;
        cy /= n;
        double area = 0, r2 = 0;
        for (int i = 0; i < RING_SEGMENTS; i++) {
            area += SX[i] * SY[i + 1] - SX[i + 1] * SY[i];
            r2 = Math.max(r2, (SX[i] - cx) * (SX[i] - cx) + (SY[i] - cy) * (SY[i] - cy));
        }
        return r2 > 0 && Math.abs(area) / 2 < 0.25 * Math.PI * r2;
    }

    /** The ring's points on screen, in GUI pixels, into SX/SY (SOK false where a point is behind the camera). */
    private static void projectRing(Matrix4f frame, int axis, double radius, double gw, double gh) {
        float[] q = ringQ(axis), t = ringT(axis);
        double[] out = new double[2];
        for (int i = 0; i <= RING_SEGMENTS; i++) {
            double a = i * (Math.PI * 2 / RING_SEGMENTS);
            float cs = (float) (Math.cos(a) * radius), sn = (float) (Math.sin(a) * radius);
            SOK[i] = project(frame, q[0] * cs + t[0] * sn, q[1] * cs + t[1] * sn, q[2] * cs + t[2] * sn, gw, gh, out);
            SX[i] = out[0];
            SY[i] = out[1];
        }
    }

    /** A point of the frame on screen, in GUI pixels; false when it is behind the camera. */
    private static boolean project(Matrix4f frame, float x, float y, float z, double gw, double gh, double[] out) {
        frame.transformPosition(V.set(x, y, z));
        viewProj.transform(P.set(V.x, V.y, V.z, 1));
        if (P.w <= 1e-5F) {
            return false;
        }
        out[0] = (P.x / P.w + 1) / 2 * gw;
        out[1] = (1 - P.y / P.w) / 2 * gh;
        return true;
    }

    /** The view ray through a screen point, camera-relative (built as {@code DepthOfField.pick} builds its ray). */
    private static boolean ray(double fx, double fy, Vector3f dir) {
        invViewProj.transform(P.set((float) (fx * 2 - 1), (float) (1 - fy * 2), 1, 1));
        if (Math.abs(P.w) < 1e-12F) {
            return false;
        }
        dir.set(P.x / P.w, P.y / P.w, P.z / P.w);
        if (dir.lengthSquared() < 1e-12F) {
            return false;
        }
        dir.normalize();
        return true;
    }

    /** Line render types drawn over everything (no depth test, no depth write). */
    private static final class Types {
        static final RenderType THIN = lines("thin", 1.5);
        static final RenderType NORMAL = lines("normal", 2.5);
        static final RenderType THICK = lines("thick", 4.5);

        private static RenderType lines(String name, double width) {
            return RenderType.create("rewatch_part_gizmo_" + name, DefaultVertexFormat.POSITION_COLOR_NORMAL,
                    VertexFormat.Mode.LINES, 1536, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                            .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.of(width)))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setDepthTestState(RenderStateShard.NO_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                            .setCullState(RenderStateShard.NO_CULL)
                            .createCompositeState(false));
        }
    }
}
