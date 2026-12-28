package dev.humanoit.nativeapp.physics;

import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.data.OsteologyData;
import dev.humanoit.nativeapp.math.Quat;
import dev.humanoit.nativeapp.math.Vec3;

/**
 * Stage (b): swing-twist decomposition, cone/hinge clamps, distributed spine flexion and
 * weighted roll-bone distribution for forearms and calves.
 */
public final class JointClampSolver {
    private JointClampSolver() {}

    public static float wrapAngle(float a) {
        if (!Float.isFinite(a)) return 0f;
        double v = a;
        while (v > Math.PI) v -= 2.0 * Math.PI;
        while (v < -Math.PI) v += 2.0 * Math.PI;
        return (float) v;
    }

    /** Clamp a quaternion using swing-twist decomposition around an axis. */
    public static Quat clamp(Quat source, Vec3 axisIn, float swingLimit, float twistMin, float twistMax) {
        Quat q = source == null ? Quat.identity() : source.sanitized().canonical();
        Vec3 axis = axisIn == null ? new Vec3(0, 1, 0) : axisIn.normalize();
        float swingLim = Math.max(0f, Float.isFinite(swingLimit) ? swingLimit : 0f);
        float tMin = Float.isFinite(twistMin) ? twistMin : 0f;
        float tMax = Float.isFinite(twistMax) ? twistMax : 0f;

        Vec3 v = new Vec3(q.x, q.y, q.z);
        float along = v.dot(axis);
        Quat twist = new Quat(q.w, axis.x * along, axis.y * along, axis.z * along);
        if (twist.norm() < 1e-7f) {
            twist = Quat.identity();
        } else {
            twist = twist.normalized();
            if (twist.w < 0f) twist = twist.negated();
        }
        float twistAngle = 2f * (float) Math.atan2(axis.dot(new Vec3(twist.x, twist.y, twist.z)), twist.w);
        twistAngle = wrapAngle(twistAngle);
        float clampedTwist = Vec3.clamp(twistAngle, tMin, tMax);

        Quat swing = q.multiply(twist.conjugate()).sanitized();
        float swingAngle = swing.angle();
        if (swingAngle > swingLim) {
            Vec3 swingAxis = new Vec3(swing.x, swing.y, swing.z).normalize();
            swing = Quat.fromAxisAngle(swingAxis, swingLim);
        }
        Quat result = swing.multiply(Quat.fromAxisAngle(axis, clampedTwist)).sanitized();
        return result.w < 0f ? result.negated() : result;
    }

    public static Quat clampToLimit(Quat q, OsteologyData.Limit limit) {
        return clamp(q, limit.hingeAxis, limit.swing, limit.twistMin, limit.twistMax);
    }

    public static void clampAll(Pose pose) {
        for (int i = 0; i < pose.localRot.length; i++) {
            String name = pose.skeleton.joints.get(i).name;
            pose.localRot[i] = clampToLimit(pose.localRot[i], OsteologyData.limitFor(name));
        }
    }

    /** Distribute total lumbar, thoracic and C1-C7 (cervical) forward flexion across segments. */
    public static void distributeSpine(Pose pose, float lumbarRad, float thoracicRad, float cervicalRad) {
        distribute(pose, "lumbar_", 3, lumbarRad);
        distribute(pose, "thoracic_", 4, thoracicRad);
        distribute(pose, "cervical_", 7, cervicalRad);
    }

    private static void distribute(Pose pose, String prefix, int count, float totalRad) {
        if (!Float.isFinite(totalRad)) return;
        float each = totalRad / count;
        Vec3 axis = new Vec3(1, 0, 0);
        for (int i = 1; i <= count; i++) {
            String name = String.format("%s%02d", prefix, i);
            int idx = pose.skeleton.idx(name);
            pose.localRot[idx] = pose.localRot[idx].multiply(Quat.fromAxisAngle(axis, each)).sanitized();
        }
    }

    /** Carry total roll through the two twist bones with weighted falloff. */
    public static void distributeRoll(Pose pose, String side, float angleRad, boolean forearm) {
        if (!Float.isFinite(angleRad)) return;
        String suffix = "_" + side;
        Vec3 axis = new Vec3(0, -1, 0);
        float w1 = 0.45f, w2 = 0.55f;
        String base = forearm ? "forearm_twist" : "calf_twist";
        // Twist bones are ordered proximally to distally; the distal bone carries more rotation.
        int i1 = pose.skeleton.idx(base + "_01" + suffix);
        int i2 = pose.skeleton.idx(base + "_02" + suffix);
        pose.localRot[i2] = Quat.fromAxisAngle(axis, angleRad * w2).multiply(pose.localRot[i2]).sanitized();
        pose.localRot[i1] = Quat.fromAxisAngle(axis, angleRad * w1).multiply(pose.localRot[i1]).sanitized();
    }

    public static float twistOf(Quat q, Vec3 axis) {
        Quat c = q.sanitized().canonical();
        Vec3 a = axis.normalize();
        float along = new Vec3(c.x, c.y, c.z).dot(a);
        Quat twist = new Quat(c.w, a.x * along, a.y * along, a.z * along);
        if (twist.norm() < 1e-7f) return 0f;
        twist = twist.normalized();
        float angle = 2f * (float) Math.atan2(a.dot(new Vec3(twist.x, twist.y, twist.z)), twist.w);
        return wrapAngle(angle);
    }
}
