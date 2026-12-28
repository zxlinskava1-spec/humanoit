package dev.humanoit.nativeapp.anatomy;

import dev.humanoit.nativeapp.data.OsteologyData;
import dev.humanoit.nativeapp.data.PresetData;
import dev.humanoit.nativeapp.math.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Code-generates skeleton, bone hierarchy, inverse bind matrices, twist/roll segments,
 * skin mesh weights and anatomical proxy capsules. It never reads PrivateAssets or the network.
 */
public final class SkeletonGenerator {
    private static final int SIDES = 10;
    private SkeletonGenerator() {}

    public static Skeleton generate(String presetId) {
        PresetData.Profile profile = PresetData.forId(presetId);
        Skeleton s = new Skeleton(profile);
        float h = profile.heightScale;

        // Axial skeleton.
        s.addJoint("pelvis", null, new Vec3(0, 0.960f * h, 0), false, "");
        int lumbar = 0;
        String prev = "pelvis";
        for (int i = 1; i <= 3; i++) {
            String name = String.format("lumbar_%02d", i);
            double y = 0.960 + 0.050 * i;
            s.addJoint(name, prev, new Vec3(0, (float) y * h, 0), false, "");
            prev = name;
        }
        String[] thoracicY = {"1.170", "1.230", "1.290", "1.350"};
        for (int i = 1; i <= 4; i++) {
            String name = String.format("thoracic_%02d", i);
            s.addJoint(name, prev, new Vec3(0, Float.parseFloat(thoracicY[i - 1]) * h, 0), false, "");
            prev = name;
        }
        double neckBase = 1.350;
        for (int i = 1; i <= 7; i++) {
            String name = String.format("cervical_%02d", i);
            double y = neckBase + 0.021 * i;
            s.addJoint(name, prev, new Vec3(0, (float) y * h, 0), false, "");
            prev = name;
        }
        s.addJoint("head", prev, new Vec3(0, 1.625f * h, 0), false, "");

        // Limbs, twist/roll chains and feet.
        for (String side : new String[] {"l", "r"}) {
            float sg = side.equals("l") ? 1f : -1f;
            float sw = profile.shoulderWidth;
            String suffix = "_" + side;
            String parentTorso = "thoracic_04";
            float shoulderY = 1.340f * h;
            // Clavicle coupling sits between torso and upper arm.
            s.addJoint("clavicle" + suffix, parentTorso, new Vec3(sg * 0.050f, 1.355f * h, 0), false, side);
            Vec3 shoulder = new Vec3(sg * sw, shoulderY, 0f);
            s.addJoint("upperarm" + suffix, "clavicle" + suffix, shoulder, false, side);
            Vec3 elbow = new Vec3(sg * (sw + 0.055f), 1.020f * h, 0.020f * h);
            Vec3 wrist = new Vec3(sg * (sw + 0.075f), 0.720f * h, 0.055f * h);
            s.addJoint("upperarm_twist_01" + suffix, "upperarm" + suffix, shoulder.lerp(elbow, 0.33f), true, side);
            s.addJoint("upperarm_twist_02" + suffix, "upperarm_twist_01" + suffix, shoulder.lerp(elbow, 0.66f), true, side);
            s.addJoint("forearm" + suffix, "upperarm_twist_02" + suffix, elbow, false, side);
            s.addJoint("forearm_twist_01" + suffix, "forearm" + suffix, elbow.lerp(wrist, 0.33f), true, side);
            s.addJoint("forearm_twist_02" + suffix, "forearm_twist_01" + suffix, elbow.lerp(wrist, 0.66f), true, side);
            Vec3 hand = new Vec3(sg * (sw + 0.079f), 0.695f * h, 0.060f * h);
            s.addJoint("hand" + suffix, "forearm_twist_02" + suffix, hand, false, side);

            float hipX = profile.pelvicWidth;
            float q = (float) Math.tan(profile.qAngleRad());
            Vec3 hip = new Vec3(sg * hipX, 0.930f * h, 0f);
            Vec3 knee = new Vec3(sg * (hipX - q * 0.16f + profile.kneePoleOffset * 0.35f), 0.505f * h, 0.028f * h);
            Vec3 ankle = new Vec3(sg * (hipX + 0.018f), 0.085f * h, 0f);
            Vec3 foot = new Vec3(ankle.x, 0.045f * h, 0.015f * h);
            Vec3 toe = new Vec3(ankle.x, 0.032f * h, 0.160f * h);
            s.addJoint("thigh" + suffix, "pelvis", hip, false, side);
            s.addJoint("calf" + suffix, "thigh" + suffix, knee, false, side);
            s.addJoint("calf_twist_01" + suffix, "calf" + suffix, knee.lerp(ankle, 0.33f), true, side);
            s.addJoint("calf_twist_02" + suffix, "calf_twist_01" + suffix, knee.lerp(ankle, 0.66f), true, side);
            s.addJoint("foot" + suffix, "calf_twist_02" + suffix, foot, false, side);
            s.addJoint("toe" + suffix, "foot" + suffix, toe, false, side);
        }

        if (s.boneCount() > Skeleton.MAX_BONES) {
            throw new IllegalStateException("Generated skeleton exceeds GPU palette: " + s.boneCount());
        }
        addProxies(s);
        s.mesh = buildMesh(s);
        return s;
    }

