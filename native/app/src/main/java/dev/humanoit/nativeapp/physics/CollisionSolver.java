package dev.humanoit.nativeapp.physics;

import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.anatomy.Skeleton;
import dev.humanoit.nativeapp.data.OsteologyData;
import dev.humanoit.nativeapp.math.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Stage (d): bone-paired capsule/SDF self-collision with near-zero bias.
 * Required separations: hand-to-torso, forearm-to-ribcage, thigh-to-pelvis, hand-to-leg.
 * Limbs are pushed out; torso proxies stay fixed. A small 2 mm bias keeps contact flush.
 */
public final class CollisionSolver {
    public static final float CONTACT_BIAS = 0.002f;
    public static final int ITERATIONS = 28;

    private CollisionSolver() {}

    public static final class Pair {
        public final Skeleton.Proxy mover;
        public final Skeleton.Proxy other;
        public final String kind;

        Pair(Skeleton.Proxy mover, Skeleton.Proxy other, String kind) {
            this.mover = mover;
            this.other = other;
            this.kind = kind;
        }
    }

    public static final class Contact {
        public Vec3 point = new Vec3();
        public Vec3 normal = new Vec3(0, 1, 0); // from other to mover
        public float depth; // pre-correction penetration depth, metres
        public String moverBone = "";
        public String kind = "";
    }

    public static List<Pair> pairs(Skeleton s) {
        List<Pair> list = new ArrayList<>();
        List<Skeleton.Proxy> torso = new ArrayList<>();
        List<Skeleton.Proxy> arms = new ArrayList<>();
        List<Skeleton.Proxy> hands = new ArrayList<>();
        List<Skeleton.Proxy> thighs = new ArrayList<>();
        for (Skeleton.Proxy p : s.proxies) {
            if (p.region.equals("torso")) torso.add(p);
            else if (p.region.equals("forearm")) arms.add(p);
            else if (p.region.equals("hand")) hands.add(p);
            else if (p.region.equals("thigh")) thighs.add(p);
        }
        for (Skeleton.Proxy hand : hands) {
            for (Skeleton.Proxy t : torso) list.add(new Pair(hand, t, "hand_torso"));
            for (Skeleton.Proxy th : thighs) list.add(new Pair(hand, th, "hand_leg"));
        }
        for (Skeleton.Proxy arm : arms) {
            for (Skeleton.Proxy t : torso) {
                if (t.name.equals("torso_ribcage") || t.name.equals("torso_upper")) {
                    list.add(new Pair(arm, t, "forearm_ribcage"));
                }
            }
        }
        for (Skeleton.Proxy thigh : thighs) {
            for (Skeleton.Proxy t : torso) {
                if (t.name.equals("torso_pelvis")) list.add(new Pair(thigh, t, "thigh_pelvis"));
            }
        }
        return list;
    }

    public static List<Contact> solve(Pose pose) {
        Skeleton s = pose.skeleton;
        List<Pair> pairs = pairs(s);
        List<Contact> contacts = new ArrayList<>();
        pose.recomputeFK();
        for (int iter = 0; iter < ITERATIONS; iter++) {
            boolean moved = false;
            for (Pair pair : pairs) {
                float[] info = capsuleOverlap(pose, pair);
                // info = [pa.xyz, pb.xyz, normal.xyz, depthPastBias, distance, radiusSum]
                if (info[9] <= 0f) continue;
                Vec3 normal = new Vec3(info[6], info[7], info[8]).normalize();
                Vec3 push = normal.scale(info[9]);
                int bone = s.idx(pair.mover.bone);
                pose.worldOffset[bone] = pose.worldOffset[bone].add(push);
                moved = true;
            }
            if (moved) pose.recomputeFK();
        }
        // Final surface contacts after projection. A pair is in contact when it is within
        // the 2 mm bias (or within a 1.5 mm flush tolerance of it).
        contacts.clear();
        for (Pair pair : pairs) {
            float[] raw = capsuleOverlapRaw(pose, pair);
            float geometricOverlap = raw[11] - raw[10];
            if (geometricOverlap < -0.0015f) continue;
            Contact c = new Contact();
            c.kind = pair.kind;
            c.moverBone = pair.mover.bone;
            c.depth = Math.max(0f, geometricOverlap);
            c.point = new Vec3(raw[0] + raw[6] * pair.mover.radius,
                    raw[1] + raw[7] * pair.mover.radius,
                    raw[2] + raw[8] * pair.mover.radius);
            c.normal = new Vec3(raw[6], raw[7], raw[8]).normalize();
            contacts.add(c);
        }
        pose.contactNormals = new Vec3[contacts.size()];
        pose.contactDepths = new float[contacts.size()];
        pose.lastContactPoint = new Vec3();
        pose.lastContactNormal = new Vec3(0, 1, 0);
        float deepest = 0f;
        for (int i = 0; i < contacts.size(); i++) {
            Contact c = contacts.get(i);
            pose.contactNormals[i] = c.normal;
            pose.contactDepths[i] = c.depth;
            if (c.depth >= deepest) {
                deepest = c.depth;
                pose.lastContactPoint = c.point;
                pose.lastContactNormal = c.normal;
            }
        }
        return contacts;
    }

