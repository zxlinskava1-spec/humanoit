package dev.humanoit.nativeapp.anatomy;

import dev.humanoit.nativeapp.math.Quat;
import dev.humanoit.nativeapp.math.Vec3;

/** Mutable per-frame solve state. All array lengths follow the generated skeleton. */
public final class Pose {
    public final Skeleton skeleton;
    public final Quat[] localRot;
    public Vec3[] worldOffset;
    public Vec3[] jointPos;
    public Quat[] jointRot;
    public Vec3 centerOfMass = new Vec3();
    public boolean grounded;
    public float supportMinX, supportMaxX, supportMinZ, supportMaxZ;
    public Vec3[] contactNormals;
    public float[] contactDepths;
    public float[] muscleBulge;
    public float[] indentation;
    public Vec3 lastContactPoint = new Vec3();
    public Vec3 lastContactNormal = new Vec3(0, 1, 0);
    public float lastIndentDepth;
    public float tangentialSlip;

    public Pose(Skeleton skeleton) {
        this.skeleton = skeleton;
        int n = skeleton.boneCount();
        localRot = new Quat[n];
        worldOffset = new Vec3[n];
        jointPos = new Vec3[n];
        jointRot = new Quat[n];
        indentation = new float[n];
        for (int i = 0; i < n; i++) {
            localRot[i] = Quat.identity();
            worldOffset[i] = new Vec3();
            jointPos[i] = new Vec3(skeleton.joints.get(i).restPosition);
            jointRot[i] = Quat.identity();
        }
        muscleBulge = new float[dev.humanoit.nativeapp.data.MyologyData.MUSCLES.size()];
    }

    public void resetOffsets() {
        for (Vec3 v : worldOffset) v.set(0f, 0f, 0f);
    }

    public void recomputeFK() {
        for (int i = 0; i < skeleton.joints.size(); i++) {
            Skeleton.Joint j = skeleton.joints.get(i);
            Quat lr = localRot[i].sanitized();
            localRot[i] = lr;
            if (j.parent < 0) {
                jointPos[i] = j.restPosition.add(worldOffset[i]);
                jointRot[i] = lr;
            } else {
                Skeleton.Joint p = skeleton.joints.get(j.parent);
                Vec3 local = j.restPosition.sub(p.restPosition);
                jointPos[i] = jointPos[j.parent]
                        .add(jointRot[j.parent].rotate(local))
                        .add(worldOffset[i]);
                jointRot[i] = jointRot[j.parent].multiply(lr).sanitized();
            }
        }
    }
}
