package dev.humanoit.nativeapp.math;

/** Right-handed unit quaternion. All public helpers return finite values. */
public final class Quat {
    public final float w, x, y, z;

    public Quat() { this(1f, 0f, 0f, 0f); }
    public Quat(float w, float x, float y, float z) { this.w = w; this.x = x; this.y = y; this.z = z; }
    public static Quat identity() { return new Quat(1f, 0f, 0f, 0f); }

    public boolean finite() {
        return Float.isFinite(w) && Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z);
    }

    public float norm() { return (float) Math.sqrt(w * w + x * x + y * y + z * z); }

    public Quat normalized() {
        float n = norm();
        if (!(n > 1e-12f) || !Float.isFinite(n)) return identity();
        return new Quat(w / n, x / n, y / n, z / n);
    }

    /** Returns this quaternion with non-finite components replaced by identity. */
    public Quat sanitized() {
        if (!finite()) return identity();
        float n = norm();
        if (!(n > 1e-12f)) return identity();
        return new Quat(w / n, x / n, y / n, z / n);
    }

    public Quat negated() { return new Quat(-w, -x, -y, -z); }

    /** Canonical shortest-arc form (w >= 0). */
    public Quat canonical() { return w < 0f ? negated() : this; }

    public Quat conjugate() { return new Quat(w, -x, -y, -z); }

    public Quat multiply(Quat b) {
        float aw = w, ax = x, ay = y, az = z;
        float bw = b.w, bx = b.x, by = b.y, bz = b.z;
        return new Quat(
                aw * bw - ax * bx - ay * by - az * bz,
                aw * bx + ax * bw + ay * bz - az * by,
                aw * by - ax * bz + ay * bw + az * bx,
                aw * bz + ax * by - ay * bx + az * bw);
    }

    public static Quat fromAxisAngle(Vec3 axis, float radians) {
        if (!axis.finite() || !Float.isFinite(radians)) return identity();
        Vec3 a = axis.normalize();
        float half = radians * 0.5f;
        float s = (float) Math.sin(half);
        return new Quat((float) Math.cos(half), a.x * s, a.y * s, a.z * s).sanitized();
    }

    public Vec3 rotate(Vec3 v) {
        if (!finite() || !v.finite()) return new Vec3();
        Vec3 u = new Vec3(x, y, z);
        Vec3 t = u.cross(v).scale(2f);
        return v.add(t.scale(w)).add(u.cross(t));
    }

    public Quat slerp(Quat b, float t) {
        Quat a = sanitized();
        Quat bb = b.sanitized();
        float dot = a.w * bb.w + a.x * bb.x + a.y * bb.y + a.z * bb.z;
        if (dot < 0f) { bb = bb.negated(); dot = -dot; }
        dot = Vec3.clamp(dot, -1f, 1f);
        if (dot > 0.9995f) {
            return new Quat(
                    a.w + (bb.w - a.w) * t,
                    a.x + (bb.x - a.x) * t,
                    a.y + (bb.y - a.y) * t,
                    a.z + (bb.z - a.z) * t).sanitized();
        }
        float theta = (float) Math.acos(dot);
        float sin = (float) Math.sin(theta);
        float wa = (float) Math.sin((1f - t) * theta) / sin;
        float wb = (float) Math.sin(t * theta) / sin;
        return new Quat(
                a.w * wa + bb.w * wb,
                a.x * wa + bb.x * wb,
                a.y * wa + bb.y * wb,
                a.z * wa + bb.z * wb).sanitized();
    }

    public float angle() {
        Quat q = canonical();
        return 2f * (float) Math.acos(Vec3.clamp(q.w, -1f, 1f));
    }

    public float[] toMat4() {
        Quat q = canonical();
        float xx = q.x * q.x, yy = q.y * q.y, zz = q.z * q.z;
        float xy = q.x * q.y, xz = q.x * q.z, yz = q.y * q.z;
        float wx = q.w * q.x, wy = q.w * q.y, wz = q.w * q.z;
        return new float[] {
                1f - 2f * (yy + zz), 2f * (xy + wz), 2f * (xz - wy), 0f,
                2f * (xy - wz), 1f - 2f * (xx + zz), 2f * (yz + wx), 0f,
                2f * (xz + wy), 2f * (yz - wx), 1f - 2f * (xx + yy), 0f,
                0f, 0f, 0f, 1f
        };
    }

    @Override public String toString() { return "Quat(" + w + ", " + x + ", " + y + ", " + z + ")"; }
}
