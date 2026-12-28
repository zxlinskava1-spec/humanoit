package dev.humanoit.nativeapp.data;

import dev.humanoit.nativeapp.math.Vec3;

import java.util.ArrayList;
import java.util.List;

/** Myology module: origins, insertions, fiber directions and flex/bulge factors. */
public final class MyologyData {
    private MyologyData() {}

    public static final class Muscle {
        public final String name;
        public final String originBone;
        public final String insertionBone;
        public final Vec3 fiberDirection; // unit vector in rest space
        public final float flexGain;      // bulge per radian of joint flexion
        public final float maxBulge;      // metres
        public final float fasciaStiffness; // N/m equivalent for the layered skin model

        public Muscle(String name, String originBone, String insertionBone, Vec3 fiberDirection,
                      float flexGain, float maxBulge, float fasciaStiffness) {
            this.name = name;
            this.originBone = originBone;
            this.insertionBone = insertionBone;
            this.fiberDirection = fiberDirection.normalize();
            this.flexGain = flexGain;
            this.maxBulge = maxBulge;
            this.fasciaStiffness = fasciaStiffness;
        }
    }

    public static final List<Muscle> MUSCLES = new ArrayList<>();
    static {
        for (String side : new String[] {"_l", "_r"}) {
            add("biceps_brachii" + side, "upperarm" + side, "forearm" + side, new Vec3(0, 1, 0), 0.020f, 0.020f, 2200f);
            add("triceps_brachii" + side, "upperarm" + side, "forearm" + side, new Vec3(0, 1, 0), 0.014f, 0.014f, 1900f);
            add("deltoid" + side, "clavicle" + side, "upperarm" + side, new Vec3(1, 0, 0), 0.018f, 0.016f, 2100f);
            add("quadriceps" + side, "thigh" + side, "calf" + side, new Vec3(0, 1, 0), 0.028f, 0.024f, 2400f);
            add("hamstrings" + side, "thigh" + side, "calf" + side, new Vec3(0, 1, 0), 0.020f, 0.018f, 2000f);
            add("gastrocnemius" + side, "calf" + side, "foot" + side, new Vec3(0, 1, 0), 0.032f, 0.022f, 2500f);
            add("tibialis_anterior" + side, "calf" + side, "foot" + side, new Vec3(0, 1, 0), 0.016f, 0.012f, 1700f);
            add("forearm_twist_group" + side, "forearm" + side, "forearm_twist_01" + side, new Vec3(0, 1, 0), 0.010f, 0.008f, 1500f);
        }
        add("rectus_abdominis", "lumbar_01", "thoracic_01", new Vec3(0, 1, 0), 0.018f, 0.016f, 1800f);
        add("trapezius", "cervical_07", "thoracic_04", new Vec3(0, 1, 0), 0.014f, 0.012f, 1600f);
    }

    private static void add(String name, String origin, String insertion, Vec3 dir,
                            float gain, float max, float stiffness) {
        MUSCLES.add(new Muscle(name, origin, insertion, dir, gain, max, stiffness));
    }

    /** Average fascia stiffness of muscles crossing a bone (used by stage e). */
    public static float fasciaStiffnessFor(String bone) {
        float sum = 0f;
        int count = 0;
        for (Muscle m : MUSCLES) {
            if (m.originBone.equals(bone) || m.insertionBone.equals(bone)) {
                sum += m.fasciaStiffness;
                count++;
            }
        }
        return count == 0 ? 1800f : sum / count;
    }
}
