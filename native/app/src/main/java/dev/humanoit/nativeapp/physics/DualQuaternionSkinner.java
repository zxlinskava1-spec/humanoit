package dev.humanoit.nativeapp.physics;

import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.anatomy.Skeleton;
import dev.humanoit.nativeapp.math.Quat;
import dev.humanoit.nativeapp.math.Vec3;

/**
 * Stage (f): dual-quaternion skinning palette. The renderer uploads these arrays to the GPU
 * vertex shader, which performs dual-quaternion linear blending (DLB). The CPU method is the
 * reference implementation used by checks and as a fallback for tooling.
 */
public final class DualQuaternionSkinner {
    private DualQuaternionSkinner() {}

    public static final class Palette {
        public final float[] real; // bones * 4: w,x,y,z
        public final float[] dual; // bones * 4: w,x,y,z
        public Palette(int bones) {
            real = new float[bones * 4];
            dual = new float[bones * 4];
        }
    }

    public static Palette build(Pose pose) {
        Skeleton s = pose.skeleton;
        Palette p = new Palette(s.boneCount());
        for (int i = 0; i < s.boneCount(); i++) {
            Quat r = pose.jointRot[i].sanitized();
            Vec3 rest = s.joints.get(i).restPosition;
            Vec3 t = pose.jointPos[i].sub(r.rotate(rest));
            if (!t.finite()) t = new Vec3();
            // Dual part: 0.5 * (0, t) * r.
            float dw = -0.5f * t.dot(new Vec3(r.x, r.y, r.z));
            Vec3 dxyz = t.scale(r.w).add(t.cross(new Vec3(r.x, r.y, r.z))).scale(0.5f);
            if (!Float.isFinite(dw) || !dxyz.finite()) { dw = 0f; dxyz = new Vec3(); }
            int o = i * 4;
            p.real[o] = r.w; p.real[o + 1] = r.x; p.real[o + 2] = r.y; p.real[o + 3] = r.z;
            p.dual[o] = dw; p.dual[o + 1] = dxyz.x; p.dual[o + 2] = dxyz.y; p.dual[o + 3] = dxyz.z;
        }
        return p;
    }

    private static Vec3 rotateQuat(Quat q, Vec3 v) {
        return q.rotate(v);
    }

    private static Quat quatAt(float[] a, int o) {
        return new Quat(a[o], a[o + 1], a[o + 2], a[o + 3]);
    }

    private static float dot4(float[] a, int oa, float[] b, int ob) {
        return a[oa] * b[ob] + a[oa + 1] * b[ob + 1] + a[oa + 2] * b[ob + 2] + a[oa + 3] * b[ob + 3];
    }

    private static float[] blend(Palette p, float[] joints, float[] weights, int vertex) {
        float[] real = new float[] {0, 0, 0, 0};
        float[] dual = new float[] {0, 0, 0, 0};
        int base = vertex * 4;
        int refJ = Math.max(0, Math.min(p.real.length / 4 - 1, Math.round(joints[base])));
        int ro = refJ * 4;
        for (int k = 0; k < 4; k++) {
            float w = weights[base + k];
            if (!(w > 0f) || !Float.isFinite(w)) continue;
            int j = Math.max(0, Math.min(p.real.length / 4 - 1, Math.round(joints[base + k])));
            int o = j * 4;
            float sign = dot4(p.real, ro, p.real, o) < 0f ? -1f : 1f;
            for (int c = 0; c < 4; c++) {
                real[c] += w * sign * p.real[o + c];
                dual[c] += w * sign * p.dual[o + c];
            }
        }
        float len = (float) Math.sqrt(real[0] * real[0] + real[1] * real[1] + real[2] * real[2] + real[3] * real[3]);
        if (!(len > 1e-8f) || !Float.isFinite(len)) return new float[] {1, 0, 0, 0, 0, 0, 0, 0};
        for (int c = 0; c < 8; c++) {
            if (c < 4) real[c] /= len; else dual[c - 4] /= len;
        }
        return new float[] {real[0], real[1], real[2], real[3], dual[0], dual[1], dual[2], dual[3]};
    }

    /** Reference CPU transform of one vertex using the same DLB rules as the GLSL shader. */
    public static Vec3 skinVertex(Palette p, float[] joints, float[] weights, int vertex, Vec3 position) {
        float[] dq = blend(p, joints, weights, vertex);
        Quat real = new Quat(dq[0], dq[1], dq[2], dq[3]);
        Quat dual = new Quat(dq[4], dq[5], dq[6], dq[7]);
        Vec3 rotated = rotateQuat(real, position);
        // Translation = 2 * vector part of dual * conjugate(real).
        Vec3 dn = new Vec3(dual.x, dual.y, dual.z);
        Vec3 rn = new Vec3(real.x, real.y, real.z);
        Vec3 t = dn.scale(real.w).sub(rn.scale(dual.w)).add(rn.cross(dn)).scale(2f);
        Vec3 out = rotated.add(t);
        return out.finite() ? out : new Vec3();
    }

    /** True when a vertex's palette result matches the rigid transform rotation * p + translation. */
    public static Vec3 rigidTransform(Pose pose, int joint, Vec3 restPoint) {
        Skeleton s = pose.skeleton;
        Quat r = pose.jointRot[joint];
        Vec3 t = pose.jointPos[joint].sub(r.rotate(s.joints.get(joint).restPosition));
        return r.rotate(restPoint).add(t);
    }
}
