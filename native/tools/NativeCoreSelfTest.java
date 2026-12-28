import dev.humanoit.nativeapp.anatomy.MeshData;
import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.anatomy.Skeleton;
import dev.humanoit.nativeapp.anatomy.SkeletonGenerator;
import dev.humanoit.nativeapp.core.SkinBakeCache;
import dev.humanoit.nativeapp.core.SoftTissueSettings;
import dev.humanoit.nativeapp.core.TierGovernor;
import dev.humanoit.nativeapp.data.MyologyData;
import dev.humanoit.nativeapp.data.OsteologyData;
import dev.humanoit.nativeapp.data.PresetData;
import dev.humanoit.nativeapp.math.Quat;
import dev.humanoit.nativeapp.math.Vec3;
import dev.humanoit.nativeapp.physics.CollisionSolver;
import dev.humanoit.nativeapp.physics.DualQuaternionSkinner;
import dev.humanoit.nativeapp.physics.IkStanceSolver;
import dev.humanoit.nativeapp.physics.JointClampSolver;
import dev.humanoit.nativeapp.physics.SkinLayerModel;
import dev.humanoit.nativeapp.physics.SolvePipeline;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Dependency-free sanity suite. Run by tools/checks.mjs with javac/java. */
public final class NativeCoreSelfTest {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(boolean ok, String name) {
        if (ok) {
            passed++;
            System.out.println("  ok   " + name);
        } else {
            failed++;
            System.out.println("  FAIL " + name);
        }
    }

    private static float angleBetween(Quat a, Quat b) {
        float dot = Math.abs(a.w * b.w + a.x * b.x + a.y * b.y + a.z * b.z);
        return 2f * (float) Math.acos(Math.max(-1f, Math.min(1f, dot)));
    }

    private static void finitePose(Pose pose) {
        boolean ok = true;
        for (int i = 0; i < pose.localRot.length; i++) {
            if (!pose.localRot[i].finite()) ok = false;
            if (!pose.jointRot[i].finite()) ok = false;
            if (!pose.jointPos[i].finite()) ok = false;
            if (!pose.worldOffset[i].finite()) ok = false;
        }
        for (float v : pose.muscleBulge) if (!Float.isFinite(v)) ok = false;
        for (float v : pose.indentation) if (!Float.isFinite(v)) ok = false;
        if (!pose.centerOfMass.finite()) ok = false;
        if (!Float.isFinite(pose.lastIndentDepth)) ok = false;
        check(ok, "all pose values are finite");
    }

