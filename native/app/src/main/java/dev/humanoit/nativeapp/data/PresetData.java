package dev.humanoit.nativeapp.data;

/** Preset ratio module. These profiles alter proportions, IK poles and tissue masks, never meshes. */
public final class PresetData {
    private PresetData() {}

    public static final class Profile {
        public final String id;
        public final float pelvicWidth;        // half-distance between hip centres, metres
        public final float subpubicClearance;  // vertical clearance below pubic arch, metres
        public final float qAngleDeg;          // quadriceps angle used for knee pole/IK offset
        public final float kneePoleOffset;     // lateral pole offset, metres
        public final float shoulderWidth;      // half-distance between shoulder joints, metres
        public final float clavicleCoupling;   // shoulder-to-clavicle rotation coupling ratio
        public final float cranialMassRatio;
        public final float cervicalMassRatio;
        public final float heightScale;
        public final float tissueMaskScale;    // scales fascia softness/bulge

        public Profile(String id, float pelvicWidth, float subpubicClearance, float qAngleDeg,
                       float kneePoleOffset, float shoulderWidth, float clavicleCoupling,
                       float cranialMassRatio, float cervicalMassRatio, float heightScale,
                       float tissueMaskScale) {
            this.id = id;
            this.pelvicWidth = pelvicWidth;
            this.subpubicClearance = subpubicClearance;
            this.qAngleDeg = qAngleDeg;
            this.kneePoleOffset = kneePoleOffset;
            this.shoulderWidth = shoulderWidth;
            this.clavicleCoupling = clavicleCoupling;
            this.cranialMassRatio = cranialMassRatio;
            this.cervicalMassRatio = cervicalMassRatio;
            this.heightScale = heightScale;
            this.tissueMaskScale = tissueMaskScale;
        }

        public float qAngleRad() { return (float) Math.toRadians(qAngleDeg); }
    }

    public static final Profile MALE = new Profile(
            "male_preset", 0.093f, 0.012f, 8.0f, 0.004f, 0.232f, 1.06f, 1.00f, 1.05f, 1.03f, 1.08f);
    public static final Profile FEMALE = new Profile(
            "female_preset", 0.112f, 0.022f, 14.0f, 0.009f, 0.198f, 0.94f, 0.93f, 0.90f, 0.97f, 0.90f);
    public static final Profile NEUTRAL = new Profile(
            "neutral", 0.102f, 0.017f, 11.0f, 0.0065f, 0.215f, 0.995f, 0.965f, 0.975f, 1.00f, 0.99f);

    public static Profile forId(String id) {
        if ("male_preset".equals(id)) return MALE;
        if ("female_preset".equals(id)) return FEMALE;
        if ("neutral".equals(id)) return NEUTRAL;
        throw new IllegalArgumentException("Unknown body profile: " + id);
    }

    public static String[] ids() { return new String[] {"male_preset", "female_preset", "neutral"}; }
}