    private static void addProxies(Skeleton s) {
        s.addProxy("torso_pelvis", "pelvis", "lumbar_01", "torso", OsteologyData.radiusFor("pelvis"), false);
        s.addProxy("torso_lumbar", "lumbar_02", "thoracic_01", "torso", OsteologyData.radiusFor("lumbar_01"), false);
        s.addProxy("torso_ribcage", "thoracic_02", "thoracic_04", "torso", OsteologyData.radiusFor("thoracic_01"), false);
        s.addProxy("torso_upper", "thoracic_04", "cervical_02", "torso", OsteologyData.radiusFor("thoracic_02"), false);
        for (String side : new String[] {"l", "r"}) {
            String suffix = "_" + side;
            s.addProxy("hand" + suffix, "hand" + suffix, "hand" + suffix, "hand", OsteologyData.radiusFor("hand"), true);
            s.addProxy("forearm" + suffix, "forearm" + suffix, "hand" + suffix, "forearm", OsteologyData.radiusFor("forearm"), true);
            s.addProxy("thigh" + suffix, "thigh" + suffix, "calf" + suffix, "thigh", OsteologyData.radiusFor("thigh"), true);
        }
    }

    private static final class Buffer {
        final List<Float> pos = new ArrayList<>();
        final List<Float> nor = new ArrayList<>();
        final List<Float> joints = new ArrayList<>();
        final List<Float> weights = new ArrayList<>();
        final List<Short> idx = new ArrayList<>();

        int addVertex(Vec3 p, Vec3 n, int[] boneIds, float[] boneWeights) {
            int id = pos.size() / 3;
            pos.add(p.x); pos.add(p.y); pos.add(p.z);
            nor.add(n.x); nor.add(n.y); nor.add(n.z);
            for (int k = 0; k < 4; k++) {
                joints.add((float) (k < boneIds.length ? boneIds[k] : 0));
                weights.add(k < boneWeights.length ? boneWeights[k] : 0f);
            }
            return id;
        }

        MeshData build() {
            float[] pa = new float[pos.size()];
            float[] na = new float[nor.size()];
            float[] ja = new float[joints.size()];
            float[] wa = new float[weights.size()];
            short[] ia = new short[idx.size()];
            for (int i = 0; i < pa.length; i++) pa[i] = pos.get(i);
            for (int i = 0; i < na.length; i++) na[i] = nor.get(i);
            for (int i = 0; i < ja.length; i++) ja[i] = joints.get(i);
            for (int i = 0; i < wa.length; i++) wa[i] = weights.get(i);
            for (int i = 0; i < ia.length; i++) ia[i] = idx.get(i);
            return new MeshData(pa, na, ja, wa, ia);
        }
    }

    private static float smoothStep(float t) {
        float c = Vec3.clamp(t, 0f, 1f);
        return c * c * (3f - 2f * c);
    }

