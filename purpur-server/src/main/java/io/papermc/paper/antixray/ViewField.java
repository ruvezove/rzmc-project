package io.papermc.paper.antixray;

import java.util.Objects;

/** Conservative direction gate from a trusted server-side viewpoint. */
final class ViewField {
    private static final double MIN_COS = Math.cos(Math.toRadians(65));
    private final ContextVisibility.Point origin;
    private final double x, y, z;

    ViewField(ContextVisibility.Point origin, double x, double y, double z) {
        this.origin = Objects.requireNonNull(origin);
        double length = Math.hypot(Math.hypot(x, y), z);
        if (!Double.isFinite(length) || length == 0)
            throw new IllegalArgumentException("Invalid view direction");
        this.x = x / length;
        this.y = y / length;
        this.z = z / length;
    }

    boolean contains(double px, double py, double pz) {
        double dx = px - origin.x(), dy = py - origin.y(), dz = pz - origin.z();
        double length = Math.hypot(Math.hypot(dx, dy), dz);
        return Double.isFinite(length) && length > 0
            && (dx * x + dy * y + dz * z) >= length * MIN_COS;
    }
}