    // Helpers kept for compatibility: return point + depth bracket.
    private static float[] overlap(Pose pose, Pair pair) {
        float[] info = capsuleOverlap(pose, pair);
        return new float[] {info[0], info[1], info[3], info[4], info[9]};
    }

    /** Returns [pa.xyz, pb.xyz, normal.xyz, overlap] where normal points from other to mover. */
    public static float[] capsuleOverlap(Pose pose, Pair pair) {
        return capsuleOverlapRaw(pose, pair);
    }

    public static float[] capsuleOverlapRaw(Pose pose, Pair pair) {
        Skeleton s = pose.skeleton;
        int ma = s.idx(pair.mover.bone), mb = s.idx(pair.mover.nextBone);
        int oa = s.idx(pair.other.bone), ob = s.idx(pair.other.nextBone);
        Vec3 mp0 = pose.jointPos[ma], mp1 = pose.jointPos[mb];
        Vec3 op0 = pose.jointPos[oa], op1 = pose.jointPos[ob];
        // The thigh proxy starts below the hip ball so the natural hip joint does not
        // self-collide with the pelvis at rest. The capsule still covers the whole thigh.
        if (pair.mover.region.equals("thigh")) mp0 = mp0.lerp(mp1, 0.35f);
        if (pair.other.region.equals("thigh")) op0 = op0.lerp(op1, 0.35f);
        float[] st = closestSegments(mp0, mp1, op0, op1);
        Vec3 pa = mp0.lerp(mp1, st[0]);
        Vec3 pb = op0.lerp(op1, st[1]);
        Vec3 diff = pa.sub(pb);
        float dist = diff.length();
        Vec3 normal;
        if (dist > 1e-7f) {
            normal = diff.scale(1f / dist);
        } else {
            float sg = mp0.x >= op0.x ? 1f : -1f;
            normal = new Vec3(sg, 0, 0);
        }
        float radiusSum = pair.mover.radius + pair.other.radius;
        float overlap = radiusSum - CONTACT_BIAS - dist; // positive means still penetrating past bias
        return new float[] {pa.x, pa.y, pa.z, pb.x, pb.y, pb.z,
                normal.x, normal.y, normal.z, overlap, dist, radiusSum};
    }

    /** Closest points between two capsules. Returns geometric overlap (radiusSum - distance). */
    public static float geometricOverlap(Pose pose, Pair pair) {
        float[] raw = capsuleOverlapRaw(pose, pair);
        return raw[11] - raw[10];
    }

    public static float[] closestSegments(Vec3 p1, Vec3 q1, Vec3 p2, Vec3 q2) {
        Vec3 d1 = q1.sub(p1), d2 = q2.sub(p2), r = p1.sub(p2);
        float a = d1.dot(d1), e = d2.dot(d2), f = d2.dot(r);
        float s, t;
        final float eps = 1e-9f;
        if (a <= eps && e <= eps) {
            s = 0f; t = 0f;
        } else if (a <= eps) {
            s = 0f; t = Vec3.clamp(f / e, 0f, 1f);
        } else {
            float c = d1.dot(r);
            if (e <= eps) {
                t = 0f; s = Vec3.clamp(-c / a, 0f, 1f);
            } else {
                float b = d1.dot(d2);
                float denom = a * e - b * b;
                s = denom != 0f ? Vec3.clamp((b * f - c * e) / denom, 0f, 1f) : 0f;
                t = (b * s + f) / e;
                if (t < 0f) {
                    t = 0f; s = Vec3.clamp(-c / a, 0f, 1f);
                } else if (t > 1f) {
                    t = 1f; s = Vec3.clamp((b - c) / a, 0f, 1f);
                }
            }
        }
        if (!Float.isFinite(s)) s = 0f;
        if (!Float.isFinite(t)) t = 0f;
        return new float[] {s, t};
    }

    /** Tangential friction helper used by the collision stage. */
    public static float frictionSlip(float tangentialSpeed, float normalForceN, float dt) {
        return SkinLayerModel.tangentialSlip(tangentialSpeed, normalForceN, dt,
                OsteologyData.FRICTION_STATIC, OsteologyData.FRICTION_KINETIC);
    }
}
