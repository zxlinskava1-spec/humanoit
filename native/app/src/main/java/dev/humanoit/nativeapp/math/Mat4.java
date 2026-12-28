package dev.humanoit.nativeapp.math;

/** Small column-major 4x4 helper. Used for inverse bind matrices and camera matrices. */
public final class Mat4 {
    public final float[] m;

    public Mat4() { m = new float[16]; m[0] = m[5] = m[10] = m[15] = 1f; }
    public Mat4(float[] values) { m = values.clone(); }

    public static Mat4 identity() { return new Mat4(); }

    public static Mat4 translation(float x, float y, float z) {
        Mat4 r = new Mat4();
        r.m[12] = x; r.m[13] = y; r.m[14] = z;
        return r;
    }

    public static Mat4 fromQuatTranslation(Quat q, Vec3 t) {
        Mat4 r = new Mat4(q.toMat4());
        r.m[12] = t.x; r.m[13] = t.y; r.m[14] = t.z;
        return r;
    }

    public Mat4 multiply(Mat4 b) {
        float[] out = new float[16];
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0f;
                for (int k = 0; k < 4; k++) sum += m[k * 4 + row] * b.m[col * 4 + k];
                out[col * 4 + row] = sum;
            }
        }
        return new Mat4(out);
    }

    public Vec3 transformPoint(Vec3 p) {
        return new Vec3(
                m[0] * p.x + m[4] * p.y + m[8] * p.z + m[12],
                m[1] * p.x + m[5] * p.y + m[9] * p.z + m[13],
                m[2] * p.x + m[6] * p.y + m[10] * p.z + m[14]);
    }

    public boolean finite() {
        for (float v : m) if (!Float.isFinite(v)) return false;
        return true;
    }

    public static Mat4 perspective(float fovYRad, float aspect, float near, float far) {
        float f = 1f / (float) Math.tan(fovYRad * 0.5f);
        Mat4 r = new Mat4(new float[16]);
        r.m[0] = f / aspect;
        r.m[5] = f;
        r.m[10] = (far + near) / (near - far);
        r.m[11] = -1f;
        r.m[14] = (2f * far * near) / (near - far);
        return r;
    }

    public static Mat4 lookAt(Vec3 eye, Vec3 target, Vec3 up) {
        Vec3 f = target.sub(eye).normalize();
        Vec3 s = f.cross(up).normalize();
        Vec3 u = s.cross(f);
        Mat4 r = new Mat4();
        r.m[0] = s.x; r.m[4] = s.y; r.m[8] = s.z; r.m[12] = -s.dot(eye);
        r.m[1] = u.x; r.m[5] = u.y; r.m[9] = u.z; r.m[13] = -u.dot(eye);
        r.m[2] = -f.x; r.m[6] = -f.y; r.m[10] = -f.z; r.m[14] = f.dot(eye);
        r.m[3] = 0f; r.m[7] = 0f; r.m[11] = 0f; r.m[15] = 1f;
        return r;
    }
}