    private static void rollWeights(Skeleton s, String bone, float t,
                                    int[] ids, float[] outWeights) {
        int main = s.idx(bone);
        String suffix = bone.endsWith("_l") ? "_l" : "_r";
        String base = bone.substring(0, bone.length() - 2);
        String twistBase;
        float maxW;
        if (base.equals("upperarm")) { twistBase = "upperarm_twist"; maxW = 0.55f; }
        else if (base.equals("forearm")) { twistBase = "forearm_twist"; maxW = 0.72f; }
        else { twistBase = "calf_twist"; maxW = 0.55f; }
        float tw = maxW * smoothStep(t);
        ids[0] = main;
        ids[1] = s.idx(twistBase + "_01" + suffix);
        ids[2] = s.idx(twistBase + "_02" + suffix);
        outWeights[0] = 1f - tw;
        outWeights[1] = tw * (1f - t);
        outWeights[2] = tw * t;
    }

    private static Vec3[] restPositions(Skeleton s) {
        Vec3[] p = new Vec3[s.boneCount()];
        for (int i = 0; i < p.length; i++) p[i] = s.joints.get(i).restPosition;
        return p;
    }

    private static String childContinuation(Skeleton s, String name) {
        if (name.equals("pelvis")) return "lumbar_01";
        if (name.equals("lumbar_03")) return "thoracic_01";
        if (name.matches("lumbar_0[12]")) return nextSpine(name, "lumbar_");
        if (name.matches("thoracic_0[123]")) return nextSpine(name, "thoracic_");
        if (name.equals("thoracic_04")) return "cervical_01";
        if (name.matches("cervical_0[1-6]")) return nextSpine(name, "cervical_");
        if (name.equals("cervical_07")) return "head";
        if (name.startsWith("clavicle")) return "upperarm" + name.substring(8);
        if (name.startsWith("upperarm") && !name.contains("twist")) return "forearm" + name.substring(8);
        if (name.startsWith("forearm") && !name.contains("twist")) return "hand" + name.substring(7);
        if (name.startsWith("thigh")) return "calf" + name.substring(5);
        if (name.startsWith("calf") && !name.contains("twist")) return "foot" + name.substring(4);
        if (name.startsWith("foot")) return "toe" + name.substring(4);
        return null;
    }

    private static String nextSpine(String name, String prefix) {
        int n = Integer.parseInt(name.substring(prefix.length())) + 1;
        return String.format("%s%02d", prefix, n);
    }

    private static MeshData buildMesh(Skeleton s) {
        Buffer b = new Buffer();
        Vec3[] rest = restPositions(s);
        for (int i = 0; i < s.boneCount(); i++) {
            Skeleton.Joint j = s.joints.get(i);
            String name = j.name;
            if (j.twistBone) continue;
            Vec3 start = rest[i];
            Vec3 end;
            if (name.equals("head")) {
                addSphere(b, start, OsteologyData.radiusFor(name), new int[] {s.idx(name)}, new float[] {1f}, 12, 16);
                continue;
            }
            if (name.startsWith("toe")) {
                addSphere(b, start, OsteologyData.radiusFor(name), new int[] {s.idx(name)}, new float[] {1f}, 6, 8);
                continue;
            }
            if (name.startsWith("hand")) {
                end = start.add(new Vec3(0f, -0.075f * s.profile.heightScale, 0f));
            } else {
                String next = childContinuation(s, name);
                if (next == null) continue;
                end = rest[s.idx(next)];
            }
            // The wrist is the end of the forearm; the hand has its own short proxy capsule.
            if (name.startsWith("hand")) {
                start = rest[s.idx(name)];
            }
            float radius = OsteologyData.radiusFor(name);
            addCapsule(b, s, name, start, end, radius);
        }
        return b.build();
    }

