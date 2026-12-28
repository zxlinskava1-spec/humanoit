package dev.humanoit.nativeapp.physics;

import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.core.SoftTissueSettings;
import dev.humanoit.nativeapp.data.MyologyData;
import dev.humanoit.nativeapp.data.OsteologyData;
import dev.humanoit.nativeapp.math.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Deterministic solve order (a)-(f). The returned trace is the proof of stage order. */
public final class SolvePipeline {
    public static final String STAGE_IK_STANCE = "ik_stance";
    public static final String STAGE_SWING_TWIST = "swing_twist_clamp";
    public static final String STAGE_MUSCLE_FLEX = "muscle_flex";
    public static final String STAGE_COLLISION = "collision_separation";
    public static final String STAGE_SKIN_LAYERS = "skin_layers";
    public static final String STAGE_SKINNING = "dual_quaternion_skin";

    public static final String[] REQUIRED_ORDER = {
            STAGE_IK_STANCE, STAGE_SWING_TWIST, STAGE_MUSCLE_FLEX,
            STAGE_COLLISION, STAGE_SKIN_LAYERS, STAGE_SKINNING
    };

    private final List<String> trace = new ArrayList<>();
    private final Map<String, SkinLayerModel.State> layerStates = new HashMap<>();
    private DualQuaternionSkinner.Palette lastPalette;

    public List<String> trace() { return trace; }
    public DualQuaternionSkinner.Palette lastPalette() { return lastPalette; }

    public List<String> solve(Pose pose, SoftTissueSettings settings, float dt) {
        trace.clear();
        // (a) IK / grounded stance solve.
        IkStanceSolver.solve(pose);
        trace.add(STAGE_IK_STANCE);

        // (b) Swing-twist decomposition, cone/hinge clamps, distributed spine and roll bones.
        float spine = settings.spineFlexRad;
        JointClampSolver.distributeSpine(pose, spine * 0.30f, spine * 0.40f, spine * 0.30f);
        for (String side : new String[] {"l", "r"}) {
            JointClampSolver.distributeRoll(pose, side, settings.forearmRollRad, true);
            JointClampSolver.distributeRoll(pose, side, settings.calfRollRad, false);
        }
        JointClampSolver.clampAll(pose);
        pose.recomputeFK();
        trace.add(STAGE_SWING_TWIST);

        // (c) Angle-driven muscle flex and bulge.
        MuscleFlexModel.solve(pose, settings.softnessPercent, settings.softTissue);
        trace.add(STAGE_MUSCLE_FLEX);

        // (d) Bone-paired capsule/SDF self-collision separation + tangential friction.
        List<CollisionSolver.Contact> contacts = CollisionSolver.solve(pose);
        trace.add(STAGE_COLLISION);

        // (e) Layered skin-over-muscle response (ROM stop -> fascia -> damped indentation).
        float tissueScale = pose.skeleton.profile.tissueMaskScale;
        float softness = settings.softTissue ? settings.softnessPercent : 0f;
        Map<String, Float> forceByBone = new HashMap<>();
        for (CollisionSolver.Contact c : contacts) {
            float force = Math.max(0f, c.depth) * OsteologyData.FRICTION_STATIC * 2400f;
            forceByBone.merge(c.moverBone, force, Math::max);
        }
        for (int i = 0; i < pose.indentation.length; i++) {
            String bone = pose.skeleton.joints.get(i).name;
            float force = forceByBone.getOrDefault(bone, 0f);
            SkinLayerModel.State state = layerStates.computeIfAbsent(bone, k -> new SkinLayerModel.State());
            float stiffness = MyologyData.fasciaStiffnessFor(bone) * pose.skeleton.profile.tissueMaskScale;
            SkinLayerModel.step(state, force, softness, tissueScale, stiffness, dt);
            pose.indentation[i] = settings.softTissue ? state.indentation : 0f;
        }
        pose.lastIndentDepth = 0f;
        for (float v : pose.indentation) pose.lastIndentDepth = Math.max(pose.lastIndentDepth, v);
        float slip = SkinLayerModel.tangentialSlip(0.10f, 12f, dt,
                OsteologyData.FRICTION_STATIC, OsteologyData.FRICTION_KINETIC);
        pose.tangentialSlip = slip;
        trace.add(STAGE_SKIN_LAYERS);

        // (f) GPU/compute dual-quaternion skinning palette.
        lastPalette = DualQuaternionSkinner.build(pose);
        trace.add(STAGE_SKINNING);
        return trace;
    }

    public boolean sanitizeNonFinite(Pose pose) {
        boolean repaired = false;
        for (int i = 0; i < pose.localRot.length; i++) {
            if (!pose.localRot[i].finite()) {
                pose.localRot[i] = pose.localRot[i].sanitized();
                repaired = true;
            }
        }
        for (Vec3 o : pose.worldOffset) {
            if (!o.finite()) { o.set(0, 0, 0); repaired = true; }
        }
        return repaired;
    }
}
