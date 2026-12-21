package com.wendify.rewatch.timeline;

/** A Move key's value: where a puppet stands (feet, world blocks), the way its body faces and its head turn. */
public record Xform(double x, double y, double z, float yaw, float headYaw, float pitch) {
    public Xform withPlace(double nx, double ny, double nz) {
        return new Xform(nx, ny, nz, yaw, headYaw, pitch);
    }

    public Xform withYaw(float y) {
        return new Xform(x, this.y, z, y, headYaw, pitch);
    }
}
