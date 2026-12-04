package com.benchwarmer.sim;

/** A point or direction in 3D, in metres. Immutable (its fields never change after creation). */
final class V3 {
    final double x, y, z;

    V3(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    V3 add(V3 o) {
        return new V3(x + o.x, y + o.y, z + o.z);
    }

    V3 sub(V3 o) {
        return new V3(x - o.x, y - o.y, z - o.z);
    }

    V3 mul(double k) {
        return new V3(x * k, y * k, z * k);
    }

    double dot(V3 o) {
        return x * o.x + y * o.y + z * o.z;
    }

    V3 cross(V3 o) {
        return new V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
    }

    double norm() {
        return Math.sqrt(dot(this));
    }

    V3 unit() {
        double n = norm();
        return new V3(x / n, y / n, z / n);
    }

    /** Length of the part on the floor plane (ignores height). */
    double horizontal() {
        return Math.hypot(x, y);
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "(%.2f, %.2f, %.2f)", x, y, z);
    }
}