    private static void addCapsule(Buffer b, Skeleton s, String boneName, Vec3 start, Vec3 end, float radius) {
        Vec3 delta = end.sub(start);
        float length = delta.length();
        if (!(length > 1e-6f)) return;
        Vec3 dir = delta.scale(1f / length);
        Vec3 ref = Math.abs(dir.y) > 0.9f ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = dir.cross(ref).normalize();
        Vec3 v = dir.cross(u).normalize();
        String base = boneName.substring(0, boneName.length() - 2);
        boolean roll = boneName.endsWith("_l") || boneName.endsWith("_r");
        roll = roll && (base.equals("upperarm") || base.equals("forearm") || base.equals("calf"));
        String suffix = boneName.endsWith("_l") ? "_l" : "_r";

        // Rings: proximal cap, body at t = 0..1, distal cap.
        List<Float> axial = new ArrayList<>();
        List<Float> ringR = new ArrayList<>();
        List<Float> ringNrmCap = new ArrayList<>();
        for (float a : new float[] {-0.95f, -0.72f, -0.38f}) {
            float rf = (float) Math.sqrt(Math.max(0f, 1f - a * a));
            axial.add(a * radius);
            ringR.add(radius * rf);
            ringNrmCap.add(-a); // outward along -dir for proximal cap
        }
        float[] ts = {0f, 0.20f, 0.40f, 0.60f, 0.80f, 1f};
        for (float t : ts) {
            axial.add(t * length);
            ringR.add(radius);
            ringNrmCap.add(0f);
        }
        for (float a : new float[] {0.38f, 0.72f, 0.95f}) {
            float rf = (float) Math.sqrt(Math.max(0f, 1f - a * a));
            axial.add(length + a * radius);
            ringR.add(radius * rf);
            ringNrmCap.add(-a); // negative a means normal points along -dir? see below
        }
        int ringCount = axial.size();
        int[][] ringVerts = new int[ringCount][SIDES];
        for (int r = 0; r < ringCount; r++) {
            float distAlong = axial.get(r);
            float t = Vec3.clamp(distAlong / length, 0f, 1f);
            float axialOffset = distAlong - t * length;
            float capA = axialOffset / radius;
            float rf = ringR.get(r);
            float capN = 0f;
            if (r < 3) capN = capA;          // proximal cap normal = -dir * |capA|
            else if (r >= ringCount - 3) capN = capA; // distal cap normal = +dir * capA
            for (int k = 0; k < SIDES; k++) {
                float ang = (float) (2.0 * Math.PI * k / SIDES);
                Vec3 radial = u.scale((float) Math.cos(ang)).add(v.scale((float) Math.sin(ang)));
                Vec3 pos = start.add(dir.scale(distAlong)).add(radial.scale(rf));
                Vec3 normal = radial.scale(rf).add(dir.scale(capN)).normalize();
                int[] ids = new int[] {s.idx(boneName), 0, 0, 0};
                float[] ws = new float[] {1f, 0f, 0f, 0f};
                if (roll) rollWeights(s, boneName, t, ids, ws);
                ringVerts[r][k] = b.addVertex(pos, normal, ids, ws);
            }
        }
        for (int r = 0; r < ringCount - 1; r++) {
            for (int k = 0; k < SIDES; k++) {
                int k2 = (k + 1) % SIDES;
                int a = ringVerts[r][k], bb = ringVerts[r][k2];
                int c = ringVerts[r + 1][k], d = ringVerts[r + 1][k2];
                // Outward winding: (u, v, dir) is right-handed.
                b.idx.add((short) a); b.idx.add((short) bb); b.idx.add((short) c);
                b.idx.add((short) bb); b.idx.add((short) d); b.idx.add((short) c);
            }
        }
    }

    private static void addSphere(Buffer b, Vec3 center, float radius, int[] ids, float[] ws, int lat, int lon) {
        int[][] grid = new int[lat + 1][lon];
        for (int i = 0; i <= lat; i++) {
            float phi = (float) (Math.PI * i / lat);
            float sp = (float) Math.sin(phi), cp = (float) Math.cos(phi);
            for (int j = 0; j < lon; j++) {
                float theta = (float) (2.0 * Math.PI * j / lon);
                Vec3 n = new Vec3(sp * (float) Math.cos(theta), cp, sp * (float) Math.sin(theta)).normalize();
                grid[i][j] = b.addVertex(center.add(n.scale(radius)), n, ids, ws);
            }
        }
        for (int i = 0; i < lat; i++) {
            for (int j = 0; j < lon; j++) {
                int j2 = (j + 1) % lon;
                int a = grid[i][j], bb = grid[i][j2];
                int c = grid[i + 1][j], d = grid[i + 1][j2];
                b.idx.add((short) a); b.idx.add((short) bb); b.idx.add((short) c);
                b.idx.add((short) bb); b.idx.add((short) d); b.idx.add((short) c);
            }
        }
    }
}
