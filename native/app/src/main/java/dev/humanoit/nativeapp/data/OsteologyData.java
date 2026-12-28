package dev.humanoit.nativeapp.data;

import dev.humanoit.nativeapp.math.Vec3;

import java.util.HashMap;
import java.util.Map;

/** Osteology module: joint range-of-motion limits, bone radii, gravity and ground contact constants. */
public final class OsteologyData {
    public static final float GRAVITY = 9.81f; // m/s^2, downward (-Y)
    public static final float FRICTION_STATIC = 0.85f;
    public static final float FRICTION_KINETIC = 0.60f;
    public static final float MAX_BONE_RADIUS = 0.18f;

    private OsteologyData() {}

    public static final class Limit {
        public final float swing;          // cone half-angle, radians
        public final float twistMin;       // signed twist, radians
        public final float twistMax;
        public final boolean hinge;
        public final Vec3 hingeAxis;       // normalized axis for hinge joints

        public Limit(float swing, float twistMin, float twistMax, boolean hinge, Vec3 hingeAxis) {
            this.swing = swing;
            this.twistMin = twistMin;
            this.twistMax = twistMax;
            this.hinge = hinge;
            this.hingeAxis = hingeAxis.normalize();
        }
        public static Limit cone(float swing, float twist) {
            return new Limit(swing, -twist, twist, false, new Vec3(0, 1, 0));
        }
        public static Limit hinge(float swing, float min, float max, Vec3 axis) {
            return new Limit(swing, min, max, true, axis);
        }
    }

    private static final Map<String, Limit> LIMITS = new HashMap<>();
    static {
        // Spine: short cones per segment; the solver distributes motion across 14 segments.
        for (String prefix : new String[] {"lumbar_", "thoracic_", "cervical_"}) {
            for (int i = 1; i <= 12; i++) {
                String name = String.format("%s%02d", prefix, i);
                if (prefix.equals("lumbar_") && i > 3) continue;
                if (prefix.equals("thoracic_") && i > 4) continue;
                if (prefix.equals("cervical_") && i > 7) continue;
                LIMITS.put(name, Limit.cone(prefix.equals("cervical_") ? 0.19f : 0.16f, 0.22f));
            }
        }
        LIMITS.put("pelvis", Limit.cone(0.12f, 0.12f));
        LIMITS.put("head", Limit.cone(0.42f, 0.55f));
        for (String side : new String[] {"_l", "_r"}) {
            LIMITS.put("clavicle" + side, Limit.cone(0.30f, 0.25f));
            LIMITS.put("upperarm" + side, Limit.cone(1.10f, 0.95f));
            LIMITS.put("upperarm_twist_01" + side, Limit.cone(0.22f, 0.65f));
            LIMITS.put("upperarm_twist_02" + side, Limit.cone(0.18f, 0.60f));
            LIMITS.put("forearm" + side, Limit.hinge(0.16f, -2.55f, 0.05f, new Vec3(1, 0, 0)));
            LIMITS.put("forearm_twist_01" + side, Limit.cone(0.12f, 0.70f));
            LIMITS.put("forearm_twist_02" + side, Limit.cone(0.12f, 0.70f));
            LIMITS.put("hand" + side, Limit.cone(0.85f, 0.45f));
            LIMITS.put("thigh" + side, Limit.cone(0.85f, 0.35f));
            LIMITS.put("calf" + side, Limit.hinge(0.12f, 0.0f, 2.40f, new Vec3(1, 0, 0)));
            LIMITS.put("calf_twist_01" + side, Limit.cone(0.12f, 0.40f));
            LIMITS.put("calf_twist_02" + side, Limit.cone(0.12f, 0.40f));
            LIMITS.put("foot" + side, Limit.cone(0.55f, 0.35f));
            LIMITS.put("toe" + side, Limit.hinge(0.2f, -0.1f, 0.9f, new Vec3(1, 0, 0)));
        }
    }

    public static Limit limitFor(String bone) {
        Limit l = LIMITS.get(bone);
        if (l != null) return l;
        if (bone.startsWith("lumbar_") || bone.startsWith("thoracic_") || bone.startsWith("cervical_")) {
            return Limit.cone(0.16f, 0.22f);
        }
        return Limit.cone(0.5f, 0.5f);
    }

    /** Radius of the generated tight skin proxy around each bone. */
    public static float radiusFor(String bone) {
        if (bone.equals("pelvis")) return 0.112f;
        if (bone.startsWith("lumbar_")) return 0.108f;
        if (bone.startsWith("thoracic_")) return 0.118f;
        if (bone.startsWith("cervical_")) return 0.047f;
        if (bone.equals("head")) return 0.095f;
        if (bone.startsWith("clavicle")) return 0.042f;
        if (bone.startsWith("upperarm_twist")) return 0.039f;
        if (bone.startsWith("upperarm")) return 0.045f;
        if (bone.startsWith("forearm_twist")) return 0.031f;
        if (bone.startsWith("forearm")) return 0.039f;
        if (bone.startsWith("hand")) return 0.043f;
        if (bone.startsWith("thigh")) return 0.075f;
        if (bone.startsWith("calf_twist")) return 0.041f;
        if (bone.startsWith("calf")) return 0.052f;
        if (bone.startsWith("foot")) return 0.040f;
        if (bone.startsWith("toe")) return 0.030f;
        return 0.05f;
    }

    /** Relative mass of each segment for centre-of-mass calculation. */
    public static float massFor(String bone) {
        if (bone.equals("pelvis")) return 0.14f;
        if (bone.startsWith("lumbar_")) return 0.025f;
        if (bone.startsWith("thoracic_")) return 0.028f;
        if (bone.startsWith("cervical_")) return 0.008f;
        if (bone.equals("head")) return 0.075f;
        if (bone.startsWith("clavicle")) return 0.012f;
        if (bone.startsWith("upperarm")) return 0.028f;
        if (bone.startsWith("forearm")) return 0.018f;
        if (bone.startsWith("hand")) return 0.008f;
        if (bone.startsWith("thigh")) return 0.100f;
        if (bone.startsWith("calf")) return 0.050f;
        if (bone.startsWith("foot") || bone.startsWith("toe")) return 0.015f;
        return 0.01f;
    }
}
