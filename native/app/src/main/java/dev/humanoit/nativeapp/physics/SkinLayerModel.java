package dev.humanoit.nativeapp.physics;

import dev.humanoit.nativeapp.math.Vec3;

/**
 * Stage (e): layered skin-over-muscle response.
 * Hard bone/ROM stop -> firm fascia resistance -> shallow damped indentation clamped against
 * bone/muscle proxies. The spring is critically damped and clamped, so it cannot bounce or collapse.
 */
public final class SkinLayerModel {
    public static final float MAX_SHALLOW_INDENTATION = 0.008f; // 8 mm
    public static final float ROM_STOP_FORCE_N = 120f;

    private SkinLayerModel() {}

    public static final class State {
        public float indentation = 0f; // metres, always in [0, max]
        public float velocity = 0f;    // m/s
        public float romStop = 0f;
        public float fascia = 0f;
        public boolean clampedAtProxy = false;
    }

    public static State step(State state, float normalForceN, float softnessPercent,
                             float tissueScale, float fasciaStiffness, float dt) {
        State out = state == null ? new State() : state;
        if (!Float.isFinite(dt) || dt <= 0f) dt = 1f / 120f;
        dt = Math.min(dt, 0.05f);
        if (!Float.isFinite(normalForceN) || normalForceN < 0f) normalForceN = 0f;
        if (!Float.isFinite(softnessPercent)) softnessPercent = 0f;
        if (!Float.isFinite(tissueScale) || tissueScale <= 0f) tissueScale = 1f;
        if (!Float.isFinite(fasciaStiffness) || fasciaStiffness <= 0f) fasciaStiffness = 1800f;

        float soft = Vec3.clamp(softnessPercent / 100f, 0f, 1f);
        float maxIndent = MAX_SHALLOW_INDENTATION * tissueScale;
        float romStop = ROM_STOP_FORCE_N * tissueScale;
        out.romStop = romStop;
        out.fascia = fasciaStiffness;
        out.clampedAtProxy = normalForceN >= romStop;

        // Target indentation: softness zero is rigid. Force only compresses fascia slightly.
        float target = (normalForceN / fasciaStiffness) * soft * tissueScale;
        if (normalForceN >= romStop) target = maxIndent; // clamped against bone/muscle proxy
        target = Vec3.clamp(target, 0f, maxIndent);

        // Critically damped spring (zeta = 1) integrated semi-implicitly.
        float omega = 28f;
        float x = Float.isFinite(out.indentation) ? out.indentation : 0f;
        float v = Float.isFinite(out.velocity) ? out.velocity : 0f;
        float accel = omega * omega * (target - x) - 2f * omega * v;
        if (!Float.isFinite(accel)) accel = 0f;
        v += accel * dt;
        x += v * dt;
        if (x < 0f) { x = 0f; v = 0f; }
        if (x > maxIndent) { x = maxIndent; v = 0f; }
        if (!Float.isFinite(x)) x = 0f;
        if (!Float.isFinite(v)) v = 0f;
        out.indentation = x;
        out.velocity = v;
        return out;
    }

    /**
     * Tangential friction. Returns the residual tangential slip after a Coulomb-style limit.
     * Below the static limit the contact sticks; above it kinetic friction brakes the slip.
     */
    public static float tangentialSlip(float tangentialSpeed, float normalForceN, float dt,
                                       float frictionStatic, float frictionKinetic) {
        if (!Float.isFinite(tangentialSpeed) || tangentialSpeed <= 0f) return 0f;
        if (!Float.isFinite(dt) || dt <= 0f) dt = 1f / 120f;
        if (!Float.isFinite(normalForceN) || normalForceN < 0f) normalForceN = 0f;
        float staticLimit = frictionStatic * normalForceN * dt;
        if (tangentialSpeed <= staticLimit) return 0f;
        float drop = frictionKinetic * normalForceN * dt;
        return Math.max(0f, tangentialSpeed - drop);
    }
}
