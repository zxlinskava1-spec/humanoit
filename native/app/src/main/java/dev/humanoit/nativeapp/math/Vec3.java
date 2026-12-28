package dev.humanoit.nativeapp.math;

public final class Vec3 {
    public float x, y, z;

    public Vec3() { this(0f, 0f, 0f); }
    public Vec3(float x, float y, float z) { this.x = x; this.y = y; this.z = z; }
    public Vec3(Vec3 o) { this(o.x, o.y, o.z); }

    public Vec3 set(float x, float y, float z) { this.x = x; this.y = y; this.z = z; return this; }
    public Vec3 set(Vec3 o) { return set(o.x, o.y, o.z); }
    public Vec3 add(Vec3 o) { return new Vec3(x + o.x, y + o.y, z + o.z); }
    public Vec3 addScaled(Vec3 o, float s) { return new Vec3(x + o.x * s, y + o.y * s, z + o.z * s); }
    public Vec3 sub(Vec3 o) { return new Vec3(x - o.x, y - o.y, z - o.z); }
    public Vec3 scale(float s) { return new Vec3(x * s, y * s, z * s); }
    public float dot(Vec3 o) { return x * o.x + y * o.y + z * o.z; }
    public Vec3 cross(Vec3 o) {
        return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
    }
    public float lengthSq() { return x * x + y * y + z * z; }
    public float length() { return (float) Math.sqrt(Math.max(0f, lengthSq())); }
    public Vec3 normalize() {
        float len = length();
        if (!(len > 1e-12f) || !Float.isFinite(len)) return new Vec3(0f, 1f, 0f);
        return scale(1f / len);
    }
    public Vec3 lerp(Vec3 o, float t) {
        return new Vec3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t);
    }
    public boolean finite() { return Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z); }
    public boolean nearZero() { return lengthSq() < 1e-20f; }
    public static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    public Vec3 clampedLength(float maxLen) {
        float len = length();
        if (len > maxLen && len > 1e-12f) return scale(maxLen / len);
        return new Vec3(this);
    }
    public static Vec3 lerp(Vec3 a, Vec3 b, float t) { return a.lerp(b, t); }
    @Override public String toString() { return "(" + x + ", " + y + ", " + z + ")"; }
}
