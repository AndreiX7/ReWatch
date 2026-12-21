package com.wendify.rewatch.client.editor;

/**
 * The posing gizmo's maths, free of game state: ray against box, point against segment, and how far a mouse move
 * turns a ring as seen on screen.
 */
public final class GizmoMath {
    /** Returned by {@link #rayBox} when the ray misses. */
    public static final double MISS = -1;

    private GizmoMath() {
    }

    /**
     * Slab test of a ray against an axis-aligned box.
     *
     * @return the ray parameter where it enters the box (0 when the origin is inside), or {@link #MISS}
     */
    public static double rayBox(double ox, double oy, double oz, double dx, double dy, double dz,
                                double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double near = Double.NEGATIVE_INFINITY, far = Double.POSITIVE_INFINITY;
        double[] o = {ox, oy, oz};
        double[] d = {dx, dy, dz};
        double[] lo = {minX, minY, minZ};
        double[] hi = {maxX, maxY, maxZ};
        for (int i = 0; i < 3; i++) {
            if (Math.abs(d[i]) < 1e-12) {
                if (o[i] < lo[i] || o[i] > hi[i]) {
                    return MISS;
                }
                continue;
            }
            double t0 = (lo[i] - o[i]) / d[i], t1 = (hi[i] - o[i]) / d[i];
            if (t0 > t1) {
                double s = t0;
                t0 = t1;
                t1 = s;
            }
            near = Math.max(near, t0);
            far = Math.min(far, t1);
            if (near > far) {
                return MISS;
            }
        }
        if (far < 0) {
            return MISS;
        }
        return Math.max(0, near);
    }

    /** Distance from point p to the segment a-b. */
    public static double segmentDistance(double px, double py, double ax, double ay, double bx, double by) {
        double vx = bx - ax, vy = by - ay;
        double len2 = vx * vx + vy * vy;
        double t = len2 < 1e-12 ? 0 : ((px - ax) * vx + (py - ay) * vy) / len2;
        t = Math.max(0, Math.min(1, t));
        double cx = ax + vx * t - px, cy = ay + vy * t - py;
        return Math.sqrt(cx * cx + cy * cy);
    }

    /**
     * The angle swept around (cx, cy) going from point 0 to point 1, in degrees, in the screen's own angle sense
     * (atan2 of its coordinates), wrapped to -180..180. Zero when either point sits on the centre.
     */
    public static double sweepDegrees(double cx, double cy, double x0, double y0, double x1, double y1) {
        double ax = x0 - cx, ay = y0 - cy, bx = x1 - cx, by = y1 - cy;
        if (ax * ax + ay * ay < 1e-12 || bx * bx + by * by < 1e-12) {
            return 0;
        }
        double d = Math.toDegrees(Math.atan2(by, bx) - Math.atan2(ay, ax));
        while (d > 180) {
            d -= 360;
        }
        while (d <= -180) {
            d += 360;
        }
        return d;
    }

    /**
     * Degrees a ring turns for a mouse move from point 0 to point 1. A positive turn about the ring's axis carries the
     * ring's point q towards its point t (q, t and the axis a right-handed set); on screen the ring's centre is c and
     * those two points land at (qx, qy) and (tx, ty). So the swept angle counts positive when it goes the way q goes
     * to t on screen, whichever way the axis faces the camera and whatever mirroring the model has.
     */
    public static double ringDragDegrees(double cx, double cy, double qx, double qy, double tx, double ty,
                                         double x0, double y0, double x1, double y1) {
        double cross = (qx - cx) * (ty - cy) - (qy - cy) * (tx - cx);
        double sweep = sweepDegrees(cx, cy, x0, y0, x1, y1);
        return cross >= 0 ? sweep : -sweep;
    }

    /** A ring's radius for a part whose biggest box side is {@code size}: 1.8 times that across (reaching past the part), never tiny. */
    public static double ringRadius(double size, double min) {
        return Math.max(min, size * 0.9);
    }
}
