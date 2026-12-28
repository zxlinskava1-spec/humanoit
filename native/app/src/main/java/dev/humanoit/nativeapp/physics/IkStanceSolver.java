package dev.humanoit.nativeapp.physics;

import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.anatomy.Skeleton;
import dev.humanoit.nativeapp.data.OsteologyData;
import dev.humanoit.nativeapp.data.PresetData;
import dev.humanoit.nativeapp.math.Quat;
import dev.humanoit.nativeapp.math.Vec3;

/**
 * Stage (a): relaxed grounded Ik/stance solve.
 * Adds slight hip/knee/elbow flex, applies Q-angle knee pole offsets and moves the root so the
 * centre of mass projects over the foot support polygon while the feet rest on y = 0.
 */
public final class IkStanceSolver {
    private IkStanceSolver() {}

    public static void solve(Pose pose) {
        Skeleton s = pose.skeleton;
        PresetData.Profile p = s.profile;
        for (int i = 0; i < pose.localRot.length; i++) {
            pose.localRot[i] = Quat.identity();
            pose.worldOffset[i].set(0f, 0f, 0f);
            pose.indentation[i] = 0f;
        }
        float hipFlex = 0.085f;
        float kneeFlex = 0.17f;
        float elbowFlex = 0.16f;
        float qRad = p.qAngleRad();
        float shoulderFlex = 0.045f;

        for (String side : new String[] {"l", "r"}) {
            float sg = side.equals("l") ? 1f : -1f;
            String suffix = "_" + side;
            // Hip flexion forward, knee pole calibrated by the preset Q-angle.
            Quat hip = Quat.fromAxisAngle(new Vec3(1, 0, 0), -hipFlex)
                    .multiply(Quat.fromAxisAngle(new Vec3(0, 0, 1), -sg * qRad * 0.22f));
            pose.localRot[s.idx("thigh" + suffix)] = hip;
            // Knee flexion backward; foot counter-rotates to stay flat.
            pose.localRot[s.idx("calf" + suffix)] = Quat.fromAxisAngle(new Vec3(1, 0, 0), kneeFlex);
            pose.localRot[s.idx("foot" + suffix)] = Quat.fromAxisAngle(new Vec3(1, 0, 0), hipFlex - kneeFlex);
            pose.localRot[s.idx("toe" + suffix)] = Quat.identity();

            // Elbows and shoulders get a small relaxed bend.
            pose.localRot[s.idx("upperarm" + suffix)] = Quat.fromAxisAngle(new Vec3(1, 0, 0), -shoulderFlex);
            pose.localRot[s.idx("forearm" + suffix)] = Quat.fromAxisAngle(new Vec3(1, 0, 0), -elbowFlex);
        }

        pose.recomputeFK();

        // Centre of mass from generated segment masses and preset cranial/cervical mass ratios.
        Vec3 com = computeCom(pose);
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        float bottom = Float.POSITIVE_INFINITY;
        for (String side : new String[] {"l", "r"}) {
            Vec3 foot = pose.jointPos[s.idx("foot_" + side)];
            Vec3 toe = pose.jointPos[s.idx("toe_" + side)];
            minX = Math.min(minX, Math.min(foot.x, toe.x) - 0.045f);
            maxX = Math.max(maxX, Math.max(foot.x, toe.x) + 0.045f);
            minZ = Math.min(minZ, Math.min(foot.z, toe.z) - 0.035f);
            maxZ = Math.max(maxZ, Math.max(foot.z, toe.z) + 0.035f);
            bottom = Math.min(bottom, Math.min(foot.y, toe.y) - 0.040f * p.heightScale);
        }
        // Drop the feet onto the ground. Translating the whole body would move the support
        // polygon with the CoM, so the stance itself is built with the CoM over the feet.
        Vec3 shift = new Vec3(0f, -bottom, 0f);
        pose.worldOffset[0] = shift;
        pose.recomputeFK();
        pose.centerOfMass = computeCom(pose);
        pose.supportMinX = minX;
        pose.supportMaxX = maxX;
        pose.supportMinZ = minZ;
        pose.supportMaxZ = maxZ;
        pose.grounded = true;
    }

    public static Vec3 computeCom(Pose pose) {
        Skeleton s = pose.skeleton;
        PresetData.Profile p = s.profile;
        float total = 0f;
        Vec3 sum = new Vec3();
        for (int i = 0; i < s.boneCount(); i++) {
            String name = s.joints.get(i).name;
            float mass = OsteologyData.massFor(name);
            if (name.equals("head")) mass *= p.cranialMassRatio;
            if (name.startsWith("cervical_")) mass *= p.cervicalMassRatio;
            sum = sum.addScaled(pose.jointPos[i], mass);
            total += mass;
        }
        if (!(total > 1e-6f)) return new Vec3();
        return sum.scale(1f / total);
    }

    public static boolean comInsideSupport(Pose pose) {
        return pose.centerOfMass.x >= pose.supportMinX && pose.centerOfMass.x <= pose.supportMaxX
                && pose.centerOfMass.z >= pose.supportMinZ && pose.centerOfMass.z <= pose.supportMaxZ;
    }
}
