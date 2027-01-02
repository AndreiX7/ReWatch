package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.compat.Ships;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.wendify.rewatch.replay.ReplaySession;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Keyframe;
import com.wendify.rewatch.timeline.Timeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Draws the camera path in the world: a line through every keyframe (coloured by how fast the camera moves, blue slow
 * to red fast), a small camera gizmo at each keyframe showing where it looks, the selected keyframe brighter, and
 * where the camera would be right now on the path. Hidden while the camera itself follows the path.
 */
public final class PathRenderer {
    private static double[][] cache;
    private static int cacheVersion = -1;
    private static long cacheAt;
    private static Timeline cacheTimeline;

    private PathRenderer() {
    }

    public static void render(RenderLevelStageEvent event) {
        ReplaySession session = ReplaySession.current();
        Minecraft mc = Minecraft.getInstance();
        if (session == null || !session.isLoaded() || mc.options.hideGui) {
            return;
        }
        EditorState editor = EditorState.get();
        if (editor.isPreviewing()) {
            return;
        }
        if (editor.highlight != null) {
            outline(event, mc, editor.highlight);
        }
        if (!editor.showPath) {
            return;
        }
        Timeline t = editor.timeline();
        if (t.keyframes().isEmpty()) {
            return;
        }
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());

        if (t.keyframes().size() >= 2) {
            long from = t.keyframes().get(0).timeMs;
            long to = t.keyframes().get(t.keyframes().size() - 1).timeMs;
            // Attached keyframes move with their entities: their part of the path is drawn afresh a few times a second.
            boolean attached = t.keyframes().stream().anyMatch(k -> k.attach != null);
            long nowMs = net.minecraft.Util.getMillis();
            if (cache == null || cacheVersion != t.version() || cacheTimeline != t || (attached && nowMs - cacheAt > 250)) {
                cacheAt = nowMs;
                long step = Math.max(10, (to - from) / 2000);
                cache = editor.evaluator().samplePositions(from, to, step, session.locator(1F));
                cacheVersion = t.version();
                cacheTimeline = t;
            }
            double maxSpeed = 1e-6;
            for (int i = 1; i < cache.length; i++) {
                maxSpeed = Math.max(maxSpeed, dist(cache[i - 1], cache[i]));
            }
            for (int i = 1; i < cache.length; i++) {
                double[] a = cache[i - 1], b = cache[i];
                double f = Math.min(1, dist(a, b) / maxSpeed);
                int color = speedColor(f);
                line(lines, pose, a[0], a[1], a[2], b[0], b[1], b[2], color);
            }
        }

        // Gizmos at every keyframe.
        for (Keyframe k : t.keyframes()) {
            boolean selected = k.id == editor.selectedId();
            int color = selected ? 0xFFFFFFFF : 0xFFFFC857;
            CameraPose at = editor.worldPose(k);
            gizmo(lines, pose, at, selected ? 0.45 : 0.3, color);
            if (k.lookAt != null) {
                double[] target = k.lookAt.entity() != null ? session.locate(k.lookAt.entity(), 1F) : null;
                double tx = target != null ? target[0] : k.lookAt.x();
                double ty = target != null ? target[1] : k.lookAt.y();
                double tz = target != null ? target[2] : k.lookAt.z();
                dashed(lines, pose, at.x(), at.y(), at.z(), tx, ty, tz, 0xA0C792EA);
            }
        }