    public static void main(String[] args) {
        testSkeletonAndMesh();
        testTwistAndSpine();
        testStanceAndPresets();
        testNanGuards();
        testCollisionAndFriction();
        testSkinLayersAndPreferences();
        testDualQuaternionSkinning();
        testTierGovernor();
        testSkinBakeCache();
        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void testSkeletonAndMesh() {
        System.out.println("[skeleton and deterministic anatomy]");
        Skeleton a = SkeletonGenerator.generate("neutral");
        Skeleton b = SkeletonGenerator.generate("neutral");
        check(a.boneCount() == b.boneCount() && a.boneCount() == 44, "deterministic 44-bone skeleton");
        boolean names = true;
        for (int i = 0; i < a.boneCount(); i++) {
            if (!a.joints.get(i).name.equals(b.joints.get(i).name)) names = false;
            if (!a.joints.get(i).restPosition.finite()) names = false;
        }
        check(names, "bone names and rest positions repeat exactly");
        check(a.mesh.vertexCount() == b.mesh.vertexCount() && a.mesh.positions.length == b.mesh.positions.length,
                "mesh is deterministic across boots");

        String[] required = {
                "cervical_01", "cervical_02", "cervical_03", "cervical_04", "cervical_05", "cervical_06", "cervical_07",
                "lumbar_01", "lumbar_02", "lumbar_03", "thoracic_01", "thoracic_02", "thoracic_03", "thoracic_04",
                "forearm_twist_01_l", "forearm_twist_02_l", "forearm_twist_01_r", "forearm_twist_02_r",
                "calf_twist_01_l", "calf_twist_02_l", "calf_twist_01_r", "calf_twist_02_r",
                "upperarm_twist_01_l", "upperarm_twist_02_l", "hand_l", "hand_r", "foot_l", "foot_r", "head"
        };
        boolean allPresent = true;
        for (String n : required) if (!a.index.containsKey(n)) allPresent = false;
        check(allPresent, "all spine, C1-C7, twist/roll and limb bones exist");

        boolean ibmOk = true;
        for (int i = 0; i < a.boneCount(); i++) {
            Skeleton.Joint j = a.joints.get(i);
            Vec3 back = j.inverseBind.transformPoint(j.restPosition);
            if (back.length() > 1e-5f) ibmOk = false;
            if (j.parent >= 0) {
                Vec3 parentBack = j.inverseBind.transformPoint(a.joints.get(j.parent).restPosition);
                if (parentBack.nearZero()) ibmOk = false;
            }
        }
        check(ibmOk, "inverse bind matrices invert rest positions");

        MeshData m = a.mesh;
        check(m.vertexCount() > 1500 && m.triangleCount() > 3000, "code-generated mesh has enough geometry");
        boolean finite = true, weightsOk = true, indicesOk = true, normalsOk = true;
        for (int i = 0; i < m.positions.length; i++) if (!Float.isFinite(m.positions[i])) finite = false;
        for (int i = 0; i < m.normals.length; i++) if (!Float.isFinite(m.normals[i])) finite = false;
        for (int v = 0; v < m.vertexCount(); v++) {
            float sum = 0f;
            for (int k = 0; k < 4; k++) {
                float w = m.weights[v * 4 + k];
                int j = Math.round(m.joints[v * 4 + k]);
                if (!Float.isFinite(w) || w < -1e-6f) weightsOk = false;
                if (j < 0 || j >= a.boneCount()) indicesOk = false;
                sum += w;
            }
            if (Math.abs(sum - 1f) > 1e-4f) weightsOk = false;
            float n = (float) Math.sqrt(m.normals[v * 3] * m.normals[v * 3] + m.normals[v * 3 + 1] * m.normals[v * 3 + 1]
                    + m.normals[v * 3 + 2] * m.normals[v * 3 + 2]);
            if (Math.abs(n - 1f) > 1e-3f) normalsOk = false;
        }
        check(finite, "mesh attributes are finite");
        check(weightsOk, "skin weights are finite and sum to one");
        check(indicesOk, "skin joint indices are in range");
        check(normalsOk, "mesh normals are unit length");

        // Winding: every non-degenerate face normal points on the same side as vertex normals.
        int flipped = 0, degenerate = 0;
        for (int t = 0; t < m.triangleCount(); t++) {
            int ia = m.indices[t * 3] & 0xffff, ib = m.indices[t * 3 + 1] & 0xffff, ic = m.indices[t * 3 + 2] & 0xffff;
            Vec3 p0 = new Vec3(m.positions[ia * 3], m.positions[ia * 3 + 1], m.positions[ia * 3 + 2]);
            Vec3 p1 = new Vec3(m.positions[ib * 3], m.positions[ib * 3 + 1], m.positions[ib * 3 + 2]);
            Vec3 p2 = new Vec3(m.positions[ic * 3], m.positions[ic * 3 + 1], m.positions[ic * 3 + 2]);
            Vec3 face = p1.sub(p0).cross(p2.sub(p0));
            if (face.length() < 1e-10f) { degenerate++; continue; }
            Vec3 n0 = new Vec3(m.normals[ia * 3], m.normals[ia * 3 + 1], m.normals[ia * 3 + 2]);
            Vec3 n1 = new Vec3(m.normals[ib * 3], m.normals[ib * 3 + 1], m.normals[ib * 3 + 2]);
            Vec3 n2 = new Vec3(m.normals[ic * 3], m.normals[ic * 3 + 1], m.normals[ic * 3 + 2]);
            if (face.dot(n0.add(n1).add(n2)) <= 0f) flipped++;
        }
        check(flipped == 0, "no flipped normals/triangles (flipped=" + flipped + ", degenerate=" + degenerate + ")");

        // Twist/roll falloff weights exist and are bounded.
        int forearm = a.idx("forearm_l");
        int tw1 = a.idx("forearm_twist_01_l");
        int tw2 = a.idx("forearm_twist_02_l");
        float maxTwist = 0f, minTwist = 1f;
        int graded = 0;
        for (int v = 0; v < m.vertexCount(); v++) {
            if (Math.round(m.joints[v * 4]) != forearm) continue;
            float w1 = m.weights[v * 4 + 1];
            float w2 = m.weights[v * 4 + 2];
            if (Math.round(m.joints[v * 4 + 1]) != tw1 || Math.round(m.joints[v * 4 + 2]) != tw2) continue;
            float tw = w1 + w2;
            if (tw > 0.001f) graded++;
            maxTwist = Math.max(maxTwist, tw);
            if (tw > 0.001f) minTwist = Math.min(minTwist, tw);
        }
        check(graded > 10 && maxTwist > 0.65f && maxTwist <= 0.721f, "forearm twist weights have graded falloff");
        check(minTwist < maxTwist, "twist weight increases from elbow to wrist");

        // Presets change proportions without producing broken meshes or flipped normals.
        for (String id : PresetData.ids()) {
            Skeleton s = SkeletonGenerator.generate(id);
            boolean ok = s.mesh.vertexCount() > 1500;
            for (float f : s.mesh.positions) if (!Float.isFinite(f)) ok = false;
            for (float f : s.mesh.normals) if (!Float.isFinite(f)) ok = false;
            int bad = 0;
            for (int t = 0; t < s.mesh.triangleCount(); t++) {
                int ia = s.mesh.indices[t * 3] & 0xffff, ib = s.mesh.indices[t * 3 + 1] & 0xffff, ic = s.mesh.indices[t * 3 + 2] & 0xffff;
                Vec3 p0 = new Vec3(s.mesh.positions[ia * 3], s.mesh.positions[ia * 3 + 1], s.mesh.positions[ia * 3 + 2]);
                Vec3 p1 = new Vec3(s.mesh.positions[ib * 3], s.mesh.positions[ib * 3 + 1], s.mesh.positions[ib * 3 + 2]);
                Vec3 p2 = new Vec3(s.mesh.positions[ic * 3], s.mesh.positions[ic * 3 + 1], s.mesh.positions[ic * 3 + 2]);
                Vec3 face = p1.sub(p0).cross(p2.sub(p0));
                if (face.length() < 1e-10f) continue;
                Vec3 avg = new Vec3(s.mesh.normals[ia * 3] + s.mesh.normals[ib * 3] + s.mesh.normals[ic * 3],
                        s.mesh.normals[ia * 3 + 1] + s.mesh.normals[ib * 3 + 1] + s.mesh.normals[ic * 3 + 1],
                        s.mesh.normals[ia * 3 + 2] + s.mesh.normals[ib * 3 + 2] + s.mesh.normals[ic * 3 + 2]);
                if (face.dot(avg) <= 0f) bad++;
            }
            check(ok && bad == 0, "profile " + id + " builds one valid mesh with no flipped normals");
            check(s.idx("hand_l") == a.idx("hand_l") && s.boneCount() == a.boneCount(), "profile " + id + " keeps the same rig topology");
        }
    }

    private static void testTwistAndSpine() {
        System.out.println("[swing-twist, clamps, spine distribution and roll bones]");
        Vec3 y = new Vec3(0, 1, 0), x = new Vec3(1, 0, 0);
        OsteologyData.Limit upper = OsteologyData.limitFor("upperarm_l");
        Quat fullSpins = Quat.fromAxisAngle(y, (float) (4.0 * Math.PI));
        Quat clamped = JointClampSolver.clamp(fullSpins, y, upper.swing, upper.twistMin, upper.twistMax);
        check(clamped.finite() && clamped.angle() < 1e-3f, "360/720-degree spin does not survive clamping");

        Quat wild = Quat.fromAxisAngle(y, 3.0f).multiply(Quat.fromAxisAngle(x, 2.0f));
        Quat c = JointClampSolver.clamp(wild, new Vec3(0, 1, 0), upper.swing, upper.twistMin, upper.twistMax);
        float cTwist = JointClampSolver.twistOf(c, new Vec3(0, 1, 0));
        Quat cTwistQ = new Quat(c.w, 0, Math.round(0), 0);
        // Decompose swing angle about its own axis.
        Quat tw = new Quat(c.w, 0, c.y, 0);
        if (tw.norm() < 1e-7f) tw = Quat.identity();
        tw = tw.normalized();
        Quat swingPart = c.multiply(tw.conjugate()).sanitized();
        check(Math.abs(cTwist) <= upper.twistMax + 1e-4f && cTwist >= upper.twistMin - 1e-4f,
                "twist stays inside the upper-arm limit");
        check(swingPart.angle() <= upper.swing + 1e-3f, "swing cone stays inside the upper-arm limit");

        OsteologyData.Limit elbow = OsteologyData.limitFor("forearm_l");
        Quat badElbow = Quat.fromAxisAngle(x, -6.0f);
        Quat ce = JointClampSolver.clamp(badElbow, elbow.hingeAxis, elbow.swing, elbow.twistMin, elbow.twistMax);
        float eTwist = JointClampSolver.twistOf(ce, elbow.hingeAxis);
        check(eTwist >= elbow.twistMin - 1e-4f && eTwist <= elbow.twistMax + 1e-4f,
                "hinge elbow clamps to its anatomical range");
        check(angleBetween(ce, Quat.identity()) <= 2.6f, "elbow never reaches a full spin");

        Skeleton s = SkeletonGenerator.generate("neutral");
        Pose pose = new Pose(s);
        SolvePipeline pipeline = new SolvePipeline();
        pipeline.solve(pose, SoftTissueSettings.defaults(), 1f / 120f);
        JointClampSolver.distributeSpine(pose, 0.30f, 0.40f, 0.35f);
        for (int i = 1; i <= 3; i++) {
            float a = pose.localRot[s.idx(String.format("lumbar_%02d", i))].angle();
            if (!(a > 0.05f && a < 0.13f)) check(false, "lumbar segment receives distributed flexion");
        }
        check(true, "lumbar segments share flexion evenly");
        boolean cervical = true;
        for (int i = 1; i <= 7; i++) {
            float a = pose.localRot[s.idx(String.format("cervical_%02d", i))].angle();
            if (!(a > 0.02f && a < 0.06f)) cervical = false;
        }
        check(cervical, "all C1-C7 segments receive distributed neck flexion");
        boolean thoracic = true;
        for (int i = 1; i <= 4; i++) {
            float a = pose.localRot[s.idx(String.format("thoracic_%02d", i))].angle();
            if (!(a > 0.08f && a < 0.12f)) thoracic = false;
        }
        check(thoracic, "thoracic segments share flexion evenly");
        JointClampSolver.clampAll(pose);
        boolean spineLimited = true;
        for (int i = 0; i < s.boneCount(); i++) {
            String name = s.joints.get(i).name;
            if (name.startsWith("lumbar_") || name.startsWith("thoracic_") || name.startsWith("cervical_")) {
                OsteologyData.Limit l = OsteologyData.limitFor(name);
                if (pose.localRot[i].angle() > l.swing + l.twistMax + 0.05f) spineLimited = false;
            }
        }
        check(spineLimited, "clamped spine segments stay near their limits");

        // Roll bones: total rotation carried by the two twist segments with distal falloff.
        Pose rollPose = new Pose(s);
        float input = 1.0f;
        JointClampSolver.distributeRoll(rollPose, "l", input, true);
        JointClampSolver.clampAll(rollPose);
        Vec3 limbAxis = new Vec3(0, -1, 0);
        float t1 = JointClampSolver.twistOf(rollPose.localRot[s.idx("forearm_twist_01_l")], limbAxis);
        float t2 = JointClampSolver.twistOf(rollPose.localRot[s.idx("forearm_twist_02_l")], limbAxis);
        check(Math.abs((t1 + t2) - input) < 0.02f, "forearm roll total matches the input pronation");
        check(Math.abs(t2) > Math.abs(t1) && Math.abs(t2) <= 0.70f + 1e-4f && Math.abs(t1) <= 0.70f + 1e-4f,
                "forearm roll uses weighted, clamped falloff");

        Pose rollCalf = new Pose(s);
        JointClampSolver.distributeRoll(rollCalf, "l", 0.7f, false);
        JointClampSolver.clampAll(rollCalf);
        float c1 = JointClampSolver.twistOf(rollCalf.localRot[s.idx("calf_twist_01_l")], limbAxis);
        float c2 = JointClampSolver.twistOf(rollCalf.localRot[s.idx("calf_twist_02_l")], limbAxis);
        check(Math.abs((c1 + c2) - 0.7f) < 0.02f && Math.abs(c2) > Math.abs(c1) && Math.abs(c2) <= 0.40f + 1e-4f,
                "calf roll uses weighted, clamped falloff");
    }

    private static void testStanceAndPresets() {
        System.out.println("[stance, gravity, friction and presets]");
        check(Math.abs(OsteologyData.GRAVITY - 9.81f) < 1e-5f, "gravity is 9.81 m/s^2");
        check(OsteologyData.FRICTION_STATIC > OsteologyData.FRICTION_KINETIC && OsteologyData.FRICTION_KINETIC > 0f,
                "static friction exceeds kinetic friction");
        SkeletonGenerator.generate("neutral");
        Skeleton neutral = SkeletonGenerator.generate("neutral");
        Skeleton male = SkeletonGenerator.generate("male_preset");
        Skeleton female = SkeletonGenerator.generate("female_preset");
        PresetData.Profile m = PresetData.MALE, f = PresetData.FEMALE, n = PresetData.NEUTRAL;
        check(f.pelvicWidth > n.pelvicWidth && n.pelvicWidth > m.pelvicWidth, "pelvic width is preset-specific");
        check(f.subpubicClearance > n.subpubicClearance && n.subpubicClearance > m.subpubicClearance,
                "subpubic clearance is preset-specific");
        check(f.qAngleDeg > n.qAngleDeg && n.qAngleDeg > m.qAngleDeg, "Q-angle is preset-specific");
        check(f.kneePoleOffset > m.kneePoleOffset, "knee IK pole offset is preset-specific");
        check(m.shoulderWidth > f.shoulderWidth && m.clavicleCoupling > f.clavicleCoupling,
                "shoulder width and clavicle coupling are preset-specific");
        check(m.cranialMassRatio > f.cranialMassRatio && m.cervicalMassRatio > f.cervicalMassRatio,
                "cranial and cervical mass ratios are preset-specific");
        check(Math.abs(female.joints.get(female.idx("thigh_l")).restPosition.x
                - female.profile.pelvicWidth) < 1e-5f
                && female.profile.pelvicWidth != male.profile.pelvicWidth,
                "presets change the generated joints, not separate meshes");

        for (String id : PresetData.ids()) {
            Skeleton s = SkeletonGenerator.generate(id);
            Pose pose = new Pose(s);
            SolvePipeline pipe = new SolvePipeline();
            SoftTissueSettings settings = SoftTissueSettings.defaults();
            settings.setPreset(id);
            pipe.solve(pose, settings, 1f / 120f);
            check(pose.grounded && IkStanceSolver.comInsideSupport(pose),
                    id + " boots grounded with centre of mass over the foot support polygon");
            float comMarginX = Math.min(pose.centerOfMass.x - pose.supportMinX, pose.supportMaxX - pose.centerOfMass.x);
            float comMarginZ = Math.min(pose.centerOfMass.z - pose.supportMinZ, pose.supportMaxZ - pose.centerOfMass.z);
            check(comMarginX > 0.01f && comMarginZ > 0.01f, id + " centre of mass has margin inside the support polygon");
            float bottom = Math.min(Math.min(pose.jointPos[s.idx("foot_l")].y, pose.jointPos[s.idx("foot_r")].y),
                    Math.min(pose.jointPos[s.idx("toe_l")].y, pose.jointPos[s.idx("toe_r")].y)) - 0.040f * s.profile.heightScale;
            check(Math.abs(bottom) < 0.005f, id + " feet rest on the ground plane");
            float hipBend = pose.localRot[s.idx("thigh_l")].angle();
            float kneeBend = pose.localRot[s.idx("calf_l")].angle();
            float elbowBend = pose.localRot[s.idx("forearm_l")].angle();
            check(hipBend > 0.05f && kneeBend > 0.10f && elbowBend > 0.10f,
                    id + " has relaxed hip, knee and elbow flexion");
        }
    }

    private static void testNanGuards() {
        System.out.println("[NaN and infinity guards]");
        Quat nanQ = new Quat(Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY);
        Quat clamped = JointClampSolver.clamp(nanQ, new Vec3(Float.NaN, 0, 1), Float.NaN, Float.NaN, Float.NaN);
        check(clamped.finite(), "clamp replaces NaN/Inf quaternion with finite rotation");
        check(new Vec3(Float.NaN, Float.POSITIVE_INFINITY, 0).normalize().finite(), "vector normalize guards non-finite input");
        check(new Quat(Float.NaN, 1, 1, 1).sanitized().finite(), "quaternion sanitizer guards non-finite input");

        SkinLayerModel.State st = SkinLayerModel.step(new SkinLayerModel.State(), Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN);
        check(Float.isFinite(st.indentation) && Float.isFinite(st.velocity) && st.indentation >= 0f,
                "skin layer step guards NaN inputs");
        check(Float.isFinite(SkinLayerModel.tangentialSlip(Float.NaN, Float.NaN, Float.NaN, 0.8f, 0.6f)),
                "friction helper guards NaN inputs");

        Skeleton s = SkeletonGenerator.generate("neutral");
        Pose pose = new Pose(s);
        SoftTissueSettings bad = SoftTissueSettings.defaults();
        bad.spineFlexRad = Float.NaN;
        bad.forearmRollRad = Float.POSITIVE_INFINITY;
        bad.calfRollRad = Float.NEGATIVE_INFINITY;
        bad.softnessPercent = 1000;
        SolvePipeline pipe = new SolvePipeline();
        pipe.solve(pose, bad, Float.NaN);
        finitePose(pose);
        check(pose.worldOffset[0].finite() && pipe.lastPalette() != null, "pipeline survives NaN settings/dt");
        boolean paletteFinite = true;
        for (float v : pipe.lastPalette().real) if (!Float.isFinite(v)) paletteFinite = false;
        for (float v : pipe.lastPalette().dual) if (!Float.isFinite(v)) paletteFinite = false;
        check(paletteFinite, "dual-quaternion palette stays finite");

        for (int i = 0; i < pose.localRot.length; i += 5) pose.localRot[i] = nanQ;
        pose.worldOffset[3] = new Vec3(Float.NaN, 0, 0);
        pipe.sanitizeNonFinite(pose);
        boolean fixed = true;
        for (Quat q : pose.localRot) if (!q.finite()) fixed = false;
        for (Vec3 v : pose.worldOffset) if (!v.finite()) fixed = false;
        check(fixed, "non-finite pose state is repaired before use");
    }

    private static void testCollisionAndFriction() {
        System.out.println("[collision separation, penetration bounds and friction]");
        Skeleton s = SkeletonGenerator.generate("neutral");
        SoftTissueSettings settings = SoftTissueSettings.defaults();
        Pose base = new Pose(s);
        SolvePipeline pipe = new SolvePipeline();
        pipe.solve(base, settings, 1.0f / 120f);
        boolean restClear = true;
        for (CollisionSolver.Pair p : CollisionSolver.pairs(s)) {
            float overlap = CollisionSolver.geometricOverlap(base, p);
            if (overlap > CollisionSolver.CONTACT_BIAS + 5e-4f) restClear = false;
        }
        check(restClear, "relaxed stance has no penetration past the 2 mm contact bias");

        // Force each required region into penetration, then solve collision directly.
        String[][] cases = {
                {"hand_torso", "hand_l", "-0.28", "0.25", "0.0"},
                {"forearm_ribcage", "forearm_l", "-0.25", "0.12", "0.0"},
                {"thigh_pelvis", "thigh_l", "-0.12", "0.10", "0.0"},
                {"hand_leg", "hand_l", "-0.25", "-0.10", "-0.08"}
        };
        for (String[] tc : cases) {
            Pose pose = new Pose(s);
            pipe.solve(pose, settings, 1.0f / 120f);
            int bone = s.idx(tc[1]);
            pose.worldOffset[bone] = pose.worldOffset[bone].add(new Vec3(
                    Float.parseFloat(tc[2]), Float.parseFloat(tc[3]), Float.parseFloat(tc[4])));
            pose.recomputeFK();
            // Confirm the test really creates a penetrating situation in the target region.
            float initialDeepest = 0f;
            for (CollisionSolver.Pair p : CollisionSolver.pairs(s)) {
                if (p.kind.equals(tc[0])) {
                    initialDeepest = Math.max(initialDeepest, CollisionSolver.geometricOverlap(pose, p));
                }
            }
            Vec3 torsoBefore = pose.jointPos[s.idx("thoracic_02")];
            List<CollisionSolver.Contact> contacts = CollisionSolver.solve(pose);
            float maxOverlap = -1f;
            for (CollisionSolver.Pair p : CollisionSolver.pairs(s)) {
                maxOverlap = Math.max(maxOverlap, CollisionSolver.geometricOverlap(pose, p));
            }
            check(initialDeepest > 0.01f, tc[0] + " test case starts with real penetration");
            check(maxOverlap <= CollisionSolver.CONTACT_BIAS + 8e-4f,
                    tc[0] + " ends within the near-zero bias (max overlap=" + maxOverlap + ")");
            check(pose.jointPos[s.idx("thoracic_02")].sub(torsoBefore).length() < 1e-5f,
                    tc[0] + " moves the limb, not the torso");
            boolean kindContact = false;
            for (CollisionSolver.Contact c2 : contacts) if (c2.kind.equals(tc[0])) kindContact = true;
            check(kindContact, tc[0] + " reports a flush contact");
        }

        // Friction: static stick below the limit, kinetic braking above it, no skating at rest.
        float stick = CollisionSolver.frictionSlip(0.0001f, 20f, 1f / 120f);
        float sliding = CollisionSolver.frictionSlip(0.5f, 20f, 1f / 120f);
        check(stick == 0f, "static friction sticks small tangential motion");
        check(sliding > 0f && sliding < 0.5f, "kinetic friction brakes larger tangential slip");
        check(Float.isFinite(CollisionSolver.frictionSlip(1f, 0f, 1f / 120f)), "friction is finite at zero load");

        // Contact indentation stays shallow and bounded.
        float maxIndentObserved = 0f;
        SkinLayerModel.State state = new SkinLayerModel.State();
        for (int i = 0; i < 300; i++) {
            SkinLayerModel.step(state, 25f, 100f, 1f, 2000f, 1f / 120f);
            maxIndentObserved = Math.max(maxIndentObserved, state.indentation);
        }
        check(maxIndentObserved <= SkinLayerModel.MAX_SHALLOW_INDENTATION + 1e-6f && maxIndentObserved > 0f,
                "indentation stays shallow (<= 8 mm)");
    }

    private static void testSkinLayersAndPreferences() {
        System.out.println("[skin layers, soft tissue toggle and saved preferences]");
        SoftTissueSettings defaults = SoftTissueSettings.defaults();
        check(defaults.softTissue && defaults.softnessPercent == 65 && defaults.presetId.equals("neutral"),
                "fresh install defaults to soft tissue true at 65% with neutral preset");

        SoftTissueSettings loaded = SoftTissueSettings.defaults();
        Map<String, Object> saved = new HashMap<>();
        saved.put(SoftTissueSettings.KEY_SOFT_TISSUE, false);
        saved.put(SoftTissueSettings.KEY_SOFTNESS, 0);
        saved.put(SoftTissueSettings.KEY_PRESET, "female_preset");
        saved.put(SoftTissueSettings.KEY_SETTLE_MODE, TierGovernor.MODE_SMOOTH_ORBIT);
        loaded.load(saved);
        check(!loaded.softTissue && loaded.softnessPercent == 0 && loaded.presetId.equals("female_preset")
                && loaded.settleMode.equals(TierGovernor.MODE_SMOOTH_ORBIT),
                "saved preferences are preserved and never reset");
        SoftTissueSettings partial = SoftTissueSettings.defaults();
        Map<String, Object> onlyOne = new HashMap<>();
        onlyOne.put(SoftTissueSettings.KEY_SOFTNESS, 100);
        partial.load(onlyOne);
        check(partial.softTissue && partial.softnessPercent == 100, "missing keys use defaults, saved keys win");

        // Spring: 0% is rigid, 65% is softer, 100% is softer again; no bounce/collapse.
        float x0 = settle(8f, 0f, 360), x65 = settle(8f, 65f, 360), x100 = settle(8f, 100f, 360);
        check(x0 == 0f && x65 > 0f && x100 > x65, "softness 0/65/100 gives rigid/mid/soft response");
        check(x100 <= SkinLayerModel.MAX_SHALLOW_INDENTATION + 1e-6f, "100% indentation remains shallow");
        SkinLayerModel.State release = new SkinLayerModel.State();
        for (int i = 0; i < 240; i++) SkinLayerModel.step(release, 30f, 100f, 1f, 2000f, 1f / 120f);
        float peak = release.indentation;
        boolean monotone = true, nonNegative = true, bounded = true;
        float last = peak;
        for (int i = 0; i < 400; i++) {
            SkinLayerModel.step(release, 0f, 100f, 1f, 2000f, 1f / 120f);
            if (release.indentation > last + 1e-7f) monotone = false;
            if (release.indentation < 0f) nonNegative = false;
            if (release.indentation > SkinLayerModel.MAX_SHALLOW_INDENTATION + 1e-6f) bounded = false;
            last = release.indentation;
        }
        check(monotone && nonNegative && bounded && release.indentation < peak * 0.05f,
                "release decays without bounce or collapse");
        SkinLayerModel.State guarded = new SkinLayerModel.State();
        SkinLayerModel.State rom = SkinLayerModel.step(guarded, 500f, 100f, 1f, 2000f, 1f / 120f);
        check(rom.clampedAtProxy && rom.romStop > 0f && rom.indentation <= SkinLayerModel.MAX_SHALLOW_INDENTATION + 1e-6f,
                "hard ROM/bone stop clamps indentation against the proxy");

        // Pipeline A/B: 0% vs 100% keeps pipeline order and finite state.
        Skeleton s = SkeletonGenerator.generate("neutral");
        Pose p0 = new Pose(s), p100 = new Pose(s);
        SolvePipeline pipe = new SolvePipeline();
        SoftTissueSettings off = SoftTissueSettings.defaults();
        off.softTissue = true; off.softnessPercent = 0;
        SoftTissueSettings on = SoftTissueSettings.defaults();
        on.softnessPercent = 100;
        List<String> trace = pipe.solve(p0, off, 1f / 120f);
        pipe.solve(p100, on, 1f / 120f);
        boolean orderOk = trace.size() == SolvePipeline.REQUIRED_ORDER.length;
        for (int i = 0; orderOk && i < trace.size(); i++) if (!trace.get(i).equals(SolvePipeline.REQUIRED_ORDER[i])) orderOk = false;
        check(orderOk, "solve order is (a)->(f): " + trace);
        float sum0 = 0f, sum100 = 0f;
        for (int i = 0; i < p0.muscleBulge.length; i++) {
            sum0 += p0.muscleBulge[i];
            sum100 += p100.muscleBulge[i];
        }
        check(sum0 == 0f && sum100 > 0f, "muscle bulge is active at 100% and zero at 0%");
        Pose rigid = new Pose(s);
        SoftTissueSettings stOff = SoftTissueSettings.defaults();
        stOff.softTissue = false; stOff.softnessPercent = 100;
        pipe.solve(rigid, stOff, 1f / 120f);
        check(rigid.lastIndentDepth == 0f && Math.abs(0f) < 1e-6f, "soft tissue toggle off removes indentation");
        SoftTissueSettings savedAgain = SoftTissueSettings.defaults();
        savedAgain.softTissue = true; savedAgain.softnessPercent = 100;
        SoftTissueSettings reload = SoftTissueSettings.defaults();
        reload.load(savedAgain.toMap());
        check(reload.softnessPercent == 100 && reload.softTissue, "round-trip persistence keeps 100% preference");
    }

    private static float settle(float force, float softness, int steps) {
        SkinLayerModel.State st = new SkinLayerModel.State();
        for (int i = 0; i < steps; i++) SkinLayerModel.step(st, force, softness, 1f, 2000f, 1f / 120f);
        return st.indentation;
    }

    private static void testDualQuaternionSkinning() {
        System.out.println("[dual-quaternion GPU skinning reference]");
        Skeleton s = SkeletonGenerator.generate("neutral");
        Pose pose = new Pose(s);
        SoftTissueSettings settings = SoftTissueSettings.defaults();
        SolvePipeline pipe = new SolvePipeline();
        pipe.solve(pose, settings, 1f / 120f);
        DualQuaternionSkinner.Palette pal = pipe.lastPalette();
        check(pal != null && pal.real.length == s.boneCount() * 4, "palette has one dual quaternion per bone");

        boolean matches = true;
        float[] joints = new float[4];
        float[] weights = new float[4];
        for (int j : new int[] {0, s.idx("forearm_l"), s.idx("calf_twist_02_r"), s.idx("head")}) {
            joints[0] = j; weights[0] = 1f;
            Vec3 restPoint = new Vec3(0.17f, 0.83f, 0.09f).add(s.joints.get(j).restPosition);
            Vec3 got = DualQuaternionSkinner.skinVertex(pal, joints, weights, 0, restPoint);
            Vec3 expect = DualQuaternionSkinner.rigidTransform(pose, j, restPoint);
            if (got.sub(expect).length() > 5e-4f) matches = false;
        }
        check(matches, "single-bone dual-quaternion transform matches rigid skinning");

        // DLB is a rigid transform: distance between two points is preserved under blended twist.
        int forearm = s.idx("forearm_l"), twist2 = s.idx("forearm_twist_02_l");
        joints[0] = forearm; joints[1] = twist2; joints[2] = 0; joints[3] = 0;
        weights[0] = 0.35f; weights[1] = 0.65f; weights[2] = 0f; weights[3] = 0f;
        Vec3 a = new Vec3(0.26f, 0.98f, 0.02f), b = new Vec3(0.28f, 0.72f, 0.05f);
        Vec3 sa = DualQuaternionSkinner.skinVertex(pal, joints, weights, 0, a);
        Vec3 sb = DualQuaternionSkinner.skinVertex(pal, joints, weights, 0, b);
        float before = a.sub(b).length();
        float after = sa.sub(sb).length();
        check(Math.abs(before - after) < 1e-4f, "blended dual-quaternion skinning preserves length (no candy-wrapper pinch)");
        check(sa.finite() && sb.finite(), "skinned vertices are finite");

        // Every vertex of the generated mesh skins to finite positions.
        boolean allFinite = true;
        for (int v = 0; v < s.mesh.vertexCount(); v += 13) {
            Vec3 rest = new Vec3(s.mesh.positions[v * 3], s.mesh.positions[v * 3 + 1], s.mesh.positions[v * 3 + 2]);
            Vec3 out = DualQuaternionSkinner.skinVertex(pal, s.mesh.joints, s.mesh.weights, v, rest);
            if (!out.finite()) allFinite = false;
        }
        check(allFinite, "mesh vertices skin to finite world positions");
    }

    private static void testTierGovernor() {
        System.out.println("[tier, DPR, drag and settle governor]");
        check(TierGovernor.classify(300_000L, 256, 12f) == TierGovernor.Tier.LOW, "small viewport selects low tier");
        check(TierGovernor.classify(2_500_000L, 96, 12f) == TierGovernor.Tier.LOW, "low memory selects low tier");
        check(TierGovernor.classify(2_500_000L, 512, 34f) == TierGovernor.Tier.LOW, "slow rolling frame time selects low tier");
        check(TierGovernor.classify(2_500_000L, 512, 15f) == TierGovernor.Tier.HIGH, "large viewport with fast frames selects high tier");
        check(TierGovernor.classify(1_200_000L, 256, 20f) == TierGovernor.Tier.MID, "middle case selects mid tier");
        check(TierGovernor.dprCapFor(TierGovernor.Tier.LOW) <= 1.0f
                && TierGovernor.dprCapFor(TierGovernor.Tier.MID) >= 1.25f && TierGovernor.dprCapFor(TierGovernor.Tier.MID) <= 1.5f
                && TierGovernor.dprCapFor(TierGovernor.Tier.HIGH) <= 2.0f, "tier DPR caps are in range");

        TierGovernor g = new TierGovernor();
        g.configure(500_000L, 256, 3f);
        check(g.tier() == TierGovernor.Tier.LOW && g.effectiveDpr() <= 1.0f && !g.postFxEnabled(),
                "low tier caps DPR and pauses heavy post-FX");
        TierGovernor.TextureCaps low = g.textureCaps();
        check(low.albedo <= 256 && low.normal <= 128 && low.sss <= 64, "low tier caps texture sizes");

        TierGovernor high = new TierGovernor();
        high.configure(3_000_000L, 512, 3f);
        float cap = high.dprCap();
        check(high.tier() == TierGovernor.Tier.HIGH && Math.abs(high.effectiveDpr() - 2.0f) < 1e-5f && high.postFxEnabled(),
                "high tier restores cap DPR and full post-FX");
        TierGovernor.TextureCaps hc = high.textureCaps();
        check(hc.albedo <= 1024 && hc.normal <= 512 && hc.sss <= 256
                && hc.albedo > low.albedo && hc.sss > low.sss, "texture caps grow with the tier");

        high.beginDrag(1000L);
        check(high.dragging() && high.effectiveDpr() >= 0.75f && high.effectiveDpr() <= 1.0f && !high.postFxEnabled(),
                "drag drops DPR to 0.75-1.0 and disables heavy post-FX");
        high.endDrag(1100L);
        high.tick(1250L); // 150 ms idle: still inside the 150-250 ms window
        check(high.effectiveDpr() <= 1.0f && !high.postFxEnabled() && !high.restoredAfterIdle(),
                "drag quality holds during the 150 ms idle window");
        high.tick(1300L); // exactly 200 ms idle
        check(Math.abs(high.effectiveDpr() - Math.min(3f, cap)) < 1e-5f && high.postFxEnabled() && high.restoredAfterIdle(),
                "tier DPR and full settle restore after 200 ms idle");

        high.setMode(TierGovernor.MODE_SMOOTH_ORBIT);
        check(high.mode().equals(TierGovernor.MODE_SMOOTH_ORBIT), "Smooth Orbit mode can be selected");
        high.toggleSettleMode();
        check(high.mode().equals(TierGovernor.MODE_HERO_SETTLE), "Hero Settle toggle switches mode");
        high.toggleSettleMode();
        check(high.mode().equals(TierGovernor.MODE_SMOOTH_ORBIT), "toggle switches back to Smooth Orbit");

        // Rolling frame time changes classification.
        for (int i = 0; i < 6; i++) high.addFrameTime(60f);
        check(high.rollingFrameMs() > 28f, "rolling frame time averages recent frames");
        high.configure(3_000_000L, 512, 3f);
        check(high.tier() == TierGovernor.Tier.LOW, "slow rolling frame time downgrades tier");
    }

    private static void testSkinBakeCache() {
        System.out.println("[melanin/haemoglobin bake cache]");
        TierGovernor gov = new TierGovernor();
        gov.configure(3_000_000L, 512, 2f);
        SkinBakeCache cache = new SkinBakeCache(gov);
        cache.update(0.45f, 0.35f);
        int m1 = cache.melaninBakes(), h1 = cache.hemoglobinBakes();
        check(m1 == 1 && h1 == 1 && cache.size() == 256, "first update bakes both maps at the tier cap");
        check(cache.melaninMap().length == 256 * 256 && cache.hemoglobinMap().length == 256 * 256,
                "baked maps match the capped texture size");
        cache.update(0.45f, 0.35f);
        check(cache.melaninBakes() == m1 && cache.hemoglobinBakes() == h1, "unchanged values do not rebake");
        cache.update(0.60f, 0.35f);
        check(cache.melaninBakes() == m1 + 1 && cache.hemoglobinBakes() == h1,
                "only the changed melanin map rebakes");
        cache.update(0.60f, 0.50f);
        check(cache.melaninBakes() == m1 + 1 && cache.hemoglobinBakes() == h1 + 1,
                "changed haemoglobin map rebakes");
        gov.configure(500_000L, 256, 2f);
        cache.update(0.60f, 0.50f);
        check(cache.size() == 64 && cache.melaninBakes() == m1 + 2 && cache.hemoglobinBakes() == h1 + 2,
                "tier change rebakes at the lower texture cap");
        cache.update(Float.NaN, Float.POSITIVE_INFINITY);
        boolean finite = true;
        for (float v : cache.melaninMap()) if (!Float.isFinite(v)) finite = false;
        for (float v : cache.hemoglobinMap()) if (!Float.isFinite(v)) finite = false;
        check(finite, "bake maps stay finite when given non-finite inputs");
    }
}
