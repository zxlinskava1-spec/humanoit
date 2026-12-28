package dev.humanoit.nativeapp.physics;

import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.data.MyologyData;
import dev.humanoit.nativeapp.math.Vec3;

/** Stage (c): angle-driven muscle activation, flex and bulge. */
public final class MuscleFlexModel {
    private MuscleFlexModel() {}

    public static void solve(Pose pose, float softnessPercent, boolean softTissue) {
        float scale = pose.skeleton.profile.tissueMaskScale;
        float soft = softTissue ? Vec3.clamp(softnessPercent / 100f, 0f, 1f) : 0f;
        for (int i = 0; i < MyologyData.MUSCLES.size(); i++) {
            MyologyData.Muscle m = MyologyData.MUSCLES.get(i);
            float angle = 0f;
            int insertion = pose.skeleton.idx(m.insertionBone);
            angle = Math.max(angle, Math.min(pose.localRot[insertion].angle(), 2.4f));
            int origin = pose.skeleton.idx(m.originBone);
            angle = Math.max(angle, Math.min(pose.localRot[origin].angle() * 0.35f, 2.4f));
            float bulge = m.flexGain * angle * scale * soft;
            bulge = Math.min(m.maxBulge * scale, bulge);
            if (!Float.isFinite(bulge)) bulge = 0f;
            pose.muscleBulge[i] = Math.max(0f, bulge);
        }
    }
}