        // Where the path puts the camera at the current time.
        long now = Math.round(session.timeMs());
        if (now >= t.keyframes().get(0).timeMs && now <= t.keyframes().get(t.keyframes().size() - 1).timeMs) {
            CameraPose p = editor.poseAt(now, 1F);
            if (p != null) {
                gizmo(lines, pose, p, 0.35, 0xFFFF5A5F);
            }
        }
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    /** A box around the entity hovered in the entity list. */
    private static void outline(RenderLevelStageEvent event, Minecraft mc, java.util.UUID id) {
        net.minecraft.world.entity.Entity e = mc.level == null ? null : mc.level.getEntities().get(id);
        Vec3 cam = event.getCamera().getPosition();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        if (e == null) {
            Ships.Ship ship = mc.level == null ? null : Ships.byId(mc.level, id, partial);
            if (ship != null) {
                outline(event, mc, ship, cam);
            }
            return;
        }
        Vec3 at = e.getPosition(partial).subtract(e.position());
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(at.x - cam.x, at.y - cam.y, at.z - cam.z);
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        net.minecraft.client.renderer.LevelRenderer.renderLineBox(pose, buffers.getBuffer(RenderType.lines()),
                e.getBoundingBox().inflate(0.1), 0.78F, 0.57F, 0.92F, 1F);
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    /** A box around a flying ship, turned as it is. */
    private static void outline(RenderLevelStageEvent event, Minecraft mc, Ships.Ship ship, Vec3 cam) {
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(ship.middle().x - cam.x, ship.middle().y - cam.y, ship.middle().z - cam.z);
        pose.mulPose(new org.joml.Quaternionf(ship.turn()));
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        net.minecraft.client.renderer.LevelRenderer.renderLineBox(pose, buffers.getBuffer(RenderType.lines()),
                net.minecraft.world.phys.AABB.ofSize(Vec3.ZERO, ship.size().x, ship.size().y, ship.size().z).inflate(0.1),
                0.78F, 0.57F, 0.92F, 1F);
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    private static double dist(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static int speedColor(double f) {
        // Blue (slow) → green → yellow → red (fast).
        float r, g, b;
        if (f < 0.33) {
            double u = f / 0.33;
            r = 0.3F;
            g = (float) (0.6 + 0.3 * u);
            b = (float) (1.0 - 0.6 * u);
        } else if (f < 0.66) {
            double u = (f - 0.33) / 0.33;
            r = (float) (0.3 + 0.7 * u);
            g = 0.9F;
            b = 0.4F;
        } else {
            double u = (f - 0.66) / 0.34;
            r = 1.0F;
            g = (float) (0.9 - 0.55 * u);
            b = 0.35F;
        }
        return 0xFF000000 | ((int) (r * 255) << 16) | ((int) (g * 255) << 8) | (int) (b * 255);
    }

    /** A small camera: a box at the position and a frustum pointing where the keyframe looks. */
    private static void gizmo(VertexConsumer lines, PoseStack pose, CameraPose p, double size, int color) {
        double yaw = Math.toRadians(p.yaw()), pitch = Math.toRadians(p.pitch());
        double fx = -Math.sin(yaw) * Math.cos(pitch), fy = -Math.sin(pitch), fz = Math.cos(yaw) * Math.cos(pitch);
        // Right and up vectors (roll included).
        double rx = Math.cos(yaw), ry = 0, rz = Math.sin(yaw);
        double ux = fy * rz - fz * ry, uy = fz * rx - fx * rz, uz = fx * ry - fy * rx;
        double roll = Math.toRadians(p.roll());
        double cr = Math.cos(roll), sr = Math.sin(roll);
        double rx2 = rx * cr + ux * sr, ry2 = ry * cr + uy * sr, rz2 = rz * cr + uz * sr;
        double ux2 = ux * cr - rx * sr, uy2 = uy * cr - ry * sr, uz2 = uz * cr - rz * sr;
        double len = size * 2.2;
        double half = Math.tan(Math.toRadians(p.fov() / 2)) * len;
        double halfH = half * 9 / 16;
        double cx = p.x() + fx * len, cy = p.y() + fy * len, cz = p.z() + fz * len;
        double[][] corners = new double[4][];
        int[][] signs = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        for (int i = 0; i < 4; i++) {
            corners[i] = new double[] {
                    cx + rx2 * half * signs[i][0] + ux2 * halfH * signs[i][1],
                    cy + ry2 * half * signs[i][0] + uy2 * halfH * signs[i][1],
                    cz + rz2 * half * signs[i][0] + uz2 * halfH * signs[i][1]};
        }
        for (int i = 0; i < 4; i++) {
            double[] a = corners[i], b = corners[(i + 1) % 4];
            line(lines, pose, p.x(), p.y(), p.z(), a[0], a[1], a[2], color);
            line(lines, pose, a[0], a[1], a[2], b[0], b[1], b[2], color);
        }
        // "Up" tick so roll is visible.
        double tx = cx + ux2 * halfH * 1.6, ty = cy + uy2 * halfH * 1.6, tz = cz + uz2 * halfH * 1.6;
        line(lines, pose, cx + ux2 * halfH, cy + uy2 * halfH, cz + uz2 * halfH, tx, ty, tz, color);
    }

    private static void dashed(VertexConsumer lines, PoseStack pose, double x0, double y0, double z0, double x1, double y1,
                               double z1, int color) {
        double d = Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0));
        int n = Math.max(1, (int) (d / 0.5));
        for (int i = 0; i < n; i += 2) {
            double a = i / (double) n, b = Math.min(1, (i + 1) / (double) n);
            line(lines, pose, x0 + (x1 - x0) * a, y0 + (y1 - y0) * a, z0 + (z1 - z0) * a,
                    x0 + (x1 - x0) * b, y0 + (y1 - y0) * b, z0 + (z1 - z0) * b, color);
        }
    }

    private static void line(VertexConsumer lines, PoseStack pose, double x0, double y0, double z0, double x1, double y1,
                             double z1, int color) {
        float nx = (float) (x1 - x0), ny = (float) (y1 - y0), nz = (float) (z1 - z0);
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-6) {
            return;
        }
        nx /= len;
        ny /= len;
        nz /= len;
        PoseStack.Pose last = pose.last();
        lines.addVertex(last, (float) x0, (float) y0, (float) z0).setColor(color).setNormal(last, nx, ny, nz);
        lines.addVertex(last, (float) x1, (float) y1, (float) z1).setColor(color).setNormal(last, nx, ny, nz);
    }
}
